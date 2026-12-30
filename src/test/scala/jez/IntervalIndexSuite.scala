package jez

import scala.collection.mutable

import jez.lower.BuildMode

class IntervalIndexSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.{Span, IntervalIndex}\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "find what contains or overlaps something",
    """vl i = IntervalIndex.from(List("a" -> Span(1, 5), "b" -> Span(1, 5), "c" -> Span(4, 8), "d" -> Span(3, 3)))
      |print("$i ${i.size}")
      |print("${i.containing(1)} ${i.containing(4)} ${i.containing(8)} ${i.containing(3).size}")
      |print("${i.overlapping(Span(5, 6))} ${i.overlapping(Span(8, 9))} ${i.overlapping(Span(4, 4))} ${i.overlapping(Span(0, 9)).size}")
      |vl less = i.removed("a").removed("z")
      |print("${less.containing(1)} ${less.size} ${less.contains("a")} ${less.get("a")} ${less["b"]}")
      |vl moved = less.updated("b", Span(6, 7))
      |print("$moved ${moved.containing(1)} ${moved.containing(6)} ${moved.size}")
      |print(i.keys == Set("a", "b", "c", "d"))
      |vl none = IntervalIndex[String, Int]()
      |print("$none ${none.size} ${none.isEmpty} ${none.containing(1)} ${none.overlapping(Span(1, 2))}")""".stripMargin
  )(
    "IntervalIndex(a -> Span(1, 5), b -> Span(1, 5), d -> Span(3, 3), c -> Span(4, 8)) 4",
    "Vector((a, Span(1, 5)), (b, Span(1, 5))) Vector((a, Span(1, 5)), (b, Span(1, 5)), (c, Span(4, 8))) Vector() 2",
    "Vector((c, Span(4, 8))) Vector() Vector() 3",
    "Vector((b, Span(1, 5))) 3 false None Span(1, 5)",
    "IntervalIndex(d -> Span(3, 3), c -> Span(4, 8), b -> Span(6, 7)) Vector() Vector((c, Span(4, 8)), (b, Span(6, 7))) 3",
    "true",
    "IntervalIndex() 0 true Vector() Vector()"
  )

  testBody(
    "compare and use as a collection",
    """vl a = IntervalIndex.from(List(1 -> Span("a", "c"), 2 -> Span("a", "b")))
      |vl b = IntervalIndex.from(List(2 -> Span("a", "b"), 1 -> Span("a", "z"), 1 -> Span("a", "c")))
      |print("${a == b} ${Set(a, b).size} ${a == b.removed(1)} ${a == a.updated(1, Span("a", "d"))}")
      |for ((key, span) : a) print("$key ${span.end}")
      |print(a.map((key, _) => key * 2))
      |print("${a.filter(_[0] == 1)} ${a.partition(_[0] == 1)}")
      |print((a + List(3 -> Span("0", "1"))).head)""".stripMargin
  )(
    "true 1 false false",
    "1 c",
    "2 b",
    "Vector(2, 4)",
    "IntervalIndex(1 -> Span(a, c)) (IntervalIndex(1 -> Span(a, c)), IntervalIndex(2 -> Span(a, b)))",
    "(3, Span(0, 1))"
  )

  test("missing keys and reversed spans stop the program") {
    val reversed = "the end of a span can't come before its start"
    val programs = List(
      "IntervalIndex[String, Int]()[\"a\"]" -> "there is no key 'a'",
      "IntervalIndex[Int, Int]().updated(1, Span(4, 1))" -> reversed,
      "IntervalIndex[Int, Int]().overlapping(Span(4, 1))" -> reversed
    )
    for (code, message) <- programs; mode <- BuildMode.values do
      val outcome = run(program(s"print($code)"), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  test("random changes, compared with a map in Scala") {
    // The number tells which one was added first.
    type Entries = Map[Int, (Int, Int, Int)]
    val random = scala.util.Random(1)
    val now = mutable.ArrayBuffer.fill[Entries](2)(Map.empty)
    val versions = mutable.ArrayBuffer.empty[(Entries, Int, Int)]
    val steps = (1 to 800).toList.map { step =>
      val (target, source) = (random.nextInt(2), random.nextInt(2))
      val key = random.nextInt(60)
      val start = random.nextInt(50)
      val end = start + random.nextInt(if random.nextInt(4) == 0 then 30 else 5)
      val adds = random.nextInt(3) > 0
      now(target) = if adds then now(source).updated(key, (start, end, step)) else now(source) - key
      versions += ((now(target), start, end))
      s"($adds, $target, $source, $key, $start, $end)"
    }
    val parts = steps.grouped(100).toList
    val source =
      s"""import jez.collections.{Span, IntervalIndex}
         |${parts.zipWithIndex.map((some, i) => s"fn part$i: Vector[(Bool, Int, Int, Int, Int, Int)] = Vector(${some.mkString(", ")})").mkString("\n")}
         |fn main(): Unit = {
         |  vl now = Array.fill(2, IntervalIndex[Int, Int]())
         |  vl versions = MtVector[(IntervalIndex[Int, Int], Int, Int)]()
         |  for (part : List(${parts.indices.map(i => s"part$i").mkString(", ")})) for ((adds, target, source, key, start, end) : part) {
         |    now[target] = if (adds) now[source].updated(key, Span(start, end)) else now[source].removed(key)
         |    versions.add((now[target], start, end))
         |  }
         |  for ((index, start, end) : versions) {
         |    print("$${index.size} $${index.map((key, _) => key)}")
         |    print(index.containing(start).map((key, _) => key))
         |    print(index.overlapping(Span(start, end)).map((key, _) => key))
         |  }
         |}""".stripMargin
    val expected = versions.toList.flatMap { (entries, start, end) =>
      val sorted = entries.toVector.sortBy { case (_, (start, _, number)) => (start, number) }
      def keys(fits: (Int, Int) => Boolean): String = sorted.collect { case (key, (s, e, _)) if fits(s, e) => key }.mkString("Vector(", ", ", ")")
      List(
        s"${entries.size} ${keys((_, _) => true)}",
        keys((s, e) => s <= start && start < e),
        keys((s, e) => s < e && start < end && s < end && start < e)
      )
    }
    for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
  }

  testProgram(
    "old versions stay as they were",
    """import jez.collections.{Span, IntervalIndex}
      |
      |fn main(): Unit = {
      |  mt x = 7
      |  mt bookings = IntervalIndex[Int, Int]()
      |  mt before = bookings
      |  vl spans = MtMap[Int, Span[Int]]()
      |  mt beforeSpans = Map[Int, Span[Int]]()
      |  mt good = true
      |  for (i : 0 until 20000) {
      |    x = (x * 1309 + 13849) % 65536
      |    bookings = bookings.updated(x % 500, Span(x, x + i % 900))
      |    spans[x % 500] = Span(x, x + i % 900)
      |    if (i % 3 == 0) { bookings = bookings.removed(i % 500); spans.remove(i % 500) }
      |    if (i == 9000) { before = bookings; beforeSpans = spans.toMap }
      |    if (i % 50 == 0) good = good && bookings.containing(x).map(_[0]).toList.sorted == spans.toList.filter(p => p[1].start <= x && x < p[1].end).map(_[0]).sorted
      |  }
      |  print(good && before.size == beforeSpans.size && before.toList.forall((k, s) => beforeSpans[k] == s))
      |}""".stripMargin
  )("true")
