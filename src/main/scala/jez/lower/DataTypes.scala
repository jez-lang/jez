package jez.lower

import scala.collection.mutable

import jez.core.{Layout, Type}

/** Collects the layouts of a program, and decides which data lives on the heap. */
private final class DataTypes:
  import DataTypes.mostInPlace

  private val cases = mutable.LinkedHashMap.empty[String, List[List[Type]]]
  private val unfinished = mutable.Set.empty[String]
  private val shared = mutable.Set.empty[String]
  private val observed = mutable.Set.empty[String]
  private val guarded = mutable.Set.empty[String]
  private val endings = mutable.Map.empty[String, String]
  private val open = mutable.Set.empty[String]

  /** The types of the elements of all arrays. */
  val arrays = mutable.LinkedHashSet.empty[Type]

  /** The same for data whose cases come from all over the program. It counts
    * every slot, because these cases seldom have the same types.
    */
  private val mostInOpen = 4

  /** Adds a layout, unless there is one with this name, and returns the name.
    * `fields` can add other layouts, and even refer to this one again.
    */
  def add(name: String, fields: => List[List[Type]]): String =
    if !cases.contains(name) && unfinished.add(name) then
      val found = fields
      cases(name) = found
      unfinished -= name
    name

  /** Adds data with one case that always lives on the heap, because it can
    * change or because only the same object equals it.
    */
  def addShared(name: String, fields: => List[Type]): String =
    shared += name
    // Data without fields would take no memory, so two objects would be the same one.
    add(name, List(fields match
      case Nil   => List(Type.Unit)
      case found => found
    ))

  /** Lets weak references refer to the data. */
  def observe(name: String): Unit = observed += name
  def isObserved(name: String): Boolean = observed(name)

  /** Makes the program call a function in C just before the data is freed. */
  def end(name: String, function: String): Unit = endings(name) = function

  /** Says that the data has a lock for what it refers to. */
  def guard(name: String): Unit = guarded += name

  /** Adds data that gets its cases one by one, from `addCase`. */
  def addOpen(name: String): String =
    open += name
    add(name, Nil)

  /** Returns the index of the new case. */
  def addCase(name: String, fields: List[Type]): Int =
    cases(name) = cases(name) :+ fields
    cases(name).length - 1

  def countCases(name: String): Int = cases(name).length
  def fieldsOf(name: String, caseIndex: Int): List[Type] = cases(name)(caseIndex)

  def layouts: List[Layout] =
    val boxed = mutable.Set.from(shared)
    val sizes = mutable.Map.empty[String, Int]
    val visiting = mutable.Set.empty[String]

    /** Returns how many values the data takes in place. */
    def visit(name: String): Int =
      if shared(name) then 1
      else
        sizes.getOrElseUpdate(name, {
          visiting += name
          val caseSizes = cases(name).map(_.map(size).sum)
          val largest = if open(name) then slots(cases(name)) else caseSizes.maxOption.getOrElse(0)
          visiting -= name
          val total = largest + (if caseSizes.length > 1 then 1 else 0)
          if total > (if open(name) then mostInOpen else mostInPlace) then boxed += name
          if boxed(name) then 1 else total
        })

    def size(tpe: Type): Int = tpe match
      // Data that contains itself needs a box at one place on the way around.
      case Type.Data(name) if !shared(name) && visiting(name) =>
        boxed += name
        1
      case Type.Data(name) => visit(name)
      case Type.Unit       => 0
      case _               => 1

    /** How many values it takes if cases only share slots of the same type. */
    def slots(cases: List[List[Type]]): Int =
      def slotType(tpe: Type): String = tpe match
        case Type.Data(name) if boxed(name) => "a reference"
        case other                          => other.toString
      val counts = cases.map(_.groupBy(slotType).view.mapValues(_.map(size).sum).toMap)
      counts.flatMap(_.keys).distinct.map(slot => counts.map(_.getOrElse(slot, 0)).max).sum

    cases.keys.foreach(visit(_): Unit)
    cases.map((name, cases) => Layout(name, cases, boxed(name), observed(name), endings.get(name), guarded(name))).toList

private object DataTypes:

  /** Data in place holds at most this many values, so that passing it around stays cheap. */
  val mostInPlace = 8
