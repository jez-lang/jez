package jez.typed

import scala.collection.mutable.ListBuffer

import jez.syntax.{Lifting, SourceError, Span}

/** Collects the errors of a program. */
private final class Errors:
  private val found = ListBuffer.empty[SourceError]

  def report(message: String, span: Span): Unit = report(SourceError(Lifting.clean(message), span))

  def report(error: SourceError): Unit = found += error

  /** For what the parser accepts but the compiler can't handle yet. */
  def notYet(what: String, span: Span): Unit = report(s"$what can't be compiled yet", span)

  def count: Int = found.length

  /** In the order of the files and their text. */
  def all: List[SourceError] = found.toList.distinct.sortBy(_.span.start)
