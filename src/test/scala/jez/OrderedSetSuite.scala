package jez

import scala.collection.immutable.VectorMap
import scala.collection.mutable

import jez.lower.BuildMode

class OrderedSetSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.OrderedSet\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "add and remove",
    """mt s = OrderedSet.from(List("a", "b", "a", "c", "d"))
      |vl old = s
      |print("${s.size} ${s.isEmpty} ${s.contains("a")} ${s.contains("z")} ${s.head} ${s.headOption} ${s.last}")
      |s = s.removed("b").removed("z").append("b").append("a")
      |print(s)
      |print(s.toSet == Set("a", "b", "c", "d"))
      |print(old)
      |vl none = OrderedSet[String]()
      |print("$none ${none.size} ${none.isEmpty} ${none.headOption}")""".stripMargin
  )(
    "4 false true false a Some(a) d",
    "OrderedSet(a, c, d, b)",
    "true",
    "OrderedSet(a, b, c, d)",
    "OrderedSet() 0 true None"
  )

  testBody(
    "combine sets and other collections",
    """mt s = OrderedSet.from(Vector(3, 1, 2))
      |print(s + List(1, 4, 2, 5, 4))
      |print(s.intersect(List(2, 3, 2, 4)))
      |print(s.diff(List(1, 9, 1)))
      |print("${s.isSubsetOf(List(2, 3, 1, 5))} ${s.isSubsetOf(List(3, 1, 1))} ${OrderedSet[Int]().isSubsetOf(s)}")
      |print(s + s == s)
      |s += s
      |print(s)
      |print(s.diff(s))""".stripMargin
  )(
    "OrderedSet(3, 1, 2, 4, 5)",
    "OrderedSet(3, 2)",
    "OrderedSet(3, 2)",
    "true false true",
    "true",
    "OrderedSet(3, 1, 2)",
    "OrderedSet()"
  )

  testBody(
    "use it as a collection",
    """vl s = OrderedSet.from(List(3, 1, 2, 5))
      |for (x : s) printch("$x ")
      |print(s.map(_ * 2))
      |print("${s.filter(_ % 2 == 1)} ${s.partition(_ > 2)}")
      |print("${s.take(2)} ${s.drop(2)} ${s.take(-1)} ${s.drop(-1)} ${s.take(9) == s} ${s.drop(9).isEmpty}")
      |vl same = s.removed(5).append(5)
      |vl different = s.removed(3).append(3)
      |print("${s == same} ${s == different} ${Set(s, same, different).size}")
      |print(s.toVector)""".stripMargin
  )(
    "3 1 2 5 Vector(6, 2, 4, 10)",
    "OrderedSet(3, 1, 5) (OrderedSet(3, 5), OrderedSet(1, 2))",
    "OrderedSet(3, 1) OrderedSet(2, 5) OrderedSet() OrderedSet(3, 1, 2, 5) true true",
    "true false 2",
    "Vector(3, 1, 2, 5)"
  )

  testBody(
    "close gaps and keep old versions",
    """mt s = OrderedSet.from(0 until 12)
      |vl old = s
      |for (i : 0 until 12 by 2) s = s.removed(i)
      |vl half = s
      |vl dense = OrderedSet.from(half)
      |print("${half == dense} ${Set(half, dense).size}")
      |s = s.removed(5).removed(11).append(8).append(3)
      |print("$s ${s.head} ${s.last} ${s.contains(8)} ${s.contains(5)}")
      |print(half)
      |print(old)
      |for (i : s) s = s.removed(i)
      |print("${s.headOption} ${s.append(42)}")""".stripMargin
  )(
    "true 1",
    "OrderedSet(1, 3, 7, 9, 8) 1 8 true false",
    "OrderedSet(1, 3, 5, 7, 9, 11)",
    "OrderedSet(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)",
    "None OrderedSet(42)"
  )

  testBody(
    "unit elements",
    """vl s = OrderedSet.from(List((), ()))
      |print("$s ${s.size} ${s.headOption} ${s.contains(())}")
      |print(s.removed(()).append(()))""".stripMargin
  )("OrderedSet(()) 1 Some(()) true", "OrderedSet(())")

  test("empty ends stop the program") {
    for name <- List("head", "last"); mode <- BuildMode.values do
      val outcome = run(program(s"print(OrderedSet[Int]().$name)"), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), name)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(s"'$name' needs at least one element"), outcome.errors)
  }

  test("random operations, compared with an ordered map in Scala") {
    val random = scala.util.Random(1)
    type Values = VectorMap[Int, Unit]
    val now = mutable.ArrayBuffer.fill[Values](3)(VectorMap.empty)
    val versions = mutable.ArrayBuffer.empty[Values]
    val steps = (1 to 600).toList.map { _ =>
      val (target, a, b) = (random.nextInt(3), random.nextInt(3), random.nextInt(3))
      val value = random.nextInt(40)
      val (code, result) = random.nextInt(14) match
        case 0 => s"s$a + s$b" -> now(b).keysIterator.foldLeft(now(a))((s, v) => s.updated(v, ()))
        case 1 => s"s$a.intersect(s$b)" -> now(a).filter((v, _) => now(b).contains(v))
        case 2 => s"s$a.diff(s$b)" -> now(a).filter((v, _) => !now(b).contains(v))
        case 3 => s"s$a.filter(_ < 30)" -> now(a).filter(_._1 < 30)
        case 4 => s"s$a.take($value)" -> now(a).take(value)
        case 5 => s"s$a.drop($value)" -> now(a).drop(value)
        case n if n < 9 => s"s$a.removed($value)" -> (now(a) - value)
        case _ => s"s$a.append($value)" -> now(a).updated(value, ())
      now(target) = result
      versions += result
      s"s$target = $code\nversions.add(s$target)"
    }
    val tpe = "OrderedSet[Int]"
    val parts = steps.grouped(50).toList.zipWithIndex.map { (some, index) =>
      s"""fn part$index(start: Vector[$tpe], versions: MtVector[$tpe]): Vector[$tpe] = {
         |mt s0 = start[0]
         |mt s1 = start[1]
         |mt s2 = start[2]
         |${some.mkString("\n")}
         |Vector(s0, s1, s2)
         |}""".stripMargin
    }
    val source =
      s"""import jez.collections.OrderedSet
         |${parts.mkString("\n")}
         |fn main(): Unit = {
         |mt state = Vector($tpe(), $tpe(), $tpe())
         |vl versions = MtVector[$tpe]()
         |${parts.indices.map(index => s"state = part$index(state, versions)").mkString("\n")}
         |for (s : versions) {
         |  print("$${s.size} $${s.toVector}")
         |  print((0 until 40).map(value => s.contains(value)))
         |  print(s.headOption)
         |  if (!s.isEmpty) print(s.last)
         |}
         |}""".stripMargin
    val expected = versions.toList.flatMap { values =>
      List(
        s"${values.size} ${values.keysIterator.mkString("Vector(", ", ", ")")}",
        (0 until 40).map(values.contains).mkString("Vector(", ", ", ")"),
        values.keysIterator.nextOption().toString
      ) ++ values.lastOption.map(_._1.toString)
    }
    for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
  }
