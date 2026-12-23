package jez

import scala.collection.mutable

import jez.lower.BuildMode

class MultiMapSuite extends ProgramChecks:

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, s"import jez.collections.MultiMap\nfn main(): Unit = {\n$body\n}")(expected*)

  testBody(
    "add and look up",
    """vl m = MultiMap[String, Int]().add("a", 1).add("b", 3).add("a", 2).add("a", 1)
      |print(m)
      |print("${m["a"]} ${m["c"]} ${m.size} ${m.contains("b")} ${m.contains("c")} ${m.keys == Set("a", "b")}")
      |print(m.toMap["a"])
      |vl none = MultiMap[String, Int]()
      |print("$none ${none.isEmpty} ${none.size} ${none["a"]}")""".stripMargin
  )("MultiMap(a -> Vector(1, 2, 1), b -> Vector(3))", "Vector(1, 2, 1) Vector() 4 true false true", "Vector(1, 2, 1)", "MultiMap() true 0 Vector()")

  testBody(
    "remove",
    """vl m = MultiMap.from(List("a" -> "x", "a" -> "y", "b" -> "z", "a" -> "x"))
      |print(m.removedPair("a", "x"))
      |print(m.removedPair("b", "z"))
      |print("${m.removedPair("b", "x") == m} ${m.removedPair("c", "x") == m} ${m.removed("c") == m}")
      |print("${m.removed("a")} ${m.removed("a").size} ${m.removed("a").removed("b").isEmpty}")
      |print("$m ${m.size}")""".stripMargin
  )(
    "MultiMap(a -> Vector(y, x), b -> Vector(z))",
    "MultiMap(a -> Vector(x, y, x))",
    "true true true",
    "MultiMap(b -> Vector(z)) 1 true",
    "MultiMap(a -> Vector(x, y, x), b -> Vector(z)) 4"
  )

  testBody(
    "use it as a collection",
    """vl m = MultiMap.from(List(1 -> 'x', 1 -> 'y', 2 -> 'z'))
      |for ((key, value) : m) printch("$key$value ")
      |print(m.map((key, value) => key))
      |print("${m.filter((key, value) => value != 'x')} ${m.partition(_[0] == 1)}")
      |print("${m + m} ${(m + List(3 -> 'w')).size}")
      |print("${m == MultiMap.from(List(2 -> 'z', 1 -> 'x', 1 -> 'y'))} ${m == MultiMap.from(List(1 -> 'y', 1 -> 'x', 2 -> 'z'))}")
      |print(Set(m, MultiMap.from(List(2 -> 'z', 1 -> 'x', 1 -> 'y'))).size)
      |print(m.toVector)""".stripMargin
  )(
    "1x 1y 2z Vector(1, 1, 2)",
    "MultiMap(1 -> Vector(y), 2 -> Vector(z)) (MultiMap(1 -> Vector(x, y)), MultiMap(2 -> Vector(z)))",
    "MultiMap(1 -> Vector(x, y, x, y), 2 -> Vector(z, z)) 4",
    "true false",
    "1",
    "Vector((1, x), (1, y), (2, z))"
  )

  // The first way that comes to mind copies the group for each new value.
  // That would copy 80 GB here, and the test would take several seconds.
  testBody(
    "a large group grows in place",
    """mt m = MultiMap[Int, Int]()
      |for (i : 0 until 200000) m = m.add(1, i)
      |print(m[1].size)""".stripMargin
  )("200000")

  test("random operations, compared with a map in Scala") {
    val random = scala.util.Random(1)
    type Groups = Map[Int, Vector[String]]
    def added(groups: Groups, key: Int, value: String): Groups = groups.updated(key, groups.getOrElse(key, Vector.empty) :+ value)
    def without(groups: Groups, key: Int, value: String): Groups =
      val rest = groups.getOrElse(key, Vector.empty).diff(Vector(value))
      if rest.isEmpty then groups - key else groups.updated(key, rest)
    val now = mutable.ArrayBuffer.fill[Groups](2)(Map.empty)
    val versions = mutable.ArrayBuffer.empty[Groups]
    val steps = (1 to 500).toList.map { _ =>
      val (target, a, b) = (random.nextInt(2), random.nextInt(2), random.nextInt(2))
      val (key, value) = (random.nextInt(20), s"v${random.nextInt(4)}")
      val (code, result) = random.nextInt(20) match
        case 0 => s"m$a.removed($key)" -> (now(a) - key)
        case 1 => s"m$a.filter((key, value) => key < 15)" -> now(a).filter(_._1 < 15)
        case 2 if now(a).values.map(_.size).sum < 60 =>
          // Pairs of the same key keep their order.
          s"m$a + m$b" -> now(b).foldLeft(now(a)) { case (groups, (key, values)) => values.foldLeft(groups)(added(_, key, _)) }
        case n if n < 9 => s"""m$a.removedPair($key, "$value")""" -> without(now(a), key, value)
        case _          => s"""m$a.add($key, "$value")""" -> added(now(a), key, value)
      now(target) = result
      versions += result
      s"m$target = $code\nversions.add(m$target)"
    }
    // Several functions, because a very long one takes long to compile.
    val tpe = "MultiMap[Int, String]"
    val parts = steps.grouped(50).toList.zipWithIndex.map { (some, index) =>
      s"""fn part$index(start: Vector[$tpe], versions: MtVector[$tpe]): Vector[$tpe] = {
         |mt m0 = start[0]
         |mt m1 = start[1]
         |${some.mkString("\n")}
         |Vector(m0, m1)
         |}""".stripMargin
    }
    val source =
      s"""import jez.collections.MultiMap
         |${parts.mkString("\n")}
         |fn main(): Unit = {
         |mt state = Vector($tpe(), $tpe())
         |vl versions = MtVector[$tpe]()
         |${parts.indices.map(index => s"state = part$index(state, versions)").mkString("\n")}
         |for (m : versions) print("$${m.size} $${m.toMap.toVector.sorted(_[0])}")
         |}""".stripMargin
    val expected = versions.toList.map { groups =>
      val shown = groups.toList.sortBy(_._1).map((key, values) => s"($key, ${values.mkString("Vector(", ", ", ")")})")
      s"${groups.values.map(_.size).sum} ${shown.mkString("Vector(", ", ", ")")}"
    }
    for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
  }
