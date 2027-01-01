package jez

import java.nio.file.{Files, Path}

import jez.llvm.Threads
import jez.repl.{Colors, Computer, History, Input, LineEditor, Session, Terminal}

class ReplSuite extends munit.FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")

  /** What the REPL prints for each of these entries. The programs also report memory that they didn't free. */
  private def results(entries: Seq[String], threads: Threads = Threads.default, options: List[String] = Nil, packages: Packages = Packages.none): List[String] =
    val folder = Files.createTempDirectory("jez-repl-test")
    val output = folder.resolve("output")
    val found = StringBuilder()
    def start(builder: ProcessBuilder): Int =
      val status = builder.redirectErrorStream(true).redirectOutput(output.toFile).start().waitFor()
      found ++= Files.readString(output)
      status
    def add(line: String): Unit = found.append(line).append('\n'): Unit
    val session = Session(Computer(Compiler(checkMemory = true, threads = threads, options = options, verifies = true), folder, start), packages, add, add)
    try
      entries.toList.map { entry =>
        found.clear()
        session.enter(entry)
        found.toString.stripSuffix("\n")
      }
    finally
      Files.list(folder).forEach(Files.delete(_))
      Files.delete(folder)

  private def check(name: String, threads: Threads = Threads.default)(entries: (String, String)*)(using munit.Location): Unit =
    // Without an expected result, the entry only has to run.
    test(name)(assertEquals(results(entries.map(_._1), threads).zip(entries).map((found, entry) => entry._1 -> (if entry._2 == null then null else found)), entries.toList))

  check("results and variables")(
    "1 + 2"             -> "it: Int = 3",
    "it * 10"           -> "it: Int = 30",
    "vl x = 5"          -> "x: Int = 5",
    "vl x = x + 1"      -> "x: Int = 6",
    "(x + 1) * 2"       -> "it: Int = 14",
    "vl (a, b) = (x, \"two\")" -> "a: Int = 6\nb: String = two",
    "print(b)"          -> "two",
    "it"                -> "it: Int = 14",
    "vl o: Int+ = None" -> "o: Int+ = None",
    "vl y = 1; y + a"   -> "y: Int = 1\nit: Int = 7",
    "vl f = (n: Int) => n + x" -> "f: Int => Int",
    "vl x = \"other\""  -> "x: String = other",
    "f(1)"              -> "it: Int = 7",
    "(a); (b)\n(1 + 2) // three" -> "it: Int = 6\nit: String = two\nit: Int = 3",
    "1.5"               -> "it: Double = 1.5",
    "'c'"               -> "it: Char = c",
    "if (f(1) > 3) {\n  \"large\"\n} else {\n  \"small\"\n}" -> "it: String = large"
  )

  check("nothing runs twice")(
    "vl xs = { print(\"once\"); MtVector(1) }" -> "once\nxs: MtVector[Int] = MtVector(1)",
    "xs.add(2)"                                  -> "",
    "xs"                                         -> "it: MtVector[Int] = MtVector(1, 2)",
    "import jez.random.Random"                   -> "",
    "xs.size"                                    -> "it: Int = 2"
  )

  check("variables that change")(
    "mt n = 1"            -> "n: Int = 1",
    "n += 41"             -> "",
    "n"                   -> "it: Int = 42",
    "vl m = n + 1"        -> "m: Int = 43",
    "for (i : 1 to 3) n += i" -> "",
    "n"                   -> "it: Int = 48",
    "fn get(): Int = n"   -> "entry 7:1:17: 'n' is not defined\nfn get(): Int = n\n                ^\n'n' is an 'mt', which a definition can't use. Give it to the function as an argument",
    "mt last: String+ = None" -> "last: String+ = None",
    "last = Some(\"x\")"  -> "",
    "last"                -> "it: String+ = Some(x)"
  )

  check("definitions")(
    "fn twice(n: Int): Int = n * 2"     -> "defined twice",
    "twice(4)"                          -> "it: Int = 8",
    "vl factor = 3"                     -> "factor: Int = 3",
    "fn scaled(n: Int): Int = twice(n) * factor" -> "defined scaled",
    "scaled(1)"                         -> "it: Int = 6",
    "fn twice(n: Int): Int = n + n + 1" -> "defined twice",
    "scaled(1)"                         -> "it: Int = 9",
    "fn twice(n: Int): String = \"\""   -> "this would break 'scaled', so change it in the same entry:\nentry 4:1:26: '*' doesn't work on String\nfn scaled(n: Int): Int = twice(n) * factor\n                         ^",
    "scaled(1)"                         -> "it: Int = 9",
    "record User(name: String)\nvl ann = User(\"Ann\")" -> "ann: User = User(Ann)",
    "vl name = ann.name"                -> "name: String = Ann",
    "record User(name: String, age: Int)" -> "defined User",
    "ann"                               -> "ann is gone, because its type has changed",
    "name"                              -> "it: String = Ann",
    "ann"                               -> "entry 15:1:1: 'ann' is not defined\nann\n^",
    "vl bob = User(\"Bob\", 3)"          -> "bob: User = User(Bob, 3)",
    "record User(name: String)"         -> "defined User",
    "1"                                 -> "it: Int = 1\nbob is gone, because its type has changed",
    "record Pet(name: String)\nvl pets = Vector(Pet(\"Rex\"))" -> "pets: Vector[Pet] = Vector(Pet(Rex))",
    "class Pet"                         -> "defined Pet",
    "pets.size"                         -> "pets is gone, because its type has changed",
    "unit mile = 1609.344m"             -> "defined mile",
    "import jez.units.*\n(3mile).to(m)" -> "it: Converted[Double] = 4828.032 m",
    "object Count { vl all = MtVector[Int]() }" -> "defined Count",
    "Count.all.add(3)"                  -> "",
    "Count.all"                         -> "it: MtVector[Int] = MtVector(3)",
    "object Count { vl all = MtVector(\"x\") }" -> "defined Count",
    "Count.all"                         -> "it: MtVector[String] = MtVector(x)"
  )

  check("mistakes change nothing")(
    "vl xs = MtVector(1)" -> "xs: MtVector[Int] = MtVector(1)",
    "xs.add(2)\nxs[7]"    -> "entry 2:2:1: there is no element 7, because the size is 2\n2 objects not freed\nthe entry ended with the status 1, so nothing has changed",
    "xs"                  -> "it: MtVector[Int] = MtVector(1)",
    "foo + 1"             -> "entry 4:1:1: 'foo' is not defined\nfoo + 1\n^",
    "1 +"                 -> "entry 5:1:4: expected an expression, found the end\n1 +\n   ^",
    "fn main(): Unit = ()" -> "entry 6:1:1: the REPL has no 'main'. Write what it should do without a function around it\nfn main(): Unit = ()\n^",
    "xs"                  -> "it: MtVector[Int] = MtVector(1)"
  )

  private val shared = List(
    "vl fs = MtVector[Int => Int]()" -> "fs: MtVector[Int => Int]",
    "vl x = 10"                      -> "x: Int = 10",
    "fs.add(n => n * x)"             -> "",
    "fs.add(n => n + 1)"             -> "",
    "vl x = 0"                       -> "x: Int = 0",
    "fs.map(f => f(2))"              -> "it: MtVector[Int] = MtVector(20, 3)",
    "trait Shape { fn area: Int }\nrecord Square(side: Int) extends Shape { fn area: Int = side * side }\nrecord Strip(a: Int, b: Int, c: Int, d: Int, e: Int) extends Shape { fn area: Int = a + b + c + d + e }" -> "defined Shape\ndefined Square\ndefined Strip",
    "vl shapes = MtVector[Shape](Square(3))" -> "shapes: MtVector[Shape] = MtVector(Square(3))",
    "shapes.add(Strip(1, 2, 3, 4, 5))" -> "",
    "shapes.map(s => s.area)"        -> "it: MtVector[Int] = MtVector(9, 15)",
    "class Node(vl name: String) {\n  mt next: Node+ = None\n  weak mt parent: Node+ = None\n}" -> "defined Node",
    "vl a = Node(\"a\"); vl b = Node(\"b\"); a.next = Some(b); b.parent = Some(a)" -> null,
    "b.parent.map(n => n.name)"      -> "it: String+ = Some(a)",
    "a.next.exists(n => n == b)"     -> "it: Bool = true",
    "vl known = Set(a)"              -> null,
    "known.contains(a)"              -> "it: Bool = true",
    "known.contains(b)"              -> "it: Bool = false",
    "vl words = Map(\"one\" -> 1, \"two\" -> 2)" -> "words: Map[String, Int] = Map(one -> 1, two -> 2)",
    "words[\"two\"]"                 -> "it: Int = 2",
    "vl lock = Shared(MtVector(1))"  -> null,
    "lock.use(v => v.add(2))"        -> "",
    "lock.use(v => v.size)"          -> "it: Int = 2",
    "Future { lock.use(v => v.size) }.await()" -> "it: Int = 2",
    "enum Color { case Red; case Green(depth: Int); case Blue }" -> "defined Color",
    "vl colors = Vector(Color.Red, Color.Green(5), Color.Blue); vl maybe = Vector(Some(\"x\"), None)" -> "colors: Vector[Color] = Vector(Red, Green(5), Blue)\nmaybe: Vector[String+] = Vector(Some(x), None)",
    "colors"                         -> "it: Vector[Color] = Vector(Red, Green(5), Blue)",
    "maybe"                          -> "it: Vector[String+] = Vector(Some(x), None)",
    "enum Color { case Blue; case Red; case Green(depth: Int); case Black }" -> "defined Color",
    "colors"                         -> "it: Vector[Color] = Vector(Red, Green(5), Blue)",
    "vl work = Future { 3 }"         -> null,
    "vl many = (1 to 100000).toVector.map(n => \"$n\")\nmany[99999]" -> null,
    "many.size"                      -> "it: Int = 100000"
  )

  private def checkShared(found: List[String]): Unit =
    for (found, (entry, expected)) <- found.zip(shared) do
      if expected != null then assertEquals(entry -> found, entry -> expected)
      else assert(!found.contains("freed") && !found.contains("entry "), s"$entry: $found")

  test("all kinds of data")(checkShared(results(shared.map(_._1))))
  test("all kinds of data with threads")(checkShared(results(shared.map(_._1), Threads.Several)))
  test("no mistakes with memory") {
    assume(!Platform.isWindows, "MinGW has no sanitizers")
    checkShared(results(shared.map(_._1), options = List("-fsanitize=address")))
  }

  check("what ends with its entry")(
    "vl work = Future { 3 }; vl three = work.await()" -> null,
    "three" -> "it: Int = 3",
    "work"  -> "entry 3:1:1: 'work' is not defined\nwork\n^"
  )

  check("lines that start with a dot")(
    ".size"                       -> "entry 1:1:1: expected an expression, found '.'\n.size\n^",
    "vl xs = Vector(3, 1, 2)"     -> "xs: Vector[Int] = Vector(3, 1, 2)",
    ".sorted"                     -> "it: Vector[Int] = Vector(1, 2, 3)",
    "  .map(x => {\n    x * 2\n  })" -> "it: Vector[Int] = Vector(2, 4, 6)",
    "vl n = it.size"              -> "n: Int = 3",
    "print(n)"                    -> "3",
    ".toString"                   -> "it: String = 3",
    ".nope"                       -> "entry 8:1:1: String has no member 'nope'\nit.nope\n^",
    "vl o = 1; o + 1; vl p = \"p\"" -> "o: Int = 1\nit: Int = 2\np: String = p",
    ".size"                       -> "it: Int = 1"
  )

  test("random values stay") {
    val List(_, first, second) = results(List("import jez.random.Random", "vl n = Random.int(0 until 1000000000)", "n")): @unchecked
    assertEquals(second.stripPrefix("it: Int = "), first.stripPrefix("n: Int = "))
  }

  test("the page about it") {
    val page = Files.readString(Path.of("docs/src/content/docs/start/repl.md"))
    val blocks = page.split("```text title=\"jez repl\"\n").toList.tail.map(_.split("\n```").head)
    assertEquals(blocks.length, 3)
    for block <- blocks do
      val parts = block.split("(?m)^\\d+> ").toList.tail.map { part =>
        val (more, output) = part.stripSuffix("\n").linesIterator.toList.tail.span(_.startsWith(" | "))
        (part.linesIterator.next() :: more.map(_.drop(3))).mkString("\n") -> output.mkString("\n")
      }
      assertEquals(parts.map(_._1).zip(results(parts.map(_._1))), parts)
  }

  test("the tab key") {
    val folder = Files.createTempDirectory("jez-repl-test")
    val session = Session(Computer(Compiler(), folder, _.start().waitFor()), Packages.none, _ => (), message => fail(message))
    val exports = Map(List("jez", "time") -> List("Duration", "Date"), List("jez", "http") -> List("Server"))
    /** The names for the place of the `|`, without what is there already. */
    def after(text: String): List[String] = session.completed(text.replace("|", ""), text.indexOf('|'), exports) match
      case (known, names) => names.map(_.drop(known))
    try
      for entry <- List("record Order(name: String, count: Int)", "vl orders = Vector(Order(\"tea\", 2))", "mt total = 1", "fn discount(n: Int): Int = n") do session.enter(entry)
      assertEquals(after("ord|"), List("ers"))
      assertEquals(after("tot|"), List("al"))
      assertEquals(after("1 + disc|"), List("ount"))
      assertEquals(after("Ord|"), List("er", "ered"))
      assertEquals(after("orders[0].na|"), List("me"))
      assertEquals(after("orders[0].co| + 1"), List("py", "unt"))
      assertEquals(after("orders.map(one => one.cou|"), List("nt"))
      assertEquals(after("orders.map(one => one.cou|)"), List("nt"))
      assert(after("orders[0].|").contains("count"))
      assertEquals(after("vl first = orders[0]\nfir|"), List("st"))
      assertEquals(after("fn f(order: Order): Int = order.cou|"), List("nt"))
      assertEquals(after("import jez.ti|"), List("me"))
      assertEquals(after("import jez.time.D|"), List("ate", "uration"))
      assertEquals(after("import jez.time.{Date, Du|"), List("ration"))
      assertEquals(after("|"), Nil)
      assertEquals(after("12|"), Nil)
      assertEquals(after("entry|"), Nil)
    finally
      Files.list(folder).forEach(Files.delete(_))
      Files.delete(folder)
  }

  test("names in columns") {
    assertEquals(LineEditor.commonStart(List("toSet", "toVector", "to")), "to")
    assertEquals(LineEditor.commonStart(Nil), "")
    assertEquals(LineEditor.inColumns(List("a", "bb", "c", "d", "e"), 12), List("a   c   e", "bb  d"))
    assertEquals(LineEditor.inColumns(List("longer than this"), 10), List("longer than this"))
  }

  /** What the editor gives for keys, and what it prints. */
  private def typed(keys: String, earlier: List[String] = Nil, hasColors: Boolean = false): (List[Input.Line], String) =
    val bytes = keys.getBytes("UTF-8").iterator.map(_ & 255)
    val terminal = new Terminal:
      def begin() = Some(40)
      def end() = ()
      def read() = bytes.nextOption().getOrElse(-1)
    val history = History()
    earlier.foreach(history.add)
    val editor = LineEditor(terminal, history, hasColors)
    val output = java.io.ByteArrayOutputStream()
    val lines = Console.withOut(output) {
      Iterator.continually(editor.line("> ", (line, at) => (at, List("total", "totals").filter(_.startsWith(line.take(at)))))).takeWhile(_ != Input.Line.End).toList
    }
    lines -> output.toString("UTF-8")

  private def checkTyped(keys: String, expected: String*)(using munit.Location): Unit =
    val earlier = List("vl price = 3", "print(1)", "price * 2", "print(1)", "done")
    assertEquals(typed(keys, earlier)._1, expected.toList.map(line => if line == null then Input.Line.Cancelled else Input.Line.Text(line)))

  test("keys") {
    checkTyped("ab\u001b[Dx\r", "axb")
    checkTyped("one two\u0017three\r", "one three")
    checkTyped("äö\u007fü😀\r", "äü😀")
    checkTyped("x\u0003y\r", null, "y")
    checkTyped("to\t\r", "total")
    checkTyped("\u001b[A\u001b[A\r", "print(1)")
    checkTyped("new\u001b[A\u001b[B\r", "new")
  }

  test("search in the history") {
    checkTyped("\u0012pri\r", "print(1)")
    // The same line doesn't come twice.
    checkTyped("\u0012pri\u0012\r", "price * 2")
    checkTyped("\u0012pri\u0012\u0012\r", "print(1)")
    checkTyped("\u0012price\u0012\r", "vl price = 3")
    // At the oldest one, nothing changes.
    checkTyped("\u0012vl\u0012\r", "vl price = 3")
    checkTyped("\u0012price\u001b[C\u0005 + 1\r", "price * 2 + 1")
    checkTyped("\u0012price\u007f\u007f\u007f\u007f\u007fdo\r", "done")
    checkTyped("mine\u0012price\u0003\r", "mine")
    checkTyped("mine\u0012nothing\r", "mine")
    checkTyped("mine\u0012done\u001b[A\r", "print(1)")
    checkTyped("mine\u0012done\u001b[B\r", "mine")
  }

  test("colors") {
    def shown(code: String) = Colors.highlighted(code, 0, code.length).replaceAll("\u001b\\[0m", ">").replaceAll("\u001b\\[(\\d+)m", "<$1:")
    assertEquals(shown("vl x1 = Order(12.5, \"a\\\"b\", 'c') // vl"), "<35:vl> x1 = <33:Order>(<36:12.5>, <32:\"a\\\"b\">, <32:'c'>) <2:// vl>")
    assertEquals(shown("xs.map(_ + 1).size \"open vl"), "xs.map(_ + <36:1>).size <32:\"open vl>")
    assertEquals(shown("/* vl"), "<2:/* vl>")
    assertEquals(Colors.highlighted("vl x", 1, 4), "\u001b[35ml\u001b[0m x")
    assertEquals(typed("vl\r")._2.count(_ == 'm'), 0)
    assert(typed("vl\r", hasColors = true)._2.contains("\u001b[35mvl\u001b[0m"))
    assert(!Colors.areWanted(Map("NO_COLOR" -> "1")) && !Colors.areWanted(Map("TERM" -> "dumb")) && Colors.areWanted(Map("TERM" -> "xterm")))
  }

  test("the history stays") {
    val folder = Files.createTempDirectory("jez-repl-test")
    val file = folder.resolve("jez").resolve("history")
    try
      val first = History(Some(file))
      for line <- List("1 + 2", "1 + 2", "", " secret", "ä") do first.add(line)
      assertEquals((0 until first.length).map(first(_)).toList, List("1 + 2", " secret", "ä"))
      val second = History(Some(file))
      assertEquals((0 until second.length).map(second(_)).toList, List("1 + 2", "ä"))
      if !Platform.isWindows then assertEquals(java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(file)), "rw-------")
      Files.writeString(file, (1 to 3000).map(n => s"$n\n").mkString)
      assertEquals(History(Some(file))(0), "2001")
      assertEquals(Files.readAllLines(file).size, 1000)
      // A folder is no file, and everything still works.
      val without = History(Some(folder))
      without.add("x")
      assertEquals(without.length, 1)
      assertEquals(History.usual(Map("JEZ_HISTORY" -> "off")), None)
      assertEquals(History.usual(Map("XDG_STATE_HOME" -> "/a")), Some(Path.of("/a/jez/history")))
    finally
      Files.deleteIfExists(file)
      Files.deleteIfExists(file.getParent)
      Files.delete(folder)
  }

  test("entries that go on") {
    for text <- List("1 +", "fn f(): Int = {", "vl x = (1,", "\"\"\"a", "f(", "vl x =") do assert(Session.isIncomplete(text), text)
    for text <- List("1", "", "\"a", "1 )", "fn f(): Int = { 1 }") do assert(!Session.isIncomplete(text), text)
  }
