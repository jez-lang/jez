package jez

import jez.lower.BuildMode

/** Checks `jez.sketches`. The errors that it allows are larger than those of the sketches, but not by much. */
class SketchSuite extends ProgramChecks:

  private def program(body: String): String =
    s"""import jez.sketches.*
       |import jez.random.Random
       |record User(id: Int, name: String)
       |record Visit(id: Int, name: String, ms: Int)
       |enum Kind {
       |  case None2
       |  case Some2(n: Int)
       |}
       |fn isNear(estimate: Double, exact: Double, error: Double): Bool = estimate >= exact - error && estimate <= exact + error
       |fn main(): Unit = {
       |$body
       |}""".stripMargin

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body.stripMargin))(expected*)

  testBody(
    "count different values",
    """for (n : List(0, 1, 500, 3000, 100000)) {
      |  vl all = HyperLogLog.from((0 until n).map(i => "user $i"))
      |  vl joined = HyperLogLog.from((0 until n / 2).map(i => "user $i")) + HyperLogLog.from((n / 3 until n).map(i => "user $i"))
      |  print("${isNear(all.count.toDouble, n.toDouble, n.toDouble * 0.03)} ${all.count == joined.count}")
      |}
      |print(HyperLogLog[Int]().add(1).add(1).add(2))
      |vl rough = HyperLogLog.from(0 until 100000, precision = 6)
      |print(isNear(rough.count.toDouble, 100000.0, 40000.0))"""
  )("true true", "true true", "true true", "true true", "true true", "HyperLogLog(2)", "true")

  testBody(
    "values that are equal count once",
    """print(HyperLogLog.from(List(User(1, "a"), User(1, "a"), User(1, "b"), User(2, "a"))).count)
      |print(HyperLogLog.from(List(Kind.None2, Kind.Some2(1), Kind.Some2(2), Kind.Some2(1))).count)
      |print(HyperLogLog.from(List(Map(1 -> 2, 3 -> 4), Map(3 -> 4, 1 -> 2), Map(1 -> 4, 3 -> 2))).count)
      |print(HyperLogLog.from(List(Vector(1, 2), Vector(2, 1), Vector(1, 2))).count)
      |print(HyperLogLog.from(List(Set(1, 2), Set(2, 1))).count)
      |print(HyperLogLog.from(List(0.0, -0.0, 1.0, 0.0 / 0.0)).count)
      |print(HyperLogLog.from(List(Decimal("1.0"), Decimal("1.00"), Decimal("1"), Decimal("10"))).count)
      |print(HyperLogLog.from(List((1, true), (1, false), (1, true))).count + HyperLogLog.from(List("h", "e", "l", "l", "o")).count)"""
  )("3", "3", "2", "2", "1", "3", "2", "6")

  testBody(
    "a filter that finds all its values",
    """vl seen = BloomFilter.from(0 until 20000)
      |print("${(0 until 20000).forall(seen.mayContain(_))} ${(20000 until 120000).count(seen.mayContain(_)) < 1500}")
      |vl strict = BloomFilter.from((0 until 1000).map(i => "n$i"), errors = 0.0001)
      |print("${(0 until 1000).forall(i => strict.mayContain("n$i"))} ${(1000 until 11000).count(i => strict.mayContain("n$i")) < 10}")
      |vl a = BloomFilter[String](100).add("a")
      |vl both = a + BloomFilter[String](100).add("b")
      |print("${both.mayContain("a")} ${both.mayContain("b")} ${a.mayContain("b")} ${BloomFilter[Int](5).mayContain(1)} $a")"""
  )("true true", "true true", "true true false false BloomFilter(100, 0.01)")

  testBody(
    "the most frequent values",
    """vl random = Random(5)
      |vl values = (0 until 60000).toVector.map(_ => (1.0 / (random.double() + 0.00001)).toInt)
      |vl exact = values.groupBy(x => x).toVector.map(p => (p[0], p[1].size.toLong)).sorted(_[1], reverse = true)
      |fn check(sketch: HeavyHitters[Int]): Unit = {
      |  vl top = sketch.top(5)
      |  vl isRight = top.zipWithIndex.forall(p => p[0][0] == exact[p[1]][0] && p[0][1] >= exact[p[1]][1] && p[0][1] - exact[p[1]][1] <= sketch.error)
      |  print("$isRight ${sketch.error > 0L} ${sketch.error <= 60000L / 101L} ${sketch.total}")
      |}
      |check(HeavyHitters.from(values, size = 100))
      |check(HeavyHitters.from(values.take(20000), size = 100) + HeavyHitters.from(values.drop(20000), size = 100))
      |vl words = HeavyHitters.from("a b a c a b".split(" ")).add("d", times = 5L)
      |print("${words.top(2)} ${words.error} ${words.total} ${words.top(0)} ${HeavyHitters[Int]().top(3)}")"""
  )("true true true 60000", "true true true 60000", "Vector((d, 5), (a, 3)) 0 11 Vector() Vector()")

  testBody(
    "quantiles",
    """vl random = Random(3)
      |for (n : List(150, 40000)) {
      |  vl values = random.shuffled(0 until n)
      |  vl all = Quantiles.from(values)
      |  vl joined = Quantiles.from(values.take(n / 3)) + Quantiles.from(values.drop(n / 3))
      |  vl parts = List(0.01, 0.25, 0.5, 0.9, 0.99)
      |  vl sizes = n.toDouble
      |  print("${parts.forall(p => isNear(all.quantile(p).toDouble / sizes, p, 0.02) && isNear(joined.quantile(p).toDouble / sizes, p, 0.02))} ${all.quantile(0.0)} ${all.quantile(1.0)} ${joined.count} ${isNear(all.rank(n / 4), 0.25, 0.02)}")
      |}
      |vl words = Quantiles.from(List("b", "c", "a"))
      |print("${words.quantile(0.5)} ${words.quantile(0.34)} ${words.quantile(0.33)} ${words.rank("b") > 0.6} $words")"""
  )("true 0 149 150 true", "true 0 39999 40000 true", "b b a true Quantiles(3 values)")

  testBody(
    "a fair sample",
    """vl counts = Array.fill(20, 0)
      |for (s : 0 until 4000)
      |  for (x : (Sample.from(0 until 12, 5, seed = s.toLong) + Sample.from(12 until 20, 5, seed = s.toLong)).values) counts[x] += 1
      |print(counts.forall(c => c > 850 && c < 1150))
      |vl one = Sample.from(0 until 1000, 3, seed = 9L)
      |print("${one.values == Sample.from(0 until 1000, 3, seed = 9L).values} ${one.values.toSet.size} ${one.count}")
      |print("${Sample.from(1 to 3, 5).values.sorted} ${Sample[Int](4).values}")"""
  )("true", "true 3 1000", "Vector(1, 2, 3) Vector()")

  testBody(
    "older sketches stay as they were",
    """for (n : List(3, 199, 3000)) {
      |  vl xs = (0 until n).toVector
      |  vl h = HyperLogLog.from(xs)
      |  vl b = BloomFilter.from(xs)
      |  vl g = HeavyHitters.from(xs, size = 50)
      |  vl q = Quantiles.from(xs)
      |  vl s = Sample.from(xs, 20, seed = 3L)
      |  fn all: String = "${h.count} ${(0 until 30000).count(b.mayContain(_))} ${g.top(3)} ${g.error} ${(0 to 10).map(i => q.quantile(i.toDouble / 10.0))} ${s.values}"
      |  vl before = all
      |  mt h2 = h
      |  mt b2 = b
      |  mt g2 = g
      |  mt q2 = q
      |  mt s2 = s
      |  for (i : 0 until 2000) {
      |    h2 = h2.add(i + 100000)
      |    b2 = b2.add(i + 10000)
      |    g2 = g2.add(i % 7 + 100000)
      |    q2 = q2.add(-i)
      |    s2 = s2.add(-i)
      |  }
      |  vl sizes = Vector((h + h2).count, (h2 + h).count, (b + b2 + b).expected.toLong, (g + g2).total, (g2 + g).total, (q + q2).count, (q2 + q).count, (s + s2).count)
      |  print("${all == before} ${sizes.drop(3)} ${sizes[0] == sizes[1]}")
      |}"""
  )(
    "true Vector(2006, 2006, 2006, 2006, 2006) true",
    "true Vector(2398, 2398, 2398, 2398, 2398) true",
    "true Vector(8000, 8000, 8000, 8000, 8000) true"
  )

  testBody(
    "estimates in a Dataset",
    """vl rows = (0 until 30000).toVector.map(i => Visit((i.toLong * 7919L % 10007L).toInt, "n${i % 3}", i % 1000)).toDataset
      |vl part = 0.5
      |vl found = rows.groupBy(name).agg(name, approxCountDistinct(id), approxQuantile(ms, part), approxTop(ms % 2, 1)).sorted(name).toVector
      |for (row : found) print("${row[0]} ${isNear(row[1].toDouble, 10000.0, 300.0)} ${isNear(row[2].toDouble, 500.0, 25.0)} ${row[3]}")
      |print(rows.agg(approxCountDistinct(name)))
      |vl few = List(Visit(1, "a", 5), Visit(2, "a", 7), Visit(3, "b", 1)).toDataset
      |print(few.map((id, approxQuantile(ms, 1.0).over(Window.partitionBy(name)))))"""
  )("n0 true true Vector((0, 5000))", "n1 true true Vector((1, 5000))", "n2 true true Vector((0, 5000))", "Dataset(3)", "Dataset((1, 7), (2, 7), (3, 1))")

  test("what sketches can't do") {
    for
      (body, message) <- List(
        "HyperLogLog[Int](3).add(1)" -> "the precision of a HyperLogLog is from 4 to 18, not 3",
        "HyperLogLog[Int](5) + HyperLogLog[Int](6)" -> "can't join sketches with the precisions 5 and 6",
        "BloomFilter[Int](0).add(1)" -> "a BloomFilter needs at least 1 expected value, not 0",
        "BloomFilter[Int](5, 1.0).add(1)" -> "the errors of a BloomFilter are above 0 and below 1, not 1.0",
        "HeavyHitters[Int](0).add(1)" -> "the size of HeavyHitters is from 1 to 100000000, not 0",
        "HeavyHitters[Int]().add(1, times = -1L)" -> "can't add a value -1 times",
        "Quantiles[Int]().quantile(0.5)" -> "'quantile' needs at least one value",
        "Quantiles.from(List(1)).quantile(1.5)" -> "a quantile is from 0 to 1, not 1.5",
        "Sample[Int](0).add(1)" -> "a Sample needs a size of at least 1, not 0"
      )
    do
      val outcome = run(program(s"print($body)"), BuildMode.Development)
      assertEquals(outcome.status, 1, body)
      assert(outcome.errors.contains(message), outcome.errors)
  }
