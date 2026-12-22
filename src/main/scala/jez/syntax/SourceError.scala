package jez.syntax

/** A range of the source text, as character offsets. `end` is exclusive. */
final case class Span(start: Int, end: Int)

/** Finds lines and columns, which both count from 1. */
final class Lines(source: String):
  private val starts: Array[Int] =
    (0 +: source.indices.collect { case i if source(i) == '\n' => i + 1 }).toArray

  def position(offset: Int): (Int, Int) =
    val line = java.util.Arrays.binarySearch(starts, offset) match
      case found if found >= 0 => found
      case missing             => -missing - 2 // the last line that starts before the offset
    (line + 1, offset - starts(line) + 1)

/** Something in a source file that is not valid jez. */
final case class SourceError(message: String, span: Span):

  /** Shows the message with its position and the line it is on. */
  def render(file: String, source: String): String =
    val start = span.start.min(source.length)
    val lineStart = source.lastIndexOf('\n', start - 1) + 1
    val lineEnd = source.indexOf('\n', start) match
      case -1  => source.length
      case end => end
    val (lineNumber, column) = Lines(source).position(start)
    val line = source.substring(lineStart, lineEnd).stripSuffix("\r")
    val padding = line.take(column - 1).map(c => if c == '\t' then '\t' else ' ')
    s"$file:$lineNumber:$column: $message\n$line\n$padding^"

/** Unwinds the lexer or parser to its entry point. */
private[syntax] final class SyntaxFailure(val error: SourceError) extends Exception(error.message, null, false, false)

private[syntax] def fail(message: String, span: Span): Nothing =
  throw SyntaxFailure(SourceError(message, span))

/** For syntax the language document does not cover. The parser rejects it, so
  * that nothing is accepted before it has been decided.
  */
private[syntax] def undecided(what: String, span: Span): Nothing =
  fail(s"$what: not part of jez yet", span)
