package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** Values outside of functions. */
class ValueSuite extends ProgramChecks:

  private def folders(files: Seq[(String, String)]): Packages = path =>
    files.toList.filter((name, _) => name.split('/').init.toList == path)

  private def testValues(name: String, main: String)(files: (String, String)*)(expected: String*)(using munit.Location): Unit =
    test(name) {
      for mode <- BuildMode.values do assertEquals(run(main, mode, folders(files)), Outcome(0, lines(expected), ""), mode)
    }

  /** Compares the first line of each error, which has its place and message. */
  private def testErrors(name: String, main: String)(files: (String, String)*)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") {
      val executable = Files.createTempFile("jez-test", "")
      val errors =
        try Compiler().compile("test.jez", main, BuildMode.Development, executable, folders(files)).left.getOrElse("")
        finally Files.deleteIfExists(executable): Unit
      assertEquals(errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
    }

  testValues(
    "values of every kind",
    """vl limit = 100
      |vl name = "jez"
      |vl ratio: Double = 1 / 4
      |vl wide: Long = 5
      |vl half = 0.5f
      |vl yes = !false
      |vl letter = 'ż'
      |vl nothing = ()
      |vl below = -limit * 2
      |vl pair = (limit, "$name!")
      |vl missing: Int+ = None
      |vl found: String+ = Some(name + name)
      |vl numbers = List(1, 2, 3).map(_ * limit)
      |vl words = Map("a" -> List(1), "b" -> List(2, 3))
      |vl squares = Array.tabulate(4, i => i * i)
      |fn main(): Unit = {
      |  print("$limit $name $ratio $wide $half $yes $letter $below")
      |  print("$pair $missing $found $numbers $words $squares")
      |  print(numbers[-1] + squares[3] + words["b"][1] + name.size)
      |  for (x : squares) printch(x)
      |  for (i : 0 until limit by 40) printch(" $i")
      |  print()
      |}""".stripMargin
  )()(
    "100 jez 0.25 5 0.5 true ż -200",
    "(100, jez!) None Some(jezjez) List(100, 200, 300) Map(a -> List(1), b -> List(2, 3)) Array(0, 1, 4, 9)",
    "315",
    "0149 0 40 80"
  )

  testValues(
    "each value is made once, before 'main', and after those that it needs",
    """vl last = made("last", first + second())
      |vl first = made("first", 1)
      |fn second(): Int = other * 2
      |vl other = made("other", 5)
      |vl unused = made("unused", 0)
      |fn made(name: String, value: Int): Int = { print(name); value }
      |fn main(): Unit = { print("main"); print(last + last + other) }""".stripMargin
  )()("first", "other", "last", "main", "27")

  testValues(
    "a value can be used by every kind of code",
    """vl base = List(10, 20).map(_ + 1)
      |record Point(x: Int = base[0]) { fn moved: Int = x + base[1] }
      |class Counter { vl start = base.size; mt n = base[0]; fn next(): Int = { n += base[1]; n } }
      |trait Shape { fn area: Int = base.sum }
      |record Dot() extends Shape
      |enum Kind { case A, B; fn size: Int = this match { case A => base[0]; case B => base[1] } }
      |fn add(x: Int, y: Int = base[1]): Int = x + y
      |fn main(): Unit = {
      |  print(Point().moved)
      |  print(Counter().next() + Counter().start)
      |  vl shape: Shape = Dot()
      |  print(shape.area)
      |  print(Kind.B.size)
      |  print(add(1))
      |  print(List(1, 2).map(x => x * base[0]))
      |  base match { case first :: _ => print(first); case Nil => print("empty") }
      |}""".stripMargin
  )()("32", "34", "32", "21", "22", "List(11, 22)", "11")

  testValues(
    "function values",
    """vl double = (x: Int) => x * 2
      |vl plus: Int => Int = _ + offset
      |vl offset = List(1, 2).sum
      |vl both = twice
      |fn twice(x: Int): Int = double(double(x))
      |fn main(): Unit = {
      |  print("${double(4)} ${plus(4)} ${both(4)}")
      |  print(List(1, 2).map(double).map(plus).map(both))
      |}""".stripMargin
  )()("8 7 16", "List(20, 28)")

  // Both function values have the same type, and both types the same trait.
  testValues(
    "only what a value really calls has to come first",
    """trait Source { fn get: Int }
      |record Fixed(n: Int) extends Source { fn get: Int = n }
      |record Late() extends Source { fn get: Int = a }
      |fn read(source: Source): Int = source.get
      |vl a = List(1, 2).map(x => x + b).sum + read(Fixed(1))
      |vl b = List(3, 4).map(x => x + 1).sum
      |vl c = List(a, b).map(x => x + a).sum + read(Late())
      |fn main(): Unit = print("$a $b $c")""".stripMargin
  )()("22 9 97")

  testValues(
    "the content of an object can change, a shared collection can't",
    """vl counts = MtMap[String, Int]()
      |vl numbers = List(1, 2, 3).toVector
      |vl cells = Array(1, 2)
      |class Node(vl name: String) { mt next: Node+ = None; weak mt back: Node+ = None }
      |vl root = Node("root")
      |fn count(word: String): Unit = counts[word] = counts.get(word).getOrElse(0) + 1
      |fn main(): Unit = {
      |  for (word : List("a", "b", "a")) count(word)
      |  print(counts["a"])
      |  cells[0] += 5
      |  print(cells)
      |  print(numbers.append(4))
      |  print(numbers.append(5))
      |  print(numbers)
      |  vl child = Node("child")
      |  root.next = Some(child)
      |  child.back = Some(root)
      |  print(root.next.map(_.back.map(_.name)))
      |}""".stripMargin
  )()("2", "Array(6, 2)", "Vector(1, 2, 3, 4)", "Vector(1, 2, 3, 5)", "Vector(1, 2, 3)", "Some(Some(root))")

  testValues(
    "names inside a function come first",
    """vl x = 1
      |vl max = 7
      |record P(x: Int) { fn get: Int = x }
      |fn show(x: String): Unit = print(x)
      |fn main(): Unit = {
      |  print(x + max)
      |  show("param")
      |  print(P(5).get)
      |  vl later = 3
      |  { vl max = later; print(max) }
      |}""".stripMargin
  )()("8", "param", "5", "3")

  testValues(
    "values in datasets",
    """record Person(name: String, age: Int)
      |vl people = Dataset(Person("Ana", 30), Person("Bo", 20))
      |vl limit = 25
      |vl isOld = (p: Person) => p.age > limit
      |vl age = 0
      |fn main(): Unit = {
      |  print(people.filter(age > limit).map(name).toList)
      |  print(people.filter(isOld).size)
      |  print(age)
      |}""".stripMargin
  )()("List(Ana)", "1", "0")

  testValues(
    "values can be imported",
    """import shop.{limit, names as all, total}
      |import shop.deep.*
      |vl own = limit + 1
      |fn main(): Unit = print("$own $all ${total()} $nearby")""".stripMargin
  )(
    "shop/a.jez" -> "vl limit = first * 2\nprivate vl first = 4\nvl own = List(\"other\")",
    "shop/b.jez" -> "vl names = own.map(_ + \"$first\")\nfn total(): Int = limit + first",
    "shop/deep/c.jez" -> "import shop.limit\nvl nearby = limit.toDouble / 3 * 3"
  )("9 List(other4) 12 8.0")

  test("a value can stop the program") {
    val source = "vl xs = List(1)\nvl second = xs[1]\nfn main(): Unit = print(second)"
    val outcome = run(source, BuildMode.Development)
    assertEquals((outcome.status, outcome.output), (1, ""))
    assert(outcome.errors.startsWith("test.jez:2:13: "), outcome.errors)
  }

  testErrors("a value that needs itself", "vl a: Int = b + 1\nvl b: Int = get()\nfn get(): Int = a\nfn main(): Unit = print(b)")()(
    "test.jez:1:1: 'a' can't get a value, because it needs itself for that"
  )

  testErrors("a circle through several files", "import p.*\nfn main(): Unit = print(x)")("p/a.jez" -> "vl x: Int = y", "p/b.jez" -> "\nvl y: Int = x")(
    "p/a.jez:1:1: 'x' can't get a value, because it needs itself for that"
  )

  testErrors("a value that two files define", "import p.*\nfn main(): Unit = print(x)")("p/a.jez" -> "vl x = 1", "p/b.jez" -> "vl x = 2")(
    "test.jez:2:25: 'x' is defined in 'p/a.jez' and 'p/b.jez', so it isn't clear which one is meant"
  )

  testErrors("a type that depends on itself", "vl a = b + 1\nvl b = a\nfn main(): Unit = print(1)")()(
    "test.jez:2:8: the type of 'a' depends on itself here. Write it after the name"
  )

  testErrors(
    "changing a value",
    "vl a = 1\nmt b = 2\nfn main(): Unit = { a = 2; a += 1; b = 3 }"
  )()(
    "test.jez:2:1: a value outside a function can't change. Use 'vl'",
    "test.jez:3:21: 'a' can't be changed, because it is defined outside a function",
    "test.jez:3:28: 'a' can't be changed, because it is defined outside a function",
    "test.jez:3:36: 'b' can't be changed, because it is defined outside a function"
  )

  testErrors(
    "wrong definitions",
    """vl a = 1
      |vl a = 2
      |fn a(): Int = 3
      |record P()
      |vl P = 1
      |vl (b, c) = (1, 2)
      |vl d: Int = "x"
      |vl e = Some(1)?
      |vl f = None
      |vl g = nothing
      |weak vl h = 1
      |vl i = Window.partitionBy(name)
      |fn main(): Unit = print(d + e)""".stripMargin
  )()(
    "test.jez:2:1: 'a' is defined twice",
    "test.jez:3:1: 'a' is defined twice",
    "test.jez:5:1: 'P' is defined twice",
    "test.jez:6:4: a pattern in front of a value outside a function can't be compiled yet",
    "test.jez:7:13: expected Int, found String",
    "test.jez:8:8: '?' can only be used in a function, because it can end it",
    "test.jez:9:8: can't tell which type 'T' stands for here. Write the type of the value",
    "test.jez:10:8: 'nothing' is not defined",
    "test.jez:11:1: only a field of a class can be 'weak'",
    "test.jez:12:8: a window outside a function can't be compiled yet"
  )

  testErrors("a private value of another package", "import a.x\nfn main(): Unit = print(x)")("a/x.jez" -> "private vl x = 1")(
    "test.jez:1:10: 'x' is private in the package 'a'"
  )
