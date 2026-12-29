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
      |  fn isLarge: Bool = total > limit()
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

  private val roads = "roads/lib.jez" -> "import jez.units.*\nunit mile = 1609.344m\nprivate unit step = 2m\nunit march = 1000 step\n"
  testFiles("units from other files", "import jez.units.*\nimport roads.{mile, march as walk}\nfn main(): Unit = { print(2 mile); print((1 walk).to(mile2/mile)); print(1 walk) }")(roads)(
    "3218.688 m", "1.242742384474668 mile2/mile", "2000.0 m"
  )
  testErrors("a private unit", "import jez.units.*\nimport roads.*\nfn main(): Unit = print(2 step + 1 mile)")(roads)("test.jez:3:25: there is no unit 'step'")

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

  testFiles("files can refer to each other in a circle", "fn isEven(n: Int): Bool = if (n == 0) true else isOdd(n - 1)\nfn main(): Unit = print(isEven(7))")(
    "x.jez" -> "fn isOdd(n: Int): Bool = if (n == 0) false else isEven(n - 1)"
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

  testErrors("wrong imports", "import b.c\nimport a.g\nimport a.{p, f}\nimport a.main\nimport a.P.Q\nimport a.b\nimport jez.nothing.*\nimport a.g as _\nfn main(): Unit = ()")(
    "a/x.jez" -> "fn f(): Int = 1\nprivate fn p(): Int = 1\nrecord P(n: Int)\nfn main(): Unit = ()",
    "a/b/x.jez" -> "fn f(): Int = 1"
  )(
    "test.jez:1:1: there is no package 'b'",
    "test.jez:2:10: the package 'a' has no 'g'",
    "test.jez:3:11: 'p' is private in the package 'a'",
    "test.jez:4:10: 'main' can't be imported",
    "test.jez:7:1: there is no package 'jez.nothing'",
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

  testFiles(
    "objects, imports from types and whole packages",
    """import shop.orders
      |import shop.orders as o
      |import shop.orders.Kind.{Large, of as kindOf, usual}
      |import shop.orders.Rates.Rate
      |import jez.math
      |import jez.net.NetProblem.TimedOut
      |
      |trait Named { fn name: String; fn loud: String = name + "!" }
      |
      |object Config extends Named {
      |  vl port = base + 80
      |  private vl base = 8000
      |  vl name: String = "config"
      |  vl (a, b) = (1, "two")
      |  type Text = String
      |  record Item(p: Int, t: Text) { fn twice: Item = Item(p * 2, t) }
      |  enum Level { case Low, High }
      |  object Db { vl url = "db:"; fn full(x: Int): String = "$url$x" }
      |  fn next(n: Int = 1): Int = port + n
      |  fn item: Item = Item(this.port, Db.full(2))
      |}
      |
      |record P(x: Int) {
      |  fn dist: Int = x - P.origin.x
      |  object { vl origin = P(5); vl far = P(origin.x * 10); record Inner(q: Int); fn inner: Inner = Inner(3) }
      |}
      |
      |fn use(c: Config, n: Named): String = c.name + n.loud
      |
      |fn main(): Unit = {
      |  print("${Config.port} ${Config.next()} ${Config.next(5)} ${Config.item} ${Config.item.twice}")
      |  print("$Config ${Config == Config} ${use(Config, Config)} ${Config.a} ${Config.b}")
      |  print("${Config.Item(1, "x")} ${Config.Level.High} ${Config.Db.full(1)} ${Config.Db.url}")
      |  vl level: Config.Level = Config.Level.Low
      |  level match { case Config.Level.Low => print("low"); case High => print("high") }
      |  Config.item match { case Config.Item(p, _) => print(p) }
      |  print("${P(7).dist} ${P.far} ${P.inner} ${P.Inner(1)}")
      |  vl x: orders.Order = orders.sample()
      |  print("$x ${orders.limit} ${o.Kind.Large(4)} ${orders.Order(2, o.Kind.usual)} ${orders.Box[Int](3)}")
      |  vl kinds: List[orders.Kind] = List(Large(1), kindOf(2), usual, orders.Kind.Small)
      |  for (k : kinds) k match { case Large(n) => print("large $n"); case orders.Kind.Small => print("small") }
      |  print("${Rate(1.5)} ${orders.Rates.tax} ${orders.Rates.rate()} ${math.sqrt(16)} $TimedOut")
      |  vl o2 = { vl orders = List(1); orders.size }
      |  print(o2)
      |  vl f = orders.sample
      |  print(f().id)
      |  fn local(): Int = { object L { vl z = 4 }; L.z }
      |  print(local())
      |}""".stripMargin
  )(
    "shop/orders/Order.jez" ->
      """record Order(id: Int, kind: Kind)
      |enum Kind {
      |  case Small
      |  case Large(n: Int)
      |  object { fn of(n: Int): Kind = if (n > 9) Kind.Large(n) else Kind.Small; vl usual = Kind.Large(3) }
      |}
      |record Box[T](x: T)
      |fn sample(): Order = Order(1, Kind.of(3))
      |vl limit = 40
      |object Rates { vl tax = 0.2; record Rate(x: Double); fn rate(): Rate = Rate(tax) }""".stripMargin
  )(
    "8080 8081 8085 Item(8080, db:2) Item(16160, db:2)",
    "Config true configconfig! 1 two",
    "Item(1, x) High db:1 db:",
    "low",
    "8080",
    "2 P(50) Inner(3) Inner(1)",
    "Order(1, Small) 40 Large(4) Order(2, Large(3)) Box(3)",
    "large 1",
    "small",
    "large 3",
    "small",
    "Rate(1.5) 0.2 Rate(0.2) 4.0 TimedOut",
    "1",
    "1",
    "4"
  )

  testErrors(
    "wrong objects and members of types",
    """import a.Color.{Red, Blue, hid}
      |import a
      |import a.b
      |trait T { fn n: Int; fn m(): Int }
      |object O extends T { mt k = 1; vl n = "x"; vl n = 2; fn n2: Int = 1 }
      |object R { vl x = y; vl y = x; record In(z: Int = x); extension (i: Int) { fn d: Int = 1 } }
      |object S { vl v = nope?; }
      |fn main(): Unit = {
      |  print(a.Set1.p)
      |  print(a)
      |  print(a.zzz)
      |  print(b.In)
      |  vl t: a.Nope = 1
      |  O()
      |  O.copy()
      |  O.zz
      |  O.k = 5
      |  print(Red)
      |  R.In(1)
      |}""".stripMargin
  )(
    "a/x.jez" ->
      """enum Color { case Red, Green; object { private fn hid(): Int = 1; fn all(): Int = 2 } }
      |object Set1 { private vl p = 1; vl q = 2 }
      |fn f(): Int = 1""".stripMargin,
    "a/b/y.jez" -> "record In(n: Int)"
  )(
    "test.jez:1:22: 'Color' has no 'Blue'",
    "test.jez:1:28: 'Color' has no 'hid'",
    "test.jez:5:1: 'n' doesn't fit 'T', which has 'fn n: Int'",
    "test.jez:5:1: 'O' has to define 'fn m(): Int'",
    "test.jez:5:22: a value of an object can't change. Use 'vl', and put what changes into a 'Shared'",
    "test.jez:5:44: 'n' is defined twice",
    "test.jez:6:29: the type of 'R.x' depends on itself here. Write it after the name",
    "test.jez:6:51: a type inside 'R' can't use 'x' without the name in front of it",
    "test.jez:6:55: an extension has to stand outside of objects",
    "test.jez:7:19: 'nope' is not defined",
    "test.jez:9:9: 'p' is private",
    "test.jez:10:9: 'a' is the package 'a', so it needs a name after it",
    "test.jez:11:9: the package 'a' has no 'zzz'",
    "test.jez:12:9: 'b.In' is a type. Create a value with parentheses",
    "test.jez:13:9: the package 'a' has no 'Nope'",
    "test.jez:14:3: this is a value, not a function",
    "test.jez:15:3: O has no member 'copy'",
    "test.jez:16:3: O has no member 'zz'",
    "test.jez:17:3: this can't be assigned to"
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
