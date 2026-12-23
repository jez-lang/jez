package jez

import scala.collection.immutable.VectorMap
import scala.collection.mutable

import jez.lower.BuildMode

class OrderedMapSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.OrderedMap\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "add and look up",
    """vl m = OrderedMap.from(List("a" -> 1, "b" -> 2, "a" -> 3, "c" -> 4))
      |print(m)
      |print("${m["a"]} ${m.get("b")} ${m.get("z")} ${m.contains("c")} ${m.contains("z")}")
      |print("${m.size} ${m.isEmpty} ${m.keys} ${m.values} ${m.toMap == Map("a" -> 3, "b" -> 2, "c" -> 4)}")
      |print("${m.head} ${m.headOption} ${m.last}")
      |vl none = OrderedMap[String, Int]()
      |print("$none ${none.size} ${none.isEmpty} ${none.headOption} ${none.get("a")} ${none.keys} ${none.values}")""".stripMargin
  )(
    "OrderedMap(a -> 3, b -> 2, c -> 4)",
    "3 Some(2) None true false",
    "3 false OrderedSet(a, b, c) Vector(3, 2, 4) true",
    "(a, 3) Some((a, 3)) (c, 4)",
    "OrderedMap() 0 true None None OrderedSet() Vector()"
  )

  testBody(
    "update, remove and add again",
    """mt m = OrderedMap.from(Vector("a" -> "one", "b" -> "two", "c" -> "three", "d" -> "four"))
      |vl old = m
      |m = m.updated("b", "five").removed("a").removed("d").removed("z")
      |vl middle = m
      |m = m.append(("a", "six")) + List("c" -> "seven", "e" -> "eight", "e" -> "nine")
      |print(m)
      |print(old)
      |print(middle)
      |print(m.keys)
      |print(m + m == m)
      |m += m
      |print(m)""".stripMargin
  )(
    "OrderedMap(b -> five, c -> seven, a -> six, e -> nine)",
    "OrderedMap(a -> one, b -> two, c -> three, d -> four)",
    "OrderedMap(b -> five, c -> three)",
    "OrderedSet(b, c, a, e)",
    "true",
    "OrderedMap(b -> five, c -> seven, a -> six, e -> nine)"
  )

  testBody(
    "use it as a collection",
    """vl m = OrderedMap.from(Vector(3 -> 30, 1 -> 10, 2 -> 20))
      |for ((key, value) : m) printch("$key:$value ")
      |print(m.map((key, value) => key + value))
      |print("${m.filter(_[0] != 1)} ${m.partition(_[1] > 15)}")
      |print("${m.take(2)} ${m.drop(2)} ${m.take(-1)} ${m.drop(-1)} ${m.take(9) == m} ${m.drop(9).isEmpty}")
      |vl same = m.removed(1).removed(2).append((1, 10)).append((2, 20))
      |vl different = m.removed(3).append((3, 30))
      |print("${m == same} ${m == different} ${Set(m, same, different).size}")
      |print(m.toVector)""".stripMargin
  )(
    "3:30 1:10 2:20 Vector(33, 11, 22)",
    "OrderedMap(3 -> 30, 2 -> 20) (OrderedMap(3 -> 30, 2 -> 20), OrderedMap(1 -> 10))",
    "OrderedMap(3 -> 30, 1 -> 10) OrderedMap(2 -> 20) OrderedMap() OrderedMap(3 -> 30, 1 -> 10, 2 -> 20) true true",
    "true false 2",
    "Vector((3, 30), (1, 10), (2, 20))"
  )

  testBody(
    "close gaps and keep old versions",
    """mt m = OrderedMap[Int, String]()
      |for (i : 0 until 12) m = m.updated(i, "v$i")
      |vl old = m
      |for (i : 0 until 12 by 2) m = m.removed(i)
      |vl half = m
      |vl dense = OrderedMap.from(half)
      |print("${half == dense} ${Set(half, dense).size}")
      |m = m.removed(5).removed(11).updated(8, "eight").updated(3, "three")
      |print(m)
      |print("${m.head} ${m.last} ${m.get(8)} ${m.get(5)}")
      |print(half)
      |print(old)
      |for (key : m.keys) m = m.removed(key)
      |print("${m.headOption} ${m.updated(42, "new")}")""".stripMargin
  )(
    "true 1",
    "OrderedMap(1 -> v1, 3 -> three, 7 -> v7, 9 -> v9, 8 -> eight)",
    "(1, v1) (8, eight) Some(eight) None",
    "OrderedMap(1 -> v1, 3 -> v3, 5 -> v5, 7 -> v7, 9 -> v9, 11 -> v11)",
    "OrderedMap(0 -> v0, 1 -> v1, 2 -> v2, 3 -> v3, 4 -> v4, 5 -> v5, 6 -> v6, 7 -> v7, 8 -> v8, 9 -> v9, 10 -> v10, 11 -> v11)",
    "None OrderedMap(42 -> new)"
  )

  testBody(
    "optional values",
    """vl m = OrderedMap[String, Int+]().updated("a", None).updated("b", Some(3))
      |print("${m.get("a")} ${m.get("b")} ${m.get("c")} ${m["a"]}")
      |print(m.removed("a"))""".stripMargin
  )("Some(None) Some(Some(3)) None None", "OrderedMap(b -> Some(3))")

  testBody(
    "remove many entries from both ends",
    """mt m = OrderedMap[Int, Int]()
      |for (i : 0 until 100000) m = m.updated(i, i)
      |mt sum = 0
      |for (_ : 0 until 100000) {
      |  vl key = m.head[0]
      |  sum += key % 100
      |  m = m.removed(key)
      |}
      |print("$sum ${m.isEmpty}")
      |for (i : 0 until 100000) m = m.updated(i, i)
      |for (_ : 0 until 100000) {
      |  vl key = m.last[0]
      |  sum += key % 100
      |  m = m.removed(key)
      |}
      |print("$sum ${m.isEmpty}")""".stripMargin
  )("4950000 true", "9900000 true")

  test("a type with keys has no slices") {
    val error = intercept[munit.FailException](run(program("print(OrderedMap.from(List(1 -> 2))[0:1])"), BuildMode.Development)).getMessage
    assert(error.contains("'[:]' doesn't work on OrderedMap[Int, Int]"), error)
  }

  test("missing keys and empty ends stop the program") {
    val programs = List(
      "OrderedMap[String, Int]()[\"a\"]" -> "there is no key 'a'",
      "OrderedMap[Int, Int]().head" -> "'head' needs at least one element",
      "OrderedMap[Int, Int]().last" -> "'last' needs at least one element"
    )
    for (code, message) <- programs; mode <- BuildMode.values do
      val outcome = run(program(s"print($code)"), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  test("random operations, compared with an ordered map in Scala") {
    val random = scala.util.Random(1)
    type Pairs = VectorMap[Int, Int]
    val now = mutable.ArrayBuffer.fill[Pairs](3)(VectorMap.empty)
    val versions = mutable.ArrayBuffer.empty[Pairs]
    val steps = (1 to 600).toList.map { _ =>
      val (target, a, b) = (random.nextInt(3), random.nextInt(3), random.nextInt(3))
      val (key, value) = (random.nextInt(40), random.nextInt(100))
      val (code, result) = random.nextInt(12) match
        case 0 => s"m$a + m$b" -> now(b).foldLeft(now(a)) { case (m, (k, v)) => m.updated(k, v) }
        case 1 => s"m$a.filter(_[0] < 30)" -> now(a).filter(_._1 < 30)
        case 2 => s"m$a.take($key)" -> now(a).take(key)
        case 3 => s"m$a.drop($key)" -> now(a).drop(key)
        case n if n < 7 => s"m$a.removed($key)" -> (now(a) - key)
        case _ => s"m$a.updated($key, $value)" -> now(a).updated(key, value)
      now(target) = result
      versions += result
      s"m$target = $code\nversions.add(m$target)"
    }
    val tpe = "OrderedMap[Int, Int]"
    val parts = steps.grouped(50).toList.zipWithIndex.map { (some, index) =>
      s"""fn part$index(start: Vector[$tpe], versions: MtVector[$tpe]): Vector[$tpe] = {
         |mt m0 = start[0]
         |mt m1 = start[1]
         |mt m2 = start[2]
         |${some.mkString("\n")}
         |Vector(m0, m1, m2)
         |}""".stripMargin
    }
    val source =
      s"""import jez.collections.OrderedMap
         |${parts.mkString("\n")}
         |fn main(): Unit = {
         |mt state = Vector($tpe(), $tpe(), $tpe())
         |vl versions = MtVector[$tpe]()
         |${parts.indices.map(index => s"state = part$index(state, versions)").mkString("\n")}
         |for (m : versions) {
         |  print("$${m.size} $${m.toVector}")
         |  print((0 until 40).map(key => m.get(key)))
         |  print(m.headOption)
         |  if (!m.isEmpty) print(m.last)
         |}
         |}""".stripMargin
    val expected = versions.toList.flatMap { pairs =>
      def show(pair: (Int, Int)): String = s"(${pair._1}, ${pair._2})"
      List(
        s"${pairs.size} ${pairs.iterator.map(show).mkString("Vector(", ", ", ")")}",
        (0 until 40).map(pairs.get).mkString("Vector(", ", ", ")"),
        pairs.headOption.map(pair => s"Some(${show(pair)})").getOrElse("None")
      ) ++ pairs.lastOption.map(show)
    }
    for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
  }
