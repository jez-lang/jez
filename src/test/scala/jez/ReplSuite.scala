package jez

import java.nio.file.{Files, Path}

import jez.llvm.Threads
import jez.repl.Session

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
    val session = Session(Compiler(checkMemory = true, threads = threads, options = options, verifies = true), packages, folder, add, add, start)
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

  test("random values stay") {
    val List(_, first, second) = results(List("import jez.random.Random", "vl n = Random.int(0 until 1000000000)", "n")): @unchecked
    assertEquals(second.stripPrefix("it: Int = "), first.stripPrefix("n: Int = "))
  }

  test("the page about it") {
    val page = Files.readString(Path.of("docs/src/content/docs/start/repl.md"))
    val blocks = page.split("```text title=\"jez repl\"\n").toList.tail.map(_.split("\n```").head)
    assertEquals(blocks.length, 2)
    for block <- blocks do
      val parts = block.split("(?m)^\\d+> ").toList.tail.map { part =>
        val (more, output) = part.stripSuffix("\n").linesIterator.toList.tail.span(_.startsWith(" | "))
        (part.linesIterator.next() :: more.map(_.drop(3))).mkString("\n") -> output.mkString("\n")
      }
      assertEquals(parts.map(_._1).zip(results(parts.map(_._1))), parts)
  }

  test("entries that go on") {
    for text <- List("1 +", "fn f(): Int = {", "vl x = (1,", "\"\"\"a", "f(", "vl x =") do assert(Session.isIncomplete(text), text)
    for text <- List("1", "", "\"a", "1 )", "fn f(): Int = { 1 }") do assert(!Session.isIncomplete(text), text)
  }
