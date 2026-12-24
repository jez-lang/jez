package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** Type aliases, and `Color.values`. */
class AliasSuite extends ProgramChecks:

  /** Compares the first line of each error, which has its place and message. */
  private def testErrors(name: String, main: String)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") {
      val executable = Files.createTempFile("jez-test", "")
      try
        val errors = Compiler().compile("test.jez", main, BuildMode.Development, executable, Packages.none).left.getOrElse("")
        assertEquals(errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
      finally Files.deleteIfExists(executable): Unit
    }

  testProgram(
    "type aliases",
    """type UserId = Int
      |type Pairs[T] = List[Pair[T, T]]
      |type Pair[A, B] = (A, B)
      |type Handler = (String, Int) => String
      |type Table[K: Ordered] = SortedMap[K, List[String]]
      |type P = Point
      |type Holder[T] = Box[T]
      |type Base = Shape
      |record Point(x: Int, y: Int)
      |record Box[T](value: T)
      |trait Shape { fn area: Double }
      |record Circle(area: Double) extends Base
      |fn show(id: UserId): Unit = print(id + 1)
      |fn swap[T](pairs: Pairs[T]): Pairs[T] = pairs.map((a, b) => (b, a))
      |fn main(): Unit = {
      |  show(5)
      |  print(swap(List((1, 2), (3, 4))))
      |  vl handler: Handler = (s, n) => "$s$n"
      |  print(handler("x", 2))
      |  vl table: Table[Int] = SortedMap(1 -> List("a"))
      |  print(table)
      |  P(3, 4) match { case P(x, y) => print(x + y) }
      |  print(Holder("a").value)
      |  vl shape: Base = Circle(2)
      |  print(shape.area)
      |}
      |""".stripMargin
  )("6", "List((2, 1), (4, 3))", "x2", "SortedMap(1 -> List(a))", "7", "a", "2.0")

  test("aliases from other files") {
    val packages: Packages = path => if path == List("shop") then List("shop/ids.jez" -> "type Id = Order\nprivate type Secret = Int\nrecord Order(n: Secret)\ntype Ids[T] = Map[T, Id]") else Nil
    val main = "import shop.{Id, Ids as All}\nfn main(): Unit = { vl ids: All[String] = Map(\"a\" -> Id(3)); print(ids) }"
    assertEquals(run(main, BuildMode.Development, packages), Outcome(0, "Map(a -> Order(3))\n", ""))
  }

  testErrors(
    "aliases",
    """type A = B
      |type B = List[A]
      |type Missing = Nowhere
      |type Twice = Int
      |type Twice = Long
      |type In[in T] = T => Int
      |type Fn[T] = T => Int
      |record Bad[out T](f: Fn[T])
      |type Keyed[K] = Map[K, Int]
      |type Sorted[K: Ordered] = SortedMap[K, Int]
      |record User(name: String)
      |fn main(): Unit = {
      |  vl m: Keyed = Map()
      |  vl k: Keyed[Int => Int] = Map()
      |  print(Twice(3))
      |}
      |""".stripMargin
  )(
    "test.jez:2:15: 'A' stands for itself",
    "test.jez:3:16: there is no type 'Nowhere'",
    "test.jez:5:1: 'Twice' is defined twice",
    "test.jez:6:9: a type parameter of an alias takes no 'in' or 'out', because the type behind it has them",
    "test.jez:8:25: 'T' is marked 'out', so it can only be the type of what comes out",
    "test.jez:13:9: 'Keyed' takes 1 type argument, not 0",
    "test.jez:14:9: Int => Int can't be the key of a map or an element of a set, because functions can't be compared",
    "test.jez:14:29: Int => Int can't be the key of a map or an element of a set, because functions can't be compared",
    "test.jez:15:9: 'Twice' is a type, not a value"
  )

  testProgram(
    "the values of an enum",
    """import jez.time.Weekday
      |enum Color { case Red, Green, Blue }
      |enum Maybe[T] { case Yes, No }
      |enum Own { case A, B; object { fn values: Int = 7 } }
      |fn main(): Unit = {
      |  print(Color.values)
      |  for (c : Color.values) c match { case Red => print("r"); case _ => print("other") }
      |  vl some: Vector[Maybe[Int]] = Maybe.values
      |  print(some.size)
      |  print(Own.values)
      |  print(Weekday.values.size)
      |}
      |""".stripMargin
  )("Vector(Red, Green, Blue)", "r", "other", "other", "2", "7", "7")
