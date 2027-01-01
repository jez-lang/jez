package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** The steps of a `Dataset` for rows with a time, compared with a plain Scala version of each. */
class TimeSeriesSuite extends WorkerChecks:

  private case class Reading(sensor: Int, at: Long, value: Int)

  /** The same rows as 'readings' makes in jez. Some times are equal. */
  private def readings(count: Int, sensors: Int): Vector[Reading] =
    Vector.tabulate(count)(i => Reading((i * 7919L % sensors).toInt, i * 104729L % (count * 30L + 7) / 60 * 60, (i * 31L % 1009).toInt - 500))

  private val types =
    """import jez.time.*
      |record Reading(sensor: Int, at: Instant, value: Int)
      |fn readings(count: Int, sensors: Int): Dataset[Reading] = (0 until count).map { i =>
      |  vl n = i.toLong
      |  Reading((n * 7919L % sensors.toLong).toInt, Instant.ofSeconds(n * 104729L % (count.toLong * 30L + 7L) / 60L * 60L), (n * 31L % 1009L).toInt - 500)
      |}.toVector.toDataset
      |""".stripMargin

  private def program(body: String): String = s"${types}fn main(): Unit = {\n${body.stripMargin}\n}\n"

  /** Runs the program in both kinds of build, with one and with several threads. */
  private def testReference(name: String, body: String)(expected: => Seq[String])(using munit.Location): Unit =
    test(name) {
      val wanted = lines(expected)
      for mode <- BuildMode.values; outcome <- runWith(program(body), mode, List(1, 3, 8)) do
        assertEquals(outcome, Outcome(0, wanted, ""), mode)
    }

  /** The messages of the errors. */
  private def errorsOf(source: String): List[String] =
    val executable = Files.createTempFile("jez-test", "")
    val errors =
      try Compiler().compile("test.jez", source, BuildMode.Development, executable, NativePackages.all).left.getOrElse("")
      finally Files.deleteIfExists(executable): Unit
    errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse(""))

  // Groups by interval

  private def perInterval(rows: Vector[Reading], step: Long): Seq[String] =
    rows.groupBy(r => (r.at / step * step, r.sensor)).toSeq.sortBy(_._1).map { case ((start, sensor), found) =>
      s"$sensor $start ${found.map(_.value).sum} ${found.size}"
    }

  for (count, sensors) <- List((0, 3), (1, 1), (500, 1), (20000, 7), (20000, 5000)) do
    testReference(
      s"groups by interval, $count rows and $sensors sensors",
      s"""vl hours = readings($count, $sensors).groupBy(sensor, at.floor(15.minutes) as start).agg(sensor, start, sum(value) as total, count() as many)
         |for (row : hours.sorted(start, sensor)) print("$${row[0]} $${row[1].toSeconds} $${row[2]} $${row[3]}")"""
    )(perInterval(readings(count, sensors), 900))

  testReference(
    "the name of a key is a column later",
    """vl data = readings(100, 2)
      |vl found = data.groupBy((sensor + 1) as number).agg(number, count() as many)
      |print(found.filter(number == 2).map((number, many)).sorted(number))
      |print(data.groupBy(at.floor(1.hours) as start).agg(max(value) as most).size)
      |print(data.groupBy(sensor % 2).agg(count()).size)"""
  )(Seq("Dataset((2, 50))", s"${readings(100, 2).map(_.at / 3600).distinct.size}", "2"))

  testMistakes("a key with the name of a field", program("""  print(readings(3, 1).groupBy(at.floor(1.hours) as value).agg(count()))"""))(
    "test.jez:8:32: there is a column 'value' already. Give the key another name"
  )

  testMistakes("two keys with one name", program("""  print(readings(3, 1).groupBy(at.floor(1.hours) as x, sensor + 1 as x).agg(count()))"""))(
    "test.jez:8:56: two keys are called 'x'"
  )

  // The closest earlier row

  private def latest(left: Vector[Reading], right: Vector[Reading], fits: (Long, Long) => Boolean, isLater: Boolean): Seq[String] =
    left.map { mine =>
      val found = right.zipWithIndex.filter((other, _) => other.sensor == mine.sensor && fits(mine.at, other.at))
      val partner = found.maxByOption((other, index) => (if isLater then -other.at else other.at, index))
      s"${mine.value} ${partner.fold(-1000)(_._1.value)}"
    }

  private val comparisons = List[(String, String, (Long, Long) => Boolean, Boolean)](
    (">=", "t.at >= q.at", _ >= _, false),
    (">", "t.at > q.at", _ > _, false),
    ("<=", "t.at <= q.at", _ <= _, true),
    ("<", "q.at > t.at", _ < _, true)
  )

  private def joinLatest(condition: String): String =
    s"for (row : left.joinLatest(right, (t, q) => t.sensor == q.sensor && $condition)) print(\"$${row[0].value} $${row[1].map(_.value).getOrElse(-1000)}\")"

  for (symbol, condition, fits, isLater) <- comparisons do
    for (count, others, sensors) <- List((0, 5, 1), (5, 0, 1), (300, 40, 1), (20000, 700, 5), (3000, 3000, 900)) do
      testReference(
        s"joins the closest row with $symbol, $count and $others rows of $sensors sensors",
        s"""vl left = readings($count, $sensors)
           |vl right = readings($others, $sensors)
           |${joinLatest(condition)}"""
      )(latest(readings(count, sensors), readings(others, sensors), fits, isLater))

  testReference(
    "joins the closest row without keys, by numbers and in chunks of a file",
    """record Price(at: Double, price: Int)
      |vl trades = Dataset(Price(0.5, 1), Price(2.0, 2), Price(0.0 / 0.0, 3), Price(9.0, 4))
      |vl quotes = Dataset(Price(2.0, 20), Price(1.0, 10), Price(0.0 / 0.0, 30), Price(2.0, 21))
      |print(trades.joinLatest(quotes, (t, q) => t.at >= q.at).map((_[0].price, _[1].map(_.price))))
      |print(trades.joinLatest(quotes, (t, q) => t.at <= q.at).map((_[0].price, _[1].map(_.price))))
      |print(trades.joinLatest(quotes, _.price * 10 >= _.price).map((_[0].price, _[1].map(_.price))))"""
  )(Seq(
    "Dataset((1, None), (2, Some(21)), (3, None), (4, Some(21)))",
    "Dataset((1, Some(10)), (2, Some(21)), (3, None), (4, None))",
    "Dataset((1, Some(10)), (2, Some(20)), (3, Some(30)), (4, Some(30)))"
  ))

  testReference(
    "joins the closest row to a dataset in chunks",
    """vl _ = readings(3000, 3).writeJsonl("trades.jsonl")
      |vl quotes = readings(100, 3)
      |vl inChunks = Dataset.readJsonl[Reading]("trades.jsonl", inChunks = true).flatMap(trades =>
      |  trades.joinLatest(quotes, (t, q) => t.sensor == q.sensor && t.at >= q.at).collect())
      |vl inMemory = readings(3000, 3).joinLatest(quotes, (t, q) => t.sensor == q.sensor && t.at >= q.at)
      |print(inChunks.map(rows => "$rows" == "$inMemory").getOrElse(false))"""
  )(Seq("true"))

  private val joinError =
    "the condition of 'joinLatest' has any number of '==' and one '>=', '>', '<=' or '<' between a value of each side, joined by '&&', as in '(t, q) => t.symbol == q.symbol && t.at >= q.at'"

  for (name, condition) <- List(
      "without a comparison" -> "t.sensor == q.sensor",
      "with two comparisons" -> "t.at >= q.at && t.value < q.value",
      "with a test of one side" -> "t.at >= q.at && t.value > 0",
      "with a comparison of one side" -> "t.at >= t.at",
      "with ||" -> "t.at >= q.at || t.sensor == q.sensor"
    )
  do
    test(s"error: 'joinLatest' $name") {
      val found = errorsOf(program(s"""  print(readings(3, 1).joinLatest(readings(3, 1), (t, q) => $condition).size)"""))
      assertEquals(found.map(_.replaceAll("^test.jez:\\d+:\\d+: ", "")), List(joinError))
    }

  // Gaps

  /** 'rows' have the sensor, the start of the step and the value of each row, in the order of the dataset. */
  private def filled(rows: Vector[(Int, Long, Int)], step: Long): Seq[String] =
    rows.map(_._1).distinct.flatMap { sensor =>
      val found = rows.filter(_._1 == sensor).sortBy(_._2)
      found.headOption.toSeq.flatMap { head =>
        (head._2 to found.last._2 by step).flatMap { time =>
          val here = found.filter(_._2 == time).map(_._3)
          if here.isEmpty then Seq(s"$time $sensor -1000") else here.map(value => s"$time $sensor $value")
        }
      }
    }

  private val printFilled = """print("${row[0].toSeconds} ${row[1]} ${row[2].map(_.value).getOrElse(-1000)}")"""

  for (count, sensors) <- List((0, 2), (1, 1), (200, 1), (3000, 7), (20000, 900)) do
    testReference(
      s"fills gaps, $count rows and $sensors sensors",
      s"""vl rows = readings($count, $sensors).map(r => Reading(r.sensor, r.at.floor(5.minutes), r.value))
         |for (row : rows.fillGaps(at, 5.minutes, sensor)) $printFilled"""
    )(filled(readings(count, sensors).map(r => (r.sensor, r.at / 300 * 300, r.value)), 300))

  testReference(
    "fills gaps without keys, and with names for the next steps",
    """vl perHour = Dataset(Reading(1, Instant.ofSeconds(7200L), 5), Reading(2, Instant.ofSeconds(0L), 3), Reading(1, Instant.ofSeconds(7200L), 8))
      |for (row : perHour.fillGaps(at, 1.hours)) print("${row[0].toSeconds} ${row[1].map(_.value)}")
      |vl totals = perHour.groupBy(sensor, at.floor(1.hours) as start).agg(sensor, start, sum(value) as total)
      |print(totals.fillGaps(start, 1.hours, sensor).map((start.toSeconds, sensor, _[2].map(x => x[2]))))
      |print(totals.fillGaps(start, 1.hours).size)"""
  )(Seq(
    "0 Some(3)", "3600 None", "7200 Some(5)", "7200 Some(8)",
    "Dataset((7200, 1, Some(13)), (0, 2, Some(3)))",
    "3"
  ))

  testReference(
    "fills gaps between days and between times on a clock",
    """record Sale(day: Date, count: Int)
      |record Visit(at: DateTime)
      |vl sales = Dataset(Sale(Date(2028, 3, 2), 1), Sale(Date(2028, 2, 27), 2))
      |for (row : sales.fillGaps(day, 1.days)) print("${row[0]} ${row[1].map(_.count)}")
      |print(sales.fillGaps(day, 48.hours).size)
      |vl visits = Dataset(Visit(DateTime(Date(2026, 1, 1), Time(14, 0, 0, 0))), Visit(DateTime(Date(2026, 1, 2), Time(7, 0, 0, 0))))
      |for (row : visits.fillGaps(at, 7.hours)) print("${row[0]} ${row[1].nonEmpty}")"""
  )(Seq(
    "2028-02-27 Some(2)", "2028-02-28 None", "2028-02-29 None", "2028-03-01 None", "2028-03-02 Some(1)",
    "3",
    "2026-01-01T14:00 true", "2026-01-01T21:00 false", "2026-01-02T00:00 false", "2026-01-02T07:00 true"
  ))

  for (name, body, message) <- List(
      ("a time between two steps", "print(readings(3, 1).fillGaps(at, 7.minutes).size)", "is not one of the steps"),
      ("a step of zero", "print(readings(0, 1).fillGaps(at, 0.seconds).size)", "the step of 'fillGaps' must be longer than 0"),
      ("a negative step", "print(readings(3, 1).fillGaps(at, -(1.minutes)).size)", "the step of 'fillGaps' must be longer than 0"),
      (
        "too many rows",
        "print(Dataset(Reading(1, Instant.ofSeconds(0L), 1), Reading(1, Instant.ofSeconds(4000000000L), 2)).fillGaps(at, 1.seconds).size)",
        "the result of 'fillGaps' would have more than 2147483647 rows"
      )
    )
  do
    test(s"stops: fills gaps with $name") {
      val outcome = run(program(s"  $body"), BuildMode.Release)
      assert(outcome.status != 0 && outcome.errors.contains(message), outcome)
    }

  testMistakes("fills gaps of a number", program("""  print(readings(3, 1).fillGaps(value, 1.hours).size)"""))(
    "test.jez:8:33: 'fillGaps' needs a column with an Instant, a DateTime or a Date, not Int"
  )

  testMistakes("fills gaps with a number as the step", program("""  print(readings(3, 1).fillGaps(at, 60).size)"""))(
    "test.jez:8:37: the step of 'fillGaps' is a Duration, such as '1.hours', not Int"
  )

  // The last value that is there

  private def lastKnown(rows: Vector[Reading], partition: Reading => Int): Seq[String] =
    rows.zipWithIndex.map { (row, index) =>
      val before = rows.zipWithIndex.filter((other, i) => partition(other) == partition(row) && (other.at < row.at || other.at == row.at && i <= index) && other.value % 3 == 0)
      before.maxByOption((other, i) => (other.at, i)).fold("-1000")(_._1.value.toString)
    }

  for (count, sensors) <- List((0, 2), (1, 1), (400, 1), (3000, 11), (3000, 3000)) do
    testReference(
      s"keeps the last known value, $count rows and $sensors sensors",
      s"""vl rows = readings($count, $sensors).map((sensor, at, (if (value % 3 == 0) Some(value) else None) as found))
         |for (row : rows.map(lastKnown(found).over(Window.partitionBy(sensor).orderBy(at)))) print(row.getOrElse(-1000))"""
    )(lastKnown(readings(count, sensors), _.sensor))

  testMistakes("'lastKnown' of a value that is always there", program("""  print(readings(3, 1).map(lastKnown(value).over(Window.orderBy(at))).size)"""))(
    "test.jez:8:38: 'lastKnown' needs an optional value, not Int"
  )

  testMistakes("'lastKnown' without an order", program("""  print(readings(3, 1).map(lastKnown(Some(value)).over(Window.partitionBy(sensor))).size)"""))(
    "test.jez:8:28: 'lastKnown' needs a window with 'orderBy'"
  )

  // Moving windows

  /** The rows in the window of each row. */
  private def windows(rows: Vector[Reading], length: Long, partition: Reading => Int): Vector[Vector[Reading]] =
    val groups = rows.groupBy(partition).map((key, found) => key -> found.sortBy(_.at))
    rows.map(row => groups(partition(row)).filter(other => other.at > row.at - length && other.at <= row.at))

  /** What the functions give for one window. */
  private def moving(window: Vector[Reading]): String =
    val values = window.map(_.value)
    s"${values.sum} ${values.size} ${values.min} ${values.max} ${values.head} ${values.last} ${values.distinct.size} ${values.sum.toDouble / values.size}"

  private val printMoving =
    """for (row : rows.map((sum(value).over(w), count().over(w), min(value).over(w), max(value).over(w), first(value).over(w), last(value).over(w), countDistinct(value).over(w), avg(value).over(w))))
      |  print("${row[0]} ${row[1]} ${row[2]} ${row[3]} ${row[4]} ${row[5]} ${row[6]} ${row[7]}")"""

  // Lengths from less than the time between two rows to more than all of them.
  for (count, sensors, length) <- List((0, 2, 60L), (1, 1, 60L), (500, 1, 60L), (500, 1, 600L), (500, 1, 1000000L), (4000, 7, 3600L), (4000, 4000, 60L), (3000, 2, 45000L)) do
    testReference(
      s"moves a window of $length seconds over $count rows of $sensors sensors",
      s"""vl rows = readings($count, $sensors)
         |vl w = Window.partitionBy(sensor).orderBy(at).within($length.seconds)
         |$printMoving"""
    )(windows(readings(count, sensors), length, _.sensor).map(moving))

  testReference(
    "moves a window over all rows",
    s"""vl rows = readings(700, 5)
       |vl w = Window.orderBy(at).within(10.minutes)
       |$printMoving"""
  )(windows(readings(700, 5), 600, _ => 0).map(moving))

  /** Numbers whose sum depends on the order, with large ones that a running sum would take out again. */
  private def decimal(i: Int): Double = if i % 97 == 0 then 1e15 else (i * 31 % 1009).toDouble / 7

  test("moves a window over decimal numbers") {
    val source = program(
      """vl rows = (0 until 5000).map { i =>
        |  (Instant.ofSeconds(i.toLong), if (i % 97 == 0) 1000000000000000.0 else (i * 31 % 1009).toDouble / 7.0)
        |}.toVector.toDataset
        |vl w = Window.orderBy(_[0]).within(40.seconds)
        |for (row : rows.map((sum(_[1]).over(w), avg(_[1]).over(w), max(_[1]).over(w)))) print("${row[0]} ${row[1]} ${row[2]}")"""
    )
    for mode <- BuildMode.values do
      val outcome = run(source, mode)
      assertEquals((outcome.status, outcome.errors), (0, ""))
      val found = outcome.output.linesIterator.map(_.split(' ').map(_.toDouble)).toVector
      assertEquals(found.size, 5000)
      for (row, i) <- found.zipWithIndex do
        val window = (math.max(0, i - 39) to i).map(decimal)
        val sum = window.sum
        assert(math.abs(row(0) - sum) <= 1e-12 * sum, s"row $i: ${row(0)} is not $sum")
        assert(math.abs(row(1) - sum / window.size) <= 1e-12 * sum, s"row $i: ${row(1)} is not ${sum / window.size}")
        assertEquals(row(2), window.max)
  }

  testReference(
    "moves a window over days, times on a clock and exact numbers",
    """record Sale(day: Date, at: DateTime, time: Time, price: Decimal, shop: String)
      |fn sale(day: Int, hour: Int, price: Decimal, shop: String): Sale =
      |  Sale(Date(2026, 1, day), DateTime(Date(2026, 1, day), Time(hour, 0, 0, 0)), Time(hour, 0, 0, 0), price, shop)
      |vl sales = Dataset(sale(1, 23, Decimal("0.10"), "b"), sale(2, 1, Decimal("0.20"), "a"), sale(4, 3, Decimal("0.30"), "c"))
      |print(sales.map(sum(price).over(Window.orderBy(day).within(2.days))))
      |print(sales.map(sum(price).over(Window.orderBy(day).within(72.hours))))
      |print(sales.map(avg(price).over(Window.orderBy(at).within(3.hours))))
      |print(sales.map(count().over(Window.orderBy(time).within(3.hours))))
      |print(sales.map((min(shop).over(Window.orderBy(day).within(4.days)), max(day).over(Window.orderBy(at).within(100.hours)))))"""
  )(Seq(
    "Dataset(0.10, 0.30, 0.30)",
    "Dataset(0.10, 0.30, 0.50)",
    "Dataset(0.10, 0.15, 0.30)",
    "Dataset(1, 1, 2)",
    "Dataset((b, 2026-01-01), (a, 2026-01-02), (a, 2026-01-04))"
  ))

  testMistakes("'within' with a function that it doesn't have", program("""  print(readings(3, 1).map(rowNumber().over(Window.orderBy(at).within(1.hours))).size)"""))(
    "test.jez:8:28: 'rowNumber' doesn't work with 'within'. These do: 'sum', 'avg', 'count', 'min', 'max', 'first', 'last', 'countDistinct'"
  )

  for (name, window) <- List(
      "without an order" -> "Window.partitionBy(sensor)",
      "going down" -> "Window.orderBy(desc(at))",
      "by two columns" -> "Window.orderBy(at, sensor)",
      "by a number" -> "Window.orderBy(value)"
    )
  do
    test(s"error: 'within' $name") {
      val found = errorsOf(program(s"""  print(readings(3, 1).map(sum(value).over($window.within(1.hours))).size)"""))
      assertEquals(
        found.map(_.replaceAll("^test.jez:\\d+:\\d+: ", "")),
        List("'within' needs a window with one column in 'orderBy', which holds a time and goes up")
      )
    }

  testMistakes("'within' with a number", program("""  print(readings(3, 1).map(sum(value).over(Window.orderBy(at).within(60))).size)"""))(
    "test.jez:8:70: 'within' takes a Duration, such as '1.hours', not Int"
  )

  test("stops: a window of no length") {
    val outcome = run(program("  print(readings(3, 1).map(sum(value).over(Window.orderBy(at).within(0.seconds))).size)"), BuildMode.Release)
    assert(outcome.status != 0 && outcome.errors.contains("the length of 'within' must be longer than 0"), outcome)
  }

  test("all steps have no races") {
    assume(!Platform.isWindows, "MinGW has no sanitizers")
    val source = program(
      """vl rows = readings(30000, 7)
        |vl quotes = readings(900, 7)
        |fn show[T](found: Dataset[T]): Unit = print("${found.size} ${found.filter(x => "$x".size % 3 == 0).size}")
        |show(rows.groupBy(sensor, at.floor(15.minutes) as start).agg(sensor, start, avg(value)))
        |show(rows.joinLatest(quotes, (t, q) => t.sensor == q.sensor && t.at >= q.at))
        |show(rows.joinLatest(quotes, (t, q) => t.at < q.at).map(x => "${x[0]} ${x[1]}"))
        |show(rows.map(r => Reading(r.sensor, r.at.floor(1.hours), r.value)).fillGaps(at, 1.hours, sensor).filter(x => x[2].nonEmpty))
        |vl w = Window.partitionBy(sensor).orderBy(at).within(2.hours)
        |show(rows.map((sensor, sum(value).over(w), countDistinct(value).over(w), lastKnown(Some(value)).over(Window.orderBy(at)))).filter(x => x[1] > 0))"""
    )
    val outcomes = runWith(source, BuildMode.Release, List(1, 4), List("-fsanitize=thread"))
    assertEquals(outcomes.last, outcomes.head)
    assertEquals((outcomes.head.status, outcomes.head.errors), (0, ""))
  }
