package jez.typed

import jez.syntax
import jez.syntax.{Span, TextPiece}

/** `match` and its patterns. */
private final class Matches(bodies: Bodies):
  import Bodies.*
  import bodies.*

  /** `typeBodies` gets the body of each case with the scope that its pattern
    * gives, and returns them typed, or an empty list after an error.
    */
  def matching(value: syntax.Expr, cases: List[syntax.MatchCase], span: Span, scope: Scope)(
      typeBodies: List[(syntax.Expr, Scope)] => List[Expr]
  ): Expr =
    val matched = infer(value, None, scope)
    val errorsBefore = errors.count
    val typedCases = cases.map { one =>
      val (pattern, inner) = patternScope(one.pattern, matched.tpe, mutable = false, scope)
      pattern match
        case Pattern.Fits(_, List(Pattern.Bind(variable, _))) => datasets.keepNames(matched, Expr.Read(variable)): Unit
        case _                                                => ()
      (pattern, one.condition.map(check(_, Type.Bool, inner)), one.body -> inner)
    }
    if errors.count == errorsBefore && !isUnknown(matched) then checkCoverage(typedCases.map(c => (c._1, c._2.isDefined)), cases, matched.tpe, span)
    val bodies = typeBodies(typedCases.map(_._3))
    if bodies.isEmpty || isUnknown(matched) then Expr.Invalid
    else Expr.Match(matched, typedCases.zip(bodies).map { case ((pattern, guard, _), body) => Branch(pattern, guard, body) })

  private def checkCoverage(patterns: List[(Pattern, Boolean)], cases: List[syntax.MatchCase], tpe: Type, span: Span): Unit =
    var earlier = List.empty[Pattern]
    for ((pattern, hasGuard), one) <- patterns.zip(cases) do
      if !Coverage.isReachable(pattern, earlier, tpe) then
        errors.report("this case can never be reached, because the ones above it cover everything it does", one.pattern.span)
      if !hasGuard then earlier :+= pattern
    for example <- Coverage.missing(earlier, tpe) do
      for notes <- typer.notes do
        val all = tpe.known match
          case Type.Data(definition, _) if definition.isEnum =>
            definition.cases.filter { one =>
              val others = definition.cases.filter(_ ne one).map(other => Pattern.Fits(other, other.parameters.map(_ => Pattern.Anything)))
              Coverage.missing(earlier ++ others, tpe).isDefined
            }.map(one => if one.name == "_Cons" then "head :: tail" else one.name + one.params.fold("")(_.map(_.name).mkString("(", ", ", ")")))
          case _ => List(example)
        notes.missingCases += Notes.Missing(span, all)
      val advice = if example == "_" then "doesn't cover every value. Add a 'case _'" else s"has no case for $example"
      errors.report(s"this 'match' $advice", span)

  /** Types a pattern, and adds the names in it to the scope. */
  def patternScope(pattern: syntax.Pattern, tpe: Type, mutable: Boolean, scope: Scope): (Pattern, Scope) =
    var names = Map.empty[String, Entry]

    def bind(name: String, tpe: Type, span: Span): Variable =
      if names.contains(name) then errors.report(s"'$name' is defined twice in this pattern", span)
      val variable = Variable(name, tpe, mutable)
      for notes <- typer.notes do
        notes.defineLocal(variable, name, span)
        if notes.isMarked(name) then notes.offer(meanings.completions.patterns(tpe))
      names += name -> (if tpe.known == Type.Unknown then Entry.Broken else Entry.Defined(variable))
      variable

    def typed(pattern: syntax.Pattern, tpe: Type): Pattern = pattern match
      case syntax.Pattern.Wildcard()  => Pattern.Anything
      case syntax.Pattern.Bind(name)  => Pattern.Bind(bind(name, tpe, pattern.span), Pattern.Anything)
      case syntax.Pattern.Alias(name, inner) =>
        val variable = bind(name, tpe, pattern.span)
        Pattern.Bind(variable, typed(inner, tpe))
      case syntax.Pattern.Literal(value: (syntax.Expr.WholeNumber | syntax.Expr.DecimalNumber | syntax.Expr.Bool | syntax.Expr.Character)) =>
        written(value, tpe)
      case syntax.Pattern.Literal(value @ syntax.Expr.Text(Nil | List(TextPiece.Characters(_)))) => written(value, tpe)
      case syntax.Pattern.Text(texts, holes) =>
        fits(Type.String, tpe, pattern.span)
        val found = holes.map(typed(_, Type.String))
        if texts.exists(_.contains('\u0000')) then wrong("a pattern with values in a string can't have the character '\\0'", pattern.span)
        else if texts.forall(_.isEmpty) then found.head
        else Pattern.Holes(texts, found)
      case syntax.Pattern.Either(options) =>
        val before = names
        val result = Pattern.OneOf(options.map(typed(_, tpe)))
        if names != before then errors.report("a pattern with '|' can't give names to values", pattern.span)
        result
      case syntax.Pattern.Reference(path)         => fitting(path, None, tpe, pattern.span)
      case syntax.Pattern.Constructor(path, args) => fitting(path, Some(args), tpe, pattern.span)
      case syntax.Pattern.Typed(name, written) =>
        val found = typer.typeOf(written, scope.typeNames)
        behind(found, tpe, written.span) { inner =>
          name.fold(Pattern.Anything)(name => Pattern.Bind(bind(name, inner, pattern.span), Pattern.Anything))
        }
      case syntax.Pattern.Literal(_: syntax.Expr.UnitValue) =>
        fits(Type.Unit, tpe, pattern.span)
        Pattern.Anything
      case syntax.Pattern.Tuple(elements) if elements.length <= DataType.largestTuple =>
        fittingCase(DataType.tuple(elements.length).cases.head, elements, tpe, pattern.span)
      case _: syntax.Pattern.Tuple   => wrong(s"a tuple can't have more than ${DataType.largestTuple} values", pattern.span)
      case syntax.Pattern.Literal(_) => wrong("a pattern can only be a written value. Compare others after 'if', as in 'case x if x == y'", pattern.span)
      case syntax.Pattern.Cons(head, tail)                                           => fittingCase(DataType.List.findCase("_Cons").get, List(head, tail), tpe, pattern.span)
      case _: syntax.Pattern.Rest => wrong("only the pattern of a List, a Vector, an MtVector or an Array can take the remaining elements", pattern.span)

    def written(value: syntax.Expr, tpe: Type): Pattern =
      val typed = infer(value, Some(tpe), scope)
      fits(typed.tpe, tpe, value.span)
      Pattern.Is(typed)

    def wrong(problem: String, span: Span): Pattern =
      errors.report(problem, span)
      Pattern.Anything

    /** A pattern such as `List(a, rest*)`. */
    def items(definition: DataType, args: List[syntax.Pattern], tpe: Type, span: Span): Pattern =
      val element = inference.open(definition.typeParams.head, span)
      behind(Type.Data(definition, List(element)), tpe, span) { inner =>
        val (last, elements) = args.partition(_.isInstanceOf[syntax.Pattern.Rest])
        def rest(tpe: Type) = last.headOption.map {
          case syntax.Pattern.Rest(Some(name)) => Pattern.Bind(bind(name, tpe, last.head.span), Pattern.Anything)
          case _                               => Pattern.Anything
        }
        val found = elements.map(typed(_, element))
        definition match
          case DataType.List =>
            val List(cons, nil) = List("_Cons", "Nil").map(DataType.List.findCase(_).get)
            val ending = rest(inner).getOrElse(Pattern.Fits(nil, Nil))
            found.foldRight(ending)((one, tail) => Pattern.Fits(cons, List(one, tail)))
          case DataType.Vector if found.isEmpty && last.nonEmpty => rest(inner).get
          case DataType.Array => Pattern.Items(found, rest(inner), inner)
          case _              => Pattern.Items(found, rest(Type.Data(DataType.Vector, List(element))), inner)
      }

    /** A pattern for a case that the syntax itself names. */
    def fittingCase(dataCase: DataCase, args: List[syntax.Pattern], tpe: Type, span: Span): Pattern =
      val typeArgs = dataCase.definition.typeParams.map(inference.open(_, span))
      behind(Type.Data(dataCase.definition, typeArgs), tpe, span) { _ =>
        Pattern.Fits(dataCase, args.zip(dataCase.fieldTypes(typeArgs)).map(typed(_, _)))
      }

    def fitting(path: List[String], args: Option[List[syntax.Pattern]], tpe: Type, span: Span): Pattern =
      val collection = path match
        case List(name) if meanings.caseOf(tpe, name).isEmpty => types.get(name).filter(Set(DataType.List, DataType.Vector, DataType.MtVector, DataType.Array))
        case _          => None
      if collection.isDefined && args.isDefined then items(collection.get, args.get, tpe, span)
      else findCase(path, tpe, span, scope) match
        case None =>
          for arg <- args.getOrElse(Nil) do typed(arg, Type.Unknown)
          Pattern.Anything
        case Some(dataCase) =>
          val typeArgs = dataCase.definition.typeParams.map(inference.open(_, span))
          val name = path.mkString(".")
          (dataCase.params, args) match
            case (Some(_), None) => errors.report(s"'$name' has fields, so its pattern needs parentheses", span)
            case (None, Some(_)) => errors.report(s"'$name' has no fields, so its pattern has no parentheses", span)
            case (Some(params), Some(args)) if params.length != args.length =>
              errors.report(s"'$name' has ${count(params.length, "field")}, but this pattern has ${args.length}", span)
            case _ => ()
          val fieldTypes = dataCase.fieldTypes(typeArgs)
          behind(Type.Data(dataCase.definition, typeArgs), tpe, span) { _ =>
            Pattern.Fits(dataCase, args.getOrElse(Nil).zipWithIndex.map((arg, i) => typed(arg, fieldTypes.lift(i).getOrElse(Type.Unknown))))
          }

    /** Makes a pattern for a value of the type `found`. If the matched value is a trait, `found` can be a type that extends it. */
    def behind(found: Type, needed: Type, span: Span)(pattern: Type => Pattern): Pattern =
      (found.known, needed.known) match
        case (inner: Type.Data, outer: Type.Data) if outer.definition.isTrait && (inner.definition ne outer.definition) =>
          val extended = Members.as(inner, outer.definition)
          extended.foreach(inference.same(_, outer))
          // Any type can extend two traits.
          if extended.isEmpty && !inner.definition.isTrait then fits(found, needed, span)
          Pattern.HasType(outer, inner, pattern(inner))
        case (inner, outer: Type.Data) if outer.definition.isTrait && !inner.isInstanceOf[Type.Data] && Members.as(inner, outer.definition).isDefined =>
          Pattern.HasType(outer, inner, pattern(inner))
        case _ =>
          fits(found, needed, span)
          pattern(needed)

    def fits(found: Type, needed: Type, span: Span): Unit =
      if !inference.same(found, needed) then
        errors.report(s"this pattern fits ${found.show}, but the value is ${needed.show}", span)

    val result = typed(pattern, tpe)
    (result, scope.copy(names = scope.names ++ names))

  /** The case that a pattern names. If the value is an enum, its cases need no other name. */
  def findCase(written: List[String], matched: Type, span: Span, scope: Scope): Option[DataCase] =
    val name = written.mkString(".")
    // `Config.Item` and `orders.Color.Red` name a type with several parts.
    val path = written match
      case List(single) if meanings.caseOf(matched, single).isEmpty && !types.contains(single) => typer.memberOf(single).fold(written)(List(_, _))
      case _ if written.length > 1 && typer.isJoined(name)                    => List(name)
      case _ if written.length > 2 && typer.isJoined(written.init.mkString(".")) => List(written.init.mkString("."), written.last)
      case _                                                                  => written
    for notes <- typer.notes if notes.isMarked(name) do notes.offer(meanings.completions.patterns(matched))
    val found = path match
      case List(single) =>
        val own = scope.owner.filter(_.isEnum).flatMap(_.findCase(single))
        meanings.caseOf(matched, single).orElse(own).orElse(types.get(single).filter(data => data.isRecord && !meanings.hidesContent(data)).map(_.cases.head))
      case List(typeName, caseName) => types.get(typeName).filter(_.isEnum).flatMap(_.findCase(caseName))
      case _                        => None
    if found.isEmpty then
      (matched.known, path) match
        case (_, List(single)) if types.get(single).exists(data => data.isLibrary && !data.isImported) =>
          errors.report(s"'$single' can't be taken apart by a pattern", span)
        case (_, List(single)) if types.get(single).exists(data => data.isClass || data.isTrait) =>
          errors.report(s"'$single' can't be taken apart, because it isn't a record or a case. Write 'case x: $single'", span)
        case (_, List(single)) if types.get(single).exists(data => data.isImported && data.isRecord) =>
          errors.report(s"'$single' can't be taken apart, because its content is hidden", span)
        case (Type.Data(definition, _), List(single)) if definition.isEnum =>
          errors.report(s"'${definition.name}' has no case '$single'", span)
        case (_, List(single)) => meanings.undefined(single, Some(matched), span): Unit
        case _                                => typer.undefined(if typer.isPackage(written.head) then name else path.head, s"'$name' is not defined", span)
    for notes <- typer.notes; found <- found do
      notes.use(found.defined, span, Notes.Position.Path)
      if written.length > 1 && found.definition.isEnum then notes.use(found.definition, Span(span.start, span.start + written.init.mkString(".").length), Notes.Position.Path)
    found
