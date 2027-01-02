package jez.typed

import jez.syntax
import jez.syntax.Span

/** Comparisons with several values, such as `x == any(1, 2)`, `x in 1..5` and `1 < x < 5`. */
private final class Quantifiers(bodies: Bodies):
  import Bodies.*
  import bodies.*

  /** `value between low and high`. All three are evaluated once, from left to right. */
  /** Whether a value has nothing to calculate and can't change, so that it can be used several times. */
  def isPlain(value: Expr): Boolean = value match
    case Expr.Read(variable)       => !variable.mutable
    case Expr.Field(target, _, _, _) => isPlain(target)
    case _: (Expr.WholeNumber | Expr.DecimalNumber | Expr.Bool | Expr.Character | Expr.Text) | Expr.Invalid => true
    case _                         => false

  /** Gives a value a name for other expressions. The statements have to run before them. */
  def bound(value: Expr, scope: Scope): (List[Statement], String, Scope) =
    val (setup, read) = if isPlain(value) then (Nil, value) else named(value)
    val name = s"$hidden ${scope.names.size}"
    (setup, name, scope.copy(names = scope.names.updated(name, Entry.Column(read))))

  def after(setup: List[Statement], value: Expr): Expr =
    if isUnknown(value) then Expr.Invalid else if setup.isEmpty then value else Expr.Block(setup, value)

  /** `a < b < c` means `a < b && b < c`, but evaluates `b` only once. */
  def chain(chain: syntax.Expr.Chain, scope: Scope): Expr =
    /** Names an operand. A written number still has to adapt to the other side, so it stays. */
    def operand(value: syntax.Expr, hint: Option[Type], scope: Scope): (List[Statement], syntax.Expr, Option[Type], Scope) =
      if writtenNumbers.isWritten(value) then (Nil, value, None, scope)
      else
        val typed = infer(value, hint, scope)
        val (setup, name, inner) = bound(typed, scope)
        (setup, syntax.Expr.Name(name)(using value.span), Some(typed.tpe), inner)
    def compared(left: syntax.Expr, tpe: Option[Type], rest: List[(String, syntax.Expr)], scope: Scope): Expr = rest match
      case (operator, right) :: Nil => infix(syntax.Expr.Infix(left, operator, right)(using Span(left.span.start, right.span.end)), None, scope)
      case (operator, right) :: more =>
        val (setup, middle, found, inner) = operand(right, tpe, scope)
        val first = infix(syntax.Expr.Infix(left, operator, middle)(using Span(left.span.start, right.span.end)), None, inner)
        val others = compared(middle, found, more, inner)
        if isUnknown(first) || isUnknown(others) then Expr.Invalid else after(setup, Expr.Both(first, others))
      case Nil => Expr.Invalid
    if hasQuantifier(chain.operands, scope) then quantified(chain.operands, chain.operators, chain.span, scope)
    else
      val (setup, left, tpe, inner) = operand(chain.operands.head, None, scope)
      after(setup, compared(left, tpe, chain.operators.zip(chain.operands.tail), inner))

  /** A program can have a function of its own with this name. */
  def isQuantifier(name: String, scope: Scope): Boolean =
    Bodies.quantifiers.contains(name) && !typer.isLibrary && meanings.isFree(name, scope) && !functions.contains(name)

  private def quantifier(expr: syntax.Expr, scope: Scope): Option[(String, syntax.Expr.Call)] = expr match
    case call @ syntax.Expr.Call(syntax.Expr.Name(word), _) if isQuantifier(word, scope) => Some(word -> call)
    case _                                                                             => None

  def hasQuantifier(operands: List[syntax.Expr], scope: Scope): Boolean = operands.exists(quantifier(_, scope).isDefined)

  /** The comparisons with several values, for the messages of tests. */
  val several = scala.collection.mutable.ListBuffer.empty[(Expr, Bodies.Several)]

  /** `a > any(values)`: compares with each value in place of the word, which says how many have to fit. All comparisons
    * of a chain are for the same value. Everything is evaluated once, from left to right.
    */
  def quantified(operands: List[syntax.Expr], operators: List[String], span: Span, scope: Scope): Expr =
    val found = operands.flatMap(quantifier(_, scope))
    val (word, call) = found.head
    val place = operands.indexWhere(quantifier(_, scope).isDefined)
    val isCounting = Bodies.quantifiers(word)
    val (numbers, values) = call.args.splitAt(if isCounting then 1 else 0)
    def wrong(message: String, span: Span) =
      iteration.ignoreArguments(call.args, scope)
      invalid(message, span)
    if found.length > 1 then
      found.foreach((_, one) => iteration.ignoreArguments(one.args, scope))
      invalid(s"only one side of a comparison can have several values, but this has '$word' and '${found(1)._1}'", found(1)._2.span)
    else if operators.contains("!=") && (word == "any" || word == "none") then
      val (better, meaning) = if word == "any" then ("none", "nearly always true, because one other value is enough") else ("all", "the same as '== all'")
      wrong(s"'!= $word' is $meaning. Write '== $better'${if word == "any" then " if it should equal none of them" else ""}", call.span)
    else if values.isEmpty then wrong(s"'$word' needs a collection or several values, as in ${Bodies.quantifierForm(word)}", call.span)
    else if call.args.exists(arg => arg.name.isDefined || arg.spread) then
      wrong(s"'$word' takes a collection as it is, or several values, as in ${Bodies.quantifierForm(word)}", call.args.find(arg => arg.name.isDefined || arg.spread).get.span)
    else
      val setup = scala.collection.mutable.ListBuffer.empty[Statement]
      var inner = scope
      var isWrong = false
      /** Evaluates an operand and gives it a name. A written number still has to adapt to the other side, so it stays. */
      def keep(value: syntax.Expr, hint: Option[Type]): (syntax.Expr, Option[Type]) =
        if writtenNumbers.isWritten(value) then (value, None)
        else
          val typed = infer(value, hint, scope)
          if isUnknown(typed) then isWrong = true
          val (before, name, next) = bound(typed, inner)
          setup ++= before
          inner = next
          (syntax.Expr.Name(name)(using value.span), Some(typed.tpe))
      def elementsOf(collection: syntax.Expr): Option[List[syntax.Expr]] = collection match
        case syntax.Expr.Call(syntax.Expr.Name(name @ ("List" | "Vector")), args)
            if meanings.isTypeName(name, scope) && types(name).isLibrary && args.nonEmpty && args.length <= 64 && args.forall(arg => arg.name.isEmpty && !arg.spread && writtenNumbers.isWritten(arg.value)) =>
          Some(args.map(_.value))
        case _ => None
      val before = operands.take(place).foldLeft((List.empty[syntax.Expr], Option.empty[Type])) { case ((kept, hint), value) =>
        val (one, tpe) = keep(value, hint)
        (kept :+ one, tpe.orElse(hint))
      }
      val least = numbers.headOption.map { number =>
        val (statements, read) = named(check(number.value, Type.Int, scope))
        if isUnknown(read) then isWrong = true
        setup ++= statements
        read
      }
      val few =
        if values.length == 1 then elementsOf(values.head.value)
        else if values.length <= 8 || values.length <= 64 && values.forall(arg => writtenNumbers.isWritten(arg.value)) then
          Some(values.map(arg => keep(arg.value, before._2)._1))
        else None
      val collection = Option.when(few.isEmpty) {
        val source = if values.length == 1 then values.head.value else syntax.Expr.Call(syntax.Expr.Name("Vector")(using call.span), values)(using call.span)
        val typed = infer(source, None, scope)
        val (statements, read) = if isPlain(typed) then (Nil, typed) else named(typed)
        setup ++= statements
        if isUnknown(typed) then isWrong = true
        else if newValues.elementOf(typed.tpe).isEmpty then
          isWrong = true
          errors.report(s"'$word' needs a collection or several values, but this is one ${typed.tpe.show}", source.span)
        read
      }
      val behind = operands.drop(place + 1).foldLeft((List.empty[syntax.Expr], before._2)) { case ((kept, hint), value) =>
        val (one, tpe) = keep(value, hint)
        (kept :+ one, tpe.orElse(hint))
      }
      def comparison(value: syntax.Expr): syntax.Expr = (before._1 ::: value :: behind._1, operators) match
        case (List(left, right), List(operator)) => syntax.Expr.Infix(left, operator, right)(using span)
        case (all, _)                            => syntax.Expr.Chain(all, operators)(using span)
      def number(value: Long) = Expr.WholeNumber(value, Type.Int)
      if isWrong then Expr.Invalid
      else
        val several = few match
          case Some(elements) =>
            // After the first mistake, the others would only say the same.
            val fits = elements.foldLeft(List.empty[Expr])((all, one) => if all.exists(isUnknown) then all else all :+ infer(comparison(one), Some(Type.Bool), inner))
            if fits.exists(isUnknown) then None
            else
              def how = fits.map(fit => Expr.If(fit, number(1), number(0))).reduce[Expr](Expr.Arithmetic(ArithmeticOp.Add, _, _)(span))
              Some(word match
                case "any"     => fits.reduce(Expr.Either(_, _))
                case "all"     => fits.reduce(Expr.Both(_, _))
                case "none"    => Expr.Not(fits.reduce(Expr.Either(_, _)))
                case "atLeast" => Expr.Compare(CompareOp.GreaterOrEqual, how, least.get)
                case "atMost"  => Expr.Compare(CompareOp.LessOrEqual, how, least.get)
                case _         => Expr.Compare(CompareOp.Equal, how, least.get))
          // Looking it up can be faster than comparing with each, and a database can do it too.
          case None if operators == List("==") && (word == "any" || word == "none") && !meanings.hasMember(collection.get.tpe, "keys") =>
            val isThere = this.found((before._1 ::: behind._1).head, collection.get, span, inner)
            Option.when(!isUnknown(isThere))(if word == "any" then isThere else Expr.Not(isThere))
          case None =>
            val all = collection.get
            val name = s"$hidden of several"
            val body = comparison(syntax.Expr.Name(name)(using call.span))
            val function = syntax.Expr.Lambda(List(syntax.LambdaParam(Some(name), None)(using call.span)), body)(using span)
            val typed = infer(function, Some(Type.Function(List(newValues.elementOf(all.tpe).get), Type.Bool)), inner)
            if isUnknown(typed) then None
            else
              Some(word match
                case "any"  => meanings.callMethod(all, "exists", List(typed), span)
                case "all"  => meanings.callMethod(all, "forall", List(typed), span)
                case "none" => Expr.Not(meanings.callMethod(all, "exists", List(typed), span))
                case _      => meanings.callMethod(all, s"_$word", List(least.get, typed), span))
        /** The first element that doesn't fit, for the message of a test. */
        def wrongOne = collection.filter(_ => word == "all" || word == "none").map { all =>
          val fits = comparison(syntax.Expr.Name(s"$hidden of several")(using call.span))
          val body = if word == "all" then syntax.Expr.Prefix("!", fits)(using span) else fits
          val function = syntax.Expr.Lambda(List(syntax.LambdaParam(Some(s"$hidden of several"), None)(using call.span)), body)(using span)
          meanings.callMethod(all, "_firstWhere", List(infer(function, Some(Type.Function(List(newValues.elementOf(all.tpe).get), Type.Bool)), inner)), span)
        }
        several.fold(Expr.Invalid) { value =>
          val result = after(setup.toList, value)
          if scope.test.isDefined then this.several += result -> Bodies.Several(setup.toList, value, shownParts(word, before._1, behind._1, least, few, collection, wrongOne, inner))
          result
        }

  /** What a failed test shows of a comparison with several values. */
  private def shownParts(
      word: String,
      before: List[syntax.Expr],
      behind: List[syntax.Expr],
      least: Option[Expr],
      few: Option[List[syntax.Expr]],
      collection: Option[Expr],
      wrongOne: Option[Expr],
      scope: Scope
  ): List[(String, List[PrintPiece])] =
    import PrintPiece.{Characters, Value}
    def shown(value: Expr) =
      val quote = if value.tpe.known == Type.String then List(Characters("\"")) else Nil
      if !canShow(value.tpe) then List(Characters("...")) else quote ::: Value(value) :: quote
    def joined(values: List[syntax.Expr], hint: Option[Type]) =
      values.map(one => shown(infer(one, hint, scope))).reduceOption((all, one) => all ::: Characters(", ") :: one).getOrElse(Nil)
    val element = collection.flatMap(all => newValues.elementOf(all.tpe)).orElse(few.toList.flatten.find(!writtenNumbers.isWritten(_)).map(infer(_, None, scope).tpe))
    val others = (before ++ behind).find(!writtenNumbers.isWritten(_)).map(infer(_, None, scope).tpe)
    val how = Characters(if least.isEmpty then s"$word of " else s"$word ") :: least.toList.flatMap(count => List(Value(count), Characters(" of ")))
    val several = how ::: collection.map(shown).getOrElse(joined(few.get, element.orElse(others)))
    def side(values: List[syntax.Expr]) = joined(values, others.orElse(element))
    val sides =
      if behind.isEmpty && before.length == 1 then List("left" -> side(before), "right" -> several)
      else if before.isEmpty && behind.length == 1 then List("left" -> several, "right" -> side(behind))
      else List("values" -> several)
    sides ++ wrongOne.map(one => "wrong" -> shown(one))

  def canShow(tpe: Type): Boolean = tpe.known != Type.Unknown && !Members.holdsFunction(tpe) && !Datasets.isChunked(tpe)

  /** `value in values` and `value.in(values)`. `own` handles a type that defines `in` itself. */
  def isIn(value: syntax.Expr, values: syntax.Expr, span: Span, isInfix: Boolean, scope: Scope)(own: (syntax.Expr, Scope) => Expr): Expr =
    if writtenNumbers.isWritten(value) then found(value, infer(values, None, scope), span, scope)
    else
      val typed = infer(value, None, scope)
      val (setup, name, inner) = bound(typed, scope)
      val left = syntax.Expr.Name(name)(using value.span)
      val method = if isUnknown(typed) then None else operatorMethod("in", typed, span).map(_._1)
      if method.exists(_.isInfix || !isInfix) then after(setup, own(left, inner))
      else after(setup, found(left, infer(values, None, scope), span, inner))

  /** Whether `value` is in `values`. */
  def found(value: syntax.Expr, values: Expr, span: Span, scope: Scope): Expr =
    /** Compares with each of a few elements, which needs no collection. */
    def oneOf(element: Type, elements: List[Expr]): Expr =
      val typed = check(value, element, scope)
      if isUnknown(typed) then Expr.Invalid else elements.map(Expr.Compare(CompareOp.Equal, typed, _)).reduce(Expr.Either(_, _))
    def isFew(element: Type, elements: List[Expr]) =
      elements.nonEmpty && elements.length <= 8 && elements.forall(isPlain) && !element.known.isInstanceOf[Type.Open] && !Members.holdsFunction(element)
    values match
      case Expr.MakeRange(start, end, includesEnd, None) =>
        val typed = check(value, start.tpe, scope)
        val ((first, low), (second, high)) = (named(start), named(end))
        if isUnknown(typed) || isUnknown(start) || isUnknown(end) then Expr.Invalid
        else
          val isBelow = Expr.Compare(if includesEnd then CompareOp.LessOrEqual else CompareOp.Less, typed, high)
          after(first ++ second, Expr.Both(Expr.Compare(CompareOp.GreaterOrEqual, typed, low), isBelow))
      case Expr.MakeArray(element, elements) if isFew(element, elements) => oneOf(element, elements)
      case Expr.FromArray(Expr.MakeArray(element, elements), Type.Data(DataType.Vector | DataType.List | DataType.Set, _)) if isFew(element, elements) =>
        oneOf(element, elements)
      case _ if isUnknown(values) => Expr.Invalid
      case _ if values.tpe.known == Type.String =>
        val typed = infer(value, Some(Type.String), scope)
        val text = meanings.withMethods(values).get
        if isUnknown(typed) then Expr.Invalid
        else if typed.tpe.known == Type.Char then meanings.callMethod(text, "_hasCharacter", List(typed), span)
        else if typed.tpe.known == Type.String then meanings.callMethod(text, "contains", List(typed), span)
        else invalid(s"a string has strings and characters in it, but this is ${typed.tpe.show}", value.span)
      case _ if operatorMethod("contains", values, span).isEmpty =>
        invalid(s"'in' needs something with 'contains' on the right, such as a collection or a string, and this is ${values.tpe.show}", span)
      case _ =>
        val (setup, name, inner) = bound(values, scope)
        given Span = span
        val arg = syntax.Argument(None, value, spread = false)(using value.span)
        after(setup, infer(syntax.Expr.Call(syntax.Expr.Select(syntax.Expr.Name(name), "contains"), List(arg)), None, inner))

  def between(between: syntax.Expr.Between, scope: Scope): Expr =
    val syntax.Expr.Between(value, low, high) = between
    val found = writtenNumbers.together(List(value, low.value, high.value).map(_ -> scope), None)
    if isCell(found.head.tpe) then
      val (setup, read) = if isPlain(found.head) then (Nil, found.head) else named(found.head)
      val isAbove = withCell(read, value.span, if low.isIncluded then ">=" else ">", found(1), low.value.span, between.span)
      val isBelow = withCell(read, value.span, if high.isIncluded then "<=" else "<", found(2), high.value.span, between.span)
      return if isUnknown(isAbove) || isUnknown(isBelow) then Expr.Invalid else after(setup, Expr.Both(isAbove, isBelow))
    val parts = if found.exists(_.tpe.isExact) then found.map(writtenNumbers.toExact(_, between.span)) else found
    val tpe = parts.head.tpe
    if parts.exists(isUnknown) then Expr.Invalid
    else
      parts.find(part => !part.tpe.isNumeric && !part.tpe.isExact && !calls.extendsOrdered(part.tpe)).map(wrong => wrongOperand("between", wrong.tpe, between.span))
        .orElse(parts.find(_.tpe.known != tpe.known).map(other => writtenNumbers.differentOperands("between", tpe, other.tpe, between.span)))
        .getOrElse {
          val (setups, reads) = parts.map(named).unzip
          val List(found, lowest, highest) = reads: @unchecked
          val isAbove = Expr.Compare(if low.isIncluded then CompareOp.GreaterOrEqual else CompareOp.Greater, found, lowest)
          val isBelow = Expr.Compare(if high.isIncluded then CompareOp.LessOrEqual else CompareOp.Less, found, highest)
          Expr.Block(setups.flatten, Expr.Both(isAbove, isBelow))
        }

  /** `head :: tail`. */
  def prepended(head: syntax.Expr, tail: syntax.Expr, hint: Option[Type], scope: Scope): Expr =
    val element = hint.map(_.known) match
      case Some(Type.Data(DataType.List, List(needed))) if !needed.known.isInstanceOf[Type.Open] => Some(needed)
      case _                                                                                    => None
    val rest = infer(tail, element.map(tpe => Type.Data(DataType.List, List(tpe))), scope)
    rest.tpe.known match
      case Type.Data(DataType.List, List(found)) =>
        val first = found.known match
          case open: Type.Open =>
            val value = infer(head, element, scope)
            inference.same(open, value.tpe): Unit
            value
          case known => check(head, known, scope)
        if first.tpe.known == Type.Unit then errors.report("this has no value", head.span)
        val cons = DataType.List.findCase("_Cons").get
        if isUnknown(first) then Expr.Invalid else Expr.Create(cons, List(found), cons.parameters.zip(List(first, rest)).map(Argument(_, _)))
      case Type.Unknown =>
        infer(head, Some(Type.Unknown), scope): Unit
        Expr.Invalid
      case other => invalid(s"'::' needs a List on its right side, but this is ${other.show}", tail.span)

  def isCell(tpe: Type): Boolean = Datasets.isOfTables(tpe, "Cell")

  /** A comparison in which one side is a value of a `Row`, and the other one can have another type. */
  def withCell(left: Expr, leftSpan: Span, symbol: String, right: Expr, rightSpan: Span, span: Span): Expr =
    def cell(value: Expr, span: Span): Expr =
      def made(name: String, value: Expr) =
        val function = Library.standard.function(Datasets.tables, name)
        Expr.Call(function, Nil, None, List(Argument(function.parameters.head, value)), isExact = false)(span)
      value.tpe.known match
        case Type.Unknown                          => Expr.Invalid
        case _ if isCell(value.tpe)                => value
        case Type.ULong                            => invalid("a cell can't be compared with a ULong. Convert it with '.toLong'", span)
        case Type.Long                             => made("_wholeCell", value)
        case _: Type.Whole                         => made("_wholeCell", Expr.Convert(value, Type.Long)(span))
        case Type.Double                           => made("_numberCell", value)
        case Type.Float | Type.Half                => made("_numberCell", Expr.Convert(value, Type.Double)(span))
        case Type.Bool                             => made("_truthCell", value)
        case Type.String                           => made("_textCell", value)
        case other => invalid(s"a cell can be compared with a number, a String or a Bool, not with ${other.show}. Convert the cell with '.as[${other.show}]'", span)
    val (first, second) = (cell(left, leftSpan), cell(right, rightSpan))
    if isUnknown(first) || isUnknown(second) then Expr.Invalid
    else if symbol == "==" || symbol == "!=" then
      val function = Library.standard.function(Datasets.tables, "_sameCells")
      val same = Expr.Call(function, Nil, None, function.parameters.zip(List(first, second)).map(Argument(_, _)), isExact = false)(span)
      if symbol == "==" then same else Expr.Compare(CompareOp.Equal, same, Expr.Bool(false))
    else meanings.callMethod(first, symbol, List(second), span)

  /** The type of the value in a `Result`, or the type itself. */
  def inOk(tpe: Type): Type = tpe.known match
    case Type.Data(DataType.Result, List(value, _)) => value.known
    case other                                      => other

  /** Ends the function around it with the error of a `Result`, as `?` does. Any other value stays. */
  def passedUp(value: Expr, span: Span, scope: Scope): Expr = value.tpe.known match
    case Type.Data(DataType.Result, _) =>
      val (setup, name, inner) = bound(value, scope)
      after(setup, passUp(syntax.Expr.PassUp(syntax.Expr.Name(name)(using span))(using span), None, inner))
    case _ => value

  /** Runs code in a function of its own, so that an error in it ends only this code. The result is a `Result` if there can be one. */
  def contained(span: Span, scope: Scope)(code: Scope => Expr): Expr =
    val function = lambda(Nil, None, span, scope) { (_, _, inner) =>
      val value = code(inner)
      inner.ending.flatMap(_.result).map(_.known) match
        case _ if isUnknown(value) => Expr.Invalid
        case None                  => value
        case Some(Type.Data(definition, args)) =>
          inference.same(args.head, value.tpe): Unit
          val whole = definition.cases.head
          Expr.Create(whole, args, List(Argument(whole.parameters.head, value)))
        case _ => Expr.Invalid
    }
    function.tpe.known match
      case Type.Function(_, result) => Expr.CallValue(function, Nil, result)
      case _                        => Expr.Invalid

  /** An argument in front of the others. Its place says that it isn't the block at the end of the call. */
  def asFirst(value: syntax.Expr): syntax.Argument = syntax.Argument(None, value, spread = false)(using Span(value.span.start, value.span.start))
