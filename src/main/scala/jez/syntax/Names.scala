package jez.syntax

import jez.syntax.TokenKind.{Identifier, Symbol}

/** A name in the text of a file. `isAnnotation` is set for `@name`. */
final case class NamePlace(name: String, span: Span, isAnnotation: Boolean, afterDot: Boolean)

/** The names in a file, also those of the code in its strings. */
object Names:

  def isKeyword(word: String): Boolean = Lexer.keywords(word)

  /** `start` is as in `Source`. The names are in the order of the text. */
  def in(source: String, start: Int): Vector[NamePlace] =
    val result = Vector.newBuilder[NamePlace]
    def visit(tokens: Vector[Token]): Unit =
      for (token, index) <- tokens.zipWithIndex do
        token.kind match
          case Identifier(name) =>
            val before = if index == 0 then None else Some(tokens(index - 1).kind)
            result += NamePlace(name, token.span, before.contains(Symbol("@")), before.contains(Symbol(".")))
          case TokenKind.Text(parts) => parts.foreach { case TextPart.Code(tokens) => visit(tokens); case _ => () }
          case _                     => ()
    visit(Lexer.tokens(source, start, Recovery(source, start)))
    result.result()

  /** Whether a text is one name, and not a word of the language. */
  def isName(text: String): Boolean = in(text, 0) match
    case Vector(one) => one.span == Span(0, text.length)
    case _           => false
