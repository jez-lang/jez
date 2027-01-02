package jez.typed

import jez.syntax.{Scale, Span, Units}

/** A unit that a program defines, such as `unit mile = 1609.344m`. */
private[jez] trait ProgramUnit

/** Numbers with a unit. Their types tell what they measure, and the running program only has the numbers. */
object Quantities:

  /** The package with `Quantity`. */
  val path: List[String] = List("jez", "units")

  def isQuantity(definition: DataType): Boolean = definition.isLibrary && definition.name == "Quantity" && definition.origin == path.mkString(".")

  /** The type of what a quantity measures, and that of its number. */
  object Of:
    def unapply(tpe: Type): Option[(Type, Type)] = tpe.known match
      case Type.Data(definition, List(unit, number)) if isQuantity(definition) => Some((unit.known, number.known))
      case _                                                                   => None

  /** The basic unit of a quantity, as it is written. */
  def unitOf(tpe: Type): String = tpe match
    case Of(unit, _) => unit.show
    case _           => ""

  /** The type of the number in a quantity. Other types stay as they are. */
  def numberIn(tpe: Type): Type = tpe match
    case Of(_, number) => number
    case _             => tpe.known

  private[typed] def typeOf(definition: DataType, unit: Type, number: Type, errors: Errors, span: Span): Type = (unit.known, number.known) match
    case (Type.Unknown, _) | (_, Type.Unknown) => Type.Unknown
    case (Type.Measured(Units.time, others), _) if others.isEmpty =>
      errors.report("a length of time is a Duration of 'jez.time'", span)
      Type.Unknown
    case (Type.Measured(Units.nothing, others), _) if others.isEmpty =>
      errors.report("nothing is left of this unit, so the type is that of a number", span)
      Type.Unknown
    case (_, other) if !canHold(other) && !other.isInstanceOf[Type.Param] =>
      errors.report(s"a Quantity has a Double, an Int or a Decimal, not ${other.show}", span)
      Type.Unknown
    case (measured, _) => Type.Data(definition, List(measured, number))

  /** Whether quantities can have numbers of this type. */
  def canHold(tpe: Type): Boolean = tpe.known == Type.Double || tpe.known == Type.Int || tpe.isExact

/** What a field with an annotation for its value has in files. With `@unit("km/h")`, that is only the number, in this unit.
  * The field is a quantity or a `Duration`, or an optional one. With `@text`, a `Decimal` is a text.
  */
