package jez

import java.nio.file.Files

import jez.lower.BuildMode

class ExtensionSuite extends ProgramChecks:

  private def folders(files: Seq[(String, String)]): Packages = path =>
    files.toList.filter((name, _) => name.split('/').init.toList == path)

  private def testFiles(name: String, main: String)(files: (String, String)*)(expected: String*)(using munit.Location): Unit =
    test(name) {
      for mode <- BuildMode.values do assertEquals(run(main, mode, folders(files)), Outcome(0, lines(expected), ""), mode)
    }

  /** Compares the first line of each error, which has its place and message. */
  private def testErrors(name: String, main: String, files: (String, String)*)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") {
      val executable = Files.createTempFile("jez-test", "")
      try
        val errors = Compiler().compile("test.jez", main, BuildMode.Development, executable, folders(files)).left.getOrElse("")
        assertEquals(errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
      finally Files.deleteIfExists(executable): Unit
    }

  // Methods

  testProgram(
    "methods for basic types",
    """extension (s: String) {
      |  fn shout(times: Int = 1): String = { mt r = s; for (i : 0 until times) r += "!"; r }
      |  fn first: Char = s[0]
      |  fn loud: String = s.shout(2)
      |}
      |extension (n: Int) { fn squared: Int = n * n; infix fn plus(other: Int): Int = n + other }
      |extension (x: Double) { fn half: Double = x / 2 }
      |extension (b: Bool) { fn toInt: Int = if (b) 1 else 0 }
      |extension (c: Char) { fn twice: String = "$c$c" }
      |fn main(): Unit = {
      |  print("hey".shout())
      |  print("hey".shout(times = 3))
      |  print("${"hey".first} ${"hey".loud} ${"hey".size}")
      |  print(5.squared + (2 plus 3))
      |  print(3.0.half)
      |  print(true.toInt)
      |  print('x'.twice)
      |  print(List("a", "b").map(_.shout()))
      |  vl f: Int => String = "f".shout
      |  print(f(2))
      |}""".stripMargin
  )("hey!", "hey!!!", "h hey!! 3", "30", "1.5", "1", "xx", "List(a!, b!)", "f!!")

  testProgram(
    "steps for one value",
    """import jez.json.*
      |record User(name: String, age: Int)
      |class Log { mt lines = 0; fn tap(text: String): Unit = { lines += 1; print("own $text") } }
      |record Water(tap: Int) { fn pipe: String = "pipe of $tap" }
      |extension (n: Int) { fn tap(f: Int => Unit): Int = { f(-n); n } }
      |fn double(x: Int): Int = x * 2
      |fn add(x: Int, y: Int): Int = x + y
      |fn pipe(x: Int): Int = x + 100
      |fn parse(s: String): Result[Int, String] = s.toInt.toResult("'$s' is no number")
      |fn half(n: Int): Result[Int, String] = if (n % 2 == 0) Ok(n / 2) else Err("$n is odd")
      |fn run(s: String): Result[String, String] = Ok(s.trim.pipe(parse)?.pipe(half)?.pipe(n => "half is $n"))
      |fn main(): Unit = {
      |  print(5.pipe(double).pipe(add(_, 3)).pipe(x => "got $x"))
      |  print(User("ann", 3).tap(u => print(u.age)).tap(print(_)).pipe(name.toUpperCase))
      |  print(run(" 42 ")); print(run("7")); print(run("x"))
      |  print("a".tap(s => print(s)).size)
      |  print(List(1, 2).pipe(xs => xs + xs).tap(xs => print(xs.size)).sum)
      |  print(Some(3).pipe(o => o.getOrElse(0)) + None.pipe((o: Int+) => o.getOrElse(1)))
      |  print((1, "b").pipe((n, s) => "$s$n"))
      |  print(3.tap(n => print(n)))
      |  Log().tap("text")
      |  print(Water(2).pipe)
      |  print(Water(2).tap)
      |  print(List(1, 2).map(pipe))
      |  print(Json.parse("{\"tap\": 1}").pipe(r => r.isOk))
      |}""".stripMargin
  )("got 13", "3", "User(ann, 3)", "ANN", "Ok(half is 21)", "Err(7 is odd)", "Err('x' is no number)", "a", "1", "4", "6", "4", "b1", "-3", "3", "own text", "pipe of 2", "2", "List(101, 102)", "true")

  testProgram(
    "methods for types with parameters",
    """extension [T](xs: List[T]) {
      |  fn second: T+ = if (xs.size > 1) Some(xs[1:].head) else None
      |  fn pairWith[U](value: U): List[(T, U)] = xs.map(x => (x, value))
      |}
      |extension (xs: List[Int]) { fn total: Int = xs.sum }
      |extension (xs: List[String]) { fn total: String = xs.join("+") }
      |extension [K, V](m: Map[K, V]) { fn tenfold: Int = m.size * 10 }
      |extension [A, B](f: A => B) { fn then[C](g: B => C): A => C = x => g(f(x)) }
      |extension [T](value: T+) { fn orStop(other: T): T = value.getOrElse(other) }
      |extension [A, B](pair: (A, B)) { fn swap: (B, A) = (pair[1], pair[0]) }
      |extension [T: Ordered](x: T) { fn atLeast(low: T): T = if (x < low) low else x }
      |extension [T](x: T) { fn also(f: T => Unit): T = { f(x); x } }
      |fn main(): Unit = {
      |  print(List(1, 2, 3).second)
      |  print(List[Int]().second)
      |  print(List(1, 2).pairWith("a"))
      |  print(List(1, 2).pairWith[Double](1))
      |  print("${List(1, 2).total} ${List("a", "b").total}")
      |  print(Map(1 -> "a").tenfold)
      |  vl f = (x: Int) => x + 1
      |  print(f.then(x => "<$x>")(4))
      |  print(None.orStop(3) + Some(4).orStop(0))
      |  print((1, "a").swap)
      |  print("${3.atLeast(5)} ${"b".atLeast("a")}")
      |  print(7.also(x => print("saw $x")))
      |}""".stripMargin
  )("Some(2)", "None", "List((1, a), (2, a))", "List((1, 1.0), (2, 1.0))", "3 a+b", "10", "<5>", "7", "(a, 1)", "5 b", "saw 7", "7")

  testProgram(
    "methods for the program's own types",
    """trait Shape { fn area: Double; fn name: String = "shape" }
      |record Circle(r: Double) extends Shape { fn area: Double = r * r * 3 }
      |record Square(side: Double) extends Shape { fn area: Double = side * side }
      |extension (s: Shape) { fn twice: Double = s.area * 2; fn label: String = "${s.name} ${s.twice}" }
      |extension (s: Square) { fn label: String = "square ${s.side}" }
      |class Counter(vl step: Int) { mt n = 0 }
      |extension (c: Counter) { fn bump(): Unit = c.n += c.step }
      |record Box[T](value: T)
      |extension [T](b: Box[T]) { fn map[U](f: T => U): Box[U] = Box(f(b.value)) }
      |fn show[T: Shape](x: T): String = x.label
      |fn main(): Unit = {
      |  print(Circle(1.0).label)
      |  print(Square(2.0).label)
      |  vl s: Shape = Square(2.0)
      |  print(s.label)
      |  print(show(Square(3.0)))
      |  vl c = Counter(4)
      |  c.bump()
      |  c.bump()
      |  print(c.n)
      |  print(Box(3.0).map(_ * 1.5))
      |}""".stripMargin
  )("shape 6.0", "square 2.0", "shape 8.0", "shape 18.0", "8", "Box(4.5)")

  testProgram(
    "operators",
    """record V(x: Int, y: Int)
      |extension (v: V) {
      |  fn +(o: V): V = V(v.x + o.x, v.y + o.y)
      |  fn *(n: Int): V = V(v.x * n, v.y * n)
      |  fn -(): V = v * (0 - 1)
      |  fn <(o: V): Bool = v.x < o.x
      |  fn [](i: Int): Int = if (i == 0) v.x else v.y
      |}
      |extension (s: String) { fn *(n: Int): String = { mt r = ""; for (i : 0 until n) r += s; r } }
      |class Grid(vl cells: Array[Int])
      |extension (g: Grid) { fn [](i: Int): Int = g.cells[i]; fn []=(i: Int, n: Int): Unit = g.cells[i] = n }
      |fn main(): Unit = {
      |  mt v = V(1, 2) + V(3, 4)
      |  v += V(1, 1)
      |  print("$v ${-v} ${v[1]} ${v < V(9, 0)}")
      |  print("ab" * 3)
      |  vl g = Grid(Array(1, 2))
      |  g[1] = 5
      |  g[1] += 2
      |  print(g[1])
      |}""".stripMargin
  )("V(5, 7) V(-5, -7) 7 true", "ababab", "7")

  // Traits

  testProgram(
    "a trait for a type",
    """record Version(major: Int, minor: Int)
      |extension (v: Version) extends Ordered[Version] {
      |  fn compare(other: Version): Int = if (v.major != other.major) v.major - other.major else v.minor - other.minor
      |  fn next: Version = v.copy(minor = v.step + v.minor)
      |  private fn step: Int = 1
      |}
      |trait Named { fn name: String; fn hello: String = "hello $name" }
      |record User(name: String)
      |extension (u: User) extends Named {}
      |enum Color { case Red, Blue }
      |extension (c: Color) extends Named {
      |  fn name: String = c match { case Color.Red => "red"; case Color.Blue => "blue" }
      |  override fn hello: String = "hi ${c.name}"
      |}
      |record Box[A](value: A)
      |trait Holder[out T] { fn content: T }
      |extension [T](b: Box[T]) extends Holder[T], Named { fn content: T = b.value; fn name: String = "box of ${b.value}" }
      |fn read[T](h: Holder[T]): T = h.content
      |fn main(): Unit = {
      |  print(List(Version(2, 0), Version(1, 5), Version(1, 2)).sorted)
      |  print("${Version(1, 2) < Version(1, 3)} ${Version(1, 2).next}")
      |  print(SortedSet(Version(2, 0), Version(1, 0)))
      |  vl all: List[Named] = List(User("Ann"), Color.Blue, Box(3))
      |  for (n : all) print(n.hello)
      |  print(read(Box(4)) + 1)
      |}""".stripMargin
  )(
    "List(Version(1, 2), Version(1, 5), Version(2, 0))", "true Version(1, 3)", "SortedSet(Version(1, 0), Version(2, 0))",
    "hello Ann", "hi blue", "hello box of 3", "5"
  )

  // Files

  private val text = "text/x.jez" -> "extension (s: String) { fn shout: String = s.mark(\"!\"); private fn mark(m: String): String = s + m }\nfn other(): Int = 1"
  private val numbers = "text/y.jez" -> "extension (n: Int) { fn shout: String = \"$n!\" }"

  testFiles("an import brings a method for every type", "import text.shout\nfn main(): Unit = print(\"a\".shout + 1.shout)")(text, numbers)("a!1!")
  testFiles("an import with '*'", "import text.*\nfn main(): Unit = print(\"a\".shout + 1.shout + \"${other()}\")")(text, numbers)("a!1!1")
  testFiles("a renamed method", "import text.shout as yell\nfn main(): Unit = print(\"a\".yell + 1.yell)")(text, numbers)("a!1!")
  testFiles("the rest of the package needs no import", "fn main(): Unit = print(\"${2.twice} ${\"a\".mark}\")")(
    "x.jez" -> "extension (n: Int) { fn twice: Int = n * 2 }", "y.jez" -> "extension (s: String) { private fn mark: String = s + \"?\" }"
  )("4 a?")
  testFiles("the file's own method comes first", "import text.shout\nextension (s: String) { fn shout: String = \"own\" }\nfn main(): Unit = print(\"a\".shout + 1.shout)")(text, numbers)("own1!")
  testFiles("a trait counts everywhere", "import shop.{all, Item}\nfn main(): Unit = print(all().sorted)")(
    "shop/x.jez" -> "record Item(n: Int)\nextension (i: Item) extends Ordered[Item] { fn compare(o: Item): Int = i.n - o.n }\nfn all(): List[Item] = List(Item(2), Item(1))"
  )("List(Item(1), Item(2))")

  testProgram("a method of the library", "import jez.test.more.toTally\nfn main(): Unit = { print(List(1, 1).toTally); print(Set(\"a\").toTally[\"a\"]) }")("Tally((1, 2))", "1")

  test("a method of the library stops at its call") {
    for mode <- BuildMode.values do
      val outcome = run("import jez.test.more.*\nfn main(): Unit = print(List(1).tallyTimes(0))", mode)
      assertEquals((outcome.status, outcome.errors.linesIterator.next()), (1, "test.jez:2:25: 'times' must be at least 1, not 0"), mode)
  }

  // Errors

  private val unit = "\nfn main(): Unit = ()"

  testErrors("not imported, or private", "import text.other\nfn main(): Unit = { other(); \"a\".shout }", text)("test.jez:2:30: String has no member 'shout'")
  testErrors("a private import", "import text.mark\nfn main(): Unit = ()", text)("test.jez:1:13: 'mark' is private in the package 'text'")
  testErrors("a private one of the package", "import text.*\nfn main(): Unit = print(\"a\".mark(\"\"))", text)("test.jez:2:25: String has no member 'mark'")
  testErrors("a private one of the library", "import jez.test.more.secret\nfn main(): Unit = ()")("test.jez:1:22: 'secret' is private in the package 'jez.test.more'")
  testErrors("members that exist", "extension (s: String) { fn size: Int = 1; fn trim: String = s; fn +(o: String): String = s; fn ==(o: String): Bool = true }\nextension (n: Int) { fn toDouble: Double = 1.0; fn *(m: Int): Int = 1 }\nrecord P(x: Int)\nextension (p: P) { fn x: Int = 1; fn copy: P = p }" + unit)(
    "test.jez:1:25: String already has 'size', which an extension can't replace",
    "test.jez:1:43: String already has 'trim', which an extension can't replace",
    "test.jez:1:64: String already has '+', which an extension can't replace",
    "test.jez:1:93: String already has '==', which an extension can't replace",
    "test.jez:2:22: Int already has 'toDouble', which an extension can't replace",
    "test.jez:2:49: Int already has '*', which an extension can't replace",
    "test.jez:4:20: P already has 'x', which an extension can't replace",
    "test.jez:4:35: P already has 'copy', which an extension can't replace"
  )
  testErrors("several that fit", "trait A\ntrait B\nrecord C(n: Int) extends A, B\nextension (a: A) { fn f: Int = 1 }\nextension (b: B) { fn f: Int = 2 }\nfn main(): Unit = print(C(1).f)")(
    "test.jez:6:25: extensions of A and B have 'f', so it isn't clear which one is meant"
  )
  testErrors("two files with the same one", "import a.f\nimport b.f\nfn main(): Unit = print(1.f)", "a/x.jez" -> "extension (n: Int) { fn f: Int = 1 }", "b/x.jez" -> "extension (n: Int) { fn f: Int = 1 }")(
    "test.jez:3:25: several extensions of Int have 'f', so it isn't clear which one is meant"
  )
  testErrors("what an extension can see", "class C(vl a: Int, private vl b: Int) { private fn g: Int = 1 }\nextension (c: C) { fn f: Int = c.b + c.g + a + this.a }" + unit)(
    "test.jez:2:32: 'b' is private", "test.jez:2:38: 'g' is private", "test.jez:2:44: 'a' is not defined", "test.jez:2:48: 'this' can only be used in a method"
  )
  testErrors("wrong definitions", "extension [T](n: Int) { fn a: Int = 1; fn a: Int = 2; fn b(n: Int): Int = n; override fn c: Int = 1 }" + unit)(
    "test.jez:1:12: the extended type doesn't contain 'T', so nothing says what it stands for",
    "test.jez:1:40: 'a' is defined twice for Int",
    "test.jez:1:60: 'n' is already the name of the extended value",
    "test.jez:1:78: there is nothing to override"
  )
  testErrors("what the type must extend", "extension [T: Ordered](x: T) { fn f: Int = 1 }\nrecord P(n: Int)\nfn main(): Unit = print(P(1).f)")(
    "test.jez:3:25: P doesn't extend Ordered[P], which 'T' requires"
  )
  testErrors("traits that don't fit",
    """trait Named { fn name: String }
      |record P(n: Int)
      |extension (p: P) extends Named {}
      |extension (p: P) extends Ordered[P] { fn compare(o: Int): Int = 1 }
      |record Q(n: Int) extends Named { fn name: String = "q" }
      |extension (q: Q) extends Named {}
      |record R(n: Int) { fn name: String = "r" }
      |extension (r: R) extends Named { fn name: String = "s" }
      |extension (s: String) extends Named { fn name: String = s }
      |record B[T](value: T)
      |extension (b: B[Int]) extends Named { fn name: String = "b" }
      |extension [T: Ordered](b: B[T]) extends Named { fn name: String = "b" }
      |fn main(): Unit = ()""".stripMargin
  )(
    "test.jez:3:1: 'P' has to define 'fn name: String'",
    "test.jez:4:39: 'compare' doesn't fit 'Ordered', which has 'fn compare(other: P): Int'",
    "test.jez:6:26: 'Q' already extends 'Named'",
    "test.jez:8:34: 'R' already has 'name'",
    "test.jez:12:41: B[Int] already gets the trait 'Named', and only one extension can say how"
  )
  testErrors("a trait far from its type", "import a.{P, Named}\nextension (p: P) extends Named { fn name: String = \"p\" }" + unit, "a/x.jez" -> "record P(n: Int)\ntrait Named { fn name: String }")(
    "test.jez:2:1: 'P' can only get the trait 'Named' in the file that defines one of them"
  )
