package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable

import jez.core.{Program, Session, Type}

/** What `keep.c` has to know about the data of a program of `jez repl`, so that it can write the values of the globals
  * into a file, from which the next program reads them. Types, cases and functions have other numbers there, so the
  * file calls them by name.
  */
private object KeptData:
  def arguments(threads: Threads): String =
    s"ptr @jez_kept_table, ptr @jez_kept_globals, ptr @jez_kept_blanks, ptr @jez_kept_names, ptr ${if threads.isOne then "null" else "@jez_share"}"

  // How the table writes types. Others take as many bytes as their number says.
  private val text = 16
  private val link = 17
  private val firstLayout = 1000
  private val firstArray = 1000000

  // Flags of layouts.
  private val isRefused = 1
  private val isGuarded = 2

  def definitions(program: Program, session: Session, layouts: Layouts): String =
    val layoutNumbers = program.layouts.map(_.name).zipWithIndex.toMap
    def numberOf(tpe: Type): Int = tpe match
      case Type.Data(name)     => firstLayout + layoutNumbers(name)
      case Type.Array(element) => firstArray + program.arrays.indexOf(element)
      case Type.Text           => text
      case Type.Weak(_)        => link
      case other               => layouts.sizeOf(other)._1

    // The start has the position of each part.
    val starts = 5 + program.layouts.length
    val rest = mutable.ArrayBuffer.empty[Int]
    val positions = program.layouts.map { layout =>
      val cases = layout.cases.indices.map { index =>
        val at = starts + rest.length
        val offsets = layouts.offsets(layout, index)
        rest ++= (if layout.boxed then List(layouts.boxSize(layout, index), if layout.isObserved then layouts.linkOffset(layout, index) else 0) else List(0, 0))
        rest += offsets.length
        for (tpe, offset) <- layout.cases(index).zip(offsets) do rest ++= List(numberOf(tpe), offset)
        at
      }
      val at = starts + rest.length
      val flags = (if layout.ending.isDefined || session.refused(layout.name) then isRefused else 0) + (if layout.isGuarded then isGuarded else 0)
      val (choice, numbers) = if layout.boxed then ("one", Nil) else layouts.choiceIn(layout)
      rest ++= List(if layout.boxed then 1 else 0, flags, if layout.boxed then layouts.number(layout, 0) else 0, layouts.sizeOf(Type.Data(layout.name))._1, List("one", "index", "value").indexOf(choice))
      rest ++= numbers.padTo(4, 0)
      rest += cases.length
      rest ++= cases
      at
    }
    val arrays = starts + rest.length
    for element <- program.arrays do rest ++= List(numberOf(element), layouts.arrayNumber(element), layouts.sizeOf(element)._1)
    val globals = starts + rest.length
    // Those of the library are new in each program.
    val kept = program.globals.filter(global => !global.isOwn && !global.name.startsWith("jez."))
    rest += kept.length
    for global <- kept do rest ++= List(numberOf(global.tpe), if session.loaded(global.name) then 1 else if session.code(global.name) then 2 else 0)
    val table = List(program.layouts.length, program.arrays.length, arrays, globals, layouts.linkNumber) ++ positions ++ rest

    val ofCases = program.layouts.flatMap { layout =>
      layout.cases.zipWithIndex.map { (fields, index) =>
        val shown = program.shownCases.getOrElse(layout.name, Nil).lift(index)
        val name = session.cases.get(layout.name).flatMap(_.lift(index)).orElse(shown.map(_._1)).getOrElse(s"$index")
        List(layout.name, name, fields.mkString(" "), shown.fold("")(_._2.mkString(" "))).mkString("\t")
      }
    }
    val names = (ofCases ++ program.arrays.map(element => s"Array of $element") ++ List("Text", "Weak") ++ kept.map(global => s"${global.name}\t${global.tpe}")).map(_.replace('\n', ' ')).mkString("", "\n", "\n\u0000")

    def pointers(all: List[String]) = s"[${all.length} x ptr] [${all.map(one => s"ptr $one").mkString(", ")}]"
    val inPlace = program.layouts.zipWithIndex.filter(!_._1.boxed)
    val blanks = inPlace.map { (layout, index) =>
      val tpe = Type.Data(layout.name)
      s"@jez_blank.$index = internal constant ${layouts.typeName(tpe)} ${layouts.blank(tpe)}, align 8\n"
    }
    s"""@jez_kept_table = internal constant [${table.length} x i32] [${table.map(number => s"i32 $number").mkString(", ")}]
       |@jez_kept_globals = internal constant ${pointers(kept.map(global => Emitter.global(global.name)))}
       |@jez_kept_blanks = internal constant ${pointers(program.layouts.zipWithIndex.map((layout, index) => if layout.boxed then "null" else s"@jez_blank.$index"))}
       |@jez_kept_names = internal constant [${names.getBytes(UTF_8).length} x i8] c"${Emitter.escaped(names)}"
       |${blanks.mkString}declare void @jez_keep_load(ptr, ptr, ptr, ptr, ptr)
       |declare void @jez_keep_save(i32)
       |declare i64 @jez_keep_identity(ptr)
       |""".stripMargin
