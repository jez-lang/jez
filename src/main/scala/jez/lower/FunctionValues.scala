package jez.lower

import jez.core
import jez.core.BinaryOp
import jez.core.Expr as Core
import jez.syntax.Span
import jez.typed.*

/** Function values, traits, and values that are used as a more general type. */
private final class FunctionValues(lowering: Lowering):
  import Lowering.*
  import lowering.*

  def makeLambda(lambda: Expr.Lambda): Core = functionValue(functionOf(lambda))

  /** The function that a lambda stands for. */
  def functionOf(lambda: Expr.Lambda): KnownFunction =
    val tpe = actual(lambda.tpe).asInstanceOf[Type.Function]
    lambdas = if session.isEmpty then lambdas + 1 else nextIn(current)
    // A known function is known inside the lambda too, which then needs the values that the function uses.
    val outerFunctions = knownFunctions.view.filterKeys(captured(lambda).toSet).toMap
    // Two variables can have one name here, if they are the same value.
    val fields = captured(lambda).flatMap { variable =>
      outerFunctions.get(variable).fold(List(core.Param(nameFor(variable), coreType(variable.tpe))))(_.fields)
    }.distinctBy(_.name) ++ Option.when(isInLibrary && stops.canStop(lambda.body))(placeOfCall)
    val outerTypes = typeParams
    val outerNames = captured(lambda).map(variable => variable -> nameFor(variable))
    val outerIsLibrary = isInLibrary
    val name = requestOnce(s"$current (lambda $lambdas)") {
      typeParams = outerTypes
      isInLibrary = outerIsLibrary
      knownFunctions = outerFunctions
      names ++= outerNames
      val params = lambda.params.map(p => core.Param(nameFor(p), coreType(p.tpe)))
      core.Function(current, fields ++ params, coreType(lambda.body.tpe), debugging.placed(lambda.body, expr(lambda.body)))
    }
    val uses = captured(lambda).flatMap { variable =>
      outerFunctions.get(variable).fold(List(Use(variable.name, actual(variable.tpe), isInLibrary)))(_.uses)
    }
    if !isInLibrary then ofProgram += name
    if mode == BuildMode.Release && repeats.isHarmless(lambda.body, lambda.params, withProducts = true) then repeats.harmless += name
    KnownFunction(name, tpe, fields, uses)

  /** The function that an expression surely stands for, if the compiler can tell. */
  def knownFunction(value: Expr): Option[KnownFunction] = value match
    case lambda: Expr.Lambda => Some(functionOf(lambda))
    case Expr.Read(variable) => knownFunctions.get(variable)
    case _                   => None

  def asLambda(value: Expr): Expr = value.tpe match
    case Type.Function(params, result) if knownFunction(value).isEmpty =>
      val variables = params.zipWithIndex.map((tpe, i) => Variable(s"_$i", tpe, mutable = false))
      Expr.Lambda(variables, Expr.CallValue(value, variables.map(Expr.Read(_)), result))
    case _ => value

  def functionValue(function: KnownFunction): Core =
    val layout = layouts.layoutOf(function.tpe)
    val behind = lambdasBehind.getOrElse(layout, Vector.empty)
    val index = behind.indexOf(function.name) match
      case -1 =>
        lambdasBehind(layout) = behind :+ function.name
        usesBehind(layout) = usesBehind.getOrElse(layout, Vector.empty) :+ function.uses
        dataTypes.addCase(layout, function.fields.map(_.tpe))
      case found => found
    Core.Make(layout, index, function.fields.map(field => Core.Local(field.name)))

  /** The function that calls a function value of this type. */
  def caller(tpe: Type.Function): String =
    val layout = layouts.layoutOf(tpe)
    val function = Core.Local("function")
    val params = core.Param("function", core.Type.Data(layout)) :: numbered(tpe.params)
    requestOver(s"$layout (call)") {
      val calls = lambdasBehind.getOrElse(layout, Vector.empty).zipWithIndex.map { (lambda, index) =>
        val fields = dataTypes.fieldsOf(layout, index).indices.map(Core.Field(function, index, _)).toList
        Core.Call(lambda, fields ++ locals(params.tail))
      }
      core.Function(s"$layout (call)", params, coreType(tpe.result), choosing(function, calls, s"$layout (call)", params))
    }

  def numbered(types: List[Type]): List[core.Param] =
    types.zipWithIndex.map((tpe, index) => core.Param(s"input$index", coreType(tpe)))

  def locals(params: List[core.Param]): List[Core] = params.map(p => Core.Local(p.name))

  /** Evaluates the choice for the case that the data at `place` has. `name` and `params` are those of the function around it. */
  def choosing(place: Core, choices: Seq[Core], name: String, params: List[core.Param]): Core =
    for case core.Type.Data(layout) <- params.headOption.map(_.tpe) do lowering.choices(name) = (layout, choices)
    if choices.isEmpty then
      // Nothing creates such a value, so this is never reached. The call gives the result a type.
      Core.Then(Core.Stop("this value can't exist"), Core.Call(name, locals(params)))
    else
      choices.zipWithIndex.init.foldRight(choices.last) { case ((choice, index), others) =>
        Core.If(Core.Binary(BinaryOp.Equal, Core.CaseOf(place), Core.Int32Const(index)), choice, others)
      }

  def behind(data: Type.Data): Vector[Type] = typesBehind.getOrElse(layouts.layoutOf(data), Vector.empty)

  /** Turns a value into a trait that its type extends. */
  def asTrait(from: Type, to: Type.Data, value: Core): Core = from match
    case same if same == to => value
    case data: Type.Data if data.definition.isTrait =>
      val name = requestOver(s"${keyOf(data)} as ${keyOf(to)}") {
        val name = s"${keyOf(data)} as ${keyOf(to)}"
        val value = Core.Local("value")
        val params = List(core.Param("value", coreType(data)))
        val choices = behind(data).zipWithIndex.map((tpe, index) => asTrait(tpe, to, Core.Field(value, index, 0)))
        core.Function(name, params, coreType(to), choosing(value, choices, name, params))
      }
      Core.Call(name, List(value))
    case _ =>
      val layout = layouts.layoutOf(to)
      val types = behind(to)
      val index = types.indexOf(from) match
        case -1 =>
          typesBehind(layout) = types :+ from
          dataTypes.addCase(layout, List(coreType(from)))
        case found => found
      Core.Make(layout, index, List(value))

  /** Turns a value into a more general type. */
  def asGeneral(from: Type, to: Type, value: Core): Core = (from, to) match
    case _ if from == to                                  => value
    case (_, data: Type.Data) if data.definition.isTrait => asTrait(from, data, value)
    case (_: Type.Function, Type.Function(params, result)) =>
      val function = Variable("function", from, mutable = false)
      val Type.Function(ownParams, ownResult) = from: @unchecked
      val inputs = params.map(Variable("input", _, mutable = false))
      val args = inputs.zip(ownParams).map((input, tpe) => Expr.AsGeneral(Expr.Read(input), tpe))
      Core.Let(nameFor(function), value, expr(Expr.Lambda(inputs, Expr.AsGeneral(Expr.CallValue(Expr.Read(function), args, ownResult), result))))
    case (data: Type.Data, general: Type.Data) => Core.Call(copier(data, general), List(value))
    case _ => throw Unsupported(s"${from.show} can't be used as ${to.show}")

  /** The function that copies data for a more general type, such as a `Box[Circle]` for a `Box[Shape]`. */
  private def copier(from: Type.Data, to: Type.Data): String =
    val definition = from.definition
    requestOnce(s"${keyOf(from)} as ${keyOf(to)}") {
      val value = Core.Local("value")
      val isArray = definition eq DataType.Array
      val body =
        if definition.isClass then throw Unsupported(s"${from.show} can't be used as ${to.show}, because an object can't be copied")
        else if isArray || definition.isCollection && !(definition eq DataType.Lazy) then
          def elementOf(data: Type.Data): Type = if isArray then data.args.head else Members.as(data, DataType.Collection).get.args.head
          val items = Variable("items", Type.array(elementOf(from)), mutable = false)
          val item = Variable("item", elementOf(from), mutable = false)
          val general = Known.General.signature
          val change = Expr.Lambda(List(item), Expr.AsGeneral(Expr.Read(item), elementOf(to)))
          val args = general.parameters.zip(List(Expr.Read(items), change)).map(Argument(_, _))
          val made = Expr.Call(general, List(elementOf(from), elementOf(to)), None, args, isExact = false)(Span(0, 0))
          Core.Let(nameFor(items), if isArray then value else callMethod(from, Known.ToArray, value), fromArray(made, to))
        else
          perCase(from, value) { one =>
            val fields = one.fieldTypes(from.args).zip(one.fieldTypes(to.args)).zipWithIndex.map { case ((own, general), index) =>
              asGeneral(own, general, Core.Field(value, one.index, index))
            }
            val inBody = layouts.bodyTypes(from).zip(layouts.bodyTypes(to))
            // A value in the body is worked out again only if it can't be copied.
            if inBody.exists((own, general) => !Members.isSpecial(own, general) || Members.fixed(own, general).isDefined) then layouts.makeRecord(to, fields, Span(0, 0))
            else
              val values = inBody.zipWithIndex.map { case ((own, general), index) => asGeneral(own, general, Core.Field(value, 0, fields.length + index)) }
              Core.Make(layouts.layoutOf(to), one.index, fields ++ values)
          }
      core.Function(s"${keyOf(from)} as ${keyOf(to)}", List(core.Param("value", coreType(from))), coreType(to), body)
    }

  def readField(data: Type.Data, name: String, place: Core): Core =
    val definition = data.definition
    layouts.storedFields(definition).find(_.name == name) match
      case Some(field) => layouts.readObject(place, field, layouts.indexOf(definition, field), field.tpe.get.replace(definition.typeParams.zip(data.args).toMap))
      case None        => Core.Field(place, 0, definition.cases.head.parameters.indexWhere(_.name == name))

  /** The function that tells whether a type is behind a trait. */
  def typeTest(data: Type.Data, tpe: Type): String =
    val name = s"${keyOf(data)} is ${keyOf(tpe)}"
    requestOver(name) {
      val params = List(core.Param("value", coreType(data)))
      val choices = behind(data).map(found => Core.BoolConst(isA(found, tpe)))
      core.Function(name, params, core.Type.Bool, choosing(Core.Local("value"), choices, name, params))
    }

  /** The function that takes a value out of a trait, once `typeTest` has found that it has the type. */
  def typeCast(data: Type.Data, tpe: Type): String =
    val name = s"${keyOf(data)} to ${keyOf(tpe)}"
    requestOver(name) {
      val value = Core.Local("value")
      val params = List(core.Param("value", coreType(data)))
      val never = choosing(value, Nil, name, params)
      val choices = behind(data).zipWithIndex.map { (found, index) =>
        val inside = Core.Field(value, index, 0)
        tpe match
          case _ if !isA(found, tpe) => never
          case _                     => asGeneral(found, tpe, inside)
      }
      core.Function(name, params, coreType(tpe), choosing(value, choices, name, params))
    }

  private def isA(tpe: Type, general: Type): Boolean = general match
    case data: Type.Data => Members.isSpecial(tpe, data)
    case _               => tpe == general
