package jez.typed

import jez.syntax
import jez.syntax.{Definition, Modifier, ParamKind, SourceError, SourceFile, Span, Variance}

/** Looks up names and checks types. It covers numbers, `Boolean`, functions,
  * records, enums, generics, blocks, `if`, `while`, `match` and printing, and
  * reports everything else that the parser accepts as "can't be compiled yet".
  */
object Typer:

  /** Returns the program, or every error in the order of the source. */
  def check(file: SourceFile): Either[List[SourceError], Program] =
    val errors = Errors()
    val program = Typer(errors).program(file)
    program.filter(_ => errors.count == 0).toRight(errors.all)

  private val basicTypes =
    List(Type.Int, Type.Long, Type.Float, Type.Double, Type.Boolean, Type.Unit).map(t => t.name -> t).toMap

  /** Decided for jez, but without code to run them yet. */
  private val laterTypes = Set(
    "Byte", "Short", "Char", "String", "Array", "List", "Vector", "Map", "Set", "MtList", "MtVector", "MtMap", "MtSet", "Result", "Future", "Shared"
  )
  private[typed] val laterNames = laterTypes ++ Set("Some", "None", "Ok", "Err", "Nil", "input")

  /** The type parameters that can be named at some place. */
  private[typed] type TypeNames = Map[String, TypeParam]

  private final case class CaseSource(name: String, params: Option[List[syntax.Param]], span: Span)

  /** A type definition, with what the source says about it. */
  private final case class DataSource(
      data: DataType,
      cases: List[CaseSource],
      parents: List[syntax.Type],
      members: List[syntax.Statement],
      span: Span
  )

