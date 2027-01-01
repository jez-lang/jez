package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8

import jez.core.{DataPlaces, KeptTable, Layout, Program, Session, Type}

/** Gives `keep.c` the table about the data of a program of `jez repl`. */
private object KeptData:
  def arguments(threads: Threads): String =
    s"ptr @jez_kept_table, ptr @jez_kept_globals, ptr @jez_kept_blanks, ptr @jez_kept_names, ptr ${if threads.isOne then "null" else "@jez_share"}"

  def definitions(program: Program, session: Session, layouts: Layouts): String =
    val places = new DataPlaces:
      def sizeOf(tpe: Type): Int = layouts.sizeOf(tpe)._1
      def offsets(layout: Layout, caseIndex: Int): List[Int] = layouts.offsets(layout, caseIndex)
      def boxSize(layout: Layout, caseIndex: Int): Int = layouts.boxSize(layout, caseIndex)
      def linkOffset(layout: Layout, caseIndex: Int): Int = layouts.linkOffset(layout, caseIndex)
      def firstNumber(layout: Layout): Int = layouts.number(layout, 0)
      def choiceIn(layout: Layout): (String, List[Int]) = layouts.choiceIn(layout)
      def arrayNumber(element: Type): Int = layouts.arrayNumber(element)
      def linkNumber: Int = layouts.linkNumber
    val kept = KeptTable(program, session, places)
    val (table, names) = (kept.numbers, kept.names)
    def pointers(all: List[String]) = s"[${all.length} x ptr] [${all.map(one => s"ptr $one").mkString(", ")}]"
    val inPlace = program.layouts.zipWithIndex.filter(!_._1.boxed)
    val blanks = inPlace.map { (layout, index) =>
      val tpe = Type.Data(layout.name)
      s"@jez_blank.$index = internal constant ${layouts.typeName(tpe)} ${layouts.blank(tpe)}, align 8\n"
    }
    s"""@jez_kept_table = internal constant [${table.length} x i32] [${table.map(number => s"i32 $number").mkString(", ")}]
       |@jez_kept_globals = internal constant ${pointers(kept.globals.map(global => Emitter.global(global.name)))}
       |@jez_kept_blanks = internal constant ${pointers(program.layouts.zipWithIndex.map((layout, index) => if layout.boxed then "null" else s"@jez_blank.$index"))}
       |@jez_kept_names = internal constant [${names.getBytes(UTF_8).length} x i8] c"${Emitter.escaped(names)}"
       |${blanks.mkString}declare void @jez_keep_load(ptr, ptr, ptr, ptr, ptr)
       |declare void @jez_keep_save(i32)
       |declare i64 @jez_keep_identity(ptr)
       |""".stripMargin
