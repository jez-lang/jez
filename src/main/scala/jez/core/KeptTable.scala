package jez.core

import scala.collection.mutable

/** Where the data of a program lies in memory, which depends on what it is compiled to. */
trait DataPlaces:
  def sizeOf(tpe: Type): Int
  def offsets(layout: Layout, caseIndex: Int): List[Int]

  /** For boxed data. */
  def boxSize(layout: Layout, caseIndex: Int): Int
  def linkOffset(layout: Layout, caseIndex: Int): Int
  def firstNumber(layout: Layout): Int

  /** How data in place says which case it has: "one", "index" or "value", and up to four numbers about that. */
  def choiceIn(layout: Layout): (String, List[Int])
  def arrayNumber(element: Type): Int
  def linkNumber: Int

/** What `keep.c` has to know about the data of a program of `jez repl`, so that it can write the values of the globals
  * into a file, from which the next program reads them. Types, cases and functions have other numbers there, so the
  * file calls them by name.
  */
final class KeptTable(program: Program, session: Session, places: DataPlaces):
  import KeptTable.*

  /** Those of the library are new in each program. */
  val globals: List[Global] = program.globals.filter(global => !global.isOwn && !global.name.startsWith("jez."))

  val numbers: List[Int] =
    val layoutNumbers = program.layouts.map(_.name).zipWithIndex.toMap
    def numberOf(tpe: Type): Int = tpe match
      case Type.Data(name)     => firstLayout + layoutNumbers(name)
      case Type.Array(element) => firstArray + program.arrays.indexOf(element)
      case Type.Text           => text
      case Type.Weak(_)        => link
      case other               => places.sizeOf(other)

    // The start has the position of each part.
    val starts = 5 + program.layouts.length
    val rest = mutable.ArrayBuffer.empty[Int]
    val positions = program.layouts.map { layout =>
      val cases = layout.cases.indices.map { index =>
        val at = starts + rest.length
        val offsets = places.offsets(layout, index)
        rest ++= (if layout.boxed then List(places.boxSize(layout, index), if layout.isObserved then places.linkOffset(layout, index) else 0) else List(0, 0))
        rest += offsets.length
        for (tpe, offset) <- layout.cases(index).zip(offsets) do rest ++= List(numberOf(tpe), offset)
        at
      }
      val at = starts + rest.length
      val flags = (if layout.ending.isDefined || session.refused(layout.name) then isRefused else 0) + (if layout.isGuarded then isGuarded else 0)
      val (choice, numbers) = if layout.boxed then ("one", Nil) else places.choiceIn(layout)
      rest ++= List(if layout.boxed then 1 else 0, flags, if layout.boxed then places.firstNumber(layout) else 0, places.sizeOf(Type.Data(layout.name)), List("one", "index", "value").indexOf(choice))
      rest ++= numbers.padTo(4, 0)
      rest += cases.length
      rest ++= cases
      at
    }
    val arrays = starts + rest.length
    for element <- program.arrays do rest ++= List(numberOf(element), places.arrayNumber(element), places.sizeOf(element))
    val globalsAt = starts + rest.length
    rest += globals.length
    for global <- globals do rest ++= List(numberOf(global.tpe), if session.loaded(global.name) then 1 else if session.code(global.name) then 2 else 0)
    List(program.layouts.length, program.arrays.length, arrays, globalsAt, places.linkNumber) ++ positions ++ rest

  /** A line for each case, type of arrays and global. */
  val names: String =
    val ofCases = program.layouts.flatMap { layout =>
      layout.cases.zipWithIndex.map { (fields, index) =>
        val shown = program.shownCases.getOrElse(layout.name, Nil).lift(index)
        val name = session.cases.get(layout.name).flatMap(_.lift(index)).orElse(shown.map(_._1)).getOrElse(s"$index")
        List(layout.name, name, fields.mkString(" "), shown.fold("")(_._2.mkString(" "))).mkString("\t")
      }
    }
    (ofCases ++ program.arrays.map(element => s"Array of $element") ++ List("Text", "Weak") ++ globals.map(global => s"${global.name}\t${global.tpe}")).map(_.replace('\n', ' ')).mkString("", "\n", "\n\u0000")

private[jez] object KeptTable:
  // How the table writes types. Others take as many bytes as their number says.
  private val text = 16
  private val link = 17
  private val firstLayout = 1000
  private val firstArray = 1000000

  // Flags of layouts.
  private val isRefused = 1
  private val isGuarded = 2
