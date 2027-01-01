package jez.syntax

/** A range of the source text, as character offsets. `end` is exclusive. In a
  * program with several files, the offsets go through all of them, as `Sources` says.
  */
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

  /** The offset of the first character in a line. */
  def startOf(line: Int): Int = starts(line - 1)

/** Something in a source file that is not valid jez. */
final case class SourceError(message: String, span: Span):

  /** Shows the message with its position and the line it is on. */
  def render(file: String, source: String): String =
    val (line, column) = Lines(source).position(span.start.min(source.length))
    s"$file:$line:$column: ${shown(source)}"

  /** The message and the line, without the position. */
  def shown(source: String): String =
    val start = span.start.min(source.length)
    val lineStart = source.lastIndexOf('\n', start - 1) + 1
    val lineEnd = source.indexOf('\n', start) match
      case -1  => source.length
      case end => end
    val (_, column) = Lines(source).position(start)
    val line = source.substring(lineStart, lineEnd).stripSuffix("\r")
    val padding = line.take(column - 1).map(c => if c == '\t' then '\t' else ' ')
    s"$message\n$line\n$padding^"

/** A part of a text that the compiler has put together, from the line `first` on. It is what stands from the line `line`
  * on in `text`, which messages call `name`.
  */
final case class Section(first: Int, name: String, text: String, line: Int)

object Section:
  /** From this line on, nobody has written the text. */
  def none(first: Int): Section = Section(first, "", "", 0)

/** A file's text. `start` is the offset of its first character among all files of the program. */
final case class Source(name: String, text: String, start: Int, sections: List[Section] = Nil):
  /** The first offset for the next file. The one in between belongs to the end of this file. */
  def next: Int = start + text.length + 1
  def holds(span: Span): Boolean = start <= span.start && span.start < next

/** The texts of a program, which tell where a span is. They are in the order of their offsets, with the main file first. */
final class Sources(files: List[Source]):
  def all: List[Source] = files

  private val lines = files.map(file => file -> Lines(file.text)).toMap

  /** The name of the file that has `main`. */
  def main: String = files.head.name

  private def fileAt(offset: Int): Source = files.findLast(_.start <= offset).get

  /** Shows a place as `file:line:column`. */
  def place(span: Span): String =
    val (file, line, column) = position(span)
    s"$file:$line:$column"

  /** The file, the line and the column where a span starts. */
  def position(span: Span): (String, Int, Int) =
    val file = fileAt(span.start)
    val (line, column) = lines(file).position(span.start - file.start)
    sectionAt(file, line).fold((file.name, line, column))(section => (section.name, line - section.first + section.line, column))

  private def sectionAt(file: Source, line: Int): Option[Section] = file.sections.findLast(_.first <= line).filter(_.line > 0)

  def render(error: SourceError): String =
    val file = fileAt(error.span.start)
    val shown = error.copy(message = jez.Dependencies.shown(error.message), span = Span(error.span.start - file.start, error.span.end - file.start))
    val (line, _) = lines(file).position(shown.span.start)
    sectionAt(file, line) match
      case None => shown.render(file.name, file.text)
      case Some(section) =>
        // The columns are the same there.
        val start = Lines(section.text).startOf(line - section.first + section.line) + lines(file).position(shown.span.start)._2 - 1
        shown.copy(span = Span(start, start)).render(section.name, section.text)

/** Unwinds the lexer or parser to its entry point. */
private[syntax] final class SyntaxFailure(val error: SourceError) extends Exception(error.message, null, false, false)

private[syntax] def fail(message: String, span: Span): Nothing =
  throw SyntaxFailure(SourceError(message, span))

/** For syntax the language document does not cover. The parser rejects it, so
  * that nothing is accepted before it has been decided.
  */
private[syntax] def undecided(what: String, span: Span): Nothing =
  fail(s"$what: not part of jez yet", span)
