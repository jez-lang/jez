package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.{BinaryOp, CheckedOp}
import jez.core.Expr as Core
import jez.syntax.{Lines, Span}
import jez.typed.*

enum BuildMode:
  /** Whole numbers that get too big stop the program. */
  case Development

  /** Whole numbers that get too big wrap around. */
  case Release

/** Turns a type-checked program into the compiler's internal tree, which is
  * where jez's rules for numbers become machine operations. Each generic
  * definition becomes a copy for every list of types that it is used with.
  */
object Lowering:

  /** `file` and `source` serve to say where a program stopped. Fails if the
    * program needs endlessly many copies of a generic definition.
    */
  def lower(program: Program, mode: BuildMode, file: String, source: String): Either[String, core.Program] =
    try Right(Lowering(mode, file, Lines(source)).program(program.main))
    catch case endless: EndlessTypes => Left(s"$file: ${endless.getMessage}")

  /** Types with more parts than this come from a definition that uses itself with ever larger types. */
  private val largestType = 300

  private final class EndlessTypes(name: String)
      extends Exception(s"'$name' uses itself with endlessly many different types", null, false, false)

private final class Lowering(mode: BuildMode, file: String, lines: Lines):
  import Lowering.{EndlessTypes, largestType}

  private val functions = List.newBuilder[core.Function]
  private val requested = mutable.Set.empty[String]
  private val waiting = mutable.Queue.empty[() => core.Function]
  private val dataTypes = DataTypes()
  private var temporaries = 0

  /** What the type parameters of the current copy stand for. */
  private var typeParams = Map.empty[TypeParam, Type]
  private val names = mutable.Map.empty[Variable, String]
  private val mutableNames = mutable.Set.empty[String]

  def program(main: Signature): core.Program =
    val entry = request(main, Nil)
    while waiting.nonEmpty do functions += waiting.dequeue()()
    core.Program(functions.result(), entry, dataTypes.layouts)

  // Functions. Names in jez can't have dots or brackets in them, so the ones made here are free.

  /** Asks for a function once, and returns its name. */
  private def requestOnce(name: String)(make: => core.Function): String =
    if requested.add(name) then waiting.enqueue(() => make)
    name

  private def request(function: Signature, typeArgs: List[Type]): String =
    val name = nameOf(function, typeArgs)
    requestOnce(name) {
      typeParams = function.typeParams.zip(typeArgs).toMap
      val params = function.self.toList ++ function.parameters.map(_.variable)
      core.Function(name, params.map(p => core.Param(nameFor(p), coreType(p.tpe))), coreType(function.result), expr(function.body))
    }

  private def nameOf(function: Signature, typeArgs: List[Type]): String =
    val place = function.place match
      case Place.File             => ""
      case Place.Method(owner)    => s"${owner.name}."
      case Place.Companion(owner) => s"${owner.name}.object."
    place + function.name + shown(typeArgs, function.name)

  private def shown(types: List[Type], user: String): String =
    def size(tpe: Type): Int = tpe match
      case Type.Data(_, args) => 1 + args.map(size).sum
      case _                  => 1
    if types.map(size).sum > largestType then throw EndlessTypes(user)
    if types.isEmpty then "" else types.map(_.show).mkString("[", ", ", "]")

  /** Calls the function that evaluates a parameter's default. */
  private def default(parameter: Parameter, owner: String, params: Map[TypeParam, Type]): Core =
    val name = requestOnce(s"$owner.${parameter.name}.default") {
      typeParams = params
      core.Function(s"$owner.${parameter.name}.default", Nil, coreType(parameter.variable.tpe), expr(parameter.default.get))
    }
    Core.Call(name, Nil)

  // Types

  /** The type without type parameters, for the current copy. */
  private def actual(tpe: Type): Type = tpe.replace(typeParams)

  private def coreType(tpe: Type): core.Type = actual(tpe) match
    case Type.Int                         => core.Type.Int32
    case Type.Long                        => core.Type.Int64
    case Type.Float                       => core.Type.Float32
    case Type.Double                      => core.Type.Float64
    case Type.Boolean                     => core.Type.Bool
    case Type.Unit                        => core.Type.Unit
    case data: Type.Data                  => core.Type.Data(layoutOf(data))
    case _: Type.Param | _: Type.Open | Type.Unknown => throw IllegalArgumentException(s"the type $tpe is not known")

  private def layoutOf(data: Type.Data): String =
    shown(List(data), data.definition.name)
    dataTypes.add(data.show, data.definition.cases.map(_.fieldTypes(data.args).map(coreType)))

  // Expressions

  private def nameFor(variable: Variable): String =
    val name = names.getOrElseUpdate(variable, s"${variable.name}.${names.size}")
    if variable.mutable then mutableNames += name
    name

  private def expr(tree: Expr): Core = tree match
    case Expr.WholeNumber(value, tpe)   => whole(value, tpe)
    case Expr.DecimalNumber(value, tpe) => if tpe == Type.Float then Core.Float32Const(value.toFloat) else Core.Float64Const(value)
    case Expr.Bool(value)               => Core.BoolConst(value)
    case Expr.UnitValue                 => Core.UnitConst
    case Expr.Read(variable)            => Core.Local(nameFor(variable))
    case Expr.Assign(variable, value)   => Core.Assign(nameFor(variable), expr(value))

    case Expr.Call(function, typeArgs, receiver, args) =>
      val types = typeArgs.map(actual)
      val name = request(function, types)
      val params = function.typeParams.zip(types).toMap
      def call(self: List[Core]): Core =
        withArguments(function.parameters, args)(default(_, name, params))(values => Core.Call(name, self ++ values))
      receiver match
        case None                       => call(Nil)
        case Some(self) if args.isEmpty => call(List(expr(self)))
        case Some(self)                 => once(expr(self))(value => call(List(value)))

    case Expr.Create(dataCase, typeArgs, args) =>
      val types = typeArgs.map(actual)
      val data = Type.Data(dataCase.definition, types)
      val layout = layoutOf(data)
      val params = dataCase.definition.typeParams.zip(types).toMap
      withArguments(dataCase.parameters, args)(default(_, s"${data.show}.object.${dataCase.name}", params)) { values =>
        Core.Make(layout, dataCase.index, values)
      }

    case Expr.Copy(original, dataCase, args) =>
      val layout = layoutOf(dataOf(original.tpe))
      once(expr(original)) { record =>
        withArguments(dataCase.parameters, args)(p => Core.Field(record, dataCase.index, dataCase.parameters.indexOf(p))) { values =>
          Core.Make(layout, dataCase.index, values)
        }
      }

    case Expr.Field(target, dataCase, index, _) =>
      expr(target) match
        case place: (Core.Local | Core.Field) => Core.Field(place, dataCase.index, index)
        case value                            => once(value)(Core.Field(_, dataCase.index, index))

    case negate @ Expr.Negate(operand) =>
      val value = expr(operand)
      // Subtracting from -0.0 instead of 0.0 gives the right sign for zero.
      operand.tpe.known match
        case Type.Float  => Core.Binary(BinaryOp.DecimalSub, Core.Float32Const(-0.0f), value)
        case Type.Double => Core.Binary(BinaryOp.DecimalSub, Core.Float64Const(-0.0), value)
        case tpe         => wholeArithmetic(ArithmeticOp.Subtract, tpe, whole(0, tpe), value, negate.span)

    case Expr.Not(operand) => not(expr(operand))

    case arithmetic @ Expr.Arithmetic(op, left, right) =>
      if op.isShift then Core.Binary(plainOp(op), expr(left), Core.Convert(expr(right), coreType(left.tpe)))
      else if left.tpe.isWhole then wholeArithmetic(op, left.tpe.known, expr(left), expr(right), arithmetic.span)
      else Core.Binary(decimalOp(op), expr(left), expr(right))

    case Expr.Compare(CompareOp.Equal, left, right)    => equal(actual(left.tpe), expr(left), expr(right))
    case Expr.Compare(CompareOp.NotEqual, left, right) => not(equal(actual(left.tpe), expr(left), expr(right)))
    case Expr.Compare(op, left, right) =>
      Core.Binary(if left.tpe.isWhole then wholeOp(op) else decimalOp(op), expr(left), expr(right))

    case Expr.Both(left, right)   => both(expr(left), expr(right))
    case Expr.Either(left, right) => Core.If(expr(left), Core.BoolConst(true), expr(right))
    case convert: Expr.Convert    => conversion(convert)

    case Expr.Block(statements, result) =>
      val parts = statements.map(statement) // in the order of the source
      parts.foldRight(expr(result))(_(_))

    case Expr.If(condition, thenBranch, elseBranch) => Core.If(expr(condition), expr(thenBranch), expr(elseBranch))
    case Expr.Match(value, cases)                   => once(expr(value))(matching(_, cases))
    case Expr.While(condition, body)                => Core.While(expr(condition), expr(body))
    case Expr.Print(pieces, endsLine)               => print(pieces, endsLine)
    case Expr.Invalid                               => throw IllegalArgumentException("a program with errors can't be lowered")

  /** Returns a function that puts the statement in front of the rest of its block. */
  private def statement(statement: Statement): Core => Core = statement match
    case Statement.Define(variable, value) =>
      val initial = expr(value)
      bind(variable, initial, _)
    case Statement.Run(value) =>
      val first = expr(value)
      Core.Then(first, _)
    case Statement.TakeApart(pattern, value) =>
      val whole = expr(value)
      rest => once(whole)(binding(pattern, _, rest))

  private def bind(variable: Variable, value: Core, rest: Core): Core =
    if variable.mutable then Core.LetMutable(nameFor(variable), value, rest) else Core.Let(nameFor(variable), value, rest)

  private def nameTemporary(): String =
    temporaries += 1
    s".$temporaries" // can't clash with a name in jez

  private def dataOf(tpe: Type): Type.Data = actual(tpe) match
    case data: Type.Data => data
    case other           => throw IllegalArgumentException(s"$other is not data")

  private def both(left: Core, right: Core): Core = (left, right) match
    case (Core.BoolConst(true), other) => other
    case (other, Core.BoolConst(true)) => other
    case _                             => Core.If(left, right, Core.BoolConst(false))

  private def not(value: Core): Core = Core.If(value, Core.BoolConst(false), Core.BoolConst(true))

  private def whole(value: Long, tpe: Type): Core =
    if tpe.known == Type.Int then Core.Int32Const(value.toInt) else Core.IntConst(value)

  /** Evaluates `value` once and gives `body` a way to read it several times. */
  private def once(value: Core)(body: Core => Core): Core =
    if isFixed(value) then body(value)
    else
      val name = nameTemporary()
      Core.Let(name, value, body(Core.Local(name)))

  /** Whether the value is a part of something that has a name and can't change. */
  private def isFixed(value: Core): Boolean = value match
    case Core.Local(name)       => !mutableNames(name)
    case Core.Field(place, _, _) => isFixed(place)
    case _                      => false

  /** Evaluates the arguments in the order in which they are written, then what `otherwise` gives for the rest. */
  private def withArguments(params: List[Parameter], args: List[Argument])(otherwise: Parameter => Core)(
      build: List[Core] => Core
  ): Core =
    def evaluate(rest: List[Argument], values: Map[Parameter, Core]): Core = rest match
      case Argument(parameter, value) :: more => once(expr(value))(read => evaluate(more, values.updated(parameter, read)))
      case Nil                                => build(params.map(p => values.getOrElse(p, otherwise(p))))
    if args.map(_.parameter) == params then build(args.map(arg => expr(arg.value))) else evaluate(args, Map.empty)

  // Matching

  /** Tries the cases from first to last. The last one always fits, because the cases cover every value. */
  private def matching(value: Core, cases: List[Branch]): Core =
    val Branch(pattern, guard, body) = cases.head
    val result = binding(pattern, value, expr(body))
    if cases.tail.isEmpty then result
    else
      val passes = guard.fold(Core.BoolConst(true))(guard => binding(pattern, value, expr(guard)))
      both(fits(pattern, value), passes) match
        case Core.BoolConst(true) => result
        case test                 => Core.If(test, result, matching(value, cases.tail))

  /** Whether the data at `place` fits the pattern. */
  private def fits(pattern: Pattern, place: Core): Core = pattern match
    case Pattern.Anything       => Core.BoolConst(true)
    case Pattern.Bind(_, inner) => fits(inner, place)
    case Pattern.Is(value)      => equal(actual(value.tpe), place, expr(value))
    case Pattern.OneOf(options) =>
      options.map(fits(_, place)).reduceRight((option, others) => Core.If(option, Core.BoolConst(true), others))
    case Pattern.Fits(dataCase, fields) =>
      val hasCase =
        if dataCase.definition.cases.length == 1 then Core.BoolConst(true)
        else Core.Binary(BinaryOp.Equal, Core.CaseOf(place), Core.Int32Const(dataCase.index))
      fields.zipWithIndex.foldLeft(hasCase) { case (test, (field, index)) =>
        both(test, fits(field, Core.Field(place, dataCase.index, index)))
      }

  /** Gives the pattern's names to the parts of the data at `place`, for use in
    * `body`. All fields of a value are bound next to each other, before the
    * parts inside them, because then `jez.core.Counting` can take the value apart.
    */
  private def binding(pattern: Pattern, place: Core, body: => Core): Core = pattern match
    case Pattern.Bind(variable, inner) =>
      if variable.mutable then
        // The parts must not change together with the variable.
        once(place)(value => bind(variable, value, binding(inner, value, body)))
      else bind(variable, place, binding(inner, Core.Local(nameFor(variable)), body))
    case Pattern.Fits(dataCase, fields) =>
      val parts = fields.zipWithIndex.filter((field, _) => hasNames(field)).map { (field, index) =>
        val (name, rest) = field match
          case Pattern.Bind(variable, inner) if !variable.mutable => (nameFor(variable), inner)
          case _                                                  => (nameTemporary(), field)
        (name, Core.Field(place, dataCase.index, index), rest)
      }
      val inside = parts.foldRight(() => body) { case ((name, _, rest), next) => () => binding(rest, Core.Local(name), next()) }
      parts.foldRight(inside()) { case ((name, value, _), next) => Core.Let(name, value, next) }
    case Pattern.Anything | Pattern.Is(_) | Pattern.OneOf(_) => body

  private def hasNames(pattern: Pattern): Boolean = pattern match
    case Pattern.Bind(_, _)                                  => true
    case Pattern.Fits(_, fields)                             => fields.exists(hasNames)
    case Pattern.Anything | Pattern.Is(_) | Pattern.OneOf(_) => false

  // Comparing and printing data

  /** Compares records and enums by content, unless their type defines its own `==`. */
  private def equal(tpe: Type, left: Core, right: Core): Core = tpe match
    case Type.Data(definition, args) if definition.methods.contains("==") =>
      Core.Call(request(definition.methods("=="), args), List(left, right))
    case data: Type.Data             => Core.Call(equality(data), List(left, right))
    case Type.Float | Type.Double    => Core.Binary(BinaryOp.DecimalEqual, left, right)
    case Type.Unit                   => Core.Then(left, Core.Then(right, Core.BoolConst(true)))
    case _                           => Core.Binary(BinaryOp.Equal, left, right)

  private def equality(data: Type.Data): String =
    val name = s"${data.show}.content.=="
    requestOnce(name) {
      val tpe = coreType(data)
      val (left, right) = (Core.Local("left"), Core.Local("right"))
      val fieldTests = data.definition.cases.map { dataCase =>
        dataCase.fieldTypes(data.args).zipWithIndex.map { (tpe, index) =>
          equal(tpe, Core.Field(left, dataCase.index, index), Core.Field(right, dataCase.index, index))
        }.reduceRightOption(both).getOrElse(Core.BoolConst(true))
      }
      val sameFields = perCase(data, left)(dataCase => fieldTests(dataCase.index))
      val body =
        if data.definition.cases.length == 1 then sameFields
        else both(Core.Binary(BinaryOp.Equal, Core.CaseOf(left), Core.CaseOf(right)), sameFields)
      core.Function(name, List(core.Param("left", tpe), core.Param("right", tpe)), core.Type.Bool, body)
    }

  private def perCase(data: Type.Data, place: Core)(body: DataCase => Core): Core =
    data.definition.cases.map(one => one -> body(one)).reduceRight { case ((one, result), (last, others)) =>
      val test = Core.Binary(BinaryOp.Equal, Core.CaseOf(place), Core.Int32Const(one.index))
      last -> Core.If(test, result, others)
    }._2

  private def write(tpe: Type, value: Core): Core = tpe match
    case data: Type.Data => Core.Call(writer(data), List(value))
    case Type.Unit       => Core.Then(value, Core.WriteText("()"))
    case _               => Core.Write(value)

  private def writer(data: Type.Data): String =
    val name = s"${data.show}.write"
    requestOnce(name) {
      val value = Core.Local("value")
      val body = perCase(data, value) { dataCase =>
        val fields = dataCase.fieldTypes(data.args).zipWithIndex.map((tpe, index) => write(tpe, Core.Field(value, dataCase.index, index)))
        val separated = fields.flatMap(field => List(Core.WriteText(", "), field)).drop(1)
        val parts = if dataCase.params.isEmpty then Nil else (Core.WriteText("(") :: separated) :+ Core.WriteText(")")
        inOrder(Core.WriteText(dataCase.name) :: parts)
      }
      core.Function(name, List(core.Param("value", coreType(data))), core.Type.Unit, body)
    }

  private def inOrder(parts: List[Core]): Core = parts.foldRight(Core.UnitConst: Core)(Core.Then(_, _))

  private def print(pieces: List[PrintPiece], endsLine: Boolean): Core =
    def evaluate(rest: List[PrintPiece], writes: Vector[Core]): Core = rest match
      case PrintPiece.Characters(text) :: more => evaluate(more, writes :+ Core.WriteText(text))
      case PrintPiece.Value(value) :: more =>
        once(expr(value))(read => evaluate(more, writes :+ write(actual(value.tpe), read)))
      case Nil => inOrder((if endsLine then writes :+ Core.WriteText("\n") else writes).toList)
    evaluate(pieces, Vector.empty)

  // Numbers

  private def message(what: String, span: Span): String =
    val (line, column) = lines.position(span.start)
    s"$file:$line:$column: $what"

  private def stopIf(condition: Core, what: String, span: Span)(result: Core): Core =
    Core.Then(Core.If(condition, Core.Stop(message(what, span)), Core.UnitConst), result)

  private def tooBig(tpe: Type): String = s"the result doesn't fit in ${tpe.show}"

  private def wholeArithmetic(op: ArithmeticOp, tpe: Type, left: Core, right: Core, span: Span): Core =
    def checked(checkedOp: CheckedOp): Core = mode match
      case BuildMode.Release     => Core.Binary(plainOp(op), left, right)
      case BuildMode.Development => Core.Checked(checkedOp, left, right, message(tooBig(tpe), span))
    def dividing(result: (Core, Core) => Core): Core =
      once(left)(l => once(right)(r => stopIf(Core.Binary(BinaryOp.Equal, r, whole(0, tpe)), "division by zero", span)(result(l, r))))

    op match
      case ArithmeticOp.Add       => checked(CheckedOp.Add)
      case ArithmeticOp.Subtract  => checked(CheckedOp.Sub)
      case ArithmeticOp.Multiply  => checked(CheckedOp.Mul)
      case ArithmeticOp.Remainder => dividing(Core.Binary(BinaryOp.Rem, _, _))
      case ArithmeticOp.Divide =>
        dividing { (l, r) =>
          val quotient = Core.Binary(BinaryOp.WrappingDiv, l, r)
          mode match
            case BuildMode.Release => quotient
            case BuildMode.Development =>
              // Only the smallest number divided by -1 is too big.
              val smallest = whole(if tpe == Type.Int then Int.MinValue else Long.MinValue, tpe)
              val overflows = Core.If(
                Core.Binary(BinaryOp.Equal, r, whole(-1, tpe)),
                Core.Binary(BinaryOp.Equal, l, smallest),
                Core.BoolConst(false)
              )
              stopIf(overflows, tooBig(tpe), span)(quotient)
        }
      case _ => Core.Binary(plainOp(op), left, right)

  /** Widening always works. In a development build, a number that doesn't fit
    * in the new whole type stops the program.
    */
  private def conversion(convert: Expr.Convert): Core =
    val from = convert.value.tpe.known
    val to = convert.tpe
    val value = expr(convert.value)
    val converted = Core.Convert(value, coreType(to))
    val alwaysFits = from == to || !to.isWhole || from == Type.Int
    if mode == BuildMode.Release || alwaysFits then converted
    else
      once(value) { v =>
        val fails =
          if from == Type.Long then
            Core.Binary(BinaryOp.NotEqual, Core.Convert(Core.Convert(v, core.Type.Int32), core.Type.Int64), v)
          else
            // The fraction is dropped, so -2147483648.5 still fits in Int. For Long,
            // no Double lies between the smallest Long and the one below it.
            val wide = Core.Convert(v, core.Type.Float64)
            val aboveLowest =
              if to == Type.Int then Core.Binary(BinaryOp.DecimalGreater, wide, Core.Float64Const(Int.MinValue.toDouble - 1))
              else Core.Binary(BinaryOp.DecimalGreaterOrEqual, wide, Core.Float64Const(Long.MinValue.toDouble))
            val limit = if to == Type.Int then Int.MaxValue.toDouble + 1 else Long.MaxValue.toDouble // rounds up to 2^63
            val fits = Core.If(aboveLowest, Core.Binary(BinaryOp.DecimalLess, wide, Core.Float64Const(limit)), Core.BoolConst(false))
            Core.If(fits, Core.BoolConst(false), Core.BoolConst(true)) // also stops for NaN
        stopIf(fails, tooBig(to), convert.span)(Core.Convert(v, coreType(to)))
      }

  private def plainOp(op: ArithmeticOp): BinaryOp = op match
    case ArithmeticOp.Add                => BinaryOp.WrappingAdd
    case ArithmeticOp.Subtract           => BinaryOp.WrappingSub
    case ArithmeticOp.Multiply           => BinaryOp.WrappingMul
    case ArithmeticOp.Divide             => BinaryOp.WrappingDiv
    case ArithmeticOp.Remainder          => BinaryOp.Rem
    case ArithmeticOp.And                => BinaryOp.And
    case ArithmeticOp.Or                 => BinaryOp.Or
    case ArithmeticOp.Xor                => BinaryOp.Xor
    case ArithmeticOp.ShiftLeft          => BinaryOp.ShiftLeft
    case ArithmeticOp.ShiftRight         => BinaryOp.SignedShiftRight
    case ArithmeticOp.ShiftRightUnsigned => BinaryOp.UnsignedShiftRight

  private def decimalOp(op: ArithmeticOp): BinaryOp = op match
    case ArithmeticOp.Add       => BinaryOp.DecimalAdd
    case ArithmeticOp.Subtract  => BinaryOp.DecimalSub
    case ArithmeticOp.Multiply  => BinaryOp.DecimalMul
    case ArithmeticOp.Divide    => BinaryOp.DecimalDiv
    case ArithmeticOp.Remainder => BinaryOp.DecimalRem
    case _                      => throw IllegalArgumentException(s"$op needs whole numbers")

  private def wholeOp(op: CompareOp): BinaryOp = op match
    case CompareOp.Equal          => BinaryOp.Equal
    case CompareOp.NotEqual       => BinaryOp.NotEqual
    case CompareOp.Less           => BinaryOp.SignedLess
    case CompareOp.LessOrEqual    => BinaryOp.SignedLessOrEqual
    case CompareOp.Greater        => BinaryOp.SignedGreater
    case CompareOp.GreaterOrEqual => BinaryOp.SignedGreaterOrEqual

  private def decimalOp(op: CompareOp): BinaryOp = op match
    case CompareOp.Equal          => BinaryOp.DecimalEqual
    case CompareOp.NotEqual       => BinaryOp.DecimalNotEqual
    case CompareOp.Less           => BinaryOp.DecimalLess
    case CompareOp.LessOrEqual    => BinaryOp.DecimalLessOrEqual
    case CompareOp.Greater        => BinaryOp.DecimalGreater
    case CompareOp.GreaterOrEqual => BinaryOp.DecimalGreaterOrEqual
