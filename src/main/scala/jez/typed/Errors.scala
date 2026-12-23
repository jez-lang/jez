package jez.typed

import scala.collection.mutable.ListBuffer

import jez.syntax.{SourceError, Span}

/** Collects the errors of a file. */
private final class Errors:
  private val found = ListBuffer.empty[SourceError]

  def report(message: String, span: Span): Unit = found += SourceError(message, span)

  /** For what the parser accepts but the compiler can't handle yet. */
  def notYet(what: String, span: Span): Unit = report(s"$what can't be compiled yet", span)

  def count: Int = found.length

  /** In the order of the source. */
  def all: List[SourceError] = found.toList.distinct.sortBy(_.span.start)
