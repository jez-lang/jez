package jez

import jez.lower.{BuildMode, Lowering}
import jez.typed.Typer

/** A `Dataset` gives the same rows in the same order, no matter how many threads work on it. */
class DatasetWorkersSuite extends WorkerChecks:

  private val types =
    """import jez.time.*
      |import jez.random.Random
      |record Shop(name: String, area: Int)
      |record Place(city: String, zone: Int)
      |record Sale(id: Int, shop: String, item: Int, price: Double, day: Int, place: Place, note: String+)
      |class Counter(mt n: Int) { fn next(): Int = { n += 1; n } }
      |fn sale(i: Int): Sale =
      |  Sale(i, "shop ${i * 7919 % 97}", i * 31 % 1009, (i * 7 % 1000).toDouble / 7, i * 13 % 365, Place("city ${i % 11}", i % 5), if (i % 3 == 0) None else Some("n$i"))
      |fn digest(texts: Vector[String]): Long = {
      |  mt sum = 7L
      |  for (text : texts) for (c : text) sum = (sum * 31L + c.toInt.toLong) % 1000000007L
      |  sum
      |}
      |fn show[T](name: String, rows: Dataset[T]): Unit = {
      |  vl all = rows.toVector
      |  print("$name ${all.size} ${rows.size} ${digest(all.map(x => "$x"))} ${rows.headOption}")
      |}
      |fn slow(x: Int): Int = { mt y = x; for (i : 1 to 200) y = (y * 31 + i) % 1000003; y }
      |""".stripMargin

  private def program(body: String): String = s"${types}fn main(): Unit = {\n${body.stripMargin}\n}\n"

  /** Compares the output of one worker with that of several, and looks for races. */
  private def testSame(name: String, body: String)(expected: Option[String] = None)(using munit.Location): Unit =
    test(name) {
      for mode <- BuildMode.values do
        val outcomes = runWith(program(body), mode, List(1, 2, 3, 8))
        assertEquals((outcomes.head.status, outcomes.head.errors), (0, ""), mode)
        for text <- expected do assertEquals(outcomes.head.output, text, mode)
        for outcome <- outcomes.tail do assertEquals(outcome, outcomes.head, mode)
    }
    test(s"$name has no races") {
      val outcomes = runWith(program(body), BuildMode.Release, List(1, 4), List("-fsanitize=thread"))
      assertEquals(outcomes.last, outcomes.head)
      assertEquals(outcomes.head.errors, "")
    }

  testSame(
    "every operation",
    """vl rows = (0 until 30000).map(sale(_))
      |vl sales = rows.toDataset
      |vl shops = (0 until 90).map(i => Shop("shop $i", i)).toDataset
      |vl limit = 200
      |print(sales.toVector == rows)
      |show("filter", sales.filter(day < limit).filter(price > 50))
      |show("map", sales.map((id, price * 2, place.city, note)))
      |show("records", sales.map(place))
      |show("texts", sales.filter(item > 500).map("$id $price"))
      |show("take", sales.filter(day > 300).take(2500))
      |show("sorted", sales.sorted(desc(price), shop))
      |show("ties", sales.sorted(day))
      |show("reversed", sales.sorted(day, reverse = true))
      |show("sorted parts", sales.filter(day > 30).map((day, id)).sorted(p => p[0]))
      |show("groups", sales.groupBy(shop).agg(shop, count(), sum(price), avg(price), min(id), max(note.map(_.size).getOrElse(0)), first(id), last(id)))
      |show("many groups", sales.groupBy(id).agg(sum(price) as total, first(note)))
      |show("two keys", sales.groupBy(place, day).agg(countDistinct(item), max(price)))
      |show("filtered groups", sales.groupBy(item).agg(item, sum(price) as total).filter(total > 2000).sorted(total))
      |print(sales.groupBy(shop).toMap.map((k, v) => (k, v.map(_.id).sum)) == rows.groupBy(_.shop).map((k, v) => (k, v.map(_.id).sum)))
      |show("join", sales.join(shops, _.shop == _.name).filter(area > 10))
      |show("join rest", sales.join(shops, (s, o) => s.shop == o.name && s.day > o.area).map((id, area)))
      |show("large join", sales.filter(day < 100).join(sales.filter(item < 90), _.item == _.item).map(p => (p[0].id, p[1].id, p[1].shop)))
      |show("left join", sales.leftJoin(shops, _.shop == _.name).map((id, _[1].map(_.name))))
      |show("grouped join", sales.join(shops, _.shop == _.name).groupBy(name).agg(name, sum(price)))
      |show("windows", sales.map((id, rowNumber().over(Window.partitionBy(shop).orderBy(desc(price))), sum(price).over(Window.partitionBy(day)), lag(note).over(Window.orderBy(id)))))
      |show("kept", sales.filter(day > 100).collect().filter(zone => zone.place.zone == 1))
      |show("nothing", sales.filter(id < 0).map(shop))
      |show("nested", sales.filter(id % 500 == 0).map(s => shops.filter(area < s.day).size))
      |show("whole numbers", (0 until 30000).toDataset.map(x => slow(x)).filter(x => x % 2 == 0).sorted(x => x))"""
  )()

  testSame(
    "steps that others can notice stay in order",
    """vl numbers = (0 until 6000).toDataset
      |vl counter = Counter(0)
      |vl counted = numbers.map(x => (slow(x), counter.next())).toVector
      |print((0 until 6000).forall(i => counted[i][1] == i + 1))
      |vl seen = MtVector[Int]()
      |print(numbers.filter(x => { seen.add(x); slow(x) > 0 }).size)
      |print(seen.toVector == (0 until 6000).toVector)
      |vl random = Random(5)
      |vl other = Random(5)
      |print(numbers.map(x => random.int(0 until 1000)).toVector == (0 until 6000).map(x => other.int(0 until 1000)))
      |vl noisy = numbers.map(x => { if (slow(x) % 1000 == 0) print("at $x"); x }).size
      |vl objects = numbers.map(x => Counter(slow(x) % 1000)).filter(c => c.next() > 0).collect()
      |print(objects.map(c => c.next()).toVector.sum - numbers.map(x => slow(x) % 1000).toVector.sum)
      |vl grouped = numbers.groupBy(x => counter.next() % 3).agg(count()).toVector
      |print("$grouped ${counter.n}")"""
  )()

  testSame(
    "in Futures, in a Shared, and in other steps",
    """vl numbers = (0 until 20000).toDataset
      |vl works = (1 to 6).map(i => Future { numbers.map(x => slow(x + i)).filter(x => x % 3 == 0).groupBy(x => x % 100).agg(count()).size })
      |print(works.map(_.await()))
      |vl shared = Shared(Counter(0))
      |vl added = (1 to 4).map(i => Future { shared.use { c => c.n += numbers.map(x => slow(x + i) % 10).filter(x => x > i).size } })
      |added.foreach(_.await())
      |print(shared.use(c => c.n))
      |print(shared.use(c => (1 to 100).toVector.parallel.map(x => slow(x) % 10).sum))
      |print((1 to 8).parallel.map(i => numbers.map(x => slow(x + i)).sorted(x => x).take(1).toVector[0]))
      |print(numbers.filter(x => x < 40).map(x => numbers.filter(y => y % 40 == x).map(y => slow(y) % 1000).toVector.sum).toVector.sum)"""
  )()

  test("a time limit ends the work on a Dataset, and nothing leaks") {
    val body =
      """vl numbers = (0 until 200000).toDataset
        |vl long = Future { numbers.map(x => (1 to 50).map(i => slow(x + i)).sum).sorted(x => x).size }
        |vl watch = Stopwatch()
        |print(long.await(20.milliseconds))
        |long.cancel()
        |print(watch.elapsed < 5.seconds)"""
    val outcomes = runWith(program(body), BuildMode.Development, List(2, 4))
    for outcome <- outcomes do assertEquals((outcome.status, outcome.output.linesIterator.toList.last, outcome.errors), (0, "true", ""))
  }

  test("work on a Dataset leaks nothing, wherever it is cancelled") {
    val body =
      """vl work = Future {
        |  vl rows = (0 until 9000).map(i => (slow(i) % 700, "t$i")).toDataset
        |  vl small = rows.filter(p => p[0] < 30)
        |  vl groups = rows.groupBy(p => p[0]).agg(count(), first(p => p[1])).size
        |  vl joined = rows.join(small, (a, b) => a[0] == b[0]).map(p => "${p[0][1]} ${p[1][1]}").size
        |  groups + joined + rows.sorted(p => p[1]).toVector.size
        |}
        |sleep(30.milliseconds)"""
    val outcomes = runWith(program(body), BuildMode.Development, List(1, 4), environments = (0 to 120 by 3).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    assertEquals(outcomes.distinct, List(Outcome(0, "", "")))
  }

  test("a mistake in a step") {
    val body = "vl xs = (1 to 1000).toVector\nprint((0 to 20000).toDataset.map(x => xs[if (slow(x) >= 0 && x == 15000) 1000 else 1]).size)"
    for outcome <- runWith(program(body), BuildMode.Release, List(1, 2, 8)) do
      assertEquals((outcome.status, outcome.output), (1, ""))
      assert(outcome.errors.contains("there is no element 1000, because the size is 1000"), outcome.errors)
  }

  /** Whether the compiler lets several threads do each of the steps. */
  private def answers(body: String): List[Boolean] =
    val loaded = Loader.load("test.jez", program(body), Packages.none)
    val found = for
      checked <- loaded.files.flatMap(Typer.checkAll)
      lowered <- Lowering.lower(checked, BuildMode.Development, loaded.sources)
    yield lowered.functions.filter(_.name.startsWith(".answer ")).map(_.body).collect { case core.Expr.BoolConst(value) => value }
    found.fold(problems => fail(problems.toString), identity)

  test("what keeps the work on one thread") {
    val start = "vl numbers = (0 until 10).toDataset\nvl limit = 5\nvl counter = Counter(0)\nmt changing = 3\nchanging += 1\n"
    def usesAll(step: String, before: String = ""): Boolean = !answers(s"$start$before\nprint(numbers.$step.size)").contains(false)
    for step <- List("filter(x => x > limit)", "map(x => \"$x\")", "map(x => x.toDouble.toInt)", "sorted(x => -x)", "groupBy(x => x % 2).agg(count(), sum(x => x))", "filter(x => x > changing)", "map(x => sale(x))") do
      assert(usesAll(step), step)
    for step <- List("filter(x => counter.next() > x)", "map(x => { print(x); x })", "map(x => Random.int(0 until 5))", "map(x => Counter(x))", "map(x => Array(x))", "map(x => Instant.now())", "map(x => { sleep(1.seconds); x })") do
      assert(!usesAll(step), step)
    // The compiler doesn't know which function this is, so it looks at both.
    assert(usesAll("filter(f)", "vl f = if (limit > 3) (x: Int) => x > 2 else (x: Int) => x > limit"))
    assert(!usesAll("filter(f)", "vl f = if (limit > 3) (x: Int) => x > 2 else (x: Int) => x > counter.n"))
  }
