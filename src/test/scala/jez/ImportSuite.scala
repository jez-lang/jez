package jez

import java.nio.file.{Files, Path}

import jez.lower.BuildMode

/** Programs with several files. */
class ImportSuite extends ProgramChecks:

  /** The packages that these files make, whose names have their folders in them. */
  private def folders(files: Seq[(String, String)]): Packages = path =>
    files.toList.filter((name, _) => name.split('/').init.toList == path)

  private def testFiles(name: String, main: String)(files: (String, String)*)(expected: String*)(using munit.Location): Unit =
    test(name) {
      for mode <- BuildMode.values do assertEquals(run(main, mode, folders(files)), Outcome(0, lines(expected), ""), mode)
    }

  private def errorsOf(main: String, files: Seq[(String, String)]): String =
    val executable = Files.createTempFile("jez-test", "")
    try Compiler().compile("test.jez", main, BuildMode.Development, executable, folders(files)).left.getOrElse("")
    finally Files.deleteIfExists(executable): Unit

  /** Compares the first line of each error, which has its place and message. */
  private def testErrors(name: String, main: String)(files: (String, String)*)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") {
      assertEquals(errorsOf(main, files).split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
    }

  private val order = "shop/orders/Order.jez" ->
    """record Order(id: Int, total: Double) {
      |  fn isLarge: Boolean = total > limit()
      |}
      |private fn limit(): Double = 100.0
      |enum State { case Open, Closed }
      |trait Priced { fn price: Double; fn twice: Double = price * 2 }
      |class Counter(vl step: Int) { private mt n = 0; vl start = first(); fn next(): Int = { n += step; n } }
      |fn first(): Int = 1
      |fn twice[T](value: T, f: T => T = (x: T) => x): T = f(f(value))
      |""".stripMargin

  testFiles(
    "every kind of definition can be imported",
    """import shop.orders.Order
      |import shop.orders.{State, Priced as HasPrice, Counter, twice}
      |record Book(price: Double) extends HasPrice
      |fn show(state: State): String = state match { case Open => "open"; case State.Closed => "closed" }
      |fn main(): Unit = {
      |  vl order = Order(1, 150.0)
      |  print("$order ${order.isLarge}")
      |  print(show(State.Closed))
      |  vl book: HasPrice = Book(2.5)
      |  print(book.twice)
      |  vl counter = Counter(5)
      |  print(counter.next() + counter.next() + counter.start)
      |  print(twice(3, _ * 2))
      |  order match { case Order(id, _) => print(id) }
      |}""".stripMargin
  )(order)("Order(1, 150.0) true", "closed", "5.0", "16", "12", "1")

  testFiles("a renamed type and function", "import a.{P as Q, f as g}\nfn main(): Unit = { vl q: Q = Q(g()); print(q); q match { case Q(n) => print(n) } }")(
    "a/x.jez" -> "record P(n: Int)\nfn f(): Int = 4"
  )("P(4)", "4")

  testFiles("'*' imports a package from all its files, except for hidden names", "import a.{f as _, *}\nfn f(): Int = 0\nfn main(): Unit = print(f() + g() + h())")(
    "a/x.jez" -> "fn f(): Int = 1\nfn g(): Int = 20",
    "a/y.jez" -> "fn h(): Int = 300"
  )("320")

  testFiles("files of a package see each other, also private definitions", "import a.f\nfn main(): Unit = print(f())")(
    "a/x.jez" -> "fn f(): Int = g(P(1))",
    "a/y.jez" -> "private record P(n: Int)\nprivate fn g(p: P): Int = p.n + 1"
  )("2")

  testFiles("files can refer to each other in a circle", "fn isEven(n: Int): Boolean = if (n == 0) true else isOdd(n - 1)\nfn main(): Unit = print(isEven(7))")(
    "x.jez" -> "fn isOdd(n: Int): Boolean = if (n == 0) false else isEven(n - 1)"
  )("false")

  testFiles("types can refer to each other in a circle", "import a.Node\nimport b.Edge\nfn main(): Unit = print(Node(1, List(Edge(Node(2, List())))))")(
    "a/Node.jez" -> "import b.Edge\nrecord Node(id: Int, edges: List[Edge])",
    "b/Edge.jez" -> "import a.Node\nrecord Edge(to: Node)"
  )("Node(1, List(Edge(Node(2, List()))))")

  testFiles(
    "definitions with the same name stay apart",
    """import a.{f, P as Q}
      |import b.f as g
      |record P(x: Int)
      |fn help(): Int = 1
      |fn main(): Unit = print("${help()} ${f()} ${g()} ${P(1) == P(1)} ${Q("s")} ${List(Q("t"))} ${List(P(3))}")""".stripMargin
  )(
    "a/x.jez" -> "record P(text: String)\nprivate fn help(): Int = 2\nfn f(): Int = help()",
    "b/x.jez" -> "private fn help(): Int = 3\nfn f(): Int = help()"
  )("1 2 3 true P(s) List(P(t)) List(P(3))")

  testFiles("an import comes before the rest of the package, and a name before '*'", "import a.f\nimport b.*\nimport a.h\nfn main(): Unit = print(\"${f()} ${g()} ${h()}\")")(
    "x.jez" -> "fn f(): Int = 1\nfn g(): Int = 1",
    "a/x.jez" -> "fn f(): Int = 2\nfn h(): Int = 2",
    "b/x.jez" -> "fn f(): Int = 3\nfn g(): Int = 3\nfn h(): Int = 3"
  )("2 3 2")

  testFiles("a type can take the name of one in the library", "import a.Set\nfn main(): Unit = print(Set(1))")(
    "a/x.jez" -> "record Set(n: Int)"
  )("Set(1)")

  testFiles("other programs in the folder don't matter", "fn main(): Unit = { vl chain = 1; print(chain) }")(
    "a.jez" -> "fn main(): Unit = print(2)\nfn chain(): Int = 1",
    "b.jez" -> "fn main(): Unit = print(3)\nfn chain(): Int = 2",
    "c.jez" -> "this is not jez",
    "d.jez" -> "fn unused(): Int = \"wrong\""
  )("1")

  test("a program that stops names the right file") {
    val files = folders(List("a/x.jez" -> "\nfn half(n: Int): Int =\n  n / 0"))
    for mode <- BuildMode.values do
      val outcome = run("import a.half\nfn main(): Unit = print(half(2))", mode, files)
      assertEquals(outcome.status, 1)
      assertEquals(outcome.errors.linesIterator.next(), "a/x.jez:3:3: division by zero")
  }

  testErrors("wrong imports", "import b.c\nimport a.g\nimport a.{p, f}\nimport a.main\nimport a.P.Q\nimport a.b\nimport jez.math.*\nimport a.g as _\nfn main(): Unit = ()")(
    "a/x.jez" -> "fn f(): Int = 1\nprivate fn p(): Int = 1\nrecord P(n: Int)\nfn main(): Unit = ()",
    "a/b/x.jez" -> "fn f(): Int = 1"
  )(
    "test.jez:1:1: there is no package 'b'",
    "test.jez:2:10: the package 'a' has no 'g'",
    "test.jez:3:11: 'p' is private in the package 'a'",
    "test.jez:4:10: 'main' can't be imported",
    "test.jez:5:1: an import from 'a.P', which is not a package, can't be compiled yet",
    "test.jez:6:10: an import of the package 'a.b' can't be compiled yet",
    "test.jez:7:1: the package 'jez.math' can't be compiled yet",
    "test.jez:8:10: the package 'a' has no 'g'"
  )

  testErrors("names that are taken", "import a.{f, g as h, P as Int}\nimport b.f as h\nfn f(): Int = 1\nfn main(): Unit = ()")(
    "a/x.jez" -> "fn f(): Int = 1\nfn g(): Int = 1\nrecord P(n: Int)",
    "b/x.jez" -> "fn f(): Int = 1"
  )("test.jez:1:11: 'f' is already defined in this file", "test.jez:1:22: 'Int' is already a type of jez", "test.jez:2:10: 'h' is imported twice")

  testErrors("a name that two files define", "import a.*\nimport b.*\nfn main(): Unit = { f(); vl p: P = 1; List(1) }")(
    "a/x.jez" -> "fn f(): Int = 1\nrecord P(n: Int)\nrecord List(n: Int)",
    "b/x.jez" -> "fn f(): Int = 1\nrecord P(n: Int)\nrecord List(n: Int)"
  )(
    "test.jez:3:21: 'f' is defined in 'a/x.jez' and 'b/x.jez', so it isn't clear which one is meant",
    "test.jez:3:32: 'P' is defined in 'a/x.jez' and 'b/x.jez', so it isn't clear which one is meant",
    "test.jez:3:39: 'List' is defined in 'a/x.jez' and 'b/x.jez', so it isn't clear which one is meant"
  )

  testErrors("an import that two files fit", "import a.f\nfn main(): Unit = f()")("a/x.jez" -> "fn f(): Int = 1", "a/y.jez" -> "fn f(): Int = 1")(
    "test.jez:1:10: 'f' is defined in 'a/x.jez' and 'a/y.jez', so it isn't clear which one is meant"
  )

  testErrors("mistakes in several files", "import a.f\nfn main(): Unit = f(x)")("a/x.jez" -> "\nfn f(n: Int): Int = y")(
    "test.jez:2:21: 'x' is not defined",
    "a/x.jez:2:21: 'y' is not defined"
  )

  testErrors("an imported file with a syntax error", "import a.f\nfn main(): Unit = f()")("a/x.jez" -> "fn f(): Int = )")(
    "a/x.jez:1:15: expected an expression, found ')'"
  )

  testErrors("a missing name that may be in a file with a syntax error", "fn main(): Unit = f()")("x.jez" -> "fn f(): Int = )", "y.jez" -> ")")(
    "test.jez:1:19: 'f' is not defined",
    "x.jez:1:15: expected an expression, found ')'"
  )

  testErrors("what can't be compiled yet is reported once", "import a.limit\nfn main(): Unit = print(limit)")("a/x.jez" -> "vl limit = 1")(
    "a/x.jez:1:1: a value outside a function can't be compiled yet"
  )

  testErrors("a function in place of a type", "import a.f\nfn main(): Unit = { vl x: f = 1 }")("a/x.jez" -> "fn f(): Int = 1")(
    "test.jez:2:27: there is no type 'f'"
  )

  testErrors("a private method of another file", "import a.P\nfn main(): Unit = print(P(1).f())")("a/x.jez" -> "record P(n: Int) { private fn f(): Int = 1 }")(
    "test.jez:2:25: 'f' is private"
  )

  test("packages are the folders below that of the main file") {
    val folder = Files.createTempDirectory("jez-test")
    val main = folder.resolve("main.jez")
    val inside = Files.createDirectories(folder.resolve("shop/orders")).resolve("Order.jez")
    val files: List[Path] = List(main, folder.resolve("other.jez"), inside, folder.resolve("notes.txt"))
    try
      files.foreach(Files.writeString(_, "x"))
      val packages = Packages.around(main)
      assertEquals(packages.files(Nil), List(folder.resolve("other.jez").toString -> "x"))
      assertEquals(packages.files(List("shop")), Nil)
      assertEquals(packages.files(List("shop", "orders")), List(inside.toString -> "x"))
      assertEquals(packages.files(List("missing")), Nil)
    finally
      files.foreach(Files.delete)
      for path <- List("shop/orders", "shop", "") do Files.delete(folder.resolve(path))
  }
