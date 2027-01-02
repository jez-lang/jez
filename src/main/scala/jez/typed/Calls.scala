package jez.typed

import jez.syntax
import jez.syntax.{ParamKind, Span, TextPiece, Variance}

/** Calls of functions, with their arguments and the types that they stand for. */
private final class Calls(bodies: Bodies):
  import Bodies.*
  import bodies.*

  def call(call: syntax.Expr.Call, hint: Option[Type], scope: Scope): Expr =
    val (target, typeArgs) = call.target match
      case syntax.Expr.Brackets(target, _, Some(typeArgs)) if meanings.takesTypes(target, hint, scope) =>
        (target, Some(typeArgs.map(typer.typeOf(_, scope.typeNames))))
      case target => (target, None)
    val name = meanings.nameOf(target)
    val known = target match
      case syntax.Expr.Name(name) if scope.rows.isDefined && typeArgs.isEmpty => datasets.functionCall(name, call.args, call.span, scope)
      case syntax.Expr.Select(syntax.Expr.Name(typeName @ DataType.Dataset.name), "readCsv" | "readJsonl" | "readAvro")
          if meanings.isTypeName(typeName, scope) && types(typeName).isLibrary && !typer.isLibrary =>
        Some(datasets.readFile(name, typeArgs, call, hint, scope))
      case syntax.Expr.Select(syntax.Expr.Call(syntax.Expr.Name(function), args), "over")
          if (Datasets.aggregates(function) || Datasets.windowOnly(function)) && meanings.isFree(function, scope) =>
        call.args match
          case List(syntax.Argument(None, window, false)) => Some(datasets.over(function, args, window, call.span, scope))
          case _                                          => Some(invalid("'over' takes one window", call.span))
      case syntax.Expr.Select(value, "to" | "in") if typeArgs.isEmpty && (typer.usesUnits || typer.usesTime) =>
        val unit = call.args match
          case List(syntax.Argument(None, argument, false)) => quantities.unitIn(argument)
          case _                                            => None
        val isValue = value match
          case syntax.Expr.Name(name) => !meanings.isTypeName(name, scope)
          case _: syntax.Expr.Super   => false
          case _                      => true
        for
          measured <- Option.when(isValue && (unit.isDefined || name == "to"))(infer(value, None, scope))
          if quantities.canConvert(measured)
        yield unit match
          case Some(unit) =>
            call.args.foreach(one => quantities.note(one.value))
            quantities.convert(measured, unit, keepsUnit = name == "to", call.span)
          case None       => invalid("'to' needs a unit, as in 'speed.to(km/h)'", call.span)
      case syntax.Expr.Name(_) if typer.isLibrary => newValues.builtin(name, typeArgs, call, hint, scope)
      case syntax.Expr.Name("using") if call.args.length <= 2 && !typer.isLibrary && meanings.isFree("using", scope) => Some(blocks.usingMarked(call, scope))
      case syntax.Expr.Name("inject") if meanings.isFree("inject", scope) => Some(injection(typeArgs, call, scope))
      case syntax.Expr.Name(word) if comparing.isQuantifier(word, scope) =>
        iteration.ignoreArguments(call.args, scope)
        Some(invalid(s"'$word' only works on one side of a comparison, as in ${Bodies.quantifierForm(word)}", call.span))
      case syntax.Expr.Name(_) if scope.test.isDefined && typeArgs.isEmpty => testCall(name, call, scope)
      case _                                      => None
    known.getOrElse(callFound(call, target, typeArgs, name, hint, scope))

  private def callFound(
      call: syntax.Expr.Call,
      target: syntax.Expr,
      typeArgs: Option[List[Type]],
      name: String,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    def called(value: Expr): Option[Expr] = value.tpe.known match
      case Type.Function(inputs, result) => Some(callValue(value, inputs, result, call.args, call.span, scope))
      case _                             => None
    val isJsonObject = target match
      case syntax.Expr.Name("Json") => !scope.names.contains("Json") && types.get("Json").exists(data => JsonCode.isOwn(data.self, "Json"))
      case _                        => false
    if isJsonObject && !typer.isLibrary then return json.jsonObject(call, scope)
    val isExactNumber = target match
      case syntax.Expr.Name(name) => name == DataType.Exact.name && meanings.isTypeName(name, scope) && (types(name) eq DataType.Exact)
      case _                      => false
    if isExactNumber && !typer.isLibrary && !hint.exists(meanings.caseOf(_, name).isDefined) then return writtenNumbers.exactNumber(call, scope)
    (target, call.args) match
      // A receiver that already has a name was looked at before.
      case (syntax.Expr.Select(value, "in"), List(syntax.Argument(None, values, false)))
          if typeArgs.isEmpty && (value match
            case syntax.Expr.Name(name) => !name.startsWith(hidden) && !meanings.isTypeName(name, scope)
            case _: syntax.Expr.Super   => false
            case _                      => true) =>
        return comparing.isIn(value, values, call.span, isInfix = false, scope) { (receiver, inner) =>
          val again = syntax.Expr.Select(receiver, "in")(using target.span)
          callFound(syntax.Expr.Call(again, call.args)(using call.span), again, typeArgs, name, hint, inner)
        }
      case _ => ()
    val found = meanings.meaning(target, hint, scope) match
      // `sorted` can also get what to sort by, and whether to reverse the order, and `join` what to put in between.
      case Meaning.Function(function, Some(receiver), _) if function.isLibrary && function.owner.isDefined && Set("sorted", "join")(name) =>
        val form =
          if name == "join" then "_joinedBy"
          else if call.args.nonEmpty && call.args.forall(_.name.contains("reverse")) then "_sortedAs"
          else "_sortedBy"
        Meaning.Function(collectionMethod(form), Some(receiver), isExact = false)
      // With a time limit, `await` comes from 'jez.time'.
      case Meaning.Function(function, Some(receiver), _) if name == "await" && call.args.nonEmpty && function.owner.exists(_.isFuture) =>
        meanings.extended(receiver, "_awaitIn", target.span) match
          case Some((method, value)) => Meaning.Function(method, Some(value), isExact = false)
          case None                  => Meaning.Value(invalid("a time limit for 'await' needs an import of 'jez.time'", call.span))
      case other => other
    // `sqrt(9m2)`
    val root = found match
      case Meaning.Function(function, None, _) if typer.usesUnits && !typer.isLibrary && function.isLibrary && function.origin == "jez.math" =>
        for
          degree   <- Map("sqrt" -> 2, "cbrt" -> 3).get(function.name)
          argument <- call.args match { case List(syntax.Argument(_, value, false)) => Some(value); case _ => None }
          value = infer(argument, None, scope) if quantities.isMeasured(value)
        yield quantities.root(function, degree, value, call.span)
      case _ => None
    if root.isDefined then return root.get
    found match
      case Meaning.Function(function, Some(receiver), _) if !typer.isLibrary && Routes.isServer(function) =>
        routeCall(function, receiver, call, scope).getOrElse(invoke(function, Some(receiver), isExact = false, typeArgs, Some(call.args), call.span, hint, scope))
      case Meaning.Function(function, receiver, isExact) if function.params.isDefined =>
        // In `json.where(_.done == yes)`, the parameter is a `Json` if nothing says something else.
        val types = typeArgs.orElse(Option.when(receiver.exists(json.steps.canStep) && (name == "where" || name == "update") && call.args.lastOption.exists(_.value match
          case _: syntax.Expr.ShortLambda           => true
          case syntax.Expr.Lambda(List(param), _) => param.tpe.isEmpty
          case _                                    => false
        ))(List(json.steps.json)))
        invoke(function, receiver, isExact, types, Some(call.args), call.span, hint, scope)
      case Meaning.Function(function, receiver, isExact) if function.result.known.isInstanceOf[Type.Function] =>
        called(invoke(function, receiver, isExact, typeArgs, None, target.span, None, scope)).get
      case Meaning.Create(dataCase) if dataCase.params.isDefined =>
        create(dataCase, typeArgs, Some(call.args), call.span, hint, scope)
      case Meaning.Copy(receiver, Type.Data(definition, args)) =>
        val record = definition.cases.head
        if call.args.exists(_.name.exists(_.contains('.'))) then copyWithPaths(receiver, call.args, scope)
        else Expr.Copy(receiver, record, arguments("copy", record.parameters, record.fieldTypes(args), call.args, None, call.span, scope))
      case Meaning.Print(endsLine) => print(name, endsLine, call, scope)
      case Meaning.OnDataset(data, name) if SqlQueries.isQuery(data.tpe) => queries.operation(data, name, call.args, call.span, scope)
      case Meaning.OnDataset(data, name) => datasets.operation(data, name, call.args, call.span, hint, scope)
      case Meaning.NewArray(function) => newValues.filledArray(function, typeArgs, call, hint, scope)
      case Meaning.NewCollection(DataType.MtPriorityQueue) => newValues.newQueue(typeArgs, call, hint, scope)
      case Meaning.NewBytes => newValues.newCollection(DataType.Vector, Some(typeArgs.fold(List(Type.Byte)) { _ =>
        errors.report("'Bytes' takes no type arguments", call.span)
        List(Type.Byte)
      }), call, hint, scope)
      case Meaning.NewCollection(definition) => newValues.newCollection(definition, typeArgs, call, hint, scope)
      case Meaning.Value(value) =>
        def report(value: Expr): Unit =
          val what = value match
            case _ if json.steps.isPlace(value) => s"Json has no method '$name'"
            case _: Expr.Convert | _: Expr.Size | _: Expr.Format => s"'$name' is called without parentheses"
            case _: Expr.Read | _: Expr.Field | _: Expr.ReadObject => s"'$name' is a value, not a function"
            case _ => "this is a value, not a function"
          errors.report(what, if Set("size", "toString")(name) || value.isInstanceOf[Expr.Convert] then call.span else target.span)
        called(value).getOrElse {
          if !isUnknown(value) then report(value)
          iteration.ignoreArguments(call.args, scope)
        }
      case Meaning.Function(_, _, _) | Meaning.Create(_) =>
        errors.report(s"'$name' is called without parentheses", call.span)
        iteration.ignoreArguments(call.args, scope)

  /** `inject[App](settings, database)` */
  private def injection(typeArgs: Option[List[Type]], call: syntax.Expr.Call, scope: Scope): Expr =
    val args = call.args.map(arg => (inference.completing(infer(arg.value, None, scope)), arg.value.span))
    for arg <- call.args do
      if arg.name.isDefined then errors.report("the values for 'inject' have no names. Their types say where they go", arg.span)
      if arg.spread then errors.report(Bodies.onlySpread(arg), arg.span)
    typeArgs match
      case Some(List(needed)) =>
        if args.exists((value, _) => isUnknown(value)) || needed.known == Type.Unknown || call.args.exists(arg => arg.name.isDefined || arg.spread) then Expr.Invalid
        else
          val (setups, values) = args.map((value, span) => { val (setup, read) = named(value); (setup, (read, span)) }).unzip
          val services = typer.shared.services.toList.sortBy(service => (service.file, service.span.start))
          Services(services, errors, convert(_, _).isDefined, (value, tpe, span) => convert(value, tpe).map(checkCopy(_, span)), typer.takes, one => typer.notes.foreach(_.injected += one)).inject(needed, values, call.span) match
            case Some((steps, value, injection)) =>
              typer.shared.injections += injection
              for notes <- typer.notes do notes.injections += injection
              if setups.forall(_.isEmpty) && steps.isEmpty then value else Expr.Block(setups.flatten ++ steps, value)
            case None => Expr.Invalid
      case _ => invalid(Bodies.injectForm, call.span)

  private val routes = Routes(errors)

  /** `server.get("/users/{id}", find)` and `server.add(Users())`. Empty if the arguments don't fit, which the usual check then reports. */
  private def routeCall(function: Signature, receiver: Expr, call: syntax.Expr.Call, scope: Scope): Option[Expr] =
    val names = function.parameters.map(_.name)
    val (unnamed, named) = call.args.span(_.name.isEmpty)
    val given_ = (names.zip(unnamed) ++ named.flatMap(arg => arg.name.map(_ -> arg))).toMap
    val isRight = !call.args.exists(_.spread) && named.forall(_.name.exists(names.contains)) && given_.size == call.args.length
      && function.parameters.forall(p => p.hasDefault || given_.contains(p.name))
    def text(name: String): Expr = check(given_(name).value, Type.String, scope)
    if !isRight then None
    else if function.name == "add" then
      val source = given_("controller").value
      // The elements of a list that is written here can have different classes, and so can the branches.
      val controller = source match
        case syntax.Expr.Call(syntax.Expr.Name("List"), _) => infer(source, Some(Type.Data(DataType.List, List(Routes.controller))), scope)
        case _: (syntax.Expr.If | syntax.Expr.Match)       => check(source, Routes.controller, scope)
        case _                                             => infer(source, None, scope)
      val under = given_.get("under").map(arg => check(arg.value, Type.String, scope)).getOrElse(Expr.Text(""))
      def add(function: Signature) = convert(controller, function.parameters.head.variable.tpe).map { value =>
        Expr.Call(function, Nil, Some(receiver), function.parameters.zip(List(value, under)).map(Argument(_, _)), isExact = false)(call.span)
      }
      Some(
        if List(receiver, controller, under).exists(isUnknown) then Expr.Invalid
        else add(function).orElse(add(function.owner.get.methods("_addAll"))).getOrElse {
          val tpe = controller.tpe
          val needed = if newValues.elementOf(tpe).isDefined then "a controller or a List of them" else "a class that extends Controller"
          invalid(s"'add' needs $needed, not ${JsonCode.article(tpe)}", call.span)
        }
      )
    else
      val texts = names.init.map(text)
      def written(name: String) = names.indexOf(name) match
        case -1    => None
        case index => Some(texts(index)).collect { case Expr.Text(value) => value }
      val method = if function.name == "route" then written("method") else Some(function.name.toUpperCase)
      val (setup, handler) = routeHandler(given_("answer").value, scope)
      Some(
        if (receiver :: texts).exists(isUnknown) then Expr.Invalid
        else handler.flatMap(routes.answerer(_, method, written("path"), given_("answer").span)).fold(Expr.Invalid) { work =>
          val made = routes.added(receiver, if texts.length == 2 then texts.head else Expr.Text(function.name.toUpperCase), Expr.Text(""), texts.last, work, call.span)
          if setup.isEmpty then made else Expr.Block(setup, made)
        }
      )

  /** The function that answers requests, and what has to run once before that. */
  private def routeHandler(source: syntax.Expr, scope: Scope): (List[Statement], Option[Routes.Handler]) =
    def ofRequest = Some(Type.Function(List(Routes.request), inference.open(TypeParam("_", Variance.Exact), source.span)))
    def ofValue(value: Expr): (List[Statement], Option[Routes.Handler]) = value.tpe.known match
      case Type.Unknown => (Nil, None)
      case Type.Function(inputs, result) =>
        val params = value match
          case Expr.Lambda(variables, _) => variables.map(v => Parameter(v, writesDefault = false))
          case _                         => inputs.map(tpe => Parameter(Variable("_", tpe, mutable = false), writesDefault = false))
        val (setup, function) = value match
          case _: Expr.Lambda => (Nil, value)
          case _              => bodies.named(value)
        (setup, Some(Routes.Handler(params, inputs, result, _ => None, args => Expr.CallValue(function, args, result))))
      case other =>
        errors.report(s"a route needs a function, not ${JsonCode.article(other)}", source.span)
        (Nil, None)
    source match
      case syntax.Expr.Block(List(only: syntax.Expr)) => routeHandler(only, scope)
      case syntax.Expr.Lambda(List(param), _) if param.tpe.isEmpty => ofValue(infer(source, ofRequest, scope))
      case syntax.Expr.ShortLambda(1, _) | _: syntax.Expr.MatchLambda => ofValue(infer(source, ofRequest, scope))
      case _: syntax.Expr.Name | _: syntax.Expr.Select =>
        meanings.meaning(source, None, scope) match
          case Meaning.Function(function, receiver, isExact) if function.params.isDefined && function.ownTypeParams.isEmpty && !function.isLibrary =>
            checkAccess(function, source.span, scope)
            if receiver.exists(isUnknown) then (Nil, None)
            else
              val (setup, read) = receiver.fold((Nil, None))(value => { val (setup, read) = bodies.named(value); (setup, Some(read)) })
              (setup, Some(Routes.Handler.of(function, read, isExact, source.span)))
          case Meaning.Value(value) => ofValue(value)
          case _                    => ofValue(infer(source, ofRequest, scope))
      case _ => ofValue(infer(source, None, scope))

  /** What the type parameters stand for in one use of a definition. */
  def typeArguments(name: String, params: List[TypeParam], written: Option[List[Type]], span: Span): List[Type] =
    written match
      case Some(types) if types.length == params.length => types
      case Some(types) =>
        errors.report(s"'$name' takes ${count(params.length, "type argument")}, not ${types.length}", span)
        params.map(_ => Type.Unknown)
      case None => params.map(inference.open(_, span))

  /** Lets the type that the surroundings need decide about type parameters. A
    * type that doesn't fit is reported later, together with where it is needed.
    */
  def useHint(result: Type, hint: Option[Type]): Unit =
    for needed <- hint if needed.known != Type.Unit && needed.known != Type.Unknown && !inference.same(result, needed) do
      needed.known match
        case Type.Data(definition, _) => Members.as(result, definition).foreach(inference.same(_, needed))
        case _                        => ()

  def checkAccess(function: Signature, span: Span, scope: Scope): Unit =
    if function.isPrivate && function.owner.exists(owner => !scope.owner.contains(owner)) then
      errors.report(s"'${function.name}' is private", span)

  /** Returns what the function's type parameters stand for in one use, also as a map. */
  def instantiate(
      function: Signature,
      receiver: Option[Expr],
      written: Option[List[Type]],
      span: Span
  ): (List[Type], Map[TypeParam, Type]) =
    val own = typeArguments(function.name, function.ownTypeParams, written, span)
    // A function inside another one sees the type parameters around it as they are.
    val outer = function.place match
      case Place.Local(outer) => outer.map(Type.Param(_))
      case _                  => Nil
    val typeArgs = outer ++ receiver.fold(Nil)(r => Members.ownerArguments(r.tpe, function)) ++ own
    val replacements = function.typeParams.zip(typeArgs).toMap
    typer.checkRequirements(function.ownTypeParams, own, replacements, span)
    for extension <- meanings.extensionOf(function) do typer.checkRequirements(extension.typeParams, typeArgs, replacements, span)
    (typeArgs, replacements)

  def invoke(
      function: Signature,
      receiver: Option[Expr],
      isExact: Boolean,
      written: Option[List[Type]],
      args: Option[List[syntax.Argument]],
      span: Span,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    checkAccess(function, span, scope)
    if function.isLibrary && function.name == "flatten" && !typer.isLibrary then
      args match
        case Some(Nil) =>
          given Span = span
          val same = syntax.Expr.Lambda(List(syntax.LambdaParam(Some(hidden), None)), syntax.Expr.Name(hidden))
          return receiver.flatMap(found => newValues.elementOf(found.tpe)) match
            case Some(inner) if inner.known != Type.Unknown && newValues.elementOf(inner).isEmpty =>
              invalid(s"'flatten' needs a collection of collections, and the elements here are ${inner.show}", span)
            case _ => invoke(function, receiver, isExact, written, Some(List(syntax.Argument(None, same, spread = false))), span, hint, scope)
        // The call that is made above.
        case Some(List(syntax.Argument(None, syntax.Expr.Lambda(List(syntax.LambdaParam(Some(`hidden`), None)), _), false))) => ()
        case _ => return invalid("'flatten' takes no arguments", span)
    val (typeArgs, replacements) = instantiate(function, receiver, written, span)
    useHint(function.result.replace(replacements), hint)
    val paramTypes = function.parameters.map(_.variable.tpe.replace(replacements))
    val typedArgs = args.fold(Nil)(arguments(methodName(function), function.parameters, paramTypes, _, Some(methodName(function)), span, scope))
    if function.isLibrary && !typer.isLibrary then
      checkLibraryCall(function, replacements, span)
      checkPattern(function, args.getOrElse(Nil))
      if Embedding.isOwn(function) then
        return Embedding.read(function, args.getOrElse(Nil), typer.fileName) match
          case Right(value)          => value
          case Left((message, place)) => invalid(message, place.getOrElse(span))
    val call = Expr.Call(function, typeArgs, receiver, typedArgs, isExact)(span)
    if !typer.isLibrary && SqlChecks.matters(call) then typer.shared.queries += call
    if typer.isLibrary then call
    else if !function.isLibrary then quantities.simplified(call, span)
    else if receiver.exists(json.steps.canStep) then json.steps.called(call)
    else lazily(merged(call))

  /** The name that programs use for a method. */
  private def methodName(function: Signature): String =
    if !function.isLibrary then function.name
    else if function.name.startsWith("_sorted") then "sorted"
    else if function.name == "_joinedBy" then "join"
    else if function.name.startsWith("_parallel") then
      val name = function.name.stripPrefix("_parallel")
      s"${name.head.toLower}${name.tail}"
    else if function.name.startsWith("_queue") then DataType.MtPriorityQueue.name
    else if function.name == "_create" then function.owner.fold(function.name)(_.name)
    else function.name

  def collectionMethod(name: String): Signature = DataType.Collection.methods(name)

  /** Checks what a method of a collection needs from the elements. */
  private def checkLibraryCall(function: Signature, replacements: Map[TypeParam, Type], span: Span): Unit =
    val sortsBy = function.name.startsWith("_sortedBy") || function.name == "_queueBy"
    val name = methodName(function)
    def wrong(reason: String) = errors.report(s"'$name' doesn't work here, because $reason", span)
    iteration.checkSame(function.result match
      case Type.Same(container, element) => Type.Same(container.replace(replacements), element.replace(replacements))
      case other                         => other.replace(replacements)
    , span)
    typer.whenKnown {
      val own = function.ownTypeParams.lastOption.map(replacements)
      val element = function.owner.filter(owner => (owner eq DataType.Collection) || (owner eq DataType.Option)).map(owner => replacements(owner.typeParams.head))
      for tpe <- if sortsBy then own else element if tpe.known != Type.Unknown do
        name match
          case "sorted" | DataType.MtPriorityQueue.name | "min" | "max" | "minOption" | "maxOption" | "toSortedSet" if !isOrdered(tpe) =>
            wrong(s"${tpe.show} doesn't extend Ordered[${tpe.show}]")
          case "sum" if tpe.onlyStores => wrong(s"${tpe.show} only stores numbers. Use 'map(_.to${tpe.calculated.show})' first")
          case "sum" if !Quantities.numberIn(tpe).isNumber && !Quantities.numberIn(tpe).isExact => wrong(s"${tpe.show} is not a number")
          case "toMap" | "toSortedMap" if !Members.dataOf(tpe).exists(_.definition eq DataType.tuple(2)) => wrong(s"${tpe.show} is not a pair")
          case "distinct"                                                                => typer.checkKey(tpe, span)
          case "contains" | "indexOf" if Members.holdsFunction(tpe)                      => errors.report("functions can't be compared", span)
          case _                                                                         => ()
    }

  /** Checks a pattern for dates and times that is written in the call. */
  private def checkPattern(function: Signature, args: List[syntax.Argument]): Unit =
    for
      owner <- function.owner if owner.origin == "jez.time" && (function.name == "format" || function.name == "parse")
      place = function.parameters.indexWhere(_.name == "pattern") if place >= 0
      argument <- args.find(_.name.contains("pattern")).orElse(args.lift(place).filter(_.name.isEmpty))
    do
      argument.value match
        case text @ syntax.Expr.Text(parts) if parts.nonEmpty && parts.forall(_.isInstanceOf[syntax.TextPiece.Characters]) =>
          val pattern = parts.collect { case syntax.TextPiece.Characters(value) => value }.mkString
          Patterns.problem(pattern, owner.name, reads = function.name == "parse").foreach(errors.report(_, text.span))
        case _ => ()

  /** Whether values of the type have an order. */
  def isOrdered(tpe: Type): Boolean = tpe.known match
    case Type.Data(definition, args) if definition.isTuple => args.forall(isOrdered)
    case known                                             => known.isOrdered || extendsOrdered(known)

  def extendsOrdered(tpe: Type): Boolean =
    Members.as(tpe, DataType.Ordered).exists(data => Members.isSpecial(tpe, data.args.head))

  def create(
      dataCase: DataCase,
      written: Option[List[Type]],
      args: Option[List[syntax.Argument]],
      span: Span,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    val typeParams = dataCase.definition.typeParams
    val typeArgs = typeArguments(dataCase.name, typeParams, written, span)
    typer.checkRequirements(typeParams, typeArgs, typeParams.zip(typeArgs).toMap, span)
    typer.checkKeys(dataCase.definition, typeArgs, span)
    useHint(Type.Data(dataCase.definition, typeArgs), hint)
    // What is inside a type of the library is hidden here too.
    val isInside = (parameter: Parameter) => dataCase.definition.isLibrary && !typer.isLibrary && parameter.name.startsWith("_")
    val (params, fieldTypes) = dataCase.parameters.zip(dataCase.fieldTypes(typeArgs)).filterNot((parameter, _) => isInside(parameter)).unzip
    val typedArgs = args.fold(Nil)(arguments(dataCase.name, params, fieldTypes, _, Some(dataCase.name), span, scope))
    if dataCase.parameters.exists(parameter => isInside(parameter) && !parameter.hasDefault) then
      errors.report(s"a ${dataCase.name} can't be created like this", span)
    Expr.Create(dataCase, typeArgs, typedArgs, span)

  /** `user.copy(address.city = "Warsaw")`. The values are evaluated in the order in which they are written. */
  private def copyWithPaths(receiver: Expr, args: List[syntax.Argument], scope: Scope): Expr =
    val errorsBefore = errors.count
    val changes = scala.collection.mutable.ListBuffer.empty[(List[String], Expr)]
    val (original, start) = named(receiver)
    val setups = original.to(scala.collection.mutable.ListBuffer)

    /** The type of what the path leads to from a value of type `tpe`. `before` is the path up to that value. */
    def typeAt(tpe: Type, path: List[String], before: List[String], span: Span): Option[Type] = (path, tpe.known) match
      case (Nil, found) => Some(found)
      case (name :: rest, Type.Data(definition, typeArgs)) if definition.isRecord && !definition.isLibrary =>
        val record = definition.cases.head
        record.parameters.indexWhere(_.name == name) match
          case -1 =>
            errors.report(if before.isEmpty then s"'copy' has no parameter '$name'" else s"${tpe.show} has no field '$name'", span)
            None
          case index =>
            val fieldType = record.fieldTypes(typeArgs)(index)
            for notes <- typer.notes do notes.use(record.parameters(index).variable, span, Notes.Position.At(before.length), Some(fieldType))
            typeAt(fieldType, rest, before :+ name, span)
      case (name :: _, found) =>
        if found != Type.Unknown then errors.report(s"'copy' can't change '$name' in '${before.mkString(".")}', because ${found.show} is not a record", span)
        None

    for (arg, position) <- args.zipWithIndex do
      val fields = Members.dataOf(receiver.tpe).get.definition.cases.head.parameters.map(_.name)
      val path = arg.name match
        case Some(name) => name.split('.').toList
        case None if position < fields.length && args.take(position).forall(_.name.isEmpty) => List(fields(position))
        case None =>
          errors.report("an argument without a name can't follow one with a name", arg.span)
          Nil
      if arg.spread then errors.report(Bodies.onlySpread(arg), arg.span)
      for (other, _) <- changes.find((other, _) => path.nonEmpty && (other.startsWith(path) || path.startsWith(other))) do
        val (one, two) = (other.mkString("."), path.mkString("."))
        errors.report(if one == two then s"the parameter '$one' is given twice" else s"'$one' and '$two' can't both be given, because one is a part of the other", arg.span)
      val tpe = if path.isEmpty then None else typeAt(receiver.tpe, path, Nil, arg.span)
      val (before, value) = named(check(arg.value, tpe.getOrElse(Type.Unknown), scope))
      setups ++= before
      changes += path -> (if tpe.isEmpty then Expr.Invalid else value)

    def copied(place: Expr, changes: List[(List[String], Expr)]): Expr =
      val Type.Data(definition, typeArgs) = place.tpe.known: @unchecked
      val record = definition.cases.head
      val changed = for
        (parameter, index) <- record.parameters.zipWithIndex
        inside = changes.collect { case (name :: rest, value) if name == parameter.name => rest -> value }
        if inside.nonEmpty
      yield Argument(parameter, inside match
        case List((Nil, value)) => value
        case deeper             => copied(Expr.Field(place, record, index, record.fieldTypes(typeArgs)(index)), deeper)
      )
      Expr.Copy(place, record, changed)
    if errors.count > errorsBefore || changes.exists((_, value) => isUnknown(value)) then Expr.Invalid
    else Expr.Block(setups.toList, copied(start, changes.toList))

  /** Types the arguments of a call. `needsAll` is the name to use when one
    * without a default is missing, or empty if they can all be left out.
    */
  def arguments(
      function: String,
      params: List[Parameter],
      paramTypes: List[Type],
      written: List[syntax.Argument],
      needsAll: Option[String],
      span: Span,
      scope: Scope
  ): List[Argument] =
    // In `copy`, a field with `*` gets a whole collection.
    val packs = needsAll.isDefined && params.lastOption.exists(_.kind == ParamKind.Repeated)
    val args = if packs then packed(params, written, span) else written
    var filled = Set.empty[String]
    var named = false
    // A block behind the parentheses, with which the call ends, is for the last parameter that needs a value.
    val forBlock = params.lastIndexWhere(!_.hasDefault)
    def isBehind(arg: syntax.Argument) = !arg.spread && arg.name.isEmpty && arg.span.end == span.end && forBlock >= 0
    for notes <- typer.notes do
      val shown = written.map(arg => (if isBehind(arg) then Some(params(forBlock).name) else arg.name, arg.span))
      notes.called(Notes.Called(function, params, paramTypes, shown, span))
    val targets: List[(syntax.Argument, Option[Int])] = args.zipWithIndex.map { (arg, position) =>
      val index = arg.name match
        case None if isBehind(arg) && (named || !filled(params(forBlock).name)) => forBlock
        case _ if arg.spread =>
          errors.report(Bodies.onlySpread(arg), arg.span)
          -1
        case Some(name) =>
          named = true
          val index = params.indexWhere(_.name == name)
          if index < 0 then errors.report(s"'$function' has no parameter '$name'", arg.span)
          else for notes <- typer.notes do notes.use(params(index).variable, arg.span, Notes.Position.Path)
          index
        case None if named =>
          errors.report("an argument without a name can't follow one with a name", arg.span)
          -1
        case None if position < params.length => position
        case None =>
          errors.report(s"'$function' takes ${count(params.length, "argument")}, not ${args.length}", arg.span)
          -1
      if index < 0 then arg -> None
      else
        val name = params(index).name
        if filled(name) then errors.report(s"the parameter '$name' is given twice", arg.span)
        filled += name
        val value = if params(index).kind == ParamKind.OnDemand then onDemand(arg.value) else arg.value
        arg.copy(value = value)(using arg.span) -> Some(index)
    }

    def typed(arg: syntax.Argument, index: Int) = Argument(params(index), withFields(arg.value, paramTypes(index), scope))
    def needsTypes(arg: syntax.Argument, index: Int) = bodies.needsTypes(arg.value) || canUseFields(arg.value, paramTypes(index), scope)

    // Written numbers don't decide what a type parameter stands for if anything else does.
    def neededType(index: Int): Type = paramTypes(index).known match
      case Type.Data(_, List(element)) if packs && index == params.length - 1 => element.known
      case tpe                                                                => tpe
    def isNumber(arg: syntax.Argument, index: Int) = writtenNumbers.isWritten(arg.value) && neededType(index).isInstanceOf[Type.Open]
    // Function values come last, because the other arguments can tell the types of their parameters.
    def waits(arg: syntax.Argument, index: Int) = isNumber(arg, index) || needsTypes(arg, index)
    val early = targets.map {
      case (arg, None) =>
        infer(arg.value, Some(Type.Unknown), scope): Unit
        None
      case (arg, Some(index)) => Option.when(!waits(arg, index))(typed(arg, index))
    }
    val waiting = targets.zip(early).collect { case ((arg, Some(index)), None) if !needsTypes(arg, index) => arg -> index }
    for (_, index) <- waiting do
      val tpe = neededType(index)
      if tpe.isInstanceOf[Type.Open] then
        val numbers = waiting.collect { case (other, otherIndex) if neededType(otherIndex) == tpe => other.value }
        val isDecimal = tpe match
          case open: Type.Open => open.param.requirement.exists(_.definition eq DataType.Decimal)
          case _               => false
        inference.same(tpe, if isDecimal then Type.Double else writtenNumbers.writtenType(numbers, None)): Unit
    val withNumbers = targets.zip(early).map {
      case ((arg, Some(index)), None) if !needsTypes(arg, index) => Some(typed(arg, index))
      case (_, typed)                                           => typed
    }
    val result = targets.zip(withNumbers).flatMap {
      case ((arg, Some(index)), None) => Some(typed(arg, index))
      case (_, typed)                 => typed
    }

    val missing = params.filter(p => !p.hasDefault && !filled(p.name)).map(p => s"'${p.name}'")
    // With an argument that fits nowhere, the missing one is probably the same mistake.
    for name <- needsAll if missing.nonEmpty && result.length == args.length do
      errors.report(s"this call of '$name' needs a value for ${missing.mkString(" and ")}", span)
    result

  /** Puts the arguments for the last parameter, which has a `*`, into one. */
  private def packed(params: List[Parameter], args: List[syntax.Argument], span: Span): List[syntax.Argument] =
    val last = params.last.name
    def pack(some: List[syntax.Argument], name: Option[String], span: Span) =
      syntax.Argument(name, syntax.Expr.Repeated(some)(using span), spread = false)(using span)
    val (unnamed, others) = args.span(_.name.isEmpty)
    val (single, more) = unnamed.splitAt(params.length - 1)
    val named = others.map(arg => if arg.name.contains(last) then pack(List(arg.copy(name = None)(using arg.span)), arg.name, arg.span) else arg)
    val packedMore = if more.isEmpty then Nil else List(pack(more, None, Span(more.head.span.start, more.last.span.end)))
    val isMissing = more.isEmpty && !others.exists(_.name.contains(last))
    single ++ packedMore ++ named ++ Option.when(isMissing)(pack(Nil, Some(last), span))

  def print(name: String, endsLine: Boolean, call: syntax.Expr.Call, scope: Scope): Expr =
    call.args match
      case Nil if endsLine                           => Expr.Print(Nil, endsLine)
      case List(syntax.Argument(None, value, false)) => Expr.Print(printed(value, scope), endsLine)
      case _ =>
        errors.report(s"'$name' takes one value", call.span)
        iteration.ignoreArguments(call.args, scope)

  def printed(value: syntax.Expr, scope: Scope): List[PrintPiece] = value match
    case syntax.Expr.Text(pieces) =>
      pieces.flatMap {
        case TextPiece.Characters(text) => List(PrintPiece.Characters(text))
        case TextPiece.Value(inserted)  => printed(inserted, scope)
      }
    case _ =>
      val typed = infer(value, None, scope)
      newValues.isPrintable(typed, value.span): Unit
      List(PrintPiece.Value(typed))
