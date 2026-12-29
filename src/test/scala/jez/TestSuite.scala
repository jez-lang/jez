package jez

import java.nio.file.{Files, Path}

/** Functions with `@test`, and what `jez test` shows. */
class TestSuite extends munit.FunSuite:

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
      TestRunner.run(executable, tests.zipWithIndex, Path.of(""), isSequential)(shown += TestRunner.show(_))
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
      "@test fn a(x: Int): Unit = print(x)" -> "1:12: a test can't have parameters",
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