private[jez] object FieldInFile:
  import JsonCode.{ifPresent, none, some}
  import Quantities.Of

  private val nowhere = Span(0, 0)

  private def isDuration(tpe: Type): Boolean = tpe.known match
    case Type.Data(definition, Nil) => definition.isLibrary && definition.name == "Duration" && definition.origin == Bodies.time.mkString(".")
    case _                          => false

  /** What a type measures, if a field of it can have `@unit`. */
  def powersOf(tpe: Type): Option[List[Int]] = tpe.known match
    case Type.Data(DataType.Option, List(inner)) if !JsonCode.isOption(inner) => powersOf(inner)
    case Of(Type.Measured(powers, others), _) if others.isEmpty               => Some(powers)
    case other                                                              => Option.when(isDuration(other))(Units.time)

  /** Whether files have something else than the value. */
  def isOther(naming: Naming): Boolean = naming.unit.isDefined || naming.isText

  /** The type of the field in files. */
  def typeOf(naming: Naming, tpe: Type): Type = naming.unit.fold(if naming.isText then textOf(tpe) else tpe) { scale =>
    tpe.known match
      case Type.Data(DataType.Option, List(inner)) => Type.option(typeOf(naming, inner))
      // In another unit, a whole number can have a fraction.
      case Of(_, Type.Int) => if isBasic(scale) then Type.Int else Type.Double
      case Of(_, number)   => number
      case _               => Type.Double
  }

  private def textOf(tpe: Type): Type = tpe.known match
    case Type.Data(DataType.Option, List(_)) => Type.option(Type.String)
    case _                                   => Type.String

  private def isBasic(scale: Scale): Boolean = scale.numerator == scale.denominator

  /** The value for a file. */
  def write(naming: Naming, value: Expr): Expr = naming.unit.fold(if naming.isText then written(value) else value) { scale =>
    value.tpe.known match
      case Type.Data(DataType.Option, List(inner)) => ifPresent(value, inner)(found => some(write(naming, found)))(none(typeOf(naming, inner)))
      case Of(_, _)                                => scaled(numberOf(value), scale, isBack = false)
      case _                                       => scaled(inTime("_secondsOf", value), scale, isBack = false)
  }

  private def written(value: Expr): Expr = value.tpe.known match
    case Type.Data(DataType.Option, List(inner)) => ifPresent(value, inner)(found => some(written(found)))(none(Type.String))
    case _                                       => inCore("_textOfExact", value)

  /** Makes the field of what a file has. The result is an optional, and `failed` stands for a value that doesn't fit. */
  def read(naming: Naming, tpe: Type, found: Expr, failed: Expr => Expr): Expr = tpe.known match
    case _ if !isOther(naming) => some(found)
    case Type.Data(DataType.Option, List(inner)) =>
      ifPresent(found, typeOf(naming, inner))(one => ifPresent(read(naming, inner, one, failed), inner)(value => some(some(value)))(none(tpe)))(some(none(inner)))
    case exact if naming.isText => ifPresent(inCore("_exactOfText", found), exact)(some)(failed(none(tpe)))
    case known =>
      val scale = naming.unit.get
      known match
        case Of(unit, number) =>
          def made(value: Expr) = some(quantity(unit, value))
          if isBasic(scale) then made(found)
          else if number == Type.Double then ifPresent(inUnits("_finiteOf", scaled(found, scale, isBack = true)), number)(made)(failed(none(tpe)))
          else
            val result = if number == Type.Int then inUnits("_wholeOf", scaled(found, scale, isBack = true)) else inUnits("_exactOfFile", found :: textsOf(scale)*)
            ifPresent(result, number)(made)(failed(none(tpe)))
        case _ => ifPresent(inTime("_lengthOf", scaled(found, scale, isBack = true)), known)(some)(failed(none(tpe)))

  /** A number in the basic unit as one in this unit, or the other way round. */
  private def scaled(value: Expr, scale: Scale, isBack: Boolean): Expr =
    if isBasic(scale) then value
    else
      val (size, part) = Units.fraction(scale)
      val (times, by) = if isBack then (size, part) else (part, size)
      if value.tpe.isExact then inUnits("_scaledExact", value, Expr.Text(times.toString), Expr.Text(by.toString))
      else
        val start = if value.tpe.known == Type.Double then value else Expr.Convert(value, Type.Double)(nowhere)
        inUnits("_scaled", start, Expr.DecimalNumber(times.toDouble, Type.Double), Expr.DecimalNumber(by.toDouble, Type.Double))

  private def textsOf(scale: Scale): List[Expr] =
    val (times, by) = Units.fraction(scale)
    List(Expr.Text(times.toString), Expr.Text(by.toString))

  private def definition = Library.standard.requirement(Quantities.path, "Quantity").cases.head
  private def numberOf(value: Expr): Expr = Expr.Field(value, definition, 0, Quantities.numberIn(value.tpe))
  private def quantity(unit: Type, number: Expr): Expr = Expr.Create(definition, List(unit, number.tpe.known), List(Argument(definition.parameters.head, number)))

  /** Reads a text such as `72 km/h`. The result is a `Result`. */
  def parse(data: Type.Data, text: Expr): Expr =
    val Of(unit, number) = data: @unchecked
    call(Quantities.path, s"_parse${number.show}", List(unit), text)

  private def inUnits(name: String, args: Expr*): Expr = call(Quantities.path, name, Nil, args*)
  private def inTime(name: String, args: Expr*): Expr = call(Bodies.time, name, Nil, args*)
  private def inCore(name: String, args: Expr*): Expr = callTo(Library.standard.function(name), Nil, args*)
  private def call(path: List[String], name: String, typeArgs: List[Type], args: Expr*): Expr = callTo(Library.standard.function(path, name), typeArgs, args*)
  private def callTo(function: Signature, typeArgs: List[Type], args: Expr*): Expr =
    Expr.Call(function, typeArgs, None, function.parameters.zip(args).map(Argument(_, _)), isExact = false)(nowhere)

