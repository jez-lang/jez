package jez

import java.nio.file.Files

import jez.lower.BuildMode
import jez.lower.BuildMode.{Development, Release}

/** Compiles jez programs to native executables and compares what they print. */
class ProgramSuite extends munit.FunSuite:

  private final case class Outcome(status: Int, output: String, errors: String)

  private def run(source: String, mode: BuildMode)(using munit.Location): Outcome =
    val folder = Files.createTempDirectory("jez-test")
    val executable = folder.resolve("program")
    val output = folder.resolve("output")
    val errors = folder.resolve("errors")
    try
      Compiler().compile("test.jez", source, mode, executable).left.foreach(problems => fail("\n" + problems))
      val process = ProcessBuilder(executable.toString).redirectOutput(output.toFile).redirectError(errors.toFile).start()
      val status = process.waitFor()
      Outcome(status, Files.readString(output), Files.readString(errors))
    finally
      for file <- List(executable, output, errors) do Files.deleteIfExists(file)
      Files.delete(folder)

  private def lines(expected: Seq[String]): String = expected.map(_ + "\n").mkString

  /** Runs both kinds of build, which must print the same. */
  private def testProgram(name: String, source: String)(expected: String*)(using munit.Location): Unit =
    test(name) {
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
    }

  /** Prints each expression on its own line. */
  private def testPrinted(name: String)(expected: (String, String)*)(using munit.Location): Unit =
    testProgram(name, s"fn main(): Unit = {\n${expected.map((code, _) => s"print($code)\n").mkString}}")(expected.map(_._2)*)

  /** The program stops at the `«` in a development build. */
  private def testStop(name: String, marked: String, message: String, release: Option[String])(using munit.Location): Unit =
    test(name) {
      val source = s"fn main(): Unit = {\nprint(1)\n${marked.replace("«", "")}\nprint(2)\n}"
      val stopped = Outcome(1, "1\n", s"test.jez:3:${marked.indexOf('«') + 1}: $message\n")
      assertEquals(run(source, Development), stopped)
      assertEquals(run(source, Release), release.fold(stopped)(value => Outcome(0, s"1\n$value\n2\n", "")))
    }

  testProgram(
    "functions, recursion and conditions",
    """fn fib(n: Int): Int = if (n < 2) n else fib(n - 1) + fib(n - 2)
      |fn gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
      |fn sign(x: Double): Int = if (x > 0) 1 else if (x < 0) -1 else 0
      |fn answer: Int = 42
      |fn main(): Unit = {
      |  print(fib(20))
      |  print(gcd(1071, 462))
      |  print("${sign(2)} ${sign(-0.5)} ${sign(0)}")
      |  print(answer)
      |}
      |""".stripMargin
  )("6765", "21", "1 -1 0", "42")

  testProgram(
    "variables and while",
    """fn steps(start: Long): Int = {
      |  mt n = start
      |  mt count = 0
      |  while (n != 1) {
      |    n = if (n % 2 == 0) n / 2 else 3 * n + 1
      |    count += 1
      |  }
      |  count
      |}
      |fn main(): Unit = {
      |  print(steps(27))
      |  mt x = 100.0
      |  x -= 1; x *= 2; x /= 4; x %= 10
      |  print(x)
      |  while (false) print("never")
      |}
      |""".stripMargin
  )("111", "9.5")

  testProgram(
    "an inner block can reuse a name",
    """fn main(): Unit = {
      |  mt x = 1
      |  {
      |    vl x = 2.5
      |    print(x)
      |  }
      |  x += 1
      |  print(x)
      |  vl y = { vl x = 10; x * 2 }
      |  print(y)
      |}
      |""".stripMargin
  )("2.5", "2", "20")

  testProgram(
    "a function can hide print",
    """fn print(x: Int): Unit = printch("<$x>\n")
      |fn main(): Unit = print(1)
      |""".stripMargin
  )("<1>")

  testProgram(
    "arguments run in the order written, and defaults after them",
    """fn say(x: Int): Int = {
      |  print("say $x")
      |  x
      |}
      |fn show(a: Int, b: Int = say(9), c: Int = 3): Unit = print("$a $b $c")
      |fn main(): Unit = {
      |  show(c = say(1), a = say(2))
      |  show(say(4), say(5))
      |}
      |""".stripMargin
  )("say 1", "say 2", "say 9", "2 9 1", "say 4", "say 5", "4 5 3")

  testProgram(
    "a string's values are complete before any of it is printed",
    """fn say(x: Int): Int = { print("say $x"); x }
      |fn main(): Unit = print("a ${say(1)} b ${say(2)} c ${"d${3}"} \$")
      |""".stripMargin
  )("say 1", "say 2", "a 1 b 2 c d3 $")

  testProgram(
    "print ends the line and printch doesn't",
    """fn main(): Unit = {
      |  printch("żółć ")
      |  printch(1)
      |  print()
      |  print("")
      |  print(true)
      |}
      |""".stripMargin
  )("żółć 1", "", "true")

  testProgram(
    "&& and || skip the right side when the left one decides",
    """fn yes(x: Int): Boolean = { print(x); true }
      |fn main(): Unit = {
      |  print(false && yes(1))
      |  print(true || yes(2))
      |  print(true && yes(3))
      |  print(!(false || yes(4)))
      |}
      |""".stripMargin
  )("false", "true", "3", "true", "4", "false")

  testProgram(
    "values that nothing needs are dropped",
    """fn f(): Unit = 5
      |fn g(x: Int): Unit = if (x > 0) print("big") else 3
      |fn main(): Unit = {
      |  f()
      |  g(1)
      |  g(0)
      |  vl _ = 1
      |  if (true) 1 else 2
      |}
      |""".stripMargin
  )("big")

  testProgram(
    "a long function compiles to one that runs",
    s"fn main(): Unit = {\nmt x = 0\n${"x += 1\n" * 500}print(x)\n}"
  )("500")

  testPrinted("whole numbers as in Scala")(
    "-7 / 2" -> "-3",
    "-7 % 3" -> "-1",
    "7 % -3" -> "1",
    "2147483647" -> "2147483647",
    "-2147483648" -> "-2147483648",
    "-9223372036854775808L" -> "-9223372036854775808",
    "0xFFFFFFFF" -> "-1",
    "0xFFL" -> "255",
    "6 & 3" -> "2",
    "6 | 3" -> "7",
    "6 ^ 3" -> "5",
    "~5" -> "-6",
    "1 << 33" -> "2",
    "1L << 33" -> "8589934592",
    "1 << 33L" -> "2",
    "-8 >> 1" -> "-4",
    "-1 >>> 28" -> "15",
    "-1L >>> 60" -> "15",
    "1 + 2 * 3 - 4" -> "3",
    "(1 + 2) * 3" -> "9",
    "-2147483648 % -1" -> "0"
  )

  testPrinted("comparisons")(
    "1 < 2" -> "true",
    "2 <= 1" -> "false",
    "-1 > 1L" -> "false",
    "2 >= 2" -> "true",
    "1 == 1.0" -> "true",
    "1 != 1" -> "false",
    "true == false" -> "false",
    "true != false" -> "true",
    "0.0 == -0.0" -> "true",
    "0.0 / 0 == 0.0 / 0" -> "false",
    "0.0 / 0 != 0.0 / 0" -> "true",
    "0.0 / 0 >= 1" -> "false"
  )

  testPrinted("conversions")(
    "3.99.toInt" -> "3",
    "-3.99.toLong" -> "-3",
    "5.toDouble" -> "5.0",
    "0.1f.toDouble" -> "0.10000000149011612",
    "0.1.toFloat" -> "0.1",
    "16777217.toFloat" -> "1.6777216E7",
    "2147483647.9.toInt" -> "2147483647",
    "-2147483648.9.toInt" -> "-2147483648",
    "-9223372036854775808.0.toLong" -> "-9223372036854775808",
    "-5L.toInt" -> "-5"
  )

  testProgram(
    "written numbers adapt to what is needed",
    """fn half(x: Double): Double = x * (1 / 2)
      |fn main(): Unit = {
      |  vl a: Double = 1 / 2
      |  vl b: Long = 1000000 * 1000000
      |  vl c: Float = 0.1
      |  vl d = if (a > 0) 1 else 2.5
      |  vl e: Long = 0xFFFFFFFF
      |  vl f: Double = if (a > 0) { 3 } else -(4)
      |  print("$a $b $c $d $e $f ${half(3)} ${1 / 2} ${2 * a} ${a - 1}")
      |}
      |""".stripMargin
  )("0.5 1000000000000 0.1 1.0 4294967295 3.0 1.5 0 1.0 -0.5")

  private val tooBigInt = "the result doesn't fit in Int"
  testStop("Int addition overflow", "print(«2147483647 + 1)", tooBigInt, Some("-2147483648"))
  testStop("Int subtraction overflow", "print(«-2147483648 - 1)", tooBigInt, Some("2147483647"))
  testStop("Int multiplication overflow", "print(«65536 * 65536)", tooBigInt, Some("0"))
  testStop("Int negation overflow", "print(«-(-2147483648))", tooBigInt, Some("-2147483648"))
  testStop("Int division overflow", "print(«-2147483648 / -1)", tooBigInt, Some("-2147483648"))
  testStop("Long overflow", "print(«9223372036854775807L + 1)", "the result doesn't fit in Long", Some("-9223372036854775808"))
  testStop("overflow in +=", "mt x = 2147483647; «x += 1; print(x)", tooBigInt, Some("-2147483648"))
  testStop("Long to Int", "print(«3000000000L.toInt)", tooBigInt, Some("-1294967296"))
  testStop("Double to Int", "print(«1e10.toInt)", tooBigInt, Some("2147483647"))
  testStop("not a number to Int", "print(«(0.0 / 0).toInt)", tooBigInt, Some("0"))
  testStop("Double to Long", "print(«9223372036854775808.0.toLong)", "the result doesn't fit in Long", Some("9223372036854775807"))
  testStop("division by zero", "print(«1 / 0)", "division by zero", None)
  testStop("remainder by zero", "print(«1L % 0)", "division by zero", None)

  test("decimal numbers print as in Scala") {
    val random = scala.util.Random(1)
    val doubles =
      List(0.1, 1.0, 100.0, 1234567.0, 9999999.0, 1e7, 1.0e-3, 9.99e-4, 1e21, 2e23, 0.1 + 0.2, Double.MinPositiveValue, Double.MaxValue)
        ++ List.fill(300)(java.lang.Double.longBitsToDouble(random.nextLong())).filter(d => !d.isNaN && !d.isInfinite)
        ++ List.fill(300)(random.nextInt(1000000) / 1000.0)
        ++ List.tabulate(200)(i => Math.scalb(1.0, i * 7 - 700)) // powers of two round differently
    val floats =
      List(0.1f, 16777216f, 1e10f, Float.MinPositiveValue, Float.MaxValue)
        ++ List.fill(300)(java.lang.Float.intBitsToFloat(random.nextInt())).filter(f => !f.isNaN && !f.isInfinite)
        ++ List.tabulate(250)(i => Math.scalb(1.0f, i - 125))
    val expected = (doubles ++ floats).map(_.toString)
    // `BigDecimal` writes the exact value, so this doesn't depend on how Scala shortens it.
    val written = doubles.map(d => s"print(${java.math.BigDecimal(d)}d)") ++ floats.map(f => s"print(${java.math.BigDecimal(f.toDouble)}f)")
    // One function each, because clang takes long over a single huge one.
    val groups = written.grouped(50).toList
    val functions = groups.zipWithIndex.map((group, i) => s"fn part$i(): Unit = {\n${group.mkString("\n")}\n}\n").mkString
    val main = groups.indices.map(i => s"part$i()").mkString("fn main(): Unit = {\n", "\n", "\n}\n")
    assertEquals(run(functions + main, Release).output.linesIterator.toList, expected)
  }
