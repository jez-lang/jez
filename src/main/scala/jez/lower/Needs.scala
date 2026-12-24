package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.Expr as Core

/** Finds out which globals a function can read, also in the functions that it
  * leads to. A function that looks at every case of a function type or a trait
  * leads only to those cases that exist by then. `choices` holds what such a
  * function does for each case of a layout, and `starts` holds the function that
  * makes the value of each global.
  */
private final class Needs(functions: List[core.Function], choices: Map[String, (String, Seq[Core])], starts: Map[String, String]):
  private val bodies = functions.map(function => function.name -> function.body).toMap

  /** The names of the globals that code can read when it starts with a function, and of all functions that it can call.
    * Function values and traits can come from outside of it, so this looks at all of their cases.
    */
  def usedBy(function: String): (Set[String], collection.Set[String]) =
    val globals = mutable.LinkedHashSet.empty[String]
    val called = mutable.Set(function)
    val waiting = mutable.Queue(function)
    def visit(expr: Core): Unit =
      expr match
        case Core.Call(name, _)   => if called.add(name) then waiting += name
        case Core.Global(name, _) => globals += name
        case _                    => ()
      expr.parts.foreach(visit)
    while waiting.nonEmpty do bodies.get(waiting.dequeue()).foreach(visit)
    (globals.toSet, called)

  /** The names of the globals that must have a value before this one can get its own. */
  def of(global: core.Global): Set[String] =
    val globals = mutable.Set.empty[String]
    val called = mutable.Set.empty[String]
    val made = mutable.Set.empty[(String, Int)]

    /** What to look at once a case of a layout exists. */
    val later = mutable.Map.empty[(String, Int), List[Core]]
    val waiting = mutable.Queue.empty[Core]

    def call(name: String): Unit =
      if called.add(name) then
        choices.get(name) match
          case None => waiting ++= bodies.get(name) // functions in C have no body
          case Some((layout, cases)) =>
            for (choice, index) <- cases.zipWithIndex do
              if made((layout, index)) then waiting += choice
              else later((layout, index)) = choice :: later.getOrElse((layout, index), Nil)

    def visit(expr: Core): Unit =
      expr match
        case Core.Call(name, _) => call(name)
        case Core.Global(name, _) =>
          globals += name
          call(starts(name))
        case Core.Make(layout, index, _) => if made.add((layout, index)) then waiting ++= later.remove((layout, index)).getOrElse(Nil)
        case _ => ()
      expr.parts.foreach(visit)

    call(global.start)
    while waiting.nonEmpty do visit(waiting.dequeue())
    globals.toSet