/** What the expressions of a file need for quantities. */
private final class Quantities(bodies: Bodies, typer: Typer):
  import Quantities.Of

  private def definition: DataType = Library.standard.requirement(Quantities.path, "Quantity")

  private def quantity(powers: List[Int], number: Expr): Expr = quantityOf(Type.Measured(powers), number)

  /** What a calculation makes. Time is a `Duration`, and without a unit only the number is left. */
  private def resultOf(unit: Type, number: Expr, span: Span): Expr = unit.known match
    case _ if bodies.isUnknown(number)                    => number
    case Type.Unknown                                     => Expr.Invalid
    case Type.Measured(Units.nothing, others) if others.isEmpty => number
    case Type.Measured(Units.time, others) if others.isEmpty    =>
      ofTime(if number.tpe.isExact then "_ofExactSeconds" else if number.tpe.known == Type.Int then "_ofWholeSeconds" else "_decimalSeconds", number, span)
    case known => quantityOf(known, number)

  /** The result of a function such as `fn product[U, V](a: Quantity[U], b: Quantity[V]): Quantity[U*V]`, whose unit is only known where it is called. */
  def simplified(value: Expr, span: Span): Expr = value.tpe match
    case Of(Type.Measured(Units.nothing | Units.time, others), _) if others.isEmpty =>
      val Of(unit, _) = value.tpe: @unchecked
      resultOf(unit, numberOf(value), span)
    case _ => value

  /** `sqrt(9m2)` and `cbrt(8m3)`. */
  def root(function: Signature, degree: Int, value: Expr, span: Span): Expr =
    val Of(unit, number) = value.tpe: @unchecked
    if number != Type.Double then bodies.invalid(s"'${function.name}' needs a quantity with a Double, not ${value.tpe.show}. Convert it with '.toDouble'", span)
    else
      Type.root(unit, degree) match
        case Some(root) =>
          resultOf(root, Expr.Call(function, List(Type.Double), None, List(Argument(function.parameters.head, numberOf(value))), isExact = false)(span), span)
        case None => bodies.invalid(s"there is no unit whose ${if degree == 2 then "square" else "third power"} is ${unit.show}", span)
  private def quantityOf(unit: Type, number: Expr): Expr =
    val made = definition.cases.head
    Expr.Create(made, List(unit, number.tpe.known), List(Argument(made.parameters.head, number)))

  private def numberOf(value: Expr): Expr = Expr.Field(value, definition.cases.head, 0, Quantities.numberIn(value.tpe))

  def isMeasured(value: Expr): Boolean = Of.unapply(value.tpe).isDefined

  private def isDuration(value: Expr): Boolean = bodies.writtenNumbers.timeOf(value).contains("Duration")

  /** Whether `*` or `/` with these values is about units. */
  def canMultiply(symbol: String, left: Expr, right: Expr): Boolean =
    val number = (value: Expr) => value.tpe.isNumeric || value.tpe.isExact
    val fitting = (value: Expr) => isMeasured(value) || isDuration(value) || number(value)
    def withTime = typer.usesUnits && (isDuration(left) && isDuration(right) && symbol == "*" || number(left) && isDuration(right) && symbol == "/")
    (symbol == "*" || symbol == "/") && fitting(left) && fitting(right) && (isMeasured(left) || isMeasured(right) || withTime)

  // Written ones

  /** `200m`. The number is a `Double` if `hint` has no other one for it. */
  def written(value: BigDecimal, unit: String, hint: Option[Type], span: Span): Expr =
    val scale = Units.read(unit, typer.factor).get
    // Only units of angles have a size that is rounded.
    def isRounded = List(scale.numerator, scale.denominator).exists(_.precision > 30)
    def exactly: Option[BigDecimal] =
      val (whole, rest) = (value * scale.numerator) /% scale.denominator
      if rest.signum == 0 then Some(whole)
      else scala.util.Try(BigDecimal((value * scale.numerator).bigDecimal.divide(scale.denominator.bigDecimal))).toOption
    val number = hint.map(_.known) match
      case Some(Of(_, number))                                              => number
      case Some(plain) if plain.isExact || scale.powers == Units.nothing    => plain
      case _                                                                => Type.Double
    val typed =
      if scale.powers == Units.time then exactly match
        case Some(seconds) => bodies.writtenNumbers.duration(seconds, span)
        case None          => bodies.invalid("a Duration has no parts of a nanosecond", span)
      else if number.isExact then exactly match
        case Some(_) if isRounded            => bodies.invalid(s"'$unit' has no exact size, so it needs a Double", span)
        case Some(found)                     => bodies.writtenNumbers.exactly(found.bigDecimal.toPlainString, span)
        case None                            => bodies.invalid(s"$value$unit has no end in ${Units.show(scale.powers)}, so it can't be a Decimal", span)
      else if number == Type.Int then exactly match
        case Some(found) if found.isValidInt => Expr.WholeNumber(found.toInt, Type.Int)
        case Some(found) if !found.isWhole   => bodies.invalid(s"this is ${found.bigDecimal.stripTrailingZeros.toPlainString} ${Units.show(scale.powers)}, which is not a whole number", span)
        case Some(_)                         => bodies.invalid(s"this doesn't fit in an Int of ${Units.show(scale.powers)}", span)
        case None                            => bodies.invalid(s"this is not a whole number of ${Units.show(scale.powers)}", span)
      else bodies.writtenNumbers.decimal(value * scale.numerator / scale.denominator, Type.Double, span)
    if bodies.isUnknown(typed) || scale.powers == Units.time || scale.powers == Units.nothing then typed else quantity(scale.powers, typed)

  // Calculating

  /** `+` or `-` with a quantity on the left side or on both. */
  def add(symbol: String, left: Expr, right: Expr, span: Span): Expr =
    (left.tpe, right.tpe) match
      case _ if bodies.isUnknown(left) || bodies.isUnknown(right)        => Expr.Invalid
      case (Of(a, first), Of(b, second)) if a == b && first == second     => quantityOf(a, bodies.writtenNumbers.calculated(symbol, numberOf(left), numberOf(right), span))
      case (Of(a, _), Of(b, _)) if a == b                        => mixed(symbol, left, right, span)
      case _ => bodies.invalid(s"'$symbol' needs the same kind of unit on both sides, but has ${left.tpe.show} and ${right.tpe.show}", span)

  def negate(value: Expr, span: Span): Expr =
    val Of(unit, number) = value.tpe: @unchecked
    val negated = if number.isExact then bodies.meanings.callMethod(numberOf(value), Bodies.negation, Nil, span) else Expr.Negate(numberOf(value))(span)
    quantityOf(unit, negated)

  private def mixed(symbol: String, left: Expr, right: Expr, span: Span): Expr =
    val types = List(left, right).map(value => Quantities.numberIn(value.tpe))
    val advice = if types.forall(tpe => tpe.isExact || tpe.holdsWhole) then ".toDecimal" else ".toDouble"
    bodies.invalid(s"'$symbol' needs the same type of number on both sides, but has ${left.tpe.show} and ${right.tpe.show}. Convert one of them, for example with '$advice'", span)

  def multiply(symbol: String, left: Expr, right: Expr, span: Span): Expr =
    val numbers = List(left, right).collect { case value if isMeasured(value) => Quantities.numberIn(value.tpe) }.distinct
    val number = numbers.headOption.getOrElse(Type.Double)
    /** The value as a number of this type. */
    def plain(value: Expr): Option[Expr] =
      if isMeasured(value) then Some(numberOf(value))
      else if isDuration(value) then
        if number.isExact then Some(ofTime("_exactSeconds", value, span)) else Option.when(number == Type.Double)(ofTime("_secondsOf", value, span))
      else if value.tpe.known == number then Some(value)
      else if number.isExact then Option.when(value.tpe.holdsWhole)(bodies.writtenNumbers.toExact(value, span))
      else if number == Type.Double then Option.when(value.tpe.isNumeric)(Expr.Convert(value, Type.Double)(span))
      else None
    def unitOf(value: Expr): Type = value.tpe match
      case Of(unit, _) => unit
      case _           => Type.Measured(if isDuration(value) then Units.time else Units.nothing)
    if bodies.isUnknown(left) || bodies.isUnknown(right) then Expr.Invalid
    else if numbers.length > 1 then mixed(symbol, left, right, span)
    else
      (unitOf(left), unitOf(right), plain(left), plain(right)) match
        case (_, _, None, _) | (_, _, _, None) => mixed(symbol, left, right, span)
        case (a, b, Some(first), Some(second)) =>
          resultOf(Type.product(a, b, if symbol == "*" then 1 else -1), bodies.writtenNumbers.calculated(symbol, first, second, span), span)

  private def ofTime(name: String, value: Expr, span: Span): Expr =
    val function = Library.standard.function(Bodies.time, name)
    Expr.Call(function, Nil, None, List(Argument(function.parameters.head, value)), isExact = false)(span)

  // Converting

  /** The unit in `speed.to(km/h)`, if the argument looks like one. */
  def unitIn(argument: jez.syntax.Expr): Option[String] = argument match
    case jez.syntax.Expr.Name(name) => Option.when(isUnit(name))(name)
    case jez.syntax.Expr.Infix(left, symbol @ ("/" | "*"), jez.syntax.Expr.Name(right)) if isUnit(right) => unitIn(left).map(before => s"$before$symbol$right")
    case _ => None

  private def isUnit(name: String): Boolean = typer.factor(name).isDefined || typer.isOwnUnit(name)

  /** Says which units of the program are in the argument of `to`. */
  def note(argument: jez.syntax.Expr): Unit = argument match
    case jez.syntax.Expr.Name(name)            => typer.noteUnits(name, argument.span.end)
    case jez.syntax.Expr.Infix(left, _, right) => note(left); note(right)
    case _                                     => ()

  def canConvert(value: Expr): Boolean = isMeasured(value) || isDuration(value)

  /** `speed.to(km/h)` or, without the unit in the result, `speed.in(km/h)`. */
  def convert(value: Expr, unit: String, keepsUnit: Boolean, span: Span): Expr =
    // A unit of the program without a size already has an error.
    Units.read(unit, typer.factor).fold(Expr.Invalid)(convertTo(value, unit, _, keepsUnit, span))

  private def convertTo(value: Expr, unit: String, scale: Scale, keepsUnit: Boolean, span: Span): Expr =
    val (measured, number) = value.tpe match
      case Of(found, _) => (found, numberOf(value))
      case _            => (Type.Measured(Units.time), ofTime("_secondsOf", value, span))
    if measured != Type.Measured(scale.powers) then bodies.invalid(s"'$unit' doesn't measure what a ${value.tpe.show} does", span)
    else
      // Whole numbers have no rounding of their own, so 20m/s are exactly 72km/h.
      val (by, times) = Units.fraction(scale)
      val isExact = number.tpe.isExact
      def constant(size: BigInt) = if isExact then bodies.writtenNumbers.exactly(size.toString, span) else Expr.DecimalNumber(size.toDouble, Type.Double)
      val start = if isExact || number.tpe.known == Type.Double then number else Expr.Convert(number, Type.Double)(span)
      val result = List("*" -> times, "/" -> by).filter(_._2 != 1).foldLeft(start) { case (before, (symbol, size)) =>
        bodies.writtenNumbers.calculated(symbol, before, constant(size), span)
      }
      if !keepsUnit then result
      else
        val made = Library.standard.requirement(Quantities.path, "Converted").cases.head
        Expr.Create(made, List(result.tpe.known), made.parameters.zip(List(result, Expr.Text(unit))).map(Argument(_, _)))
