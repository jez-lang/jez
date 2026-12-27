package jez

import jez.lower.BuildMode

/** Runs programs with function values. */
class FunctionSuite extends ProgramChecks:

  private val chain =
    """enum Chain[T] {
      |  case Link(head: T, tail: Chain[T])
      |  case End
      |  fn map[U](f: T => U): Chain[U] = this match {
      |    case Link(head, tail) => Link(f(head), tail.map(f))
      |    case End              => End
      |  }
      |  fn fold[U](start: U)(f: (U, T) => U): U = start
      |  fn each(f: T => Unit): Unit = this match {
      |    case Link(head, tail) => { f(head); tail.each(f) }
      |    case End              => ()
      |  }
      |}
      |""".stripMargin.replace("  fn fold[U](start: U)(f: (U, T) => U): U = start\n",
      """  fn fold[U](start: U, f: (U, T) => U): U = this match {
        |    case Link(head, tail) => tail.fold(f(start, head), f)
        |    case End              => start
        |  }
        |  fn filter(keep: T => Bool): Chain[T] = this match {
        |    case Link(head, tail) if keep(head) => Link(head, tail.filter(keep))
        |    case Link(_, tail)                  => tail.filter(keep)
        |    case End                            => End
        |  }
        |""".stripMargin) +
      """fn upTo(n: Int): Chain[Int] = {
        |  mt chain: Chain[Int] = End
        |  mt i = n
        |  while (i > 0) { chain = Link(i, chain); i -= 1 }
        |  chain
        |}
        |""".stripMargin

  testProgram(
    "function values are written, stored, passed on and called",
    """fn twice(f: Int => Int, x: Int): Int = f(f(x))
      |fn double(x: Int): Int = x * 2
      |fn adder(n: Int): Int => Int = x => x + n
      |fn ten: () => Int = () => 10
      |fn choose(up: Bool): Int => Int = if (up) _ + 1 else { x => x - 1 }
      |fn compose[A, B, C](f: A => B, g: B => C): A => C = x => g(f(x))
      |record Handler(run: Int => Int, name: Int)
      |fn main(): Unit = {
      |  print(twice(x => x * x, 3))
      |  print(twice(_ + 1, 3))
      |  print(twice(double, 3))
      |  print(twice(adder(5), 1))
      |  print(adder(5)(6))
      |  print(ten())
      |  print(choose(true)(1) + choose(false)(1))
      |  vl half = (x: Int) => x.toDouble / 2
      |  print(half(5))
      |  vl plus: (Int, Int) => Int = _ + _
      |  print(plus(3, 4))
      |  print(compose(half, d => d > 2)(5))
      |  print(compose(double, half)(5))
      |  vl h = Handler(_ * 3, 1)
      |  print(h.run(4))
      |  print(h.copy(run = double).run(4))
      |  vl named = double
      |  print(named(21))
      |  vl describe: Int => Int = { case 0 => 100; case n if n < 0 => -n; case n => n + 1 }
      |  print(describe(0) + describe(-5) + describe(5))
      |  vl nested: Int => Int => Int = a => b => a * 10 + b
      |  print(nested(1)(2))
      |  vl ignore: Int => Int = _ => 0
      |  print(ignore(3))
      |}
      |""".stripMargin
  )("81", "5", "12", "11", "11", "10", "2", "2.5", "7", "true", "5.0", "12", "8", "42", "111", "12", "0")

  testProgram(
    "generic functions that take functions",
    chain +
      """fn apply[A, B](x: A, f: A => B): B = f(x)
        |fn half(x: Int): Double = x.toDouble / 2
        |fn main(): Unit = {
        |  vl xs = upTo(5)
        |  print(xs.map(x => x * x))
        |  print(xs.map(half).map { x => x > 1 })
        |  print(xs.fold(0) { (sum, x) => sum + x })
        |  print(xs.fold(0.5, (sum, x) => sum + x.toDouble))
        |  vl n = 10
        |  print(xs.filter(_ % 2 == 1).map(_ + n))
        |  print(xs.map(x => xs.map(y => x * y).fold(0, _ + _)))
        |  print(apply(2, x => apply(x + 1, y => x * y)))
        |}
        |""".stripMargin
  )(
    "Link(1, Link(4, Link(9, Link(16, Link(25, End)))))",
    "Link(false, Link(false, Link(true, Link(true, Link(true, End)))))",
    "15",
    "15.5",
    "Link(11, Link(13, Link(15, End)))",
    "Link(15, Link(30, Link(45, Link(60, Link(75, End)))))",
    "6"
  )

  testProgram(
    "a function value keeps the value that an outside 'mt' has when it is created, and changes its own",
    chain +
      """fn main(): Unit = {
        |  mt kept: Chain[Int] = End
        |  mt i = 0
        |  vl early = () => kept.fold(i, _ + _)
        |  while (i < 3) { i += 1; kept = Link(i, kept) }
        |  vl read = () => () => kept.fold(i, _ + _)
        |  vl before = kept
        |  kept = kept.map(_ * 10)
        |  i = 100
        |  print("${early()} ${read()()} $kept $before")
        |  i = 3
        |  vl count = (n: Int) => {
        |    mt own = n
        |    mt sum = 0
        |    while (own > 0) { sum += own * i; own -= 1 }
        |    vl again = () => own + sum
        |    own = 1000
        |    again()
        |  }
        |  print(count(3) + count(4))
        |}
        |""".stripMargin
  )("0 9 Link(30, Link(20, Link(10, End))) Link(3, Link(2, Link(1, End)))", "48")

  testProgram(
    "function values keep what they use, and free it",
    chain +
      """fn keep(xs: Chain[Int], n: Int): Int => Chain[Int] = x => xs.map(y => y * x + n)
        |fn loop(f: Int => Int, n: Int): Int = if (n == 0) f(0) else loop(x => n, n - 1)
        |fn many(a: Double, b: Double, c: Double, d: Double, e: Double): Double => Double = x => a + b + c + d + e + x
        |class Counter { mt n = 0; fn add(by: Int): Unit = n += by; fn adder: Int => Unit = x => n += x }
        |fn main(): Unit = {
        |  vl counter = Counter()
        |  upTo(4).each(x => { printil("$x "); counter.add(x) })
        |  upTo(4).each(counter.adder)
        |  print(counter.n)
        |  vl f = keep(upTo(3), 1)
        |  print(f(2))
        |  print(f(3))
        |  keep(upTo(3), 1)
        |  vl unused = keep(upTo(2), 1)
        |  print(loop(x => x, 1000000))
        |  vl g = many(1, 2, 3, 4, 5)
        |  print(g(6) + g(7))
        |  vl fs = Chain.Link(many(1, 1, 1, 1, 1), Chain.Link((x: Double) => x * 2, Chain.End))
        |  print(fs.map(f => f(10)))
        |}
        |""".stripMargin
  )("1 2 3 4 20", "Link(3, Link(5, Link(7, End)))", "Link(4, Link(7, Link(10, End)))", "1", "43.0", "Link(15.0, Link(20.0, End))")

  testProgram(
    "a block behind the arguments is for the last parameter that needs a value",
    """fn named(limit: Int, note: String = "none", work: => Int): Int = { print("$limit $note"); work }
      |fn early(work: Int => Int, by: Int = 1, times: Int = 1): Int = work(by) * times
      |record Rule(name: String, isOn: Bool = true, check: Int => Bool)
      |class Box(vl n: Int) { fn change[R](by: Int = 5, work: Int => R): R = work(n + by) }
      |fn main(): Unit = {
      |  print(named(1, "a") { 2 })
      |  print(named(limit = 1, note = "b") { 3 })
      |  print(named(1) { 4 })
      |  print(named(note = "c", limit = 9) { 5 })
      |  print(early { n => n + 1 })
      |  print(early(times = 3) { n => n + 1 })
      |  print(early(by = 2, times = 3) { _ * 10 })
      |  print(Box(1).change(2) { n => n * 10 } + 1)
      |  print(Box(1).change { n => n * 10 })
      |  print(Box(1).change(by = 2) { case 3 => "three"; case _ => "other" })
      |  print(Rule("a") { n => n > 1 }.check(2))
      |  print(Rule("a", isOn = false) { n => n > 1 }.isOn)
      |}
      |""".stripMargin
  )("1 a", "2", "1 b", "3", "1 none", "4", "9 c", "5", "2", "6", "60", "31", "60", "three", "true", "false")

  test("errors: blocks behind the arguments") {
    val start = "fn named(limit: Int, note: String = \"none\", work: => Int): Int = work\nfn main(): Unit = "
    for (call, message) <- List(
        "print(named(note = \"x\") { 2 })" -> "this call of 'named' needs a value for 'limit'",
        "print(named(1, work = 3) { 2 })" -> "the parameter 'work' is given twice",
        "print(named(limit = 1, { 2 }))" -> "an argument without a name can't follow one with a name",
        "print(named(1, \"a\", 2) { 3 })" -> "'named' takes 3 arguments, not 4"
      )
    do
      val executable = java.nio.file.Files.createTempFile("jez-test", "")
      val errors =
        try Compiler().compile("test.jez", start + call, BuildMode.Development, executable, Packages.none).left.getOrElse("")
        finally java.nio.file.Files.deleteIfExists(executable): Unit
      assertEquals(errors.split("\n\n").toList.map(_.linesIterator.next().replaceFirst("^test.jez:2:\\d+: ", "")), List(message), call)
  }
