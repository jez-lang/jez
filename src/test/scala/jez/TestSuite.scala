package jez

import java.nio.file.{Files, Path}

/** Functions with `@test`, and what `jez test` shows. */
class TestSuite extends munit.FunSuite:

  /** Some of these start a program hundreds of times, which takes Windows longer than the usual 30 seconds. */
  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")

  private def errorsIn(source: String): String =
    val executable = Files.createTempFile("jez-test", "")
    try Compiler().compileTests(Loader.load("a.jez", source, Packages.none), executable).left.getOrElse("")
    finally Files.delete(executable)

  /** Runs all tests of a program, and returns what the user sees. */
  private def run(source: String, isSequential: Boolean = false): String =
    val executable = Files.createTempFile("jez-test", "")
    try
      val tests = Compiler().compileTests(Loader.load("a.jez", source, Packages.none), executable).fold(fail(_), identity)
      val shown = List.newBuilder[String]
      TestRunner.run(executable, tests.zipWithIndex, Path.of(""), TestRunner.Settings(isSequential, seed = Some(1)))(shown += TestRunner.show(_))
      shown.result().mkString("\n")
    finally Files.delete(executable)

  test("sections") {
    val source =
      """record Order(id: Int, total: Double) {
        |  fn discounted: Double = if (total > 100.0) total * 0.8 else total
        |}
        |
        |@test("large orders get a discount")
        |fn large(): Unit = {
        |  given("an order over the limit") {
        |    vl order = Order(1, 250.0)
        |    mt visits = 0
        |  }
        |  when {
        |    vl price = order.discounted
        |    visits += 1
        |  }
        |  then {
        |    price == 200.0
        |    price > order.total
        |    vl name = "a"
        |    name != "a"
        |    visits
        |    order.id == 1 &&
        |      visits == 2
        |  }
        |  when("it is small") {
        |    vl small = Order(2, 5.0)
        |    visits += 1
        |  }
        |  then("it stays") {
        |    small.discounted == 5.0
        |    order == small
        |    visits == 2
        |  }
        |}
        |""".stripMargin
    assertNoDiff(
      run(source),
      """FAILED  large: large orders get a discount
        |  a.jez:17:5: price > order.total
        |    given an order over the limit
        |    left:  200.0
        |    right: 250.0
        |  a.jez:19:5: name != "a"
        |    given an order over the limit
        |    left:  "a"
        |    right: "a"
        |  a.jez:21:5: order.id == 1 && visits == 2
        |    given an order over the limit
        |  a.jez:30:5: order == small
        |    given an order over the limit, when it is small, then it stays
        |    left:  Order(1, 250.0)
        |    right: Order(2, 5.0)""".stripMargin
    )
  }

  test("checks, errors and tests that stop") {
    val source =
      """@test
        |fn loop(): Unit = {
        |  print("hello")
        |  for (i : 1 to 3) check(i != 2)
        |  Vector(1, 2).foreach(i => check(i < 2))
        |}
        |@test fn passes(): Unit = check(1 + 1 == 2)
        |@test fn stops(): Unit = {
        |  vl a = Vector(1)
        |  print(a[7])
        |}
        |fn number(s: String): Result[Int, String] = if (s == "x") Err("no number: $s") else Ok(1)
        |@test fn wrong(): Result[Unit, String] = {
        |  given { vl a = number("x")? }
        |  then { a == 1 }
        |}
        |@test fn right(): Result[Unit, String] = {
        |  given { vl a = number("1")? }
        |  then { a == 1 }
        |}
        |""".stripMargin
    val expected =
      """FAILED  loop
        |  hello
        |  a.jez:4:26: i != 2
        |    left:  2
        |    right: 2
        |  a.jez:5:35: i < 2
        |    left:  2
        |    right: 2
        |ok      passes
        |FAILED  stops
        |  a.jez:10:9: there is no element 7, because the size is 1
        |FAILED  wrong
        |  the test ended with an error: no number: x
        |ok      right""".stripMargin
    assertNoDiff(run(source), expected)
    assertNoDiff(run(source, isSequential = true), expected)
  }

  test("comparisons with several values") {
    val source =
      """@test
        |fn several(): Unit = {
        |  vl xs = List(4, 9, 1)
        |  check(3 < all(xs))
        |  check("c" == any("a", "b"))
        |  check(atLeast(2, xs) > 5)
        |  check("b" < none(List("a", "c").map(x => x)))
        |  check(0 < all(xs) < 9)
        |  check(4 == any(xs))
        |}
        |""".stripMargin
    assertNoDiff(
      run(source),
      """FAILED  several
        |  a.jez:4:9: 3 < all(xs)
        |    left:  3
        |    right: all of List(4, 9, 1)
        |    wrong: 1
        |  a.jez:5:9: "c" == any("a", "b")
        |    left:  "c"
        |    right: any of "a", "b"
        |  a.jez:6:9: atLeast(2, xs) > 5
        |    left:  atLeast 2 of List(4, 9, 1)
        |    right: 5
        |  a.jez:7:9: "b" < none(List("a", "c").map(x => x))
        |    left:  "b"
        |    right: none of List(a, c)
        |    wrong: "c"
        |  a.jez:8:9: 0 < all(xs) < 9
        |    values: all of List(4, 9, 1)
        |    wrong: 9""".stripMargin
    )
  }

  test("a definition of the program counts first") {
    assertNoDiff(run("fn check(a: Int): Unit = print(\"own $a\")\n@test fn a(): Unit = check(2)"), "ok      a")
  }

  for (source, error) <- List(
      "@test fn a: Unit = print(1)" -> "1:1: a test needs parentheses: 'fn a(): Unit'",
      "@test fn a[T](): Unit = print(1)" -> "1:12: a test can't have type parameters",
      "@test fn a(): Int = 3" -> "1:15: a test must have the result type 'Unit' or a 'Result[Unit, ...]'",
      "class A() { @test fn a(): Unit = print(3) }" -> "1:13: only a function outside of types can be a test",
      "@test fn a(): Unit = { given(3) { vl x = 1 } }" -> "1:24: 'given' needs a block, as in 'given { ... }' or 'given(\"an empty list\") { ... }'",
      "@test fn a(): Unit = { if (true) { given { vl x = 1 } } }" -> "1:36: 'given' has to stand directly in the function with '@test'",
      "@test fn a(): Unit = check()" -> "1:22: 'check' takes one condition, as in 'check(total == 5)'",
      "@test fn a(): Unit = check(1)" -> "1:28: expected Bool, found Int",
      "fn a(): Unit = check(true)" -> "1:16: 'check' can only be called in a function with '@test'",
      "@test fn a(): Unit = { given { vl x = 1 }; when { vl x = 2 } }" -> "1:51: 'x' is defined twice in this block",
      "@test fn a(): Unit = { then { vl x = 1 }; then { x == 1 } }" -> "1:50: 'x' is not defined"
    )
  do test(s"error: $source")(assertEquals(errorsIn(source).linesIterator.next(), s"a.jez:$error"))

  private def inputs(tests: String, isSequential: Boolean = false) = run(s"import jez.random.Random\nimport jez.time.*\n$tests", isSequential)

  test("random inputs that get smaller") {
    val source =
      """enum Tree {
        |  case Leaf
        |  case Node(value: Int, left: Tree, right: Tree)
        |  fn size: Int = this match {
        |    case Leaf => 0
        |    case Node(_, left, right) => 1 + left.size + right.size
        |  }
        |}
        |@test fn distinct(xs: Vector[Int]): Unit = check(xs.toSet.size == xs.size)
        |@test fn small(x: Int, name: String): Unit = check(x < 1000)
        |@test fn above(x: Int): Unit = check(x > -77)
        |@test fn trees(tree: Tree): Unit = check(tree.size < 2)
        |@test fn stops(xs: List[String]): Unit = if (xs.size > 1) print(xs.toVector[2 + xs.size])
        |@test("holds") fn holds(xs: Vector[Int]): Unit = check(xs.reversed.reversed == xs)
        |@test fn own(random: Random): Unit = {
        |  vl x = random.int(10 to 20)
        |  vl y = random.double(1, 5)
        |  vl z = random.normal(3)
        |  print("$x $y $z")
        |  check(x < 12)
        |}
        |@test fn fails(x: Byte): Result[Unit, String] = if (x > 9) Err("no $x") else Ok(())
        |""".stripMargin
    assertNoDiff(
      inputs(source).replaceAll("--seed \\d+", "--seed 0"),
      """FAILED  distinct
        |  with xs = Vector(0, 0)
        |  a.jez:11:50: xs.toSet.size == xs.size
        |    left:  1
        |    right: 2
        |  the same again with '--seed 0'
        |FAILED  small
        |  with x = 1000
        |       name = ""
        |  a.jez:12:52: x < 1000
        |    left:  1000
        |    right: 1000
        |  the same again with '--seed 0'
        |FAILED  above
        |  with x = -77
        |  a.jez:13:38: x > -77
        |    left:  -77
        |    right: -77
        |  the same again with '--seed 0'
        |FAILED  trees
        |  with tree = Node(0, Node(0, Leaf, Leaf), Leaf)
        |  a.jez:14:42: tree.size < 2
        |    left:  2
        |    right: 2
        |  the same again with '--seed 0'
        |FAILED  stops
        |  with xs = List(, )
        |  a.jez:15:65: there is no element 4, because the size is 2
        |  the same again with '--seed 0'
        |ok      holds: holds (100 runs)
        |FAILED  own
        |  12 1.0 3.0
        |  a.jez:22:9: x < 12
        |    left:  12
        |    right: 12
        |  the same again with '--seed 0'
        |FAILED  fails
        |  with x = 10
        |  the test ended with an error: no 10
        |  the same again with '--seed 0'""".stripMargin
    )
  }

  test("random inputs of all types") {
    val types = List("Bool", "Byte", "SByte", "Short", "UShort", "UInt", "Long", "ULong", "Half", "Float", "Double", "Char", "Decimal", "Int++", "(Int, String)",
      "Array[Int]", "Set[String]", "Map[String, Vector[Int]]", "Result[Int, String]", "Date", "Time", "DateTime", "Instant", "Duration", "Weekday", "Chain", "Pair[Int, Bool]")
    val params = types.zipWithIndex.map((tpe, index) => s"p$index: $tpe").mkString(", ")
    val source =
      s"""record Chain(next: Chain+, others: List[Chain])
         |record Pair[A, B](a: A, b: B)
         |@test fn all($params): Unit = check("$$p0 $$p24" != "")
         |""".stripMargin
    assertNoDiff(inputs(source), "ok      all (100 runs)")
  }

  test("types without random values") {
    def error(params: String) = errorsIn(s"class Box(vl x: Int)\ntrait Shape\nrecord Holder(box: Box)\nrecord Endless(again: Endless)\n@test fn f($params): Unit = ()").linesIterator.nextOption().getOrElse("")
    val instead = "Take a 'Random', and make them from that"
    assertNoDiff(error("b: Box"), s"a.jez:5:12: a test can't get random values of Box, because it is a class. $instead")
    assertNoDiff(error("b: Vector[Shape]"), s"a.jez:5:12: a test can't get random values of Vector[Shape], because an element is a Shape, which is a trait. $instead")
    assertNoDiff(error("b: Holder"), s"a.jez:5:12: a test can't get random values of Holder, because the field 'box' of Holder is a Box, which is a class. $instead")
    assertNoDiff(error("b: Endless"), s"a.jez:5:12: a test can't get random values of Endless, because it always contains itself. $instead")
    assertNoDiff(error("b: Int = 5"), "a.jez:5:12: a parameter of a test gets random values, so it needs no default")
    assertNoDiff(error("b: Int*"), "a.jez:5:12: a parameter of a test gets one random value, so it can't have '*' or '=>'")
  }

  test("a clock that jumps, and many orders of tasks") {
    val source =
      """class Account(mt balance: Int)
        |class Counting(mt runs: Int)
        |vl kept = Shared(Counting(0))
        |@test @simulated fn quick(): Unit = {
        |  vl start = Instant.now()
        |  vl watch = Stopwatch()
        |  vl a = Future { sleep(5.minutes); 1 }
        |  vl b = Future { sleep(1.hours); 2 }
        |  check(a.await() + b.await() == 3)
        |  check(watch.elapsed == 1.hours)
        |  check(start == Instant.parse("2000-01-01T00:00:00Z").getOrElse(Instant.epoch))
        |  check(Instant.now() == start + 1.hours)
        |  check(within(1.minutes) { sleep(2.minutes); Ok(1) }.isErr)
        |}
        |@test @simulated fn lostUpdate(): Unit = {
        |  vl account = Shared(Account(100))
        |  fn take(amount: Int): Unit = {
        |    vl before = account.use(a => a.balance)
        |    account.use(a => a.balance = before - amount)
        |  }
        |  vl both = Vector(1, 1).map(i => Future { take(i) })
        |  both.foreach(one => one.await())
        |  check(account.use(a => a.balance) == 98)
        |}
        |@test @simulated fn stuck(): Unit = {
        |  vl numbers = Channel[Int](1)
        |  vl waits = Future { sleep(1.seconds); numbers.receive() }
        |  print(waits.await())
        |}
        |@test @simulated fn order(): Unit = {
        |  vl a = Future { print("a"); sleep(1.seconds); print("c") }
        |  vl b = Future { print("b"); sleep(1.seconds); print("d") }
        |  a.await()
        |  b.await()
        |  check(false)
        |}
        |@test @simulated fn pipeline(count: Byte): Unit = {
        |  vl numbers = Channel[Int](2)
        |  vl sender = Future { for (i : 0 until count.toInt) numbers.send(i); numbers.close() }
        |  mt sum = 0
        |  mt next = numbers.receive()
        |  while (next != None) { sum += next.getOrElse(0); next = numbers.receive() }
        |  sender.await()
        |  check(sum == count.toInt * (count.toInt - 1) / 2)
        |  vl left = Future { sleep(1.hours) }
        |}
        |@test fn keeps(x: Int): Unit = {
        |  kept.use(k => k.runs += 1)
        |  check(kept.use(k => k.runs) < 5)
        |}
        |""".stripMargin
    val found = List.fill(2)(inputs(source))
    assertNoDiff(found.head, found.last)
    assertNoDiff(
      found.head.replaceAll("--seed \\d+", "--seed 0"),
      """ok      quick (100 runs)
        |FAILED  lostUpdate
        |  a.jez:25:9: account.use(a => a.balance) == 98
        |    left:  99
        |    right: 98
        |  the same again with '--seed 0'
        |FAILED  stuck
        |  a.jez:30:9: the program is stuck, because everything waits for something else
        |  the same again with '--seed 0'
        |FAILED  order
        |  a
        |  b
        |  c
        |  d
        |  a.jez:37:9: false
        |  the same again with '--seed 0'
        |ok      pipeline (100 runs)
        |FAILED  keeps
        |  a.jez:51:9: kept.use(k => k.runs) < 5
        |    left:  5
        |    right: 5
        |  it only fails after the 4 runs before, so the program keeps something between them
        |  the same again with '--seed 0'""".stripMargin
    )
  }

  test("the network and other programs in simulated tests") {
    val source =
      """import jez.net.*
        |import jez.process.*
        |fn answer(connection: Connection): Unit = {
        |  mt goesOn = true
        |  while (goesOn) connection.readBytes() match {
        |    case Ok(Some(bytes)) => goesOn = connection.writeBytes(bytes).isOk
        |    case _               => goesOn = false
        |  }
        |}
        |@test @simulated fn talks(): Result[Unit, Error] = {
        |  vl listener = Listener.open(0)?
        |  vl server = Future { listener.serve(answer) }
        |  vl connection = Connection.open("localhost", listener.address.port)?
        |  connection.write("Hello")?
        |  vl got = within(5.seconds) { connection.readBytes() }?
        |  check(got.map(b => b.size) == Some(5))
        |  Ok(())
        |}
        |@test @simulated fn starts(): Result[Unit, Error] = {
        |  vl a = Future { sleep(1.minutes); 1 }
        |  vl b = Future { Command("echo", "hi").run() }
        |  check(a.await() == 1 && b.await()?.output.trim == "hi")
        |  Ok(())
        |}
        |""".stripMargin
    // Other programs take real time, so there can be fewer runs.
    assertNoDiff(inputs(source).replaceAll("\\d+ runs", "some runs"), "ok      talks (some runs)\nok      starts (some runs)")
  }

  test("mistakes around '@simulated'") {
    assertNoDiff(errorsIn("@simulated fn f(): Unit = ()").linesIterator.next(), "a.jez:1:1: '@simulated' is for tests, so it needs '@test' too")
    assertNoDiff(errorsIn("@test @simulated(5) fn f(): Unit = ()").linesIterator.next(), "a.jez:1:7: '@simulated' takes no arguments")
  }
