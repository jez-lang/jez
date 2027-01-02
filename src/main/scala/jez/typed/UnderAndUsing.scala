package jez.typed

import jez.syntax
import jez.syntax.Span

/** `under` and `using`, which change something for the time of a block. */
private final class UnderAndUsing(bodies: Bodies):
  import Bodies.*
  import bodies.*

  /** The block after a call, without the brackets around it. */
  private def blockOf(expr: syntax.Expr): Option[syntax.Expr] = expr match
    case syntax.Expr.Block(List(only: syntax.Expr))                                          => blockOf(only)
    case _: (syntax.Expr.Lambda | syntax.Expr.ShortLambda | syntax.Expr.MatchLambda) => Some(expr)
    case _                                                                                  => None

  /** `value under function { x => ... }`: applies the function, then the block, and then the inverse of the function. */
  def under(infix: syntax.Expr.Infix, typed: Expr, scope: Scope): Expr =
    val span = infix.span
    infix.right match
      case pass @ syntax.Expr.PassUp(inner) => passUp(syntax.Expr.PassUp(infix.copy(right = inner)(using span))(using pass.span), None, scope)
      case syntax.Expr.Call(target, args) if args.lastOption.exists(arg => arg.name.isEmpty && !arg.spread && blockOf(arg.value).isDefined) =>
        val block = blockOf(args.last.value).get
        target match
          case syntax.Expr.Tuple(List(there, back)) if args.length == 1 => underPair(typed, there, back, block, span, scope)
          case _                                                       => underMarked(infix.left, typed, target, args.init, block, span, scope)
      case other =>
        invalid("'under' needs a function and a block after it, as in 'x under f { y => ... }'. Put parentheses around all of it to go on with the result", other.span)

  /** `value under (there, back) { ... }`, for functions without `@inverse`. */
  private def underPair(value: Expr, there: syntax.Expr, back: syntax.Expr, block: syntax.Expr, span: Span, scope: Scope): Expr =
    val (setup, name, named) = comparing.bound(value, scope)
    def apply(function: syntax.Expr, input: Expr, inner: Scope): Expr =
      val typed = infer(function, Some(Type.Function(List(input.tpe), inference.open(DataType.Option.typeParams.head, function.span))), inner)
      typed.tpe.known match
        case Type.Function(List(needed), result) => convert(input, needed).fold(invalid(s"this function needs ${needed.show}, not ${input.tpe.show}", function.span))(input => Expr.CallValue(typed, List(input), result))
        case Type.Unknown                        => Expr.Invalid
        case other                               => invalid(s"'under' needs two functions here, but this is ${other.show}", function.span)
    val whole = comparing.contained(span, named) { inner =>
      val changed = comparing.passedUp(apply(there, infer(syntax.Expr.Name(name)(using span), None, inner), inner), there.span, inner)
      val worked = onBlock(changed, block, inner)
      if isUnknown(worked) then Expr.Invalid else backTo(value.tpe, comparing.passedUp(apply(back, worked, inner), back.span, inner), "the second function", back.span)
    }
    comparing.after(setup, whole)

  private def underMarked(written: syntax.Expr, typed: Expr, target: syntax.Expr, args: List[syntax.Argument], block: syntax.Expr, span: Span, scope: Scope): Expr =
    val (function, _) = target match
      case syntax.Expr.Brackets(inner, _, Some(types)) => (inner, Some(types))
      case other                                       => (other, None)
    given Span = target.span
    // A method of the value comes after everything else with this name.
    val method = function match
      case syntax.Expr.Name(name) if !functions.contains(name) && meanings.isFree(name, scope) && !scope.owner.exists(_.companion.contains(name)) && typer.memberOf(name).isEmpty => Some(name)
      case _                                                                                       => None
    def fail(message: String) =
      iteration.ignoreArguments(args, scope)
      invalid(message, target.span)
    val (_, first, named) = comparing.bound(typed, scope)
    val called = method.fold(function)(syntax.Expr.Select(syntax.Expr.Name(first), _))
    val shown = meanings.nameOf(function)
    meanings.meaning(called, None, named) match
      case Meaning.Value(value) if isUnknown(value) => iteration.ignoreArguments(args, scope); Expr.Invalid
      case Meaning.Function(found, receiver, _) if method.isEmpty && found.takesSelf => fail(s"'under' calls a method on the value before it, so write only its name: 'x under $shown { y => ... }'")
      case Meaning.Function(found, receiver, _) if found.inverse.isEmpty =>
        fail(s"nothing says how to undo '$shown'. Mark it with '@inverse(...)', or pass both functions, as in 'x under ($shown, back) { y => ... }'")
      case Meaning.Function(found, receiver, _) =>
        // A written number adapts to the function.
        val needed = if method.isEmpty && writtenNumbers.isWritten(written) then found.parameters.headOption.map(_.variable.tpe).filter(tpe => tpe.isNumeric || tpe.isExact) else None
        val value = needed.fold(typed)(check(written, _, scope))
        val (setup, start, withStart) = comparing.bound(value, scope)
        val statements = scala.collection.mutable.ListBuffer.from(setup)
        var inner = withStart
        // The inverse gets the same arguments for parameters with the same names, so they are evaluated only once.
        val parameters = if method.isEmpty then found.parameters.drop(1) else found.parameters
        val kept = args.zipWithIndex.map { (arg, index) =>
          val name = arg.name.orElse(parameters.lift(index).map(_.name))
          val isShared = !arg.spread && name.exists(name => found.inverse.exists(_.parameters.exists(_.name == name)))
          if !isShared || writtenNumbers.isWritten(arg.value) || needsTypes(arg.value) then name -> arg
          else
            val (more, read, next) = comparing.bound(infer(arg.value, None, inner), inner)
            statements ++= more
            inner = next
            name -> arg.copy(value = syntax.Expr.Name(read)(using arg.span))(using arg.span)
        }
        val shared = kept.collect { case (Some(name), arg) if !arg.spread => name -> arg.value }.toMap
        val startName = syntax.Expr.Name(start)
        val whole = comparing.contained(span, inner) { inner =>
          def typedTarget(name: syntax.Expr) = target match
            case brackets: syntax.Expr.Brackets => brackets.copy(target = name)(using brackets.span)
            case _                              => name
          val there = method match
            case Some(name) if found.params.isEmpty => syntax.Expr.Select(startName, name)
            case Some(name)                         => syntax.Expr.Call(typedTarget(syntax.Expr.Select(startName, name)), kept.map(_._2))
            case None                               => syntax.Expr.Call(typedTarget(function), comparing.asFirst(startName) :: kept.map(_._2))
          val changed = comparing.passedUp(infer(there, None, inner), target.span, inner)
          val worked = onBlock(changed, block, inner)
          if isUnknown(worked) then Expr.Invalid
          else
            val back = undone(found.inverse.get, worked, value.tpe, shared, target.span, inner)
            backTo(value.tpe, comparing.passedUp(back, target.span, inner), s"'${found.inverse.get.name}'", target.span)
        }
        comparing.after(statements.toList, whole)
      case _ => fail(s"'under' needs a function with an '@inverse', and '$shown' isn't one")

  private def backTo(needed: Type, value: Expr, what: String, span: Span): Expr =
    if isUnknown(value) || needed.known == Type.Unknown then Expr.Invalid
    else convert(value, needed).getOrElse(invalid(s"$what gives ${value.tpe.show}, but 'under' started with ${needed.show}", span))

  /** What the block of `under` makes of a value. If it assigns to its parameter and gives nothing itself, that is what the parameter holds in the end. */
  private def onBlock(value: Expr, block: syntax.Expr, scope: Scope): Expr =
    def isRoot(target: syntax.Expr, name: String): Boolean = target match
      case syntax.Expr.Name(found)            => found == name
      case syntax.Expr.Select(inner, _)       => isRoot(inner, name)
      case syntax.Expr.Brackets(inner, _, _)  => isRoot(inner, name)
      case _                                  => false
    def assigns(code: Any, name: String): Boolean = code match
      case syntax.Expr.Assign(target, _, _) if isRoot(target, name) => true
      case parts: Iterable[?]                                       => parts.exists(assigns(_, name))
      case part: Product                                            => part.productIterator.exists(assigns(_, name))
      case _                                                        => false
    def run(name: Option[String], span: Span, body: syntax.Expr)(scopeWith: Variable => Scope): Expr =
      val isChanged = name.exists(assigns(body, _))
      val variable = Variable(name.getOrElse("_"), value.tpe, mutable = isChanged)
      for notes <- typer.notes; name <- name do notes.defineLocal(variable, name, span)
      val inner = scopeWith(variable)
      val typed = infer(body, Some(value.tpe), inner)
      val result = typed.tpe.known match
        case Type.Unit if isChanged && value.tpe.known != Type.Unit => Expr.Block(List(Statement.Run(typed)), Expr.Read(variable))
        case Type.Data(DataType.Result, _) if comparing.inOk(value.tpe) == value.tpe.known => conform(comparing.passedUp(typed, body.span, inner), value.tpe, body, inner)
        case _ => conform(typed, value.tpe, body, inner)
      if isUnknown(result) then Expr.Invalid else Expr.Block(List(Statement.Define(variable, value)), result)
    if isUnknown(value) then
      infer(block, Some(Type.Unknown), scope): Unit
      Expr.Invalid
    else
      block match
        case syntax.Expr.Lambda(List(syntax.LambdaParam(name, None)), body) =>
          run(name, block.span, body)(variable => scope.copy(names = scope.names ++ name.map(_ -> Entry.Defined(variable))))
        case syntax.Expr.ShortLambda(1, body) => run(None, block.span, body)(variable => scope.copy(placeholders = List(variable)))
        case syntax.Expr.MatchLambda(cases) =>
          run(None, block.span, syntax.Expr.Match(syntax.Expr.Name(hidden)(using block.span), cases)(using block.span))(variable => scope.copy(names = scope.names.updated(hidden, Entry.Defined(variable))))
        case _ =>
          val function = check(block, Type.Function(List(value.tpe), value.tpe), scope)
          if isUnknown(function) then Expr.Invalid else Expr.CallValue(function, List(value), value.tpe)

  /** Calls the inverse of a function. `shared` are the arguments that it can also need, by the names of the parameters. */
  private def undone(function: Signature, value: Expr, needed: Type, shared: Map[String, syntax.Expr], span: Span, scope: Scope): Expr =
    given Span = span
    val (setup, name, inner) = comparing.bound(value, scope)
    val read = syntax.Expr.Name(name)
    val more = (if function.takesSelf then function.parameters else function.parameters.drop(1)).flatMap(p => shared.get(p.name).map(value => syntax.Argument(Some(p.name), value, spread = false)))
    val hint = function.result.known match
      case Type.Data(DataType.Result, List(_, error)) => Type.Data(DataType.Result, List(needed, error))
      case _                                          => needed
    val result =
      if !function.takesSelf then
        val receiver = function.owner.filter(_ => function.self.isDefined).map(data => Expr.Create(data.cases.head, Nil, Nil, span))
        calls.invoke(function, receiver, isExact = false, None, Some(comparing.asFirst(read) :: more), span, Some(hint), inner)
      else
        val receiver = methodFor(function, infer(read, None, inner), span)
        receiver.fold(invalid(s"'${function.name}' doesn't work on ${value.tpe.show}, so it can't undo this", span)) { (method, receiver) =>
          calls.invoke(method, Some(receiver), isExact = false, None, Option.when(method.params.isDefined)(more), span, Some(hint), inner)
        }
    comparing.after(setup, result)

  /** The method that a value has in place of `function`, and the value to call it on. */
  private def methodFor(function: Signature, value: Expr, span: Span): Option[(Signature, Expr)] = meanings.extensionOf(function) match
    case Some(extension) =>
      val opens = extension.typeParams.map(inference.open(_, span))
      convert(value, extension.target.replace(extension.typeParams.zip(opens).toMap)).map(function -> _)
    case None =>
      val receiver = meanings.withMethods(value).getOrElse(value)
      for owner <- function.owner; _ <- Members.as(receiver.tpe, owner); method <- methodOf(receiver.tpe, function.name) yield method -> receiver

  /** Finds the function in an `@inverse`. */
  def findInverse(function: Signature, annotation: syntax.Annotation, scope: Scope): Unit =
    val result = comparing.inOk(function.result)
    def method(name: String) =
      if !function.takesSelf && function.parameters.isEmpty then None
      else if function.takesSelf && name == function.name then Some(function)
      else
        val value = Expr.Read(Variable("value", result, mutable = false))
        inference.completing(meanings.withMethods(value).orElse(Some(value)).flatMap(value => methodOf(value.tpe, name)).orElse(meanings.extended(value, name, annotation.span).map(_._1)))
    def other(name: String) = function.owner.flatMap(owner => if owner.isObject then owner.methods.get(name) else owner.companion.get(name)).orElse(functions.get(name)).orElse(scope.owner.flatMap(_.companion.get(name)))
    val found = annotation.args match
      case List(syntax.Argument(None, syntax.Expr.Name(name), false)) =>
        val both = if function.takesSelf then method(name).orElse(other(name)) else other(name).orElse(method(name))
        both.toRight(s"there is no function '$name' here, and ${result.show} has no method with this name")
      case List(syntax.Argument(None, syntax.Expr.Select(syntax.Expr.Name(typeName), name), false)) =>
        types.get(typeName).orElse(Option.when(typeName == "Bytes")(DataType.Bytes)).flatMap(data => if data.isObject then data.methods.get(name) else data.companion.get(name)).toRight(s"'$typeName' has no function '$name'")
      case _ => Left("'@inverse' needs the name of the function that undoes this one, as in '@inverse(toCelsius)'")
    found match
      case _ if result == Type.Unknown => ()
      case Left(problem)               => errors.report(problem, annotation.span)
      case Right(_) if !function.takesSelf && function.parameters.isEmpty => errors.report("a function without parameters has nothing to undo", annotation.span)
      case Right(inverse) =>
        for notes <- typer.notes; written <- annotation.args.headOption do notes.use(inverse, written.span, Notes.Position.Last)
        function.writtenInverse = Some(inverse)
        // A program can't change what holds for the library, which others use as well.
        if inverse.impliedInverse.isEmpty && inverse.isLibrary == function.isLibrary then inverse.impliedInverse = Some(function)

  /** Reports if the types of a function and the one in its `@inverse` don't fit. */
  def checkInverse(function: Signature, annotation: syntax.Annotation, scope: Scope): Unit =
    for inverse <- function.writtenInverse do
      val start = if function.takesSelf then function.self.map(_.tpe) else function.parameters.headOption.map(_.variable.tpe)
      val more = if function.takesSelf then function.parameters else function.parameters.drop(1)
      val names = more.map(p => p.name -> Entry.Defined(Variable(p.name, p.variable.tpe, mutable = false)))
      val shared = more.map(p => p.name -> (syntax.Expr.Name(p.name)(using annotation.span): syntax.Expr)).toMap
      for needed <- start do
        inference.completing {
          val value = Expr.Read(Variable("value", comparing.inOk(function.result), mutable = false))
          val back = undone(inverse, value, needed, shared, annotation.span, scope.copy(names = scope.names ++ names))
          if !isUnknown(back) && convert(Expr.Read(Variable("value", comparing.inOk(back.tpe), mutable = false)), needed).isEmpty then
            errors.report(s"'${inverse.name}' gives ${comparing.inOk(back.tpe).show}, so it can't undo '${function.name}', which starts with ${needed.show}", annotation.span)
        }: Unit

  /** `using(value) { ... }`, which calls the methods with `@open` and `@close`. */
  def usingMarked(call: syntax.Expr.Call, scope: Scope): Expr =
    given Span = call.span
    call.args match
      case List(syntax.Argument(None, resource, false), syntax.Argument(None, work, false)) if blockOf(work).isDefined =>
        val typed = infer(resource, None, scope)
        def marked(is: Signature => Boolean): Option[Signature] = Members.dataOf(typed.tpe).flatMap { data =>
          (data :: Members.ancestors(data)).flatMap(_.definition.methods.values).find(is).map(_.name).flatMap(Members.method(data, _)).map(_.signature)
        }
        if isUnknown(typed) then { iteration.ignoreArguments(call.args.drop(1), scope); Expr.Invalid }
        else
          marked(_.closes) match
            case None =>
              iteration.ignoreArguments(call.args.drop(1), scope)
              invalid(s"'using' doesn't know how to end ${typed.tpe.show}. Mark one of its methods with '@close', or pass a function, as in 'using(x, _.close()) { x => ... }'", resource.span)
            case Some(closing) =>
              val (setup, name, named) = comparing.bound(typed, scope)
              val read = syntax.Expr.Name(name)(using resource.span)
              def callOf(method: Signature, on: syntax.Expr) = syntax.Expr.Call(syntax.Expr.Select(on, method.name), Nil)
              val opening = marked(_.opens)
              val canFail = comparing.inOk(closing.result) != closing.result.known
              def run(inner: Scope): Expr =
                val end = syntax.Expr.Lambda(List(syntax.LambdaParam(Some("resource"), None)), callOf(closing, syntax.Expr.Name("resource")))(using resource.span)
                val args = List(comparing.asFirst(read), comparing.asFirst(end), syntax.Argument(None, work, spread = false)(using work.span))
                def usingAs(name: String) = calls.invoke(Library.standard.function(name), None, isExact = false, None, Some(args), call.span, None, inner)
                if !canFail then usingAs("using")
                else
                  // Whether the block gives a `Result` decides how to look at both.
                  val errorsBefore = errors.count
                  val block = infer(work, Some(Type.Function(List(typed.tpe), inference.open(DataType.Option.typeParams.head, work.span))), inner)
                  block.tpe.known match
                    case _ if errors.count > errorsBefore => Expr.Invalid
                    case Type.Function(List(_), result) =>
                      val function = Library.standard.function(if comparing.inOk(result) == result.known then "_usingOk" else "_usingResult")
                      val (before, blockName, next) = comparing.bound(block, inner)
                      val all = args.init :+ syntax.Argument(None, syntax.Expr.Name(blockName)(using work.span), spread = false)(using work.span)
                      comparing.after(before, calls.invoke(function, None, isExact = false, None, Some(all), call.span, None, next))
                    case _ => Expr.Invalid
              val whole = opening match
                case None => run(named)
                case Some(open) if comparing.inOk(open.result) == open.result.known =>
                  val opened = calls.invoke(open, Some(infer(read, None, named)), isExact = false, None, Some(Nil), call.span, None, named)
                  comparing.after(List(Statement.Run(opened)), run(named))
                case Some(open) =>
                  comparing.contained(call.span, named) { inner =>
                    val opened = comparing.passedUp(calls.invoke(open, Some(infer(read, None, inner)), isExact = false, None, Some(Nil), call.span, None, inner), call.span, inner)
                    val ran = run(inner)
                    comparing.after(List(Statement.Run(opened)), comparing.passedUp(ran, call.span, inner))
                  }
              comparing.after(setup, whole)
      case _ => invalid("'using' needs a value and a block, as in 'using(x) { x => ... }', or also a function between them that ends the use", call.span)
