package jez.typed

import jez.syntax
import jez.syntax.{Span, TextPiece}

/** The types of numbers as they are written, of a `Decimal`, and of quantities with a unit, with the operators between them. */
private final class WrittenNumbers(bodies: Bodies):
  import Bodies.*
  import bodies.*

  /** Whether an expression is a calculation made only of written numbers, which adapts as a whole. */
  def isWritten(expr: syntax.Expr): Boolean = expr match
    case syntax.Expr.WholeNumber(_, _, long)                => !long
    case syntax.Expr.DecimalNumber(_, precision)            => precision.isEmpty
    case syntax.Expr.Prefix("-" | "~", operand)             => isWritten(operand)
    case syntax.Expr.Infix(left, "<<" | ">>" | ">>>", _)    => isWritten(left)
    case syntax.Expr.Infix(left, op, right)                 => arithmetic.contains(op) && isWritten(left) && isWritten(right)
    case syntax.Expr.If(_, thenBranch, Some(elseBranch))    => isWritten(thenBranch) && isWritten(elseBranch)
    case syntax.Expr.Block(List(only: syntax.Expr))         => isWritten(only)
    case syntax.Expr.Repeated(args)                         => args.nonEmpty && args.forall(arg => !arg.spread && isWritten(arg.value))
    case _                                                  => false

  private def hasDecimal(expr: syntax.Expr): Boolean = expr match
    case _: syntax.Expr.DecimalNumber                    => true
    case syntax.Expr.Prefix(_, operand)                  => hasDecimal(operand)
    case syntax.Expr.Infix(left, "<<" | ">>" | ">>>", _) => hasDecimal(left)
    case syntax.Expr.Infix(left, _, right)               => hasDecimal(left) || hasDecimal(right)
    case syntax.Expr.If(_, thenBranch, Some(elseBranch)) => hasDecimal(thenBranch) || hasDecimal(elseBranch)
    case syntax.Expr.Block(List(only: syntax.Expr))      => hasDecimal(only)
    case syntax.Expr.Repeated(args)                      => args.exists(arg => hasDecimal(arg.value))
    case _                                               => false

  /** Types expressions that should have the same type, so that written numbers adapt to the others. */
  def together(parts: List[(syntax.Expr, Scope)], hint: Option[Type], widens: Boolean = false): List[Expr] =
    val written = parts.map((expr, _) => isWritten(expr))
    if written.forall(identity) then
      val common = writtenType(parts.map(_._1), hint)
      parts.map((expr, scope) => infer(expr, Some(common), scope))
    else
      val others = parts.zip(written).map { case ((expr, scope), isWritten) => Option.when(!isWritten)(widened(infer(expr, hint, scope), widens)) }
      val needed = others.flatten.map(_.tpe).find(tpe => tpe.isNumeric || tpe.isExact).orElse(hint)
      parts.zip(others).map { case ((expr, scope), typed) => typed.getOrElse(infer(expr, needed, scope)) }

  /** With `calculates`, a type that only stores numbers becomes the one that it calculates as. */
  def widened(value: Expr, calculates: Boolean = true): Expr =
    if calculates && value.tpe.onlyStores then Expr.Convert(value, value.tpe.calculated)(Span(0, 0)) else value

  def writtenType(numbers: List[syntax.Expr], hint: Option[Type]): Type =
    val decimal = numbers.exists(hasDecimal)
    hint.map(_.known).filter(t => t.isExact || t.isNumeric && !(decimal && !t.holdsDecimal)).getOrElse(if decimal then Type.Double else Type.Int)

  def wholeNumber(number: syntax.Expr.WholeNumber, hint: Option[Type]): Expr =
    val syntax.Expr.WholeNumber(value, hex, long) = number
    val tpe = if long then Type.Long else hint.map(_.known).filter(tpe => tpe.isNumeric || tpe.isExact).getOrElse(Type.Int)
    // As in Scala, hexadecimal digits give the bits, so 0xFFFFFFFF is the Int -1.
    def fitting(whole: Type.Whole): Option[Long] =
      if value >= whole.lowest && value <= whole.highest then Some(value.toLong)
      else if hex && value.signum > 0 && value.bitLength == whole.bits then Some((value - (BigInt(1) << whole.bits)).toLong)
      else None
    tpe match
      case Type.Half | Type.Float | Type.Double => decimal(BigDecimal(value), tpe, number.span)
      case tpe if tpe.isExact       => exactly(value.toString, number.span)
      case tpe: Type.Whole =>
        fitting(tpe) match
          case Some(fits) => Expr.WholeNumber(fits, tpe)
          case None =>
            val advice =
              if tpe.onlyStores || tpe.isUnsigned then s", which goes from ${tpe.lowest} to ${tpe.highest}"
              else if tpe == Type.Int && fitting(Type.Long).isDefined then s". Write an 'L' after it to make it a Long"
              else if fitting(Type.ULong).isDefined then ". It fits in ULong"
              else ""
            invalid(s"this number doesn't fit in ${tpe.show}$advice", number.span)
      case _ => Expr.Invalid

  /** A `Decimal` that the program writes as a text. */
  def exactly(text: String, span: Span): Expr = ExactNumbers.read(text) match
    case Left(problem) => invalid(problem, span)
    case Right((size, scale)) =>
      val made = DataType.Exact.cases.head
      val values = List(Expr.WholeNumber((size >> 64).toLong, Type.Long), Expr.WholeNumber(size.toLong, Type.Long), Expr.WholeNumber(scale, Type.Int))
      Expr.Create(made, Nil, made.parameters.zip(values).map(Argument(_, _)))

  /** Turns a whole number into a `Decimal`. Other types stay as they are. */
  def toExact(value: Expr, span: Span): Expr =
    if value.tpe.holdsWhole then
      val isLarge = value.tpe.known == Type.ULong
      val function = Library.standard.function(if isLarge then "_exactOfUnsigned" else "_exactOf")
      val number = if isLarge then value else Expr.Convert(value, Type.Long)(span)
      Expr.Call(function, Nil, None, List(Argument(function.parameters.head, number)), isExact = false)(span)
    else value

  /** `Decimal(...)`. */
  def exactNumber(call: syntax.Expr.Call, scope: Scope): Expr = call.args match
    case List(syntax.Argument(None, value, false)) =>
      value match
        case syntax.Expr.Text(List(TextPiece.Characters(text))) => exactly(text, value.span)
        case _ =>
          val typed = infer(value, None, scope)
          def written = value match
            case number: syntax.Expr.DecimalNumber => s"Write it as a text, as in Decimal(\"${number.value.bigDecimal.toPlainString}\")"
            case _                                 => "Convert it with '.toDecimal'"
          if isUnknown(typed) then typed
          else if typed.tpe.isExact || typed.tpe.holdsWhole then toExact(typed, call.span)
          else if typed.tpe.holdsDecimal then invalid(s"a ${typed.tpe.show} is not exact. $written", value.span)
          else if typed.tpe.known == Type.String then
            invalid("this needs a text that is written here. Convert others with '.toDecimal', which gives None if they are not a number", value.span)
          else invalid(s"a Decimal can't be made from ${typed.tpe.show}", value.span)
    case args =>
      iteration.ignoreArguments(args, scope)
      invalid("'Decimal' takes one number, as in Decimal(\"0.10\")", call.span)

  /** `value.toDecimal`. A `Double` gives the number that it prints. */
  def asExact(value: Expr, source: syntax.Expr, span: Span): Expr =
    if !value.tpe.holdsDecimal then toExact(value, span)
    else
      val function = Library.standard.function("_exactFrom")
      Expr.Call(function, Nil, None, List(Argument(function.parameters.head, newValues.text(value, source))), isExact = false)(span)

  /** An operator that has a `Decimal` on one side. A whole number on the other one becomes a `Decimal` too. */
  def onExact(symbol: String, left: Expr, right: Expr, span: Span): Expr =
    val (first, second) = (toExact(left, span), toExact(right, span))
    if isUnknown(left) || isUnknown(right) then Expr.Invalid
    else if !first.tpe.isExact || !second.tpe.isExact then differentOperands(symbol, left.tpe, right.tpe, span)
    else if comparisons.contains(symbol) then Expr.Compare(comparisons(symbol), first, second)
    else if methodOf(Type.exact, symbol).isEmpty then wrongOperand(symbol, Type.exact, span)
    else meanings.callMethod(first, symbol, List(second), span)

  /** Calculates with values that have the same type, or a `Decimal` and a whole number. */
  def calculated(symbol: String, left: Expr, right: Expr, span: Span): Expr =
    if left.tpe.isExact || right.tpe.isExact then onExact(symbol, left, right, span) else Expr.Arithmetic(arithmetic(symbol), left, right)(span)

  def decimalNumber(number: syntax.Expr.DecimalNumber, hint: Option[Type]): Expr =
    if hint.exists(_.isExact) && number.precision.isEmpty then
      return invalid(s"this number is not exact. Write Decimal(\"${number.value.bigDecimal.toPlainString}\")", number.span)
    val tpe = number.precision match
      case Some(syntax.Precision.Single) => Type.Float
      case None                          => hint.map(_.known).filter(tpe => tpe == Type.Float || tpe == Type.Half).getOrElse(Type.Double)
    decimal(number.value, tpe, number.span)

  def decimal(value: BigDecimal, tpe: Type, span: Span): Expr =
    val rounded = tpe match
      case Type.Half  => Bodies.asHalf(value)
      case Type.Float => value.toFloat.toDouble
      case _          => value.toDouble
    if rounded.isInfinite then invalid(s"this number is too large for ${tpe.show}", span)
    else if rounded == 0 && value.signum != 0 then invalid(s"this number is too close to 0 for ${tpe.show}", span)
    else Expr.DecimalNumber(rounded, tpe)

  /** A number with a unit, such as `10s`, `1 day` or `200m`. The number is exact, so `0.1s` is too. */
  def measure(measure: syntax.Expr.Measure, hint: Option[Type]): Expr =
    val syntax.Expr.Measure(value, unit) = measure
    val isTime = isOfTime(unit)
    typer.noteUnits(unit, measure.span.end)
    val missing = if syntax.Units.calendar.contains(unit) then None else syntax.Units.parts(unit).map(_._2).find(typer.factor(_).isEmpty)
    if missing.isDefined then
      val name = missing.get
      if !typer.isOwnUnit(name) then
        val message =
          if syntax.Units.calendar.contains(name) then s"'$name' has no fixed length, so it can't be a part of a unit"
          else if unit.contains('/') || unit.contains('*') then s"there is no unit '$name'. With spaces around the symbol, '$name' is a value"
          else if unit == "D" then "there is no unit 'D'. A Double has a point, as in 2.0"
          else s"there is no unit '$name'"
        typer.undefined(name, message, measure.span)
      Expr.Invalid
    else if isTime && !typer.usesTime then invalid(s"units of time such as '$unit' need 'import jez.time.*'", measure.span)
    else if !isTime && !typer.usesUnits then
      val advice = unit match
        case "l" => ". A Long has a large 'L'"
        case "F" => ". A Float has a small 'f'"
        case _   => ""
      invalid(s"units such as '$unit' need 'import jez.units.*'$advice", measure.span)
    else
      syntax.Units.calendar.get(unit) match
        case Some((months, days)) =>
          val sizes = List(months, days).map(value * _)
          if !value.isWhole then
            val advice = if months == 0 then ". A day can have 23 or 25 hours. An exact length is written in hours, as in '36h'" else ""
            invalid(s"a Period needs a whole number$advice", measure.span)
          else if !sizes.forall(_.isValidInt) then invalid("this is too long for a Period", measure.span)
          else ofTimePackage("Period", sizes.map(size => Expr.WholeNumber(size.toInt, Type.Int)))
        case None => quantities.written(value, unit, hint, measure.span)

  private def isOfTime(unit: String): Boolean =
    syntax.Units.calendar.contains(unit) || syntax.Units.read(unit, typer.factor).exists(_.powers == syntax.Units.time)

  private def ofTimePackage(name: String, numbers: List[Expr]): Expr =
    val made = Library.standard.requirement(Bodies.time, name).cases.head
    Expr.Create(made, Nil, made.parameters.zip(numbers).map(Argument(_, _)))

  /** A `Duration` that the program writes. */
  def duration(length: BigDecimal, span: Span): Expr =
    val nanos = length * 1000000000
    if !nanos.isWhole then invalid("a Duration has no parts of a nanosecond", span)
    else
      val (seconds, rest) = nanos.toBigInt /% BigInt(1000000000)
      val (whole, part) = if rest.signum < 0 then (seconds - 1, rest + 1000000000) else (seconds, rest)
      if whole.abs > BigInt("10000000000000") then invalid("this is too long for a Duration", span)
      else ofTimePackage("Duration", List(Expr.WholeNumber(whole.toLong, Type.Long), Expr.WholeNumber(part.toLong, Type.Int)))

  /** Whether an expression is a calculation made only of written numbers, with a unit in at least one of them. */
  def isMeasured(expr: syntax.Expr): Boolean = expr match
    case syntax.Expr.Measure(_, unit)           => !isOfTime(unit)
    case syntax.Expr.Prefix("-", operand)       => isMeasured(operand)
    case syntax.Expr.Infix(left, symbol, right) =>
      arithmetic.contains(symbol) && (isMeasured(left) && (isMeasured(right) || isWritten(right)) || isWritten(left) && isMeasured(right))
    case _ => false

  /** What `left` should have as its number. Written quantities adapt to the other side, as written numbers do. */
  private def quantityHint(left: syntax.Expr, right: syntax.Expr, hint: Option[Type], scope: Scope): Option[Type] =
    if !isMeasured(left) then None
    else Some(infer(right, None, scope).tpe).filter(tpe => !isMeasured(right) && Quantities.numberIn(tpe) != tpe.known).orElse(hint)

  /** `Duration` or `Period`, if it is one. */
  def timeOf(value: Expr): Option[String] = value.tpe.known match
    case Type.Data(definition, _) if definition.isLibrary && definition.origin == Bodies.time.mkString(".") => Some(definition.name).filter(Set("Duration", "Period"))
    case _                                                                                                 => None

  /** The function for a number times a length of time, as in `2 * 10s`. */
  def timesOf(count: Expr, length: Expr): Option[String] = (count.tpe.known, timeOf(length)) match
    case (Type.Int, Some(name))          => Some(s"_times$name")
    case (Type.Double, Some("Duration")) => Some("_timesPart")
    case _                               => None

  /** `*` or `/` behind a length of time. A `Duration` also takes a `Double`, and `/` another `Duration`. */
  def ofTime(symbol: String, length: Expr, right: syntax.Expr, span: Span, scope: Scope): Expr =
    val value = widened(infer(right, None, scope))
    (value.tpe.known, timeOf(length)) match
      case _ if isUnknown(value)                                                           => Expr.Invalid
      case _ if quantities.canMultiply(symbol, length, value)                              => quantities.multiply(symbol, length, value, span)
      case (Type.Int, _) if methodOf(length.tpe, symbol).isDefined                         => meanings.callMethod(length, symbol, List(value), span)
      case (Type.Double, Some("Duration"))                                                 => meanings.callMethod(length, if symbol == "*" then "_part" else "_divided", List(value), span)
      case _ if symbol == "/" && timeOf(length).contains("Duration") && timeOf(value).contains("Duration") => meanings.callMethod(length, "ratio", List(value), span)
      case _                                                                               => operator(symbol, length, Some(right), span, scope)

  /** Types both sides, or only the left one if it is data or has an extension for the operator, whose methods decide about the right side.
    * With `widens`, a type that only stores numbers becomes the one that it calculates as.
    */
  def operands(symbol: String, left: syntax.Expr, right: syntax.Expr, hint: Option[Type], scope: Scope, widens: Boolean = false): Either[Expr, (Expr, Expr)] =
    def both(values: List[Expr]) = Right((widened(values.head, widens), widened(values.last, widens)))
    if isWritten(left) then both(together(List(left -> scope, right -> scope), hint, widens))
    else
      val leftValue = widened(infer(left, quantityHint(left, right, hint, scope).orElse(hint.filter(_.isNumber)), scope), widens)
      if !isAnyNumber(leftValue.tpe) && (Members.dataOf(leftValue.tpe).isDefined || !meanings.isBuiltIn(symbol, leftValue.tpe) && meanings.hasExtension(leftValue.tpe, symbol)) then Left(leftValue)
      else Right((leftValue, widened(infer(right, Some(leftValue.tpe), scope), widens)))

  def equalOperands(left: syntax.Expr, right: syntax.Expr, scope: Scope): List[Expr] =
    if isWritten(left) then together(List(left -> scope, right -> scope), None)
    else
      val leftValue = infer(left, quantityHint(left, right, None, scope), scope)
      List(leftValue, infer(right, Some(leftValue.tpe), scope))

  def arithmeticOn(op: ArithmeticOp, infix: syntax.Expr.Infix, left: Expr, right: Expr): Expr =
    wrongOperands(infix.operator, left, right, if op.isOnBits then _.isWhole else _.isNumber, sameTypes = !op.isShift, infix.span)
      .getOrElse(Expr.Arithmetic(op, left, right)(infix.span))

  /** Returns the replacement for an operator whose operands are wrong. */
  def wrongOperands(
      operator: String,
      left: Expr,
      right: Expr,
      accepts: Type => Boolean,
      sameTypes: Boolean,
      span: Span
  ): Option[Expr] =
    if isUnknown(left) || isUnknown(right) then Some(Expr.Invalid)
    else
      List(left.tpe, right.tpe).find(tpe => !accepts(tpe) && !isAnyNumber(tpe)) match
        case Some(wrong) => Some(wrongOperand(operator, wrong, span))
        case None if sameTypes && left.tpe.known != right.tpe.known =>
          Some(differentOperands(operator, left.tpe, right.tpe, span))
        case None => None

  /** Whether it is a type parameter of the library that only stands for types of numbers. */
  def isAnyNumber(tpe: Type): Boolean = tpe.known match
    case Type.Param(param) => typer.isLibrary && param.requirement.exists(needed => Set(DataType.Number, DataType.Integer, DataType.Decimal)(needed.definition))
    case _                 => false

  def differentOperands(operator: String, left: Type, right: Type, span: Span): Expr =
    def common = List(left, right).map(_.calculated) match
      case types if types.forall(_.isWhole) => List(Type.ULong, Type.Long).find(types.contains).getOrElse(Type.Int)
      case _                                => Type.Double
    val advice =
      if List(left, right).exists(_.isExact) && List(left, right).exists(_.isDecimal) then s". Convert the ${if left.isExact then right.show else left.show} with '.toDecimal'"
      else if left.isNumeric && right.isNumeric then s". Convert one of them, for example with '.to${common.show}'" else ""
    invalid(s"'$operator' needs the same type on both sides, but has ${left.show} and ${right.show}$advice", span)
