package jez

import scala.collection.mutable

import jez.lower.BuildMode

class BitSetSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.BitSet\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "add, remove and look up",
    """mt b = BitSet.from(List(64, 3, 63, 128, 3))
      |vl old = b
      |print("$b ${b.size} ${b.contains(64)} ${b.contains(65)} ${b.contains(-1)} ${b.contains(100000)}")
      |print("${b.headOption} ${b.head} ${b.last} ${b.min} ${b.max}")
      |b = b.removed(128).removed(5).removed(-3).append(0).append(0)
      |print("$b ${b.size} ${b.last} ${b == BitSet.from(List(0, 3, 63, 64))} ${b == old}")
      |print(old)
      |print(BitSet.from(List(0, 31, 32, 33, 62, 63, 95, 127, 192)))
      |vl none = BitSet()
      |print("$none ${none.size} ${none.isEmpty} ${none.headOption} ${none.maxOption} ${none.contains(0)}")
      |print("${BitSet.from(List(500)).removed(500) == none} ${Set(none, BitSet.from(List(500)).removed(500)).size}")""".stripMargin
  )(
    "BitSet(3, 63, 64, 128) 4 true false false false",
    "Some(3) 3 128 3 128",
    "BitSet(0, 3, 63, 64) 4 64 true false",
    "BitSet(3, 63, 64, 128)",
    "BitSet(0, 31, 32, 33, 62, 63, 95, 127, 192)",
    "BitSet() 0 true None None false",
    "true 1"
  )

  testBody(
    "sets that others still use",
    """mt b = BitSet.from(List[Int]())
      |print("$b ${b.size} ${BitSet.from(List(0))} ${BitSet.from(List(500, 1)).size}")
      |vl versions = MtVector[BitSet]()
      |for (n : List(5, 5, 64, 0, 200)) {
      |  b = b.append(n)
      |  versions.add(b)
      |}
      |for (n : List(5, 6, 200, 1000, 0, 64, 64)) {
      |  b = b.removed(n)
      |  versions.add(b)
      |}
      |for (one : versions) print("$one ${one.size}")
      |mt own = BitSet()
      |for (n : 0 until 1000) own = own.append(n * 3)
      |for (n : 0 until 1000) if (n % 2 == 0) own = own.removed(n * 3)
      |print("${own.size} ${own.head} ${own.last} ${own.toVector.sum}")
      |vl big = BitSet.from(List(1, 70, 300))
      |print("${big.diff(BitSet.from(List(300)))} ${big.diff(big)} ${BitSet.from(List(1)).diff(big)} ${big.diff(BitSet())} $big")
      |print("${big.diff(BitSet.from(List(300))) == BitSet.from(List(1, 70))}")""".stripMargin
  )(
    "BitSet() 0 BitSet(0) 2",
    "BitSet(5) 1",
    "BitSet(5) 1",
    "BitSet(5, 64) 2",
    "BitSet(0, 5, 64) 3",
    "BitSet(0, 5, 64, 200) 4",
    "BitSet(0, 64, 200) 3",
    "BitSet(0, 64, 200) 3",
    "BitSet(0, 64) 2",
    "BitSet(0, 64) 2",
    "BitSet(64) 1",
    "BitSet() 0",
    "BitSet() 0",
    "500 3 2997 750000",
    "BitSet(1, 70) BitSet() BitSet() BitSet(1, 70, 300) BitSet(1, 70, 300)",
    "true"
  )

  for (name, code) <- List("append" -> "BitSet().append(-1)", "from" -> "BitSet.from(List(3, -1, 70))") do
    test(s"no negative numbers: $name") {
      val outcome = run(program(s"print($code)"), BuildMode.Development)
      assertEquals(outcome.status, 1)
      assert(outcome.errors.contains("a BitSet can't hold -1, because it is negative"), outcome.errors)
    }

  testBody(
    "combine and use as a collection",
    """vl a = BitSet.from(1 to 5)
      |vl b = BitSet.from(List(4, 5, 200))
      |print("${a + b} ${b + a == a + b} ${a.intersect(b)} ${a.diff(b)} ${b.diff(a)}")
      |print("${a.isSubsetOf(b)} ${a.isSubsetOf(a + b)} ${b.isSubsetOf(a)} ${BitSet().isSubsetOf(a)} ${a.diff(a)}")
      |for (x : b) printil("$x ")
      |print("${a.map(_ * 2)} ${a.sum}")
      |print("${a.filter(_ % 2 == 1)} ${a.partition(_ > 3)} ${b.toSet == Set(200, 5, 4)}")""".stripMargin
  )(
    "BitSet(1, 2, 3, 4, 5, 200) true BitSet(4, 5) BitSet(1, 2, 3) BitSet(200)",
    "false true false true BitSet()",
    "4 5 200 Vector(2, 4, 6, 8, 10) 15",
    "BitSet(1, 3, 5) (BitSet(4, 5), BitSet(1, 2, 3)) true"
  )

  test("negative numbers and empty sets stop the program") {
    val programs = List(
      "BitSet().append(-5)" -> "a BitSet can't hold -5, because it is negative",
      "BitSet.from(List(1, -1))" -> "a BitSet can't hold -1, because it is negative",
      "BitSet().last" -> "'last' needs at least one element"
    )
    for (code, message) <- programs; mode <- BuildMode.values do
      val outcome = run(program(s"print($code)"), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  for limit <- List(130, 3000) do
    test(s"random changes, compared with a set in Scala: numbers below $limit") {
      val random = scala.util.Random(1)
      val now = mutable.ArrayBuffer.fill(3)(Set.empty[Int])
      val versions = mutable.ArrayBuffer.empty[Set[Int]]
      val steps = (1 to 700).toList.map { step =>
        val (target, a, b, number) = (random.nextInt(3), random.nextInt(3), random.nextInt(3), random.nextInt(limit))
        val kind = if step % 60 < 30 then 3 else random.nextInt(7)
        val result = kind match
          case 0 => now(a) | now(b)
          case 1 => now(a) & now(b)
          case 2 => now(a) &~ now(b)
          case 3 => now(target) + number
          // Removes the largest number, which can leave words without bits at the end.
          case 4 => now(target).maxOption.fold(now(target))(now(target) - _)
          case 5 => now(a).filter(_ < number)
          case _ => now(target) - now(target).toVector.sorted.lift(random.nextInt(5)).getOrElse(number)
        // The removed number is only known here.
        val changed = if kind == 6 then (now(target) -- result).headOption.getOrElse(number) else number
        now(target) = result
        versions += result
        s"($kind, $target, $a, $b, $changed)"
      }
      val parts = steps.grouped(100).toList
      val source =
        s"""import jez.collections.BitSet
           |${parts.zipWithIndex.map((some, i) => s"fn part$i: Vector[(Int, Int, Int, Int, Int)] = Vector(${some.mkString(", ")})").mkString("\n")}
           |fn main(): Unit = {
           |  vl now = Array.fill(3, BitSet())
           |  vl versions = MtVector[BitSet]()
           |  for (part : List(${parts.indices.map(i => s"part$i").mkString(", ")})) for ((kind, target, a, b, number) : part) {
           |    now[target] =
           |      if (kind == 0) now[a] + now[b]
           |      else if (kind == 1) now[a].intersect(now[b])
           |      else if (kind == 2) now[a].diff(now[b])
           |      else if (kind == 3) now[target].append(number)
           |      else if (kind == 4) (if (now[target].isEmpty) now[target] else now[target].removed(now[target].last))
           |      else if (kind == 5) now[a].filter(_ < number)
           |      else now[target].removed(number)
           |    versions.add(now[target])
           |  }
           |  mt previous = BitSet()
           |  for (s : versions) {
           |    print("$${s.size} $${s.toVector} $${s.maxOption}")
           |    print("$${s == BitSet.from(s.toVector)} $${s.isSubsetOf(previous)} $${s == previous}")
           |    previous = s
           |  }
           |}""".stripMargin
      val expected = versions.toList.zip(Set.empty[Int] :: versions.toList).flatMap { (set, previous) =>
        List(s"${set.size} ${set.toVector.sorted.mkString("Vector(", ", ", ")")} ${set.maxOption}", s"true ${set.subsetOf(previous)} ${set == previous}")
      }
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
    }
