package jez

/** Checks `jez.math.statistics`, and the distributions of `jez.random`. */
class StatisticsSuite extends ProgramChecks:

  testProgram("statistics of collections", """import jez.math.statistics.*
    |fn main(): Unit = {
    |  vl xs = List(1, 2, 2, 3, 10)
    |  print("${mean(xs)} ${median(xs)} ${quantiles(xs, List(0.0, 0.25, 1.0))} ${variance(List(1, 3))} ${deviation(List(1.0, 3.0))} ${variance(List(1, 3), sample = true)}")
    |  print("${covariance(List(1, 2, 3), List(2.0, 4.0, 6.0), sample = true)} ${correlation(List(1, 2, 3), List(2, 4, 6))} ${correlation(List(1, 2), List(2, 1))} ${weightedMean(List(1, 3), List(3, 1))}")
    |  print(histogram(xs, 3))
    |  print("${histogram(List(0.1, 0.2, 0.3, 0.7), 10, Some(0.0), Some(1.0)).counts} ${histogram(List(5, 5), 2).densities}")
    |  print(Vector('a', 'b').join("-"))
    |}""".stripMargin)(
    "3.6 2.0 Vector(1.0, 2.0, 10.0) 1.0 1.0 2.0",
    "2.0 1.0 -1.0 1.5",
    "Histogram(Vector(1.0, 4.0, 7.0, 10.0), Vector(4, 0, 1))",
    "Vector(0, 1, 1, 1, 0, 0, 0, 1, 0, 0) Vector(0.0, 2.0)",
    "a-b")

  testProgram("statistics of very large, very small and equal numbers", """import jez.math.abs
    |import jez.math.statistics.*
    |fn near(a: Double, b: Double): Bool = abs(a / b - 1) < 1e-12
    |fn main(): Unit = {
    |  vl big = List(1.0e308, 1.0e308)
    |  vl pair = List(-1.0e200, 1.0e200)
    |  vl same = List(0.1, 0.1, 0.1)
    |  print("${mean(big)} ${variance(big)} ${median(List(-1.0e308, 1.0e308))} ${near(correlation(pair, pair), 1)} ${weightedMean(big, List(1.0, 1.0))}")
    |  print("${mean(same)} ${variance(same)} ${correlation(same, same)} ${weightedMean(same, List(0.1, 0.7, 0.3))} ${variance(List(7))}")
    |  print("${near(variance(List(0.0, 2.5e154)), 1.5625e308)} ${variance(pair)} ${near(deviation(pair), 1e200)} ${near(deviation(List(0.0, 2e-200)), 1e-200)} ${near(covariance(pair, List(1e-200, 3e-200)), 1)}")
    |  print("${near(correlation(List(-1.7e308, 1.7e308, 1.7e308), List(5e-324, 0.0, 0.0)), -1)} ${near(correlation(List(1e-300, 2e-300, 3e-300), List(3e200, 2e200, 1e200)), -1)}")
    |  print("${variance(List(1e9 + 1, 1e9 + 2, 1e9 + 3), sample = true)} ${weightedMean(List(1, 3), List(1e308, 1e308))} ${weightedMean(List(1, 3), List(5e-324, 5e-324))} ${weightedMean(List(1, 1e308), List(1, 0))}")
    |  print("${mean(List(1.0 / 0.0, 1.0))} ${variance(List(1.0 / 0.0, 1.0))} ${quantile(List(1.0 / 0.0, 1.0 / 0.0), 0.3)} ${mean(List(0.0 / 0.0, 1.0))}")
    |}""".stripMargin)(
    "1.0E308 0.0 0.0 true 1.0E308",
    "0.1 0.0 NaN 0.1 0.0",
    "true Infinity true true true",
    "true true",
    "1.0 2.0 2.0 1.0",
    "Infinity NaN Infinity NaN")

  testProgram("histograms with little room", """import jez.math.abs
    |import jez.math.statistics.*
    |fn main(): Unit = {
    |  for (v : List(0.0, 1e20, -1e20, 1.7976931348623157e308, -1.7976931348623157e308, 5e-324)) for (parts : List(1, 2, 7, 1000)) {
    |    vl h = histogram(List(v, v), parts)
    |    vl d = h.densities
    |    vl rises = (0 until parts).forall(i => h.edges[i] < h.edges[i + 1])
    |    vl area = (0 until parts).map(i => d[i] * (h.edges[i + 1] - h.edges[i])).sum
    |    if (h.counts.sum != 2 || !rises || abs(area - 1) > 1e-9) print("$v $parts: $h $area")
    |  }
    |  print(histogram(List(1.0, 1.0000000000000002), 4).counts)
    |  print(histogram(List(1.0, 1.0000000000000002), 1, Some(1.0), Some(1.0000000000000002)).counts)
    |  print(histogram(List(5.0), 2, Some(0.0), Some(1.0)).densities)
    |}""".stripMargin)(
    "Vector(0, 0, 2, 0)", "Vector(2)", "Vector(0.0, 0.0)")

  testProgram("random distributions", """import jez.collections.*
    |import jez.math.abs
    |import jez.math.statistics.*
    |import jez.random.Random
    |fn main(): Unit = {
    |  vl r = Random(7)
    |  vl n = 100000
    |  // Both the mean and the variance have to be right.
    |  fn check(wanted: Double, spread: Double, next: () => Double): Bool = {
    |    vl all = (0 until n).map(_ => next()).toVector
    |    vl off = mean(all) - wanted
    |    off * off < 16 * spread / n.toDouble && abs(variance(all) / spread - 1) < 0.05
    |  }
    |  print(check(3, 9, () => r.exponential(3)))
    |  print(List(0.5, 9.99, 10.0, 40.0, 1e6).map(m => check(m, m, () => r.poisson(m).toDouble)))
    |  print(List((10, 0.3), (1000, 0.3), (50, 0.9), (2147483647, 1e-9)).map((t, p) => check(t.toDouble * p, t.toDouble * p * (1 - p), () => r.binomial(t, p).toDouble)))
    |  print(List(0.3, 1.0, 7.5).map(k => check(2 * k, 4 * k, () => r.gamma(k, 2))))
    |  vl picks = r.picksBy(List("a", "b", "c", "d"), n, x => if (x == "a") 1 else if (x == "b") 3 else if (x == "c") 0 else 6)
    |  print("${abs(picks.count(_ == "a") - 10000) < 400} ${picks.contains("c")} ${abs(picks.count(_ == "d") - 60000) < 700} ${r.pickBy(List(1, 2), _.toDouble - 1)}")
    |  print("${r.poisson(0)} ${r.binomial(5, 0)} ${r.binomial(5, 1)} ${Random(1).exponential() == Random(1).exponential()}")
    |}""".stripMargin)(
    "true",
    "List(true, true, true, true, true)",
    "List(true, true, true, true)",
    "List(true, true, true)",
    "true false true 2",
    "0 0 5 true")

  for (code, message) <- List(
      "mean(List[Int]())" -> "'mean' needs at least one number",
      "correlation(List(1, 2), List(1))" -> "'correlation' needs as many numbers on both sides, but got 2 and 1",
      "histogram(List(1.0), 4, Some(1.0), Some(1.0000000000000002))" -> "there is no room for 4 parts between 1.0 and 1.0000000000000002",
      "histogram(List(1.0 / 0.0))" -> "'histogram' needs a range, but got Infinity to Infinity",
      "Random.pickBy(List(1, 2), _ => 0)" -> "the weights need a sum above 0, not 0.0",
      "Random.binomial(3, 1.5)" -> "a chance must be from 0 to 1, not 1.5"
    )
  do
    test(s"a program with $code stops") {
      val outcome = run(s"import jez.math.statistics.*\nimport jez.random.Random\nfn main(): Unit = print($code)\n", jez.lower.BuildMode.Development)
      assert(outcome.errors.contains(message), outcome.errors)
    }
