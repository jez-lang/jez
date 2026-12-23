package jez

import scala.collection.mutable

import jez.lower.BuildMode

class BiMapSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.BiMap\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "look up in both directions",
    """vl m = BiMap.from(List(("a", 5), ("b", 7), ("a", 6), ("c", 5), ("c", 5)))
      |print(m)
      |print("${m["a"]} ${m.get("a")} ${m.get("z")} ${m.keyOf(5)} ${m.keyOf(8)}")
      |print("${m.contains("b")} ${m.contains("z")} ${m.containsValue(7)} ${m.containsValue(8)}")
      |print("${m.size} ${m.isEmpty} ${m.keys == Set("a", "b", "c")} ${m.values == Set(5, 6, 7)} ${m.toMap["c"]}")
      |print("${m.inverse[6]} ${m.inverse.keyOf("b")} ${m.inverse.inverse == m}")
      |vl none = BiMap[String, Int]()
      |print("$none ${none.size} ${none.isEmpty} ${none.get("a")} ${none.keyOf(5)} ${none.inverse}")
      |print(BiMap.from(m.toMap) == m)""".stripMargin
  )(
    "BiMap(a -> 6, b -> 7, c -> 5)",
    "6 Some(6) None Some(c) None",
    "true false true false",
    "3 false true true 5",
    "a Some(7) true",
    "BiMap() 0 true None None BiMap()",
    "true"
  )

  testBody(
    "update and remove while keeping other versions",
    """mt m = BiMap.from(Vector(("a", "one"), ("b", "two"), ("c", "three")))
      |vl old = m
      |m = m.updated("b", "four").removed("a").updated("d", "two")
      |print(m)
      |print("${m.keyOf("one")} ${m.keyOf("two")} ${m.keyOf("four")}")
      |print(m.updated("d", "two").removed("z") == m)
      |print(old)
      |print("${old.keyOf("one")} ${old.keyOf("two")} ${old.keyOf("four")}")
      |vl plain = m.toMap
      |m = m.updated("c", "five")
      |print(plain)
      |vl back = m.inverse
      |m = m.removed("d").updated("e", "two")
      |print("${back["two"]} ${m.keyOf("two")} ${back.keyOf("c")}")
      |print(back.updated("two", "f").inverse["f"])
      |print(m)""".stripMargin
  )(
    "BiMap(c -> three, b -> four, d -> two)", "None Some(d) Some(b)", "true",
    "BiMap(a -> one, b -> two, c -> three)", "Some(a) Some(b) None",
    "Map(c -> three, b -> four, d -> two)", "d Some(e) Some(five)", "two",
    "BiMap(c -> five, b -> four, e -> two)"
  )

  testBody(
    "use it as a collection",
    """vl m = BiMap.from(Vector((1, 10), (2, 20), (3, 30)))
      |mt sum = 0
      |for ((key, value) : m) sum += key * value
      |print("$sum ${m.map((key, value) => key + value)} ${m.exists(_[1] == 20)}")
      |vl small = m.filter((key, value) => key < 3)
      |print("$small ${small.keyOf(30)} ${small.keyOf(20)}")
      |vl parts = m.partition(_[1] == 20)
      |print("$parts ${parts[0].keyOf(20)} ${parts[1].keyOf(20)}")
      |vl same = BiMap.from(Set((3, 30), (1, 10), (2, 20)))
      |print("${m == same} ${m == small} ${Set(m, same, small).size}")""".stripMargin
  )(
    "140 Vector(11, 22, 33) true",
    "BiMap(1 -> 10, 2 -> 20) None Some(2)",
    "(BiMap(2 -> 20), BiMap(1 -> 10, 3 -> 30)) Some(2) None",
    "true false 2"
  )

  test("missing keys and values that already have a key stop the program") {
    val programs = List(
      "BiMap[String, Int]()[\"a\"]" -> "there is no key 'a'",
      "BiMap[String, Int]().updated(\"a\", 5).updated(\"b\", 5)" -> "the value 5 already belongs to the key a",
      "BiMap.from(List((\"a\", 5), (\"b\", 5)))" -> "the value 5 already belongs to the key a",
      "BiMap.from(List((\"a\", 5), (\"b\", 6))).updated(\"b\", 5)" -> "the value 5 already belongs to the key a"
    )
    for (code, message) <- programs; mode <- BuildMode.values do
      val outcome = run(program(s"print($code)"), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  // Keep the old versions and check both directions after all changes.
  test("random operations, compared with a map in Scala") {
    val random = scala.util.Random(1)
    type Pairs = Map[Int, Int]
    val now = mutable.ArrayBuffer.fill[Pairs](3)(Map.empty)
    val versions = mutable.ArrayBuffer.empty[Pairs]
    val steps = (1 to 600).toList.map { _ =>
      val (target, a) = (random.nextInt(3), random.nextInt(3))
      val key = random.nextInt(40)
      val (code, result) = random.nextInt(8) match
        case 0 => s"c$a.removed($key)" -> (now(a) - key)
        case 1 => s"c$a.inverse" -> now(a).map((k, v) => v -> k)
        case 2 => s"c$a.filter(_[0] < 30)" -> now(a).filter((k, _) => k < 30)
        case _ =>
          val available = (0 until 80).filter(v => !now(a).valuesIterator.contains(v) || now(a).get(key).contains(v))
          val value = available(random.nextInt(available.size))
          s"c$a.updated($key, $value)" -> now(a).updated(key, value)
      now(target) = result
      versions += result
      s"c$target = $code\nversions.add(c$target)"
    }
    val parts = steps.grouped(50).toList.zipWithIndex.map { (some, index) =>
      s"""fn part$index(start: Vector[BiMap[Int, Int]], versions: MtVector[BiMap[Int, Int]]): Vector[BiMap[Int, Int]] = {
         |mt c0 = start[0]
         |mt c1 = start[1]
         |mt c2 = start[2]
         |${some.mkString("\n")}
         |Vector(c0, c1, c2)
         |}""".stripMargin
    }
    val source =
      s"""import jez.collections.BiMap
         |${parts.mkString("\n")}
         |fn main(): Unit = {
         |mt state = Vector(BiMap[Int, Int](), BiMap[Int, Int](), BiMap[Int, Int]())
         |vl versions = MtVector[BiMap[Int, Int]]()
         |${parts.indices.map(index => s"state = part$index(state, versions)").mkString("\n")}
         |for (m : versions) {
         |  print("$${m.size} $${m.toVector.sorted(x => x)}")
         |  print((0 until 80).map(value => m.keyOf(value)))
         |}
         |}""".stripMargin
    val expected = versions.toList.flatMap { pairs =>
      val inverse = pairs.map((key, value) => value -> key)
      List(
        s"${pairs.size} ${pairs.toList.sorted.map((key, value) => s"($key, $value)").mkString("Vector(", ", ", ")")}",
        (0 until 80).map(inverse.get).mkString("Vector(", ", ", ")")
      )
    }
    for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
  }
