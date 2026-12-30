package jez

import scala.collection.immutable.TreeMap
import scala.collection.mutable

import jez.lower.BuildMode

/** Runs programs with `SortedMap` and `SortedSet`. */
class SortedSuite extends ProgramChecks:

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, s"fn main(): Unit = {\n$body\n}")(expected*)

  testBody(
    "create and look up",
    """vl m = SortedMap("b" -> 2, "a" -> 1, "c" -> 3, "a" -> 4)
      |print("$m ${m.size} ${m["a"]} ${m.get("c")} ${m.get("d")} ${m.contains("b")} ${m.contains("d")}")
      |print("${m.keys} ${m.values} ${m.toMap["b"]} ${m.toVector}")
      |vl none = SortedMap[Int, String]()
      |print("$none ${none.isEmpty} ${none.headOption} ${none.atOrBefore(1)} ${none.atOrAfter(1)} ${none.rank(1)} ${none.keys}")
      |vl s = SortedSet(3, 1, 2, 3)
      |print("$s ${s.size} ${s.contains(3)} ${s.contains(4)} ${SortedSet[Char]()}")
      |print("${List(3 -> 'x', 1 -> 'y').toSortedMap} ${List('l', 'h', 'e', 'l', 'o').toSortedSet} ${(5 to 1 by -2).toSortedSet}")
      |vl typed: SortedMap[Int, Double] = SortedMap(1 -> 2.5)
      |print(typed)""".stripMargin
  )(
    "SortedMap(a -> 4, b -> 2, c -> 3) 3 4 Some(3) None true false",
    "SortedSet(a, b, c) Vector(4, 2, 3) 2 Vector((a, 4), (b, 2), (c, 3))",
    "SortedMap() true None None None 0 SortedSet()",
    "SortedSet(1, 2, 3) 3 true false SortedSet()",
    "SortedMap(1 -> y, 3 -> x) SortedSet(e, h, l, o) SortedSet(1, 3, 5)",
    "SortedMap(1 -> 2.5)"
  )

  testBody(
    "find by order and position",
    """vl m = SortedMap(10 -> 'a', 20 -> 'b', 30 -> 'c')
      |print("${m.head} ${m.last} ${m.headOption}")
      |print("${m.from(20)} ${m.from(21)} ${m.until(20)} ${m.until(5)} ${m.between(10, 30)} ${m.between(30, 10)}")
      |print("${m.atOrBefore(20)} ${m.atOrBefore(29)} ${m.atOrBefore(9)} ${m.atOrAfter(20)} ${m.atOrAfter(21)} ${m.atOrAfter(31)}")
      |print("${m.rank(5)} ${m.rank(20)} ${m.rank(21)} ${m.rank(99)} ${m.entryAt(0)} ${m.entryAt(-1)}")
      |vl s = m.keys
      |print("${s.head} ${s.last} ${s.min} ${s.max} ${s.from(20)} ${s.until(20)} ${s.between(10, 21)}")
      |print("${s.atOrBefore(29)} ${s.atOrBefore(9)} ${s.atOrAfter(21)} ${s.atOrAfter(31)} ${s.rank(21)} ${s.elementAt(1)} ${s.elementAt(-1)}")""".stripMargin
  )(
    "(10, a) (30, c) Some((10, a))",
    "SortedMap(20 -> b, 30 -> c) SortedMap(30 -> c) SortedMap(10 -> a) SortedMap() SortedMap(10 -> a, 20 -> b) SortedMap()",
    "Some((20, b)) Some((20, b)) None Some((20, b)) Some((30, c)) None",
    "0 1 2 3 (10, a) (30, c)",
    "10 30 10 30 SortedSet(20, 30) SortedSet(10) SortedSet(10, 20)",
    "Some(20) None Some(30) None 2 20 30"
  )

  testBody(
    "what methods give",
    """vl m = SortedMap(1 -> "a", 2 -> "b", 3 -> "c")
      |print("${m.updated(2, "x")} ${m.removed(2)} ${m.removed(9)} ${m.append(0 -> "z")} ${m + Map(5 -> "e", 1 -> "f")} $m")
      |print("${m.filter((k, _) => k != 2)} ${m.partition(_[0] == 2)}")
      |print("${m.take(2)} ${m.drop(2)} ${m.take(-1)} ${m.drop(9)} ${m.tail} ${m.takeWhile(_[0] < 3)} ${m.dropWhile(_[0] < 3)}")
      |print("${m.map((k, v) => (v, k))} ${m.map((k, _) => k)} ${m.reversed} ${m.zipWithIndex}")
      |vl s = SortedSet(1, 2, 3)
      |print("${s.append(0)} ${s.removed(2)} ${s.removed(9)} ${s + List(7, 5, 1)} ${s.intersect(List(3, 9, 1))} ${s.diff(Set(1, 8))} $s")
      |print("${s.isSubsetOf(0 to 3)} ${s.isSubsetOf(List(1, 1, 2))} ${s.filter(_ > 1)} ${s.partition(_ > 1)} ${s.map(-_)} ${s.reversed} ${s.sum}")
      |print("${s.take(1)} ${s.drop(1)} ${s.tail} ${s.takeWhile(_ < 3)} ${s.dropWhile(_ < 3)}")
      |print("${m == SortedMap(3 -> "c", 2 -> "b", 1 -> "a")} ${m == m.removed(1)} ${s == SortedSet(3, 2, 1)} ${Set(s, SortedSet(3, 1, 2)).size} ${Map(m -> 1)[m]}")
      |mt sum = 0
      |for ((k, v) : m) sum += k * v.size
      |for (x : s) sum += x
      |print(sum)""".stripMargin
  )(
    "SortedMap(1 -> a, 2 -> x, 3 -> c) SortedMap(1 -> a, 3 -> c) SortedMap(1 -> a, 2 -> b, 3 -> c) SortedMap(0 -> z, 1 -> a, 2 -> b, 3 -> c) SortedMap(1 -> f, 2 -> b, 3 -> c, 5 -> e) SortedMap(1 -> a, 2 -> b, 3 -> c)",
    "SortedMap(1 -> a, 3 -> c) (SortedMap(2 -> b), SortedMap(1 -> a, 3 -> c))",
    "SortedMap(1 -> a, 2 -> b) SortedMap(3 -> c) SortedMap() SortedMap() SortedMap(2 -> b, 3 -> c) SortedMap(1 -> a, 2 -> b) SortedMap(3 -> c)",
    "Vector((a, 1), (b, 2), (c, 3)) Vector(1, 2, 3) Vector((3, c), (2, b), (1, a)) Vector(((1, a), 0), ((2, b), 1), ((3, c), 2))",
    "SortedSet(0, 1, 2, 3) SortedSet(1, 3) SortedSet(1, 2, 3) SortedSet(1, 2, 3, 5, 7) SortedSet(1, 3) SortedSet(2, 3) SortedSet(1, 2, 3)",
    "true false SortedSet(2, 3) (SortedSet(2, 3), SortedSet(1)) Vector(-1, -2, -3) Vector(3, 2, 1) 6",
    "SortedSet(1) SortedSet(2, 3) SortedSet(2, 3) SortedSet(1, 2) SortedSet(3)",
    "true false true 1 1",
    "12"
  )

  testProgram(
    "keys of any type with an order",
    """record Version(major: Int, minor: Int) extends Ordered[Version] {
      |  fn compare(other: Version): Int = if (major != other.major) major - other.major else minor - other.minor
      |}
      |fn sortedKeys[K: Ordered](xs: Vector[K]): SortedSet[K] = xs.toSortedSet
      |fn main(): Unit = {
      |  print(SortedMap(Version(1, 10) -> "new", Version(1, 9) -> "old"))
      |  print(SortedSet((2, 'a'), (1, 'b'), (1, 'a')))
      |  print(SortedSet(2.5, 0.0 / 0.0, -1.0, 0.0 / 0.0).size)
      |  print(sortedKeys(Vector("b", "a")))
      |}""".stripMargin
  )("SortedMap(Version(1, 9) -> old, Version(1, 10) -> new)", "SortedSet((1, a), (1, b), (2, a))", "3", "SortedSet(a, b)")

  test("what can't be compiled or stops") {
    def errors(body: String) = run(s"fn main(): Unit = {\n$body\n}", BuildMode.Development)
    val broken = List(
      "print(SortedSet(Vector(1)))" -> "Vector[Int] can't be what a SortedSet is sorted by, because it doesn't extend Ordered[Vector[Int]]",
      "vl m: SortedMap[Bool, Int] = SortedMap()" -> "Bool can't be what a SortedMap is sorted by, because it doesn't extend Ordered[Bool]",
      "print(List(true).toSortedSet)" -> "'toSortedSet' doesn't work here, because Bool doesn't extend Ordered[Bool]",
      "print(List(1).toSortedMap)" -> "'toSortedMap' doesn't work here, because Int is not a pair",
      "print(List(true -> 1).toSortedMap)" -> "Bool can't be what a SortedMap is sorted by, because it doesn't extend Ordered[Bool]",
      "print(SortedSet(1, 2)[0:1])" -> "'[:]' doesn't work on SortedSet[Int]"
    )
    for (code, message) <- broken do
      val error = intercept[munit.FailException](errors(code)).getMessage
      assert(error.contains(message), s"$code: $error")
    val stopping = List(
      "print(SortedMap(1 -> 2)[3])" -> "there is no key '3'",
      "print(SortedMap(1 -> 2).entryAt(1))" -> "there is no element 1, because the size is 1",
      "print(SortedSet[Int]().head)" -> "'head' needs at least one element",
      "print(SortedSet[Int]().last)" -> "'last' needs at least one element",
      "print(SortedSet[Int]().tail)" -> "'tail' needs at least one element"
    )
    for (code, message) <- stopping; mode <- BuildMode.values do
      val outcome = run(s"fn main(): Unit = {\n$code\n}", mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:2:") && outcome.errors.contains(message), outcome.errors)
  }

  // Maps with up to two levels below the root, which grow and shrink again.
  // Both programs work out the same numbers. Every version that is kept must stay as it was.
  for (name, tpe, key) <- List(
      ("numbers", "Int", "x"),
      ("strings", "String", "\"key$x\""),
      ("pairs", "(Int, String)", "(x % 50, \"$x\")")
    )
  do
    test(s"random operations with $name, compared with a TreeMap in Scala") {
      val source =
        s"""fn check(m: SortedMap[$tpe, Int]): Int = {
           |  mt result = m.size
           |  for ((key, value) : m) result = (result * 31 + "$$key".size * 7 + value) % 1000003
           |  result
           |}
           |fn main(): Unit = {
           |  mt m = SortedMap[$tpe, Int]()
           |  mt versions = Vector[SortedMap[$tpe, Int]]()
           |  mt seed = 1
           |  for (i : 0 until 40000) {
           |    seed = (seed * 1309 + 13849) % 65536
           |    vl x = seed % 12000
           |    seed = (seed * 1309 + 13849) % 65536
           |    vl grows = i / 10000 % 2 == 0
           |    if ((seed / 16 % 10 < 9) == grows) m = m.updated($key, i) else m = m.removed($key)
           |    if (i % 500 == 0) {
           |      versions = versions.append(m)
           |      vl index = m.rank($key)
           |      vl entry = if (index < m.size) "$${m.entryAt(index)}" else "none"
           |      print("$${m.size} $${m.get($key)} $$index $$entry $${m.atOrBefore($key)} $${m.atOrAfter($key)}")
           |      print("$${check(m.from($key))} $${check(m.until($key))} $${check(m.take(index / 2))}")
           |    }
           |  }
           |  for (version : versions) print(check(version))
           |  for ((key, _) : m) m = m.removed(key)
           |  print(m)
           |}""".stripMargin

      def expected[K: Ordering](key: Int => K): List[String] =
        def check(m: TreeMap[K, Int]) = m.foldLeft(m.size) { case (result, (key, value)) => (result * 31 + shown(key).length * 7 + value) % 1000003 }
        def shown(value: Any): String = value match
          case (a, b)      => s"(${shown(a)}, ${shown(b)})"
          case Some(value) => s"Some(${shown(value)})"
          case other       => other.toString
        val result = mutable.ListBuffer.empty[String]
        val versions = mutable.ListBuffer.empty[TreeMap[K, Int]]
        var m = TreeMap.empty[K, Int]
        var seed = 1
        for i <- 0 until 40000 do
          seed = (seed * 1309 + 13849) % 65536
          val k = key(seed % 12000)
          seed = (seed * 1309 + 13849) % 65536
          val grows = i / 10000 % 2 == 0
          if (seed / 16 % 10 < 9) == grows then m = m.updated(k, i) else m = m.removed(k)
          if i % 500 == 0 then
            versions += m
            val index = m.rangeUntil(k).size
            val entry = if index < m.size then shown(m.drop(index).head) else "none"
            result += s"${m.size} ${shown(m.get(k))} $index $entry ${shown(m.rangeTo(k).lastOption)} ${shown(m.rangeFrom(k).headOption)}"
            result += s"${check(m.rangeFrom(k))} ${check(m.rangeUntil(k))} ${check(m.take(index / 2))}"
        result ++= versions.map(check(_).toString)
        result += "SortedMap()"
        result.toList

      val outcome = name match
        case "numbers" => expected(x => x)
        case "strings" => expected(x => s"key$x")
        case _         => expected(x => (x % 50, s"$x"))
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(outcome), ""), mode)
    }

  testProgram(
    "texts with the same start as keys",
    """fn key(i: Int): String = i % 5 match {
      |  case 0 => "k$i"
      |  case 1 => "same start $i"
      |  case 2 => "same sta"
      |  case 3 => "é$i"
      |  case _ => if (i % 2 == 0) "" else "same start and more ${i % 100}"
      |}
      |
      |fn main(): Unit = {
      |  mt x = 7
      |  mt tree = SortedMap[String, Int]()
      |  mt old = tree
      |  vl plain = MtMap[String, Int]()
      |  mt oldPlain = Map[String, Int]()
      |  for (i : 0 until 60000) {
      |    x = (x * 1309 + 13849) % 65536
      |    vl k = key(x)
      |    if (i / 10000 % 2 == 1 && i % 5 != 0) { tree = tree.removed(k); plain.remove(k) }
      |    else { tree = tree.updated(k, i); plain[k] = i }
      |    if (i == 15000) { old = tree; oldPlain = plain.toMap }
      |    if (tree.get(k) != plain.get(k)) print("differs at $i")
      |  }
      |  print(tree.toList == plain.toList.sorted(_[0]))
      |  print(old.toList == oldPlain.toList.sorted(_[0]))
      |  print(tree.keys.toList.forall(k => tree.contains(k)))
      |}""".stripMargin
  )("true", "true", "true")
