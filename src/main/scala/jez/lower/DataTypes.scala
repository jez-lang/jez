package jez.lower

import scala.collection.mutable

import jez.core.{Layout, Type}

/** Collects the layouts of a program, and decides which data lives on the heap. */
private final class DataTypes:

  private val cases = mutable.LinkedHashMap.empty[String, List[List[Type]]]
  private val unfinished = mutable.Set.empty[String]

  /** Data in place holds at most this many values, so that passing it around stays cheap. */
  private val mostInPlace = 8

  /** Adds a layout, unless there is one with this name, and returns the name.
    * `fields` can add other layouts, and even refer to this one again.
    */
  def add(name: String, fields: => List[List[Type]]): String =
    if !cases.contains(name) && unfinished.add(name) then
      val found = fields
      cases(name) = found
      unfinished -= name
    name

  def layouts: List[Layout] =
    val boxed = mutable.Set.empty[String]
    val sizes = mutable.Map.empty[String, Int]
    val visiting = mutable.Set.empty[String]

    /** Returns how many values the data takes in place. */
    def visit(name: String): Int = sizes.getOrElseUpdate(name, {
      visiting += name
      val caseSizes = cases(name).map(_.map(size).sum)
      visiting -= name
      val total = caseSizes.maxOption.getOrElse(0) + (if caseSizes.length > 1 then 1 else 0)
      if total > mostInPlace then boxed += name
      if boxed(name) then 1 else total
    })

    def size(tpe: Type): Int = tpe match
      // Data that contains itself needs a box at one place on the way around.
      case Type.Data(name) if visiting(name) =>
        boxed += name
        1
      case Type.Data(name) => visit(name)
      case Type.Unit       => 0
      case _               => 1

    cases.keys.foreach(visit(_): Unit)
    cases.map((name, cases) => Layout(name, cases, boxed(name))).toList
