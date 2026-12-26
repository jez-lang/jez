package jez.syntax

import scala.collection.mutable.ListBuffer

/** What the parser makes of a file with errors. `broken` are the places of the
  * definitions with errors, whose code can lack something. With `isIncomplete`,
  * whole definitions are missing in the tree.
  */
final case class Recovered(tree: SourceFile, errors: List[SourceError], broken: List[Span], isIncomplete: Boolean)

/** Lets the lexer and the parser go on after an error, for an editor. */
private[syntax] final class Recovery(source: String, start: Int):
  val errors: ListBuffer[SourceError] = ListBuffer.empty
  val broken: ListBuffer[Span] = ListBuffer.empty
  var isIncomplete = false

  /** The place of the last error of the parser. Others at the same place come from that one. */
  var lastError: Int = -1

  /** How far a line is indented before this place. */
  def column(offset: Int): Int = offset - start - source.lastIndexOf('\n', offset - start - 1) - 1
