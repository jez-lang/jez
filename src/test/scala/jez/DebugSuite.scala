package jez

import java.nio.file.Files
import java.util.Comparator
import java.util.concurrent.TimeUnit

import scala.language.implicitConversions
import scala.util.{Try, Using}

import jez.lower.BuildMode
import jez.lsp.{Json, Messages}
import jez.lsp.Json.{given, *}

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

  /** Sends these requests to `jez debug --adapter` as an editor does. Each can use the answers so far. */
  private final class Editor(build: DebugAdapter.Wanted => Either[String, DebugAdapter.Ready], debugger: Either[String, List[String]] = DebugAdapter.debugger):
    private val toAdapter = java.io.PipedOutputStream()
    private val fromAdapter = java.io.PipedInputStream(1 << 20)
    private val output = java.io.PipedOutputStream(fromAdapter)
    private val input = java.io.PipedInputStream(toAdapter, 1 << 16)
    private val thread = Thread { () =>
      DebugAdapter(input, output, build).run(debugger)
      output.close()
    }
    thread.start()
    private val messages = java.util.concurrent.LinkedBlockingQueue[Option[Json]]()
    private val reader = Thread { () =>
      var message = Messages.read(fromAdapter)
      while message.isDefined do
        messages.put(message)
        message = Messages.read(fromAdapter)
      messages.put(None)
    }
    reader.start()
    private var number = 0
    val shown = StringBuilder()

    def send(command: String, arguments: (String, Json)*): Int =
      number += 1
      Messages.write(toAdapter, obj("seq" -> number, "type" -> "request", "command" -> command, "arguments" -> obj(arguments*)))
      number

    def until(what: String)(is: Json => Boolean): Json =
      Option(messages.poll(1, TimeUnit.MINUTES)).flatten match
        case None => fail(s"no $what after:\n$shown")
        case Some(message) =>
          if message("event").text.contains("output") then shown ++= message("body")("output").text.getOrElse("")
          if is(message) then message else until(what)(is)
    def event(name: String): Json = until(name)(_("event").text.contains(name))
    def ask(command: String, arguments: (String, Json)*): Json =
      val sent = send(command, arguments*)
      until(s"answer to $command")(_("request_seq").int.contains(sent))

    def end(): Unit =
      toAdapter.close()
      thread.join(20000)
      assert(!thread.isAlive, "the adapter goes on")

  private val begin = List[(String, Json)]("adapterID" -> "jez", "pathFormat" -> "path", "linesStartAt1" -> true, "columnsStartAt1" -> true)

  test("an editor hears why a program can't start") {
    val without = Editor(_ => fail("nothing to build"), Left("there is no lldb-dap"))
    val refused = without.ask("initialize", begin*)
    assertEquals((refused("success"), refused("message").text), (Json.Bool(false), Some("there is no lldb-dap")))
    without.end()
    assume(hasAdapter)
    val editor = Editor(_ => Left("test.jez:1:2: wrong\n  x\n"))
    editor.ask("initialize", begin*)
    val answer = editor.ask("launch", "program" -> "test.jez")
    assertEquals((answer("success"), answer("message").text, editor.shown.result()), (Json.Bool(false), Some("test.jez:1:2: wrong"), "test.jez:1:2: wrong\n  x\n"))
    editor.event("terminated"): Unit
    editor.end()
  }

  test("an editor debugs a program, and a test") {
    assume(hasAdapter && canStart)
    val folder = Files.createTempDirectory("jez-test").toRealPath()
    val withTest = s"$program@test\nfn finds(): Unit = check(Counter(1).find(Array(1, 2), 0) == 2)\n"
    val file = Files.writeString(folder.resolve("test.jez"), withTest)
    def build(wanted: DebugAdapter.Wanted): Either[String, DebugAdapter.Ready] =
      val executable = folder.resolve("program")
      val compiler = Compiler(debugs = true)
      val made = wanted.test match
        case None    => compiler.compile(file.toString, withTest, BuildMode.Development, executable).map(_ => Nil)
        case Some(_) => compiler.compileTests(Loader.load(file.toString, withTest, Packages.none, Nil), executable).map(_ => List("0"))
      made.map(DebugAdapter.Ready(executable, _, folder, Debugger.helper(folder)))
    val line = lineOf("numbers[inside]")
    try
      for (test, inside) <- List(None -> "6", Some("finds") -> "1") do
        val editor = Editor(build)
        editor.ask("initialize", begin*)
        editor.send("launch", (("program" -> Json.Text(file.toString)) :: test.map(name => "test" -> Json.Text(name)).toList)*)
        editor.event("initialized")
        editor.ask("setBreakpoints", "source" -> obj("path" -> file.toString), "breakpoints" -> Json.of(List(obj("line" -> line))))
        editor.send("configurationDone")
        val stopped = editor.event("stopped")("body")
        val frame = editor.ask("stackTrace", "threadId" -> stopped("threadId"))("body")("stackFrames").items.head
        assertEquals((frame("name").text.map(_.stripPrefix("jez.")), frame("line").int), (Some("Counter.find"), Some(line)))
        val scope = editor.ask("scopes", "frameId" -> frame("id"))("body")("scopes").items.head
        val variables = editor.ask("variables", "variablesReference" -> scope("variablesReference"))("body")("variables").items
        assertEquals(variables.find(_("name").text.contains("inside")).flatMap(_("value").text), Some(inside))
        editor.ask("disconnect", "terminateDebuggee" -> true)
        editor.end()
    finally Using.resource(Files.walk(folder))(_.sorted(Comparator.reverseOrder).forEach(Files.delete(_)))
  }

  private lazy val hasAdapter = !Platform.isWindows && DebugAdapter.debugger.isRight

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
