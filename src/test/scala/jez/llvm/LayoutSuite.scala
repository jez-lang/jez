package jez.llvm

import java.nio.file.Files

import jez.ProgramChecks
import jez.core.{Expr, Function, Layout, Program, Type}

/** How many bytes data takes in arrays and on the heap. */
class LayoutSuite extends ProgramChecks:
  import Type.*

  private def option(name: String, value: Type) = Layout(name, List(List(value), Nil), boxed = false)
  private def plainEnum(name: String, count: Int) = Layout(name, List.fill(count)(Nil), boxed = false)
  private def record(name: String, fields: Type*) = Layout(name, List(fields.toList), boxed = false)

  /** Each layout with its size in place. */
  private val inPlace = List(
    option("String+", Text) -> 8,
    option("String++", Data("String+")) -> 8,
    option("Array+", Array(Int8)) -> 8,
    option("Weak+", Weak("Tree")) -> 8,
    option("Tree+", Data("Tree")) -> 8,
    option("Tree++", Data("Tree+")) -> 8,
    plainEnum("Color", 3) -> 1,
    option("Color+", Data("Color")) -> 1,
    option("Color++", Data("Color+")) -> 1,
    plainEnum("256 cases", 256) -> 1,
    option("256 cases+", Data("256 cases")) -> 2,
    plainEnum("257 cases", 257) -> 2,
    option("257 cases+", Data("257 cases")) -> 2,
    option("Bool+", Bool) -> 2,
    option("Bool++", Data("Bool+")) -> 2,
    option("Short+", Int16) -> 4,
    option("Int+", Int32) -> 8,
    option("Int++", Data("Int+")) -> 8,
    option("Long+", Int64) -> 16,
    record("Color and Byte", Data("Color"), Int8) -> 2,
    record("mixed", Bool, Int64, Bool, Int64) -> 24,
    record("sizes", Int8, Int32, Int16, Int64, Int8) -> 16,
    record("String and Int", Text, Int32) -> 16,
    option("(String, Int)+", Data("String and Int")) -> 16,
    record("Bool and Color", Bool, Data("Color")) -> 2,
    option("(Bool, Color)+", Data("Bool and Color")) -> 2,
    Layout("one with text", List(Nil, List(Int32, Text), Nil, Nil), boxed = false) -> 16,
    Layout("two with fields", List(List(Text), List(Int32)), boxed = false) -> 16,
    record("nothing", Unit) -> 0
  )

  private val tree = Layout("Tree", List(Nil, List(Bool, Data("Tree"), Bool, Data("Tree")), Nil), boxed = true)
  private val observed = Layout("Node", List(List(Bool, Text)), boxed = true, isObserved = true)

  private val layouts = tree :: observed :: inPlace.map(_._1)
  private val program = Program(List(Function("start", Nil, Unit, Expr.UnitConst)), "start", layouts)

  for (layout, size) <- inPlace do
    test(s"${layout.name} takes $size bytes")(assertEquals(Layouts(program, Threads.One).sizeOf(Data(layout.name))._1, size))

  test("boxed data has no gaps") {
    val all = Layouts(program, Threads.One)
    assertEquals(all.boxSize(tree, 1), 32)
    assertEquals(all.boxSize(observed, 0), 32)
  }

  test("LLVM uses the same sizes") {
    val all = Layouts(program, Threads.One)
    val checks = layouts.map(layout => (all.typeName(Data(layout.name)), all.sizeOf(Data(layout.name))._1)) ++
      List((tree, 1), (observed, 0)).map((layout, index) => (all.boxName(layout, index), all.boxSize(layout, index)))
    val folder = Files.createTempDirectory("jez-layouts")
    try
      val lines = checks.zipWithIndex.map { case ((tpe, size), i) =>
        s"  %same$i = icmp eq i64 ptrtoint (ptr getelementptr ($tpe, ptr null, i32 1) to i64), $size\n  %bad$i = select i1 %same$i, i32 ${if i == 0 then "0" else s"%bad${i - 1}"}, i32 ${i + 1}\n"
      }
      val text = s"${all.definitions}\ndefine i32 @main() {\n${lines.mkString}  ret i32 %bad${checks.length - 1}\n}\n"
      val source = Files.writeString(folder.resolve("sizes.ll"), text)
      val program = folder.resolve("sizes")
      val build = ProcessBuilder("clang", "-Wno-override-module", "-o", program.toString, source.toString).redirectErrorStream(true).start()
      val messages = String(build.getInputStream.readAllBytes())
      assertEquals(build.waitFor(), 0, messages)
      val wrong = ProcessBuilder(program.toString).start().waitFor()
      assertEquals(wrong, 0, checks.lift(wrong - 1).toString)
    finally
      Files.list(folder).forEach(Files.delete(_))
      Files.delete(folder)
  }

  testProgram(
    "values that stand for cases keep apart",
    """enum Color { case Red; case Green; case Blue }
      |enum Mix { case A; case Full(s: String, n: Int); case B; case C }
      |enum Tree { case Leaf; case Node(l: Tree, r: Tree); case End }
      |record Inner(c: Color, x: Bool)
      |record Wide(a: Bool, b: Long, c: Bool, d: String+, e: Color+)
      |
      |fn show(m: Mix): String = m match {
      |  case Mix.A => "a"
      |  case Mix.Full(s, n) => "$s$n"
      |  case Mix.B => "b"
      |  case Mix.C => "c"
      |}
      |fn deep(n: Int): String+++ =
      |  if (n == 0) None else if (n == 1) Some(None) else if (n == 2) Some(Some(None)) else Some(Some(Some("x$n")))
      |
      |fn main(): Unit = {
      |  print(Vector(Mix.A, Mix.Full("q", 3), Mix.B, Mix.C).map(show(_)))
      |  print((0 until 4).toVector.map(deep(_)))
      |  vl texts: Vector[String+] = Vector(None, Some("a"), Some(""), None)
      |  print(texts)
      |  print(texts.map(_.getOrElse("none")))
      |  print(texts == Vector(None, Some("a"), Some(""), None))
      |  vl colors: Vector[Color++] = Vector(None, Some(None), Some(Some(Color.Red)), Some(Some(Color.Blue)))
      |  print(colors)
      |  vl trees: Vector[Tree+] = Vector(None, Some(Tree.Leaf), Some(Tree.End), Some(Tree.Node(Tree.End, Tree.Leaf)))
      |  print(trees)
      |  vl flags: Vector[Bool++] = Vector(None, Some(None), Some(Some(false)), Some(Some(true)))
      |  print(flags)
      |  vl inner: Vector[Inner+] = Vector(None, Some(Inner(Color.Blue, true)))
      |  print(inner)
      |  print(Map(Some("a") -> 1, None -> 2))
      |  print(Vector(Wide(true, 1, false, None, Some(Color.Red)), Wide(false, 2, true, Some("t"), None)))
      |}""".stripMargin
  )(
    "Vector(a, q3, b, c)",
    "Vector(None, Some(None), Some(Some(None)), Some(Some(Some(x3))))",
    "Vector(None, Some(a), Some(), None)",
    "Vector(none, a, , none)",
    "true",
    "Vector(None, Some(None), Some(Some(Red)), Some(Some(Blue)))",
    "Vector(None, Some(Leaf), Some(End), Some(Node(End, Leaf)))",
    "Vector(None, Some(None), Some(Some(false)), Some(Some(true)))",
    "Vector(None, Some(Inner(Blue, true)))",
    "Map(Some(a) -> 1, None -> 2)",
    "Vector(Wide(true, 1, false, None, Some(Red)), Wide(false, 2, true, Some(t), None))"
  )