/** Finds the definitions of a file, and leaves the code in them to `Bodies`. */
private final class Typer(errors: Errors):
  import Typer.*

  private var types = Map.empty[String, DataType]
  private var functions = Map.empty[String, Signature]

  /** What can only be checked once all definitions are known. */
  private val later = List.newBuilder[() => Unit]
  private lazy val bodies = Bodies(this, errors, types, functions)

  def program(file: SourceFile): Option[Program] =
    val sources = file.statements.flatMap(dataSource)
    for source <- sources do
      val name = source.data.name
      if types.contains(name) then errors.report(s"'$name' is defined twice", source.span)
      else if basicTypes.contains(name) then errors.report(s"'$name' is already a type of jez", source.span)
      else types += name -> source.data

    val fileFunctions = file.statements.collect { case function: Definition.Function => function }
    for source <- sources do fillIn(source)
    functions = signatures(fileFunctions, Place.File, Map.empty, types.keySet)
    for other <- file.statements do
      other match
        case _: Definition.Function | _: Definition.Record | _: Definition.Enum => ()
        case _ => errors.notYet(Bodies.describe(other), other.span)

    for check <- later.result() do check()
    main(fileFunctions)
    functions.get("main").map(Program(_))

  private def main(definitions: List[Definition.Function]): Unit =
    definitions.find(_.name == "main") match
      case None => errors.report("the program needs a 'fn main(): Unit' to start from", Span(0, 0))
      case Some(function) =>
        function.params match
          case None         => errors.report("'main' needs parentheses: 'fn main(): Unit'", function.span)
          case Some(_ :: _) => errors.notYet("a 'main' with parameters", function.span)
          case Some(Nil)    => ()
        for param <- function.typeParams.headOption do errors.report("'main' can't have type parameters", param.span)
        for signature <- functions.get("main") if signature.result != Type.Unit && signature.result != Type.Unknown do
          errors.report("'main' must have the result type 'Unit'", function.result.span)

  // Records and enums

  private def dataSource(statement: syntax.Statement): Option[DataSource] = statement match
    case Definition.Record(_, name, typeParams, params, parents, members) =>
      val data = DataType(name, openTypeParams(typeParams), isRecord = true)
      Some(DataSource(data, List(CaseSource(name, Some(params), statement.span)), parents, members, statement.span))
    case Definition.Enum(_, name, typeParams, parents, members) =>
      val data = DataType(name, openTypeParams(typeParams), isRecord = false)
      val cases = members.collect { case one: Definition.EnumCase => CaseSource(one.name, one.params, one.span) }
      Some(DataSource(data, cases, parents, members, statement.span))
    case _ => None

  private def openTypeParams(params: List[syntax.TypeParam]): List[TypeParam] =
    for duplicate <- params.diff(params.distinctBy(_.name)) do
      errors.report(s"the type parameter '${duplicate.name}' is defined twice", duplicate.span)
    params.map { param =>
      for requirement <- param.requirement do errors.notYet("a requirement on a type parameter", requirement.span)
      TypeParam(param.name, param.variance)
    }

  private def fillIn(source: DataSource): Unit =
    val data = source.data
    val typeNames = data.typeParams.map(p => p.name -> p).toMap
    for parent <- source.parents.headOption do errors.notYet("a type that extends a trait", parent.span)

    for duplicate <- source.cases.diff(source.cases.distinctBy(_.name)) do
      errors.report(s"the case '${duplicate.name}' is defined twice", duplicate.span)
    data.cases = source.cases.zipWithIndex.map { (one, index) =>
      DataCase(data, one.name, index, one.params.map(parameters(_, typeNames, scopeFor(Place.File, typeNames))))
    }
    for one <- source.cases; param <- one.params.getOrElse(Nil) do checkVariance(param.tpe, typeNames, Variance.Out)

    val methods = source.members.collect { case function: Definition.Function => function }
    val fieldNames = if data.isRecord then data.cases.flatMap(_.parameters.map(_.name)).toSet else Set.empty
    data.methods = signatures(methods, Place.Method(data), typeNames, fieldNames)
    for method <- methods do checkMethod(method, data, typeNames)

    for member <- source.members do
      member match
        case Definition.Companion(members) =>
          val inside = members.collect { case function: Definition.Function => function }
          val caseNames = if data.isRecord then Set.empty else data.cases.map(_.name).toSet
          data.companion = signatures(inside, Place.Companion(data), Map.empty, caseNames)
          for other <- members if !other.isInstanceOf[Definition.Function] do
            errors.notYet(s"${Bodies.describe(other)} in a companion object", other.span)
        case _: Definition.Function | _: Definition.EnumCase => ()
        case value: Definition.Value => errors.notYet("a 'vl' in a type", value.span)
        case other                   => errors.notYet(s"${Bodies.describe(other)} in a type", other.span)

  private def checkMethod(method: Definition.Function, data: DataType, typeNames: TypeNames): Unit =
    // A method's own type parameter can hide one of the type.
    val visible = typeNames -- method.typeParams.map(_.name)
    for param <- method.params.getOrElse(Nil) do checkVariance(param.tpe, visible, Variance.In)
    checkVariance(method.result, visible, Variance.Out)
    if method.modifiers(Modifier.Override) then errors.report("there is nothing to override", method.span)
    if method.name == "==" then
      for signature <- data.methods.get("==") do
        val fits = signature.ownTypeParams.isEmpty && signature.result == Type.Boolean && signature.parameters.map(_.variable.tpe) == List(data.self)
        if !fits then errors.report(s"'==' must take one ${data.self.show} and return Boolean", method.span)
      for param <- method.params.getOrElse(Nil); default <- param.default do
        errors.report("the parameter of '==' can't have a default", default.span)

  /** Checks that `in` parameters stand only where values go in, and `out` ones
    * where they come out. `place` is what the type stands for.
    */
  private def checkVariance(tpe: syntax.Type, typeNames: TypeNames, place: Variance): Unit = tpe match
    case syntax.Type.Named(List(name), Nil) =>
      for param <- typeNames.get(name) if param.variance != Variance.Exact && param.variance != place do
        val (mark, direction) = if param.variance == Variance.Out then ("out", "comes out") else ("in", "goes in")
        errors.report(s"'$name' is marked '$mark', so it can only be the type of what $direction", tpe.span)
    case syntax.Type.Named(List(name), args) =>
      for data <- types.get(name); (param, arg) <- data.typeParams.zip(args) do
        val inside = (param.variance, place) match
          case (Variance.Out, _)            => place
          case (Variance.In, Variance.Out)  => Variance.In
          case (Variance.In, Variance.In)   => Variance.Out
          case _                            => Variance.Exact
        checkVariance(arg, typeNames, inside)
    case _ => ()

  // Functions

  /** `taken` holds names that these functions can't have. */
  private def signatures(
      definitions: List[Definition.Function],
      place: Place,
      typeNames: TypeNames,
      taken: Set[String]
  ): Map[String, Signature] =
    var result = Map.empty[String, Signature]
    for function <- definitions do
      val made = signature(function, place, typeNames)
      if result.contains(made.name) || taken(made.name) then errors.report(s"'${function.name}' is defined twice", function.span)
      else result += made.name -> made
    result

  private def signature(function: Definition.Function, place: Place, outerTypes: TypeNames): Signature =
    val typeParams = openTypeParams(function.typeParams)
    val typeNames = outerTypes ++ typeParams.map(p => p.name -> p)
    // `-v` and `a - b` can be defined next to each other.
    val name = if function.name == "-" && function.params.contains(Nil) then Bodies.negation else function.name
    // Defaults see what the function sees, except for its parameters and `this`.
    val outside = place match
      case Place.Method(_) => Place.File
      case other           => other
    val params = function.params.map(parameters(_, typeNames, scopeFor(outside, typeNames)))
    val signature = Signature(
      name,
      place,
      typeParams,
      params,
      typeOf(function.result, typeNames),
      isPrivate = function.modifiers(Modifier.Private),
      isInfix = function.modifiers(Modifier.Infix)
    )
    later += { () =>
      val locals = signature.parameters.map(p => p.name -> Entry.Defined(p.variable)).toMap
      val scope = scopeFor(place, typeNames).copy(names = locals, self = signature.self)
      for body <- function.body do signature.body = bodies.complete(body, signature.result, scope)
    }
    signature

  private def scopeFor(place: Place, typeNames: TypeNames): Scope = place match
    case Place.File                                      => Scope(Map.empty, typeNames, None, None)
    case Place.Method(owner)                             => Scope(Map.empty, typeNames, Some(owner), None)
    case Place.Companion(owner)                          => Scope(Map.empty, typeNames, Some(owner), None)

  private def parameters(params: List[syntax.Param], typeNames: TypeNames, scope: Scope): List[Parameter] =
    for duplicate <- params.diff(params.distinctBy(_.name)) do
      errors.report(s"the parameter '${duplicate.name}' is defined twice", duplicate.span)
    params.map { param =>
      param.kind match
        case ParamKind.Single   => ()
        case ParamKind.Repeated => errors.notYet("a parameter with '*'", param.span)
        case ParamKind.OnDemand => errors.notYet("a parameter with '=>'", param.span)
      val result = Parameter(Variable(param.name, typeOf(param.tpe, typeNames), mutable = false), param.default.isDefined)
      for default <- param.default do
        later += (() => result.default = Some(bodies.complete(default, result.variable.tpe, scope)))
      result
    }

  // Types

  def typeOf(tpe: syntax.Type, typeNames: TypeNames): Type = tpe match
    case syntax.Type.Named(List(name), args) if typeNames.contains(name) =>
      if args.nonEmpty then errors.report(s"'$name' takes no type arguments", tpe.span)
      Type.Param(typeNames(name))
    case syntax.Type.Named(List(name), args) if types.contains(name) =>
      val data = types(name)
      val typeArgs = args.map(typeOf(_, typeNames))
      if args.length == data.typeParams.length then Type.Data(data, typeArgs)
      else
        errors.report(s"'$name' takes ${Bodies.count(data.typeParams.length, "type argument")}, not ${args.length}", tpe.span)
        Type.Unknown
    case syntax.Type.Named(path, args) =>
      val name = path.mkString(".")
      basicTypes.get(name) match
        case Some(basic) =>
          if args.nonEmpty then errors.report(s"'$name' takes no type arguments", tpe.span)
          basic
        case None =>
          if laterTypes(name) then errors.notYet(s"the type '$name'", tpe.span)
          else errors.report(s"there is no type '$name'", tpe.span)
          Type.Unknown
    case _: syntax.Type.Tuple    => unknownType("a tuple type", tpe.span)
    case _: syntax.Type.Function => unknownType("a function type", tpe.span)
    case _: syntax.Type.Optional => unknownType("an optional type", tpe.span)

  private def unknownType(what: String, span: Span): Type =
    errors.notYet(what, span)
    Type.Unknown
