package jez.syntax

/** A range of the source text, as character offsets. `end` is exclusive. */
final case class Span(start: Int, end: Int)

/** The first thing in a source file that is not valid jez. */
final case class SyntaxError(message: String, span: Span):

  /** Shows the message with its position and the line it is on. */
  def render(file: String, source: String): String =
    val start = span.start.min(source.length)
    val lineStart = source.lastIndexOf('\n', start - 1) + 1
    val lineEnd = source.indexOf('\n', start) match
      case -1  => source.length
      case end => end
    val lineNumber = source.take(start).count(_ == '\n') + 1
    val column = start - lineStart
    val line = source.substring(lineStart, lineEnd).stripSuffix("\r")
    val padding = line.take(column).map(c => if c == '\t' then '\t' else ' ')
    s"$file:$lineNumber:${column + 1}: $message\n$line\n$padding^"

/** Unwinds the lexer or parser to its entry point. */
private[syntax] final class SyntaxFailure(val error: SyntaxError) extends Exception(error.message, null, false, false)

private[syntax] def fail(message: String, span: Span): Nothing =
  throw SyntaxFailure(SyntaxError(message, span))

/** For syntax the language document does not cover. The parser rejects it, so
  * that nothing is accepted before it has been decided.
  */
private[syntax] def undecided(what: String, span: Span): Nothing =
  fail(s"$what: not part of jez yet", span)
