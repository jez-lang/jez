package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** `jez.math`, `jez.math.precise` and `jez.math.vector`. */
class MathSuite extends ProgramChecks:

  private def testMath(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, s"import jez.math.*\n$body")(expected*)

  // The exact results were calculated with 200 bits (mpmath) and then rounded.
  private val exact = List(
    "cbrt(2)" -> 1.2599210498948732, "hypot(0.1, 0.3)" -> 0.31622776601683794,
    "exp(0.3)" -> 1.3498588075760032, "exp2(0.3)" -> 1.2311444133449163, "exp10(0.3)" -> 1.9952623149688795,
    "expm1(0.3)" -> 0.3498588075760031, "log1p(0.3)" -> 0.26236426446749106, "log2(3)" -> 1.584962500721156,
    "log(3)" -> 1.0986122886681098, "log10(3)" -> 0.47712125471966244, "pow(0.3, 0.7)" -> 0.4305116202499342,
    "sin(1e22)" -> -0.8522008497671888, "cos(1e22)" -> 0.523214785395139,
    "asin(0.3)" -> 0.3046926540153975, "acos(0.3)" -> 1.2661036727794992, "atan(0.3)" -> 0.2914567944778671,
    "atan2(0.1, 0.3)" -> 0.32175055439664224,
    "sinpi(0.3)" -> 0.8090169943749475, "cospi(0.3)" -> 0.5877852522924731, "tanpi(0.3)" -> 1.3763819204711734,
    "sinh(1)" -> 1.1752011936438014, "cosh(1)" -> 1.5430806348152437, "tanh(1)" -> 0.7615941559557649,
    "asinh(1)" -> 0.881373587019543, "acosh(2)" -> 1.3169578969248168, "atanh(0.5)" -> 0.5493061443340549,
    "erf(1)" -> 0.8427007929497149, "erfc(1)" -> 0.15729920705028513,
    "gamma(0.5)" -> 1.772453850905516, "logGamma(10)" -> 12.801827480081469
  )

  private val exactFloats = List(
    "sin(x)" -> 0.29552022f, "cos(x)" -> 0.9553365f, "tan(x)" -> 0.30933627f, "exp(x)" -> 1.3498589f, "exp10(x)" -> 1.9952624f,
    "log(x)" -> -1.2039728f, "log10(x)" -> -0.5228787f, "cbrt(x)" -> 0.66943294f, "pow(x, 0.7)" -> 0.43051162f,
    "sinh(x)" -> 0.3045203f, "cosh(x)" -> 1.0453385f, "acos(x)" -> 1.2661036f, "erf(x)" -> 0.32862678f, "gamma(x)" -> 2.9915688f
  )

  // An option for clang leaves out the code for processors with FMA, which must give the same.
  for
    (name, options) <- List("" -> Nil, " without FMA" -> List("-DJEZ_NO_FMA"))
    (where, calls)  <- List("math" -> exact, "math.precise" -> (exact :+ ("tan(1)" -> 1.5574077246549023)))
  do
    test(s"the closest result, jez.$where$name") {
      val all = calls ++ exactFloats
      val source = s"import jez.$where.*\nfn main(): Unit = {\n  vl x = 0.3f\n${all.map((call, _) => s"print($call)\n").mkString}}"
      assertEquals(run(source, BuildMode.Development, options = options), Outcome(0, lines(all.map(_._2.toString)), ""))
    }

  testMath(
    "special values",
    """fn main(): Unit = {
      |  vl inf = 1.0 / 0.0
      |  vl z = -0.0
      |  print("${sin(z)} ${tan(z)} ${sqrt(z)} ${expm1(z)} ${cbrt(z)} ${floor(z)} ${ceil(-0.3)}")
      |  print("${log(0)} ${log(z)} ${log1p(-1)} ${log(1)} ${exp(-inf)} ${exp(0)} ${exp(710)} ${exp(-746)}")
      |  print("${atan2(0, -1)} ${atan2(z, -1)} ${hypot(3, 4)} ${hypot(inf, 0.0 / 0.0)} ${cbrt(-8)} ${pow(0, 0)} ${pow(-8, 3)}")
      |  print("${tanh(-inf)} ${erf(inf)} ${gamma(172)} ${pow(2, 10)} ${log10(1000)} ${log2(8)} ${abs(tan(1) - 1.5574077246549023) < 1e-15}")
      |}""".stripMargin
  )(
    "-0.0 -0.0 -0.0 -0.0 -0.0 -0.0 -0.0",
    "-Infinity -Infinity -Infinity 0.0 0.0 1.0 Infinity 0.0",
    "3.141592653589793 -3.141592653589793 5.0 Infinity -2.0 1.0 -512.0",
    "-1.0 1.0 Infinity 1024.0 3.0 3.0 true"
  )

  testProgram(
    "an import by name wins over '*'",
    "import jez.math.*\nimport jez.math.precise.tan\nfn main(): Unit = print(\"${tan(1)} ${sqrt(4)}\")"
  )("1.5574077246549023 2.0")

  testMath(
    "written numbers, Float and Double",
    """fn main(): Unit = {
      |  vl f = 2f
      |  print("${sqrt(2)} ${sqrt(f)} ${pow(f, 0.5)} ${sqrt(4) + 1} ${1f + sqrt(4)}")
      |  print("${max(3, 5)} ${max(3, 5.5)} ${max(7L, 9)} ${max(f, 3)} ${min("ab".size, 1)}")
      |  print(List(1.0, 4.0, 9.0).map(x => sqrt(x)))
      |  print(List(3, 1, 2).reduce((a, b) => max(a, b)))
      |}""".stripMargin
  )("1.4142135623730951 1.4142135 1.4142135 3.0 3.0", "5 5.5 9 3.0 1", "List(1.0, 2.0, 3.0)", "3")

  testMath(
    "not a number, and zeros with a sign",
    """fn main(): Unit = {
      |  vl nan = 0.0 / 0.0
      |  print("${min(nan, 1)} ${min(1, nan)} ${max(nan, 1)} ${max(1, nan)} ${max(0f / 0f, 1)}")
      |  print("${min(0.0, -0.0)} ${max(-0.0, 0.0)} ${sign(-0.0)} ${abs(-0.0)}")
      |  print("${sqrt(nan)} ${pow(nan, 2)} ${sign(nan)} ${abs(nan)} ${clamp(nan, 0, 1)} ${floor(nan)}")
      |}""".stripMargin
  )("NaN NaN NaN NaN NaN", "-0.0 0.0 -0.0 0.0", "NaN NaN NaN NaN NaN NaN")

  testMath(
    "abs, sign, clamp and lerp",
    """fn main(): Unit = {
      |  print("${abs(-3)} ${abs(-3L)} ${abs(-2.5)} ${abs(-2.5f)} ${sign(-4)} ${sign(0L)} ${sign(2.5)}")
      |  print("${clamp(12, 0, 10)} ${clamp(-5L, 0, 9)} ${clamp(0.5, 0, 1)} ${clamp(3, 3, 3)}")
      |  print("${lerp(0, 10, 0.25)} ${lerp(0.1, 0.7, 1)} ${lerp(0.1, 0.7, 0)} ${lerp(3, 1, 2)} ${lerp(5, 5, 0.3)} ${lerp(0f, 1f, 0.5)}")
      |}""".stripMargin
  )("3 3 2.5 2.5 -1 0 1.0", "10 0 0.5 3", "2.5 0.7 0.1 -1.0 5.0 0.5")

  testMath(
    "rounding",
    """fn main(): Unit = {
      |  print("${round(2.5)} ${round(-2.5)} ${round(3.5)} ${round(2.4f)} ${round(0.49999999999999994)} ${round(4503599627370497.0)}")
      |  print("${round(1e300)} ${round(-1e300)}")
      |  print("${floor(-1.5)} ${ceil(-1.5)} ${trunc(-1.5)} ${floor(2.7f)} ${ceil(1e300) == 1e300}")
      |}""".stripMargin
  )("3 -3 4 2 0 4503599627370497", "9223372036854775807 -9223372036854775808", "-2.0 -1.0 -1.0 2.0 true")

  testMath(
    "angles",
    "fn main(): Unit = print(\"${sinpi(1)} ${cospi(0.5)} ${tanpi(0.25)} ${toDegrees(pi)} ${toRadians(180) == pi} ${atan2(0, -1) == pi} ${pi} ${e}\")"
  )("0.0 0.0 1.0 180.0 true true 3.141592653589793 2.718281828459045")

  private val pairs =
    val random = scala.util.Random(1)
    val sizes = List.fill(60)((random.nextLong() >> random.nextInt(64), random.nextLong() >> random.nextInt(64)))
    sizes ++ List((0L, 0L), (0L, -5L), (Long.MinValue, 6L), (Long.MaxValue, Long.MinValue), (1L << 62, 1L << 40))

  testMath(
    "gcd",
    s"fn main(): Unit = {\n${pairs.map((a, b) => s"print(gcd(${written(a)}, ${written(b)}))\n").mkString}print(gcd(-12, 18))\n}"
  )(pairs.map((a, b) => BigInt(a).gcd(BigInt(b)).toString) :+ "6"*)

  private val multiples = pairs.flatMap { (a, b) =>
    val result = if a == 0 || b == 0 then BigInt(0) else (BigInt(a) * BigInt(b)).abs / BigInt(a).gcd(BigInt(b))
    Option.when(result.isValidLong)((a, b, result))
  }

  testMath(
    "lcm",
    s"fn main(): Unit = {\n${multiples.map((a, b, _) => s"print(lcm(${written(a)}, ${written(b)}))\n").mkString}print(lcm(-4, 6))\n}"
  )(multiples.map(_._3.toString) :+ "12"*)

  private def written(number: Long): String = if number == Long.MinValue then s"(${number + 1}L - 1)" else s"${number}L"

  /** Runs one line in `main`, which stops the program. */
  private def testStop(code: String, message: String, release: Option[String] = None)(using munit.Location): Unit =
    test(s"stops: $code") {
      for mode <- BuildMode.values do
        val outcome = run(s"import jez.math.*; import jez.math.vector.{log as logs, dot}\nfn main(): Unit = {\n  $code\n}", mode)
        release match
          case Some(result) if mode == BuildMode.Release => assertEquals(outcome, Outcome(0, result + "\n", ""))
          case _ =>
            assertEquals(outcome.status, 1, mode)
            assert(outcome.errors.startsWith(s"test.jez:$message\n"), outcome.errors)
    }

  testStop("print(sqrt(-1))", "3:9: 'sqrt' has no result for -1.0")
  testStop("print(log(-1f))", "3:9: 'log' has no result for -1.0")
  testStop("print(asin(2))", "3:9: 'asin' has no result for 2.0")
  testStop("print(gamma(-1))", "3:9: 'gamma' has no result for -1.0")
  testStop("print(pow(-8, 0.5))", "3:9: 'pow' has no result for -8.0 and 0.5")
  testStop("print(round(0.0 / 0.0))", "3:9: 'round' has no result for NaN")
  testStop("print(clamp(3, 5, 1))", "3:9: 'clamp' needs a range, but got 5 to 1")
  testStop("print(clamp(3, 0, 0.0 / 0.0))", "3:9: 'clamp' needs a range, but got 0.0 to NaN")
  testStop("vl a = -2147483647 - 1; print(abs(a))", "3:33: the result doesn't fit in Int", Some("-2147483648"))
  testStop("vl a = 65536; print(lcm(a, 65537))", "3:23: the result doesn't fit in Int", Some("65536"))
  testStop("vl a = -9223372036854775807L - 1; print(gcd(a, 0))", "3:43: the result doesn't fit in Long", Some("-9223372036854775808"))

  test("wrong types") {
    def problem(code: String) =
      val source = s"import jez.math.*\nfn main(): Unit = {\n  vl n = 4\n  print($code)\n}"
      val executable = Files.createTempFile("jez-test", "")
      try Compiler().compile("test.jez", source, BuildMode.Development, executable).left.toOption.map(_.linesIterator.next())
      finally Files.deleteIfExists(executable): Unit
    assertEquals(problem("sqrt(n)"), Some("test.jez:4:9: this needs a Double or a Float, not Int. Convert it with '.toDouble'"))
    assertEquals(problem("sqrt(\"x\")"), Some("test.jez:4:9: this needs a Double or a Float, not String"))
    assertEquals(problem("gcd(1.5, 2)"), Some("test.jez:4:9: this needs a whole number, not Double"))
    assertEquals(problem("max(\"a\", \"b\")"), Some("test.jez:4:9: this needs a number, not String"))
    assertEquals(problem("max(n, 2.5)"), Some("test.jez:4:16: expected Int, found Double. Convert it with '.toInt'"))
    assertEquals(problem("_c_log(3)"), Some("test.jez:4:9: '_c_log' is not defined"))
  }

  testProgram(
    "own functions can have the names of functions in C",
    "import jez.math.sqrt\nfn log(x: Double): Double = x + 1\nfn pow(x: Double): Double = x * 2\nfn main(): Unit = print(\"${log(1)} ${pow(2)} ${sqrt(16)}\")"
  )("2.0 4.0 4.0")

  // Lengths around those of SIMD instructions (up to 8 numbers) and of the blocks of 256 in `vector.c`.
  // Some numbers are left to the exact functions. The tolerance is 2 steps of the last digit.
  private def vectorProgram(number: String, tolerance: String) =
    val names = List("sqrt", "exp", "log", "sin", "cos", "tanh")
    val checks = names.map { name =>
      s"""  vl ${name}s = v$name(xs)
         |  for (i : 0 until size) if (abs(${name}s[i] - $name(xs[i])) > abs($name(xs[i])) * $tolerance) print("$name(${"$"}{xs[i]}) is ${"$"}{${name}s[i]}")
         |  if (size == 259) print(${name}s[258])
         |""".stripMargin
    }
    s"""import jez.math.{abs, sqrt}
       |import jez.math.precise.*
       |import jez.math.vector.{${names.map(name => s"$name as v$name").mkString(", ")}}
       |fn compare(size: Int): Unit = {
       |  vl xs: Array[$number] = Array.tabulate(size) { i => (if (i % 50 == 13) i.to$number * 1000000 else 0.01 + i.to$number * 0.3) }
       |${checks.mkString}}
       |fn main(): Unit = for (size : List(0, 1, 2, 3, 4, 5, 7, 8, 9, 15, 16, 17, 19, 255, 256, 257, 259, 600)) compare(size)
       |""".stripMargin

  for (number, tolerance) <- List("Double" -> "4.5e-16", "Float" -> "1.2e-7") do
    test(s"functions for arrays of $number") {
      val source = vectorProgram(number, tolerance)
      val results = for (mode, options) <- List(BuildMode.Development -> Nil, BuildMode.Release -> Nil, BuildMode.Release -> List("-DJEZ_NO_FMA"))
        yield run(source, mode, options = options)
      // One line for each function: the numbers are close enough, and the same for every kind of processor.
      assertEquals((results.head.status, results.head.output.linesIterator.length, results.head.errors), (0, 6, ""), results.head.output.take(500))
      assertEquals(results.distinct.length, 1)
    }

  testProgram(
    "sums of arrays",
    """import jez.math.vector.*
      |fn main(): Unit = {
      |  for (size : List(0, 1, 15, 16, 17, 40)) {
      |    vl xs = Array.tabulate(size) { i => i.toDouble }
      |    vl fs = Array.tabulate(size) { i => i.toFloat }
      |    print("${sum(xs)} ${dot(xs, xs)} ${sum(fs)} ${dot(fs, fs)}")
      |  }
      |  print(exp(Array(0f, 1000f, -1000f, 0f / 0f)))
      |}""".stripMargin
  )(
    "0.0 0.0 0.0 0.0", "0.0 0.0 0.0 0.0", "105.0 1015.0 105.0 1015.0", "120.0 1240.0 120.0 1240.0", "136.0 1496.0 136.0 1496.0", "780.0 20540.0 780.0 20540.0",
    "Array(1.0, Infinity, 0.0, NaN)"
  )

  testStop("print(logs(Array(1.0, 0.0 / 0.0, -2.0)))", "3:9: 'log' has no result for -2.0")
  testStop("print(dot(Array(1.0), Array(1.0, 2.0)))", "3:9: 'dot' needs arrays of the same size, but got 1 and 2")

  testMath(
    "'max' in a dataset",
    """record P(name: String, age: Int, low: Int)
      |fn main(): Unit = {
      |  vl people = Dataset(P("a", 3, 9), P("a", 7, 1))
      |  print(people.groupBy(name).agg(name, max(age)))
      |  print(people.map(p => max(p.age, p.low)))
      |  print(people.map((name, max(age, low))))
      |  print(people.groupBy(name).agg(name, max(max(age, low))))
      |}""".stripMargin
  )("Dataset((a, 7))", "Dataset(9, 7)", "Dataset((a, 9), (a, 7))", "Dataset((a, 9))")

  testMath(
    "own names win over constants",
    """fn main(): Unit = {
      |  vl e = 5
      |  print(List(1, 2).map(e => e * 2))
      |  print(e)
      |}""".stripMargin
  )("List(2, 4)", "5")
