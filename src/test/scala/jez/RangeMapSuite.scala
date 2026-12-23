package jez

import scala.collection.mutable

import jez.lower.BuildMode

class RangeMapSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.{Span, RangeMap, RangeSet}\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "a span inside another one",
    """vl a = RangeMap[Int, String]().updated(Span(0, 10), "A")
      |vl m = a.updated(Span(3, 7), "B")
      |print("${m[2]} ${m[3]} ${m[6]} ${m[7]} ${m.get(10)} ${m.get(-1)} ${m.contains(9)} ${m.contains(10)}")
      |print("$m ${m.size}")
      |print("${m.spanAt(5)} ${m.spanAt(8)} ${m.spanAt(10)} ${m.headOption} ${m.last}")
      |print("${m.keys} ${m.values}")
      |print(m.removed(Span(2, 4)))
      |print("${m.removed(Span(0, 10))} ${m.updated(Span(4, 4), "C") == m} ${m.removed(Span(4, 4)) == m}")
      |print(m.updated(Span(5, 12), "C"))
      |print(a)
      |vl none = RangeMap[Int, Int]()
      |print("$none ${none.size} ${none.isEmpty} ${none.get(1)} ${none.headOption} ${none.keys}")""".stripMargin
  )(
    "A B B A None None true false",
    "RangeMap(Span(0, 3) -> A, Span(3, 7) -> B, Span(7, 10) -> A) 3",
    "Some(Span(3, 7)) Some(Span(7, 10)) None Some((Span(0, 3), A)) (Span(7, 10), A)",
    "RangeSet(Span(0, 10)) Vector(A, B, A)",
    "RangeMap(Span(0, 2) -> A, Span(4, 7) -> B, Span(7, 10) -> A)",
    "RangeMap() true true",
    "RangeMap(Span(0, 3) -> A, Span(3, 5) -> B, Span(5, 12) -> C)",
    "RangeMap(Span(0, 10) -> A)",
    "RangeMap() 0 true None None RangeSet()"
  )

  testBody(
    "neighbors and use as a collection",
    """vl m = RangeMap.from(List(Span("a", "c") -> 1, Span("c", "e") -> 1, Span("d", "g") -> 2))
      |print(m)
      |for ((span, value) : m) printch("${span.start}$value ")
      |print(m.map((span, value) => value * 2))
      |print("${m.filter(_[1] == 1)} ${m.partition(_[1] == 2)}")
      |print("${m + List(Span("a", "b") -> 5)}")
      |print("${m + m == m} ${Set(m, m + m).size} ${m.append((Span("x", "y"), 1)).last}")""".stripMargin
  )(
    "RangeMap(Span(a, c) -> 1, Span(c, d) -> 1, Span(d, g) -> 2)",
    "a1 c1 d2 Vector(2, 2, 4)",
    "RangeMap(Span(a, c) -> 1, Span(c, d) -> 1) (RangeMap(Span(d, g) -> 2), RangeMap(Span(a, c) -> 1, Span(c, d) -> 1))",
    "RangeMap(Span(a, b) -> 5, Span(b, c) -> 1, Span(c, d) -> 1, Span(d, g) -> 2)",
    "true 1 (Span(x, y), 1)"
  )

  test("missing values and reversed spans stop the program") {
    val reversed = "the end of a span can't come before its start"
    val programs = List(
      "RangeMap[Int, Int]()[3]" -> "there is no value for '3'",
      "RangeMap[Int, Int]().last" -> "'last' needs at least one element",
      "RangeMap[Int, Int]().updated(Span(4, 1), 2)" -> reversed,
      "RangeMap[Int, Int]().removed(Span(4, 1))" -> reversed
    )
    for (code, message) <- programs; mode <- BuildMode.values do
      val outcome = run(program(s"print($code)"), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  for (name, limit) <- List("few numbers" -> 30, "many numbers" -> 500) do
    test(s"random changes, compared with a list of spans: $name") {
      type Entries = Vector[(Int, Int, String)]
      val random = scala.util.Random(1)
      val now = mutable.ArrayBuffer.fill[Entries](2)(Vector.empty)
      val versions = mutable.ArrayBuffer.empty[Entries]
      val steps = (1 to 600).toList.map { _ =>
        val (target, source) = (random.nextInt(2), random.nextInt(2))
        val start = random.nextInt(limit)
        val end = start + random.nextInt(if random.nextInt(10) == 0 then limit / 4 else 5)
        val adds = random.nextInt(4) > 0
        val value = s"v${random.nextInt(9)}"
        val cut =
          if start == end then now(source)
          else now(source).flatMap((s, e, v) => List((s, e.min(start), v), (s.max(end), e, v)).filter((s, e, _) => s < e))
        now(target) = if adds && start < end then (cut :+ (start, end, value)).sortBy(_._1) else cut
        versions += now(target)
        s"""($adds, $target, $source, $start, $end, "$value")"""
      }
      val parts = steps.grouped(100).toList
      val source =
        s"""import jez.collections.{Span, RangeMap}
           |${parts.zipWithIndex.map((some, i) => s"fn part$i: Vector[(Boolean, Int, Int, Int, Int, String)] = Vector(${some.mkString(", ")})").mkString("\n")}
           |fn main(): Unit = {
           |  vl now = Array.fill(2, RangeMap[Int, String]())
           |  vl versions = MtVector[RangeMap[Int, String]]()
           |  for (part : List(${parts.indices.map(i => s"part$i").mkString(", ")})) for ((adds, target, source, start, end, value) : part) {
           |    now[target] = if (adds) now[source].updated(Span(start, end), value) else now[source].removed(Span(start, end))
           |    versions.add(now[target])
           |  }
           |  for (m : versions) {
           |    print(m)
           |    print((0 until 30).map(x => m.get(x).getOrElse("")))
           |  }
           |}""".stripMargin
      val expected = versions.toList.flatMap { entries =>
        List(
          entries.map((s, e, v) => s"Span($s, $e) -> $v").mkString("RangeMap(", ", ", ")"),
          (0 until 30).map(x => entries.find((s, e, _) => s <= x && x < e).fold("")(_._3)).mkString("Vector(", ", ", ")")
        )
      }
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
    }
