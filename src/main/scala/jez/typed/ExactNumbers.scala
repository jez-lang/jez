package jez.typed

/** Reads a `Decimal` that a program writes as a text. `exact_read` in `exact.c` does the same when the program runs. */
private[typed] object ExactNumbers:

  val digits = 38

  private val form = """([-+]?)(\d*)(?:\.(\d*))?(?:[eE]([-+]?\d+))?""".r

  /** The digits as a whole number, and how many of them stand behind the point. */
  def read(text: String): Either[String, (BigInt, Int)] = text match
    case form(sign, whole, part, power) if whole.nonEmpty || Option(part).exists(_.nonEmpty) =>
      val fraction = Option(part).getOrElse("")
      val size = BigInt(whole + fraction)
      val exponent = Option(power).fold(BigInt(0))(BigInt(_))
      val scale = BigInt(fraction.length) - exponent
      if size == 0 then Right((BigInt(0), scale.max(0).min(digits).toInt))
      else if exponent.abs > text.length + digits then tooLong(text)
      else
        fit(size, scale.toInt).fold(tooLong(text))((size, scale) => Right((if sign == "-" then -size else size, scale)))
    case _ => Left(s"\"$text\" is not a number")

  private def tooLong(text: String) = Left(s"\"$text\" needs more than $digits digits")

  /** Drops zeros that don't fit, and writes out those of an exponent. */
  private def fit(size: BigInt, scale: Int): Option[(BigInt, Int)] =
    if scale < 0 then fit(size * BigInt(10).pow(-scale), 0)
    else if scale <= digits && size < BigInt(10).pow(digits) then Some((size, scale))
    else if scale > 0 && size % 10 == 0 then fit(size / 10, scale - 1)
    else None
