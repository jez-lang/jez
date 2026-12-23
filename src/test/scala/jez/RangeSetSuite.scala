package jez

import scala.collection.mutable

import jez.lower.BuildMode

class RangeSetSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.{Span, RangeSet}\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "spans",
    """vl span = Span(1, 4)
      |print("$span ${span.start} ${span.end} ${span.isEmpty} ${Span(3, 3).isEmpty}")
      |print("${span.contains(1)} ${span.contains(3)} ${span.contains(4)} ${span.contains(0)} ${Span(3, 3).contains(3)}")
      |print("${span.overlaps(Span(3, 5))} ${span.overlaps(Span(4, 5))} ${span.overlaps(Span(2, 2))} ${Span(2, 2).overlaps(span)} ${span.overlaps(Span(0, 9))}")
      |print("${span == Span(1, 4)} ${Set(span, Span(1, 4), Span(1, 5)).size} ${Span("a", "c").contains("b")}")""".stripMargin
  )("Span(1, 4) 1 4 false true", "true true false false false", "true false false false true", "true 2 true")

  testBody(
    "join, cut and look up",
    """mt s = RangeSet.from(List(Span(1, 4), Span(3, 6)))
      |vl old = s
      |print("$s ${s.size} ${s.contains(1)} ${s.contains(5)} ${s.contains(6)} ${s.contains(0)}")
      |s = s.removed(Span(2, 5))
      |print("$s ${s.spanAt(1)} ${s.spanAt(2)} ${s.headOption} ${s.last}")
      |print("${s.append(Span(2, 3))} ${s.append(Span(6, 7))} ${s.append(Span(3, 3))} ${s.append(Span(0, 9))}")
      |print("${s.removed(Span(3, 4))} ${s.removed(Span(0, 9))} ${s.removed(Span(1, 1))} ${old.removed(Span(3, 3))}")
      |print(old)
      |vl none = RangeSet[Int]()
      |print("$none ${none.size} ${none.isEmpty} ${none.headOption} ${none.contains(1)} ${none.append(Span(2, 2))}")""".stripMargin
  )(
    "RangeSet(Span(1, 6)) 1 true true false false",
    "RangeSet(Span(1, 2), Span(5, 6)) Some(Span(1, 2)) None Some(Span(1, 2)) Span(5, 6)",
    "RangeSet(Span(1, 3), Span(5, 6)) RangeSet(Span(1, 2), Span(5, 7)) RangeSet(Span(1, 2), Span(5, 6)) RangeSet(Span(0, 9))",
    "RangeSet(Span(1, 2), Span(5, 6)) RangeSet() RangeSet(Span(1, 2), Span(5, 6)) RangeSet(Span(1, 6))",
    "RangeSet(Span(1, 6))",
    "RangeSet() 0 true None false RangeSet()"
  )

  testBody(
    "whole spans",
    """vl s = RangeSet.from(List(Span(9, 12), Span(13, 17)))
      |print("${s.covers(Span(9, 12))} ${s.covers(Span(10, 11))} ${s.covers(Span(11, 14))} ${s.covers(Span(12, 12))} ${s.covers(Span(8, 10))}")
      |print("${s.overlaps(Span(12, 13))} ${s.overlaps(Span(11, 14))} ${s.overlaps(Span(0, 9))} ${s.overlaps(Span(0, 10))} ${s.overlaps(Span(10, 10))}")
      |print("${s.gaps(Span(8, 18))} ${s.gaps(Span(9, 12))} ${s.gaps(Span(10, 14))} ${s.gaps(Span(1, 1))} ${RangeSet[Int]().gaps(Span(1, 2))}")""".stripMargin
  )(
    "true true false true false",
    "false true false true false",
    "RangeSet(Span(8, 9), Span(12, 13), Span(17, 18)) RangeSet() RangeSet(Span(12, 13)) RangeSet() RangeSet(Span(1, 2))"
  )

  testBody(
    "combine",
    """vl a = RangeSet.from(List(Span(0, 5), Span(10, 15)))
      |vl b = RangeSet.from(List(Span(3, 11), Span(14, 20)))
      |print(a + b)
      |print(a.intersect(b))
      |print(a.diff(b))
      |print("${a.isSubsetOf(b)} ${a.intersect(b).isSubsetOf(b)} ${a.isSubsetOf(List(Span(0, 7), Span(7, 15)))}")
      |print("${a + a == a} ${a.diff(a)} ${a.intersect(List(Span(1, 3), Span(2, 4)))}")
      |print("${a == RangeSet.from(List(Span(10, 15), Span(0, 2), Span(2, 5)))} ${Set(a, a + a, b).size}")""".stripMargin
  )(
    "RangeSet(Span(0, 20))",
    "RangeSet(Span(3, 5), Span(10, 11), Span(14, 15))",
    "RangeSet(Span(0, 3), Span(11, 14))",
    "false true true",
    "true RangeSet() RangeSet(Span(1, 4))",
    "true 2"
  )

  testBody(
    "use it as a collection, with other types",
    """vl s = RangeSet.from(List(Span("a", "c"), Span("x", "z"), Span("b", "d")))
      |for (Span(start, end) : s) print("$start $end")
      |print(s.map(span => span.start))
      |print("${s.filter(_.start == "x")} ${s.partition(_.contains("b"))}")
      |print(RangeSet.from(List(Span(0.5, 1.5), Span(1.5, 2.0))))
      |print(RangeSet.from(List(Span((1, 'a'), (1, 'c')), Span((1, 'b'), (2, 'a')))))""".stripMargin
  )(
    "a d",
    "x z",
    "Vector(a, x)",
    "RangeSet(Span(x, z)) (RangeSet(Span(a, d)), RangeSet(Span(x, z)))",
    "RangeSet(Span(0.5, 2.0))",
    "RangeSet(Span((1, a), (2, a)))"
  )

  test("reversed spans and empty sets stop the program") {
    val reversed = "the end of a span can't come before its start"
    val programs = List(
      "RangeSet.from(List(Span(4, 1)))" -> reversed,
      "RangeSet[Int]().append(Span(4, 1))" -> reversed,
      "RangeSet[Int]().removed(Span(4, 1))" -> reversed,
      "RangeSet[Int]().covers(Span(4, 1))" -> reversed,
      "RangeSet[Int]().overlaps(Span(4, 1))" -> reversed,
      "RangeSet[Int]().gaps(Span(4, 1))" -> reversed,
      "RangeSet[Int]().last" -> "'last' needs at least one element"
    )
    for (code, message) <- programs; mode <- BuildMode.values do
      val outcome = run(program(s"print($code)"), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  // With many numbers, there are enough spans for a tree with a second level.
  for (name, limit, count) <- List(("few numbers", 30, 700), ("many numbers", 400, 700)) do
    test(s"random changes, compared with a set of numbers: $name") {
      val random = scala.util.Random(1)
      val now = mutable.ArrayBuffer.fill(3)(Set.empty[Int])
      val versions = mutable.ArrayBuffer.empty[Set[Int]]
      def spans(set: Set[Int]): Vector[(Int, Int)] =
        set.filter(x => !set(x - 1)).toVector.sorted.map(start => (start, Iterator.from(start).find(x => !set(x)).get))
      val steps = (1 to count).toList.map { step =>
        val (target, a, b) = (random.nextInt(3), random.nextInt(3), random.nextInt(3))
        // Mostly short spans, so that there are many of them.
        val start = random.nextInt(limit)
        val end = start + random.nextInt(if random.nextInt(8) == 0 then limit / 4 else 4)
        val span = (start until end).toSet
        val kind = if step % 60 < 30 then 3 else random.nextInt(7)
        val result = kind match
          case 0 => now(a) | now(b)
          case 1 => now(a) & now(b)
          case 2 => now(a) &~ now(b)
          case 3 => now(target) | span
          case 4 => span &~ now(a)
          case _ => now(target) &~ span
        now(target) = result
        versions += result
        s"($kind, $target, $a, $b, $start, $end)"
      }
      val parts = steps.grouped(100).toList
      val source =
        s"""import jez.collections.{Span, RangeSet}
           |${parts.zipWithIndex.map((some, i) => s"fn part$i: Vector[(Int, Int, Int, Int, Int, Int)] = Vector(${some.mkString(", ")})").mkString("\n")}
           |fn main(): Unit = {
           |  vl now = Array.fill(3, RangeSet[Int]())
           |  vl versions = MtVector[RangeSet[Int]]()
           |  for (part : List(${parts.indices.map(i => s"part$i").mkString(", ")})) for ((kind, target, a, b, start, end) : part) {
           |    vl span = Span(start, end)
           |    now[target] =
           |      if (kind == 0) now[a] + now[b]
           |      else if (kind == 1) now[a].intersect(now[b])
           |      else if (kind == 2) now[a].diff(now[b])
           |      else if (kind == 3) now[target].append(span)
           |      else if (kind == 4) now[a].gaps(span)
           |      else now[target].removed(span)
           |    versions.add(now[target])
           |  }
           |  for (s : versions) {
           |    print(s.map(span => (span.start, span.end)))
           |    print((0 until $limit).count(x => s.contains(x)))
           |  }
           |}""".stripMargin
      val expected = versions.toList.flatMap(set => List(spans(set).mkString("Vector(", ", ", ")").replaceAll(",(?! )", ", "), set.count(_ < limit).toString))
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
    }
