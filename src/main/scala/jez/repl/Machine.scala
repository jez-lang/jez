package jez.repl

import jez.Loaded
import jez.typed.Program

/** What runs the entries of a `Session`, and keeps the values between them. */
private[jez] trait Machine:
  /** Finds what is wrong with an entry that only defines something. */
  def check(loaded: Loaded, program: Program): Either[String, Unit]

  /** Compiles and runs an entry. `code` are the hidden values that it can't read, and `saved` those that are kept. It
    * returns what is wrong, or calls `ended`, now or later.
    */
  def run(loaded: Loaded, program: Program, code: Set[String], saved: Set[String])(ended: Machine.Ended => Unit): Either[String, Unit]

  /** Takes the values of the entry that has just ended for the next one, and returns them as `keep.c` writes them. */
  def keep(): Array[Byte]

  /** Forgets all values. */
  def reset(): Unit

private[jez] object Machine:
  /** `cases` are those of `core.Session`, and `notes` the lines that `keep.c` has written, in parts. `hasValues` is false if
    * the program didn't get to its end.
    */
  final case class Ended(cases: Map[String, List[String]], status: Int, notes: List[List[String]], hasValues: Boolean)

  def notesIn(text: String): List[List[String]] = text.linesIterator.map(_.split("\t", -1).toList).toList
