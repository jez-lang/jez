package jez

import java.nio.file.Files
import java.util.Comparator
import java.util.concurrent.TimeUnit

import scala.util.{Try, Using}

import jez.lower.BuildMode

/** Builds for debuggers. */
class DebugSuite extends ProgramChecks:

  private val program =
    """|record Point(x: Int, y: Double)
       |enum Shape {
       |  case Circle(center: Point, radius: Double)
       |  case Named(name: String)
       |  case Empty
       |}
       |trait Show { fn show: String }
       |class Counter(mt count: Int) extends Show {
       |  fn show: String = "c$count"
       |  fn find(numbers: Array[Int], index: Int): Int = {
       |    vl inside = index + 1
       |    numbers[inside]
       |  }
       |}
       |fn main(): Unit = {
       |  vl name = "Zoë \"q\""
       |  mt total = 0
       |  vl numbers = Array(1, 2, 3)
       |  vl people = Map("a" -> 1, "b" -> 2)
       |  vl list = List(Point(1, 2.5), Point(3, 4.5))
       |  vl maybe: Int+ = Some(5)
       |  vl none: String+ = None
       |  vl circle = Shape.Circle(Point(1, 2.0), 3.0)
       |  vl empty = Shape.Empty
       |  vl counter = Counter(7)
       |  vl show: Show = counter
       |  vl pairs = Vector((1, "one"), (2, "two"))
       |  vl (first, second) = (10, "ten")
       |  vl unique = Set('x', 'ż')
       |  vl big: Long = 5000000000
       |  vl tiny: Byte = 200
       |  for (n : numbers) {
       |    vl twice = n * 2
       |    total += twice
       |  }
       |  counter.count += total
       |  vl sum = numbers.map { n =>
       |    vl more = n + total
       |    more * 2
       |  }.sum
       |  print("$name $total $sum $people $list $maybe $none $circle $empty ${show.show} $pairs $first $second $unique $big $tiny")
       |  print(counter.find(numbers, 5))
       |}
       |""".stripMargin

  private val lines = program.linesIterator.toList
  private def lineOf(text: String): Int = lines.indexWhere(_.contains(text)) + 1

  test("the same output, and nothing left in memory") {
    val expected = "Zoë \"q\" 12 84 Map(a -> 1, b -> 2) List(Point(1, 2.5), Point(3, 4.5)) Some(5) None Circle(Point(1, 2.0), 3.0) Empty c19 Vector((1, one), (2, two)) 10 ten Set(x, ż) 5000000000 200\n"
    val outcome = run(program, BuildMode.Development, debugs = true)
    assertEquals(outcome, Outcome(1, expected, s"test.jez:${lineOf("numbers[inside]")}:5: there is no element 6, because the size is 3\n13 objects not freed\n"))
    assertEquals(run(program.replace("numbers, 5", "numbers, 1"), BuildMode.Development, debugs = true), Outcome(0, expected + "3\n", ""))
  }

  test("early returns, closures and patterns") {
    val source =
      """|fn half(n: Int): Result[Int, String] = if (n % 2 == 0) Ok(n / 2) else Err("$n is odd")
         |fn quarter(n: Int): Result[Int, String] = {
         |  vl first = half(n)?
         |  vl texts = Array("a", "b")
         |  vl second = half(first)?
         |  Ok(second + texts.size)
         |}
         |fn describe(value: (Int, String)+): String = value match {
         |  case Some((n, text)) => {
         |    vl both = "$n$text"
         |    both + both
         |  }
         |  case None => "nothing"
         |}
         |fn main(): Unit = {
         |  print(quarter(12))
         |  print(quarter(6))
         |  print(describe(Some((2, "x"))) + describe(None))
         |  mt count = 0
         |  vl start = 2
         |  vl add = (n: Int) => { vl sum = n + start; sum }
         |  while (count < 5) count = add(count)
         |  print(count)
         |}
         |""".stripMargin
    assertEquals(run(source, BuildMode.Development, debugs = true), Outcome(0, "Ok(5)\nErr(3 is odd)\n2x2xnothing\n6\n", ""))
  }

  private lazy val hasLldb = !Platform.isWindows && Try(ProcessBuilder("lldb", "--version").redirectErrorStream(true).start().waitFor() == 0).getOrElse(false)

  /** macOS asks for a password before a debugger starts a program, unless the settings for developers say otherwise. */
  private lazy val canStart = hasLldb && (!Platform.isWindows && !Platform.isMac || Platform.isMac && {
    val process = ProcessBuilder("DevToolsSecurity", "-status").redirectErrorStream(true).start()
    String(process.getInputStream.readAllBytes()).contains("enabled")
  })

  private def debugged(commands: String*): String =
    val folder = Files.createTempDirectory("jez-test").toRealPath()
    try
      Files.writeString(folder.resolve("test.jez"), program)
      Compiler(debugs = true).compile("test.jez", program, BuildMode.Development, folder.resolve("program")).left.foreach(fail(_))
      val helper = Files.write(folder.resolve("jez_lldb.py"), getClass.getResourceAsStream("/jez/debugger/jez_lldb.py").readAllBytes())
      val all = s"command script import $helper" +: commands
      val output = folder.resolve("output")
      val process = ProcessBuilder(List("lldb", "-b") ++ all.flatMap(List("-o", _)) ++ List("--", folder.resolve("program").toString)*)
        .directory(folder.toFile).redirectErrorStream(true).redirectOutput(output.toFile).start()
      process.getOutputStream.close()
      if !process.waitFor(2, TimeUnit.MINUTES) then
        process.destroyForcibly(): Unit
        fail(s"lldb didn't end:\n${Files.readString(output)}")
      Files.readString(output)
    finally Using.resource(Files.walk(folder))(_.sorted(Comparator.reverseOrder).forEach(Files.delete(_)))

  private def assertHas(output: String, parts: String*)(using munit.Location): Unit =
    for part <- parts if !output.contains(part) do fail(s"'$part' is not in:\n$output")

  test("a debugger finds lines and functions") {
    assume(hasLldb)
    val line = lineOf("vl inside")
    assertHas(debugged(s"breakpoint set -f test.jez -l $line", "breakpoint set -n main -f test.jez"), s"Counter.find", s"test.jez:$line")
  }

  test("a debugger shows the place where the program stopped, and all variables") {
    assume(canStart)
    val output = debugged("run", "bt", "frame variable", "up", "frame variable")
    assertHas(output,
      s"The program stopped at test.jez:${lineOf("numbers[inside]")}",
      s"at test.jez:${lineOf("counter.find")}",
      "this = Counter(count = 19)", "index = 5", "inside = 6",
      """name = "Zoë \"q\""""", "total = 12", "numbers = Array(1, 2, 3)", """people = Map("a" -> 1, "b" -> 2)""",
      "list = List(Point(1, 2.5), Point(3, 4.5))", "maybe = Some(5)", "none = None", "circle = Circle(Point(1, 2.0), 3.0)", "empty = Empty",
      "show = Counter(count = 19)", """pairs = Vector((1, "one"), (2, "two"))""", "first = 10", """second = "ten"""",
      "unique = Set('x', 'ż')", "big = 5000000000", "tiny = 200", "sum = 84"
    )
  }

  test("a debugger steps from line to line, and shows what a closure uses") {
    assume(canStart)
    val line = lineOf("vl more")
    val output = debugged(s"breakpoint set -f test.jez -l $line", "run", "next", "frame variable")
    assertHas(output, s"test.jez:$line", s"test.jez:${line + 1}", "n = 1", "more = 13")
  }
