package jez.syntax

/** `startsLine` is true when a line break separates the token from the one before it. */
private[syntax] final case class Token(kind: TokenKind, span: Span, startsLine: Boolean)

private[syntax] enum TokenKind:
  case Identifier(name: String)
  case Keyword(text: String)
  case Symbol(text: String)
  case WholeNumber(value: BigInt, hex: Boolean, long: Boolean)
  case DecimalNumber(value: BigDecimal, precision: Option[Precision])

  /** A number with a unit directly behind it, such as `10s`. */
  case Measure(value: BigDecimal, unit: String)

  /** A character in single quotes, as a Unicode code point. */
  case Character(codePoint: Int)
  case Text(parts: List[TextPart])
  case End

  def describe: String = this match
    case Identifier(name) => s"'$name'"
    case Keyword(text)    => s"'$text'"
    case Symbol(text)     => s"'$text'"
    case _: WholeNumber | _: DecimalNumber => "a number"
    case _: Measure       => "a number with a unit"
    case Character(_)     => "a character"
    case Text(_)          => "a string"
    case End              => "the end"

private[syntax] enum TextPart:
  case Characters(value: String)

  /** The tokens of `$name` or `${...}`, closed by an `End`. */
  case Code(tokens: Vector[Token])
