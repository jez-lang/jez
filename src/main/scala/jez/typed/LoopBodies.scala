package jez.typed

import jez.syntax
import jez.syntax.Span

/** Ranges, `for` and what it collects. */
private final class LoopBodies(bodies: Bodies):
  import bodies.*

  /** A range that is written out, such as `0 until n by 2`, or nothing if this is something else. */
  def range(expr: syntax.Expr, scope: Scope): Option[Expr] =
    def ends(expr: syntax.Expr, step: Option[syntax.Expr]): Option[Expr] = expr match
      case syntax.Expr.Infix(start, word @ ("to" | "until"), end) =>
        val typed = writtenNumbers.together((start :: end :: step.toList).map(_ -> scope), None)
        val first = typed.head
        if typed.exists(isUnknown) then Some(Expr.Invalid)
        else if Members.dataOf(first.tpe).isDefined then None
        else
          typed.find(part => !part.tpe.isWhole || part.tpe.isUnsigned).map(wrong => wrongOperand(word, wrong.tpe, expr.span)).orElse {
            typed.tail.find(_.tpe.known != first.tpe.known).map(other => writtenNumbers.differentOperands(word, first.tpe, other.tpe, expr.span))
          }.orElse(Some(Expr.MakeRange(first, typed(1), includesEnd = word == "to", typed.lift(2))(expr.span)))
      case _ => None
    expr match
      case syntax.Expr.Infix(inner, "by", step) => ends(inner, Some(step))
      case _                                    => ends(expr, None)

  def forLoop(loop: syntax.Expr.For, hint: Option[Type], scope: Scope): Expr =
    loop.orElse match
      case None => forLoop(loop, hint, scope, identity)
      case Some(orElse) =>
        val hasRun = Variable("hasRun", Type.Bool, mutable = true)
        val all = forLoop(loop, hint, scope, body => Expr.Block(List(Statement.Run(Expr.Assign(hasRun, Expr.Bool(true)))), body))
        val other = check(orElse, Type.Unit, scope)
        if isUnknown(all) || isUnknown(other) then Expr.Invalid
        else Expr.Block(List(Statement.Define(hasRun, Expr.Bool(false)), Statement.Run(all)), Expr.If(Expr.Read(hasRun), Expr.UnitValue, other))

  /** `inRound` adds to the body what a loop without `yield` does in each round. */
  def forLoop(loop: syntax.Expr.For, hint: Option[Type], scope: Scope, inRound: Expr => Expr): Expr =
    val first = loop.sources.head
    val source = values(first.values, scope)
    source.tpe.known match
      case Type.Data(definition @ (DataType.Option | DataType.Result), args) => return overOne(loop, source, definition, args, hint, scope, inRound)
      case _                                                                 => ()
    if !loop.yields then loops(loop.sources, Some(source), scope)(inner => inRound(check(loop.body, Type.Unit, inner)))
    else
      val neededElement = hint.flatMap(tpe => if tpe.known == Type.String then Some(Type.Char) else newValues.elementOf(tpe)).filter(!_.known.isInstanceOf[Type.Open])
      val (setup, through, collected) = collecting(loop.sources, source, loop.body, neededElement, loop.span, scope)
      if isUnknown(collected) then Expr.Invalid
      else
        val element = newValues.elementOf(collected.tpe).get
        val tpe = through.tpe.known match
          case Type.Data(DataType.Channel, _) => Type.Data(DataType.Vector, List(element))
          case kind                           => sameKind(kind, element, loop.span)
        val made = Expr.FromArray(collected, tpe)
        if setup.isEmpty then made else Expr.Block(setup, made)

  /** Puts what `body` gives in an array. `source` holds the values of the first of the `sources`. The result
    * has the statements before the loop, what the first loop goes through, and the array.
    */
  private def collecting(sources: List[syntax.ForSource], source: Expr, body: syntax.Expr, needed: Option[Type], span: Span, scope: Scope): (List[Statement], Expr, Expr) =
    // These go along with the loop, so that no collection holds the pairs.
    val isPairing = source match
      case call: Expr.Call => call.function.isLibrary && DataType.pairing(call.function.name)
      case _               => false
    // A name makes it possible to ask for the size first. A range in a loop is faster without one.
    val (setup, through) = if source.isInstanceOf[Expr.MakeRange] || isPairing then (Nil, source) else named(source)
    var element: Type = Type.Unknown
    var result = Variable("result", Type.Unknown, mutable = true)
    val loop = loops(sources, Some(through), scope) { inner =>
      val value = needed.fold(infer(body, None, inner))(check(body, _, inner))
      element = needed.getOrElse(value.tpe)
      if element.known == Type.Unit then errors.report("this has no value to collect", body.span)
      result = Variable("result", Type.array(element), mutable = true)
      Expr.Collect(result, value)
    }
    if isUnknown(loop) || element.known == Type.Unknown then (Nil, through, Expr.Invalid)
    else
      val size = Option.when(!isPairing && sources.length == 1 && sources.head.filters.isEmpty && newValues.elementOf(through.tpe).isDefined) {
        if newValues.arrayOf(through).isDefined then Expr.Size(newValues.arrayOf(through).get) else meanings.callMethod(through, "_expected", Nil, span)
      }
      (setup, through, Expr.Collected(result, element, size, loop))

  /** The array for the elements of a comprehension, and the statements before it. */
  def comprehension(all: syntax.Expr.Comprehension, element: Type, scope: Scope): (List[Statement], Expr) =
    val needed = Option.when(!element.known.isInstanceOf[Type.Open])(element)
    val source = values(all.sources.head.values, scope)
    val (setup, _, array) = collecting(all.sources, source, all.body, needed, all.span, scope)
    for found <- newValues.elementOf(array.tpe) if needed.isEmpty do inference.same(element, found): Unit
    (setup, array)

  /** `body` gets the scope inside all the loops. */
  private def loops(sources: List[syntax.ForSource], first: Option[Expr], scope: Scope)(body: Scope => Expr): Expr = sources match
    case Nil => body(scope)
    case source :: others =>
      val values = first.getOrElse(this.values(source.values, scope))
      val element = values.tpe.known match
        case Type.String => Some(Type.Char)
        case Type.Data(DataType.Range, _) =>
          values match
            case range: Expr.MakeRange => Some(range.start.tpe)
            case _                     => Some(Type.Int)
        case Type.Unknown => Some(Type.Unknown)
        case Type.Data(DataType.Channel, List(element)) => Some(element)
        case tpe =>
          val found = newValues.elementOf(tpe)
          val hint = tpe match
            case Type.Data(DataType.Option | DataType.Result, _) if first.isEmpty => " in a loop over a collection. Use 'match' or 'getOrElse' inside the loop"
            case _                                                               => ""
          if found.isEmpty then errors.report(s"'for' can't go through ${tpe.show}$hint", source.values.span)
          found.orElse(Some(Type.Unknown))
      val errorsBefore = errors.count
      val (pattern, inner) = matches.patternScope(source.target, element.get, mutable = false, scope)
      if errors.count == errorsBefore && element.get.known != Type.Unknown && Coverage.missing(List(pattern), element.get).isDefined then
        errors.report("this pattern doesn't fit every value", source.target.span)
      // In the library, `if _while(...)` ends the loop as soon as the condition is false.
      val (ends, otherFilters) = source.filters.partitionMap { filter =>
        filter.condition match
          case syntax.Expr.Call(syntax.Expr.Name("_while"), List(condition)) if typer.isLibrary => Left(condition.value)
          case _                                                                               => Right(filter)
      }
      // A `while` in the source. The loop looks at this before it takes another element.
      val hasMore = Option.when(otherFilters.exists(_.ends))(Variable("hasMore", Type.Bool, mutable = true))
      val filters = otherFilters.map(filter => (check(filter.condition, Type.Bool, inner), filter.ends))
      val rest = loops(others, None, inner)(body)
      val filtered = filters.foldRight(rest) { case ((filter, ends), body) =>
        Expr.If(filter, body, if ends then Expr.Assign(hasMore.get, Expr.Bool(false)) else Expr.UnitValue)
      }
      val (variable, complete) = pattern match
        case Pattern.Bind(variable, Pattern.Anything) => (variable, filtered)
        case Pattern.Anything                         => (Variable("_", element.get, mutable = false), filtered)
        case _ =>
          val variable = Variable("element", element.get, mutable = false)
          (variable, Expr.Block(List(Statement.TakeApart(pattern, Expr.Read(variable))), filtered))
      if isUnknown(values) || element.get.known == Type.Unknown then Expr.Invalid
      else
        val goesOn = (ends.map(check(_, Type.Bool, scope)) ++ hasMore.map(Expr.Read(_))).reduceOption(Expr.Both(_, _))
        val more = hasMore.toList.map(Statement.Define(_, Expr.Bool(true)))
        val (before, loop) = values.tpe.known match
          case Type.Data(DataType.Channel, _) =>
            val (setup, channel) = named(values)
            (setup ++ more, Expr.ForEach(variable, meanings.callMethod(channel, "receive", Nil, source.values.span), complete, goesOn)(Some(source.target.span)))
          case _ => (more, Expr.ForEach(variable, values, complete, goesOn)(Some(source.target.span)))
        if before.isEmpty then loop else Expr.Block(before, loop)

  /** A loop over values that can be missing, or over results. It ends with the first one that is `None` or an error. */
  private def overOne(loop: syntax.Expr.For, first: Expr, definition: DataType, args: List[Type], hint: Option[Type], scope: Scope, inRound: Expr => Expr): Expr =
    val isOption = definition eq DataType.Option
    val List(some, other) = definition.cases: @unchecked
    val needed = hint.map(_.known).collect { case Type.Data(`definition`, args) => args.map(_.known) }
    val neededElement = needed.map(_.head).filterNot(_.isInstanceOf[Type.Open])
    val error = needed.map(_.last).filterNot(_.isInstanceOf[Type.Open]).getOrElse(args.last)
    var result: List[Type] = Nil
    if !isOption && !loop.yields then errors.report("a loop without 'yield' would lose the error of a Result. Use 'match'", loop.sources.head.values.span)

    def steps(sources: List[syntax.ForSource], known: Option[Expr], scope: Scope): Expr = sources match
      case Nil if loop.yields =>
        val value = neededElement.fold(infer(loop.body, None, scope))(check(loop.body, _, scope))
        if value.tpe.known == Type.Unit then errors.report("this has no value to collect", loop.body.span)
        result = neededElement.getOrElse(value.tpe) :: (if isOption then Nil else List(error))
        if isUnknown(value) then Expr.Invalid else Expr.Create(some, result, List(Argument(some.parameters.head, value)))
      case Nil => inRound(check(loop.body, Type.Unit, scope))
      case source :: others =>
        val value = known.getOrElse(infer(source.values, None, scope))
        val (element, failure) = value.tpe.known match
          case Type.Unknown                  => (Type.Unknown, Type.Unknown)
          case Type.Data(`definition`, args) => (args.head, args.last)
          case found =>
            val advice = found match
              case Type.Data(DataType.Option, _) => ". Convert it with '.toResult(error)'"
              case Type.Data(DataType.Result, _) => ". Convert it with '.toOption'"
              case _                             => ""
            errors.report(s"this loop goes through ${first.tpe.show}, so it can't go through ${found.show} too$advice", source.values.span)
            (Type.Unknown, Type.Unknown)
        val errorsBefore = errors.count
        val (pattern, inner) = matches.patternScope(source.target, element, mutable = false, scope)
        if errors.count == errorsBefore && element.known != Type.Unknown && Coverage.missing(List(pattern), element).isDefined then
          errors.report("this pattern doesn't fit every value", source.target.span)
        for filter <- source.filters.find(_.ends) do
          errors.report(s"a loop over ${first.tpe.show} can't have a 'while', because it has at most one round${if isOption then ". Use 'if'" else ""}", filter.span)
        for filter <- source.filters.find(!_.ends) if !isOption do
          errors.report("a loop over results can't have an 'if', because nothing says which error to give", filter.condition.span)
        val guard = source.filters.map(filter => check(filter.condition, Type.Bool, inner)).reduceOption(Expr.Both(_, _))
        val rest = steps(others, None, inner)
        if isUnknown(rest) || element.known == Type.Unknown then Expr.Invalid
        else
          val ending =
            if !loop.yields then Branch(Pattern.Anything, None, Expr.UnitValue)
            else if isOption then Branch(Pattern.Anything, None, Expr.Create(other, result, Nil))
            else
              val variable = Variable("error", failure, mutable = false)
              val converted = convert(Expr.Read(variable), error).getOrElse {
                invalid(s"the errors of this loop are ${error.show}, but this one is ${failure.show}. Convert it with '.mapErr(…)'", source.values.span)
              }
              Branch(Pattern.Fits(other, List(Pattern.Bind(variable, Pattern.Anything))), None, Expr.Create(other, result, List(Argument(other.parameters.head, converted))))
          Expr.Match(value, List(Branch(Pattern.Fits(some, List(pattern)), guard, rest), ending))

    steps(loop.sources, Some(first), scope)

  /** The type of a collection like `container` with other elements. */
  private def sameKind(container: Type, element: Type, span: Span): Type =
    val result = Type.Same(container, element)
    checkSame(result, span)
    result

  /** A copy of a generic function can't decide what kind of collection a type parameter leads to. */
  def checkSame(tpe: Type, span: Span): Unit =
    if !typer.isLibrary then
      typer.whenKnown {
        tpe match
          case Type.Same(container, element) if element.known.isInstanceOf[Type.Param] =>
            container.known match
              case Type.Data(DataType.Map | DataType.MtMap | DataType.SortedMap | DataType.Text, _) | Type.String =>
                errors.report(s"nothing says which collection holds values of the type parameter '${element.show}' from ${container.show}. Use 'toVector' first", span)
              case _ => ()
          case _ => ()
        tpe.known match
          case Type.Data(definition, args) => typer.checkKeys(definition, args, span)
          case _                           => ()
      }

  /** What a `for` goes through. */
  def values(expr: syntax.Expr, scope: Scope): Expr = range(expr, scope).getOrElse(infer(expr, None, scope))

  /** Still finds the errors inside the arguments of a call that has one itself. */
  def ignoreArguments(args: List[syntax.Argument], scope: Scope): Expr =
    args.foreach(arg => infer(arg.value, Some(Type.Unknown), scope))
    Expr.Invalid
