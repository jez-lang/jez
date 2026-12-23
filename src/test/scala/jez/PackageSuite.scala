package jez

import java.nio.file.Files

import jez.lower.BuildMode
import jez.typed.Library

/** Collections in packages of the library. `src/test/resources/jez/test` has two that only these tests can use. */
class PackageSuite extends ProgramChecks:

  private def testLines(name: String, imports: String, code: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, s"$imports\nfn main(): Unit = {\n$code\n}")(expected*)

  private def testErrors(name: String, imports: String, code: String)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") {
      val executable = Files.createTempFile("jez-test", "")
      try
        val errors = Compiler().compile("test.jez", s"$imports\nfn main(): Unit = {\n$code\n}", BuildMode.Development, executable).left.getOrElse("")
        assertEquals(errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
      finally Files.deleteIfExists(executable): Unit
    }

  private def testStop(name: String, imports: String, code: String)(expected: String)(using munit.Location): Unit =
    test(s"stops: $name") {
      for mode <- BuildMode.values do
        val outcome = run(s"$imports\nfn main(): Unit = {\n$code\n}", mode)
        assertEquals((outcome.status, outcome.output, outcome.errors.linesIterator.next()), (1, "", expected), mode)
    }

  testLines("going through a collection of a package", "import jez.test.*",
    """vl line = MtLine[Int]()
      |line.addAll(List(3, 1, 2))
      |for (x : line) printch("$x ")
      |print(line)
      |print(line.sum + line.size)
      |print(line.head)
      |print(line[1:])
      |vl tally = Tally.from(Vector("a", "b", "a"))
      |for ((word, count) : tally) printch("$word $count ")
      |print(tally)
      |print(tally["a"] + tally["c"])
      |print(tally.toMap["b"])""".stripMargin
  )("3 1 2 MtLine(3, 1, 2)", "9", "3", "Vector(1, 2)", "a 2 b 1 Tally((a, 2), (b, 1))", "2", "1")

  testLines("a loop doesn't notice changes", "import jez.test.MtLine",
    """vl line = MtLine[String]()
      |line.addAll(List("a", "b"))
      |for (x : line) line.add(x + x)
      |print(line)""".stripMargin
  )("MtLine(a, b, aa, bb)")

  testLines("what methods and 'yield' give", "import jez.test.{Tally, MtLine}",
    """vl tally = Tally[String]().add("a", 5).add("b")
      |print(tally.map((word, count) => count))
      |print(tally.map((word, count) => (word, count)))
      |print(for ((word, count) : tally) yield word)
      |print(tally.filter((word, count) => count > 1).add("a"))
      |vl line = MtLine[Int]()
      |line.addAll(1 to 4)
      |print(line.map(_ * 2))
      |print(line.filter(_ > 2))
      |print(line.partition(_ > 2))
      |print(line.sorted(reverse = true))""".stripMargin
  )(
    "Vector(5, 1)", "Vector((a, 5), (b, 1))", "Vector(a, b)", "Tally((a, 6))", "Vector(2, 4, 6, 8)", "Vector(3, 4)",
    "(Vector(3, 4), Vector(1, 2))", "Vector(4, 3, 2, 1)"
  )

  testLines("comparing, and use as a key", "import jez.test.*",
    """vl one = Tally.from(List(1, 2))
      |vl other = Tally.from(List(2, 1))
      |print(one == other)
      |print(one != other.add(1))
      |print(Set(one, other).size)
      |print(Map(one -> "found")[other])
      |vl a = MtLine[Int]()
      |vl b = MtLine[Int](5)
      |a.add(1)
      |print(a == b)
      |b.add(1)
      |print(a == b)""".stripMargin
  )("true", "true", "1", "found", "false", "true")

  testLines("an old version stays as it was", "import jez.test.Tally",
    """vl old = Tally[Int]().add(1)
      |vl left = old.add(1)
      |vl right = old.add(2)
      |print("$old $left $right")""".stripMargin
  )("Tally((1, 1)) Tally((1, 2)) Tally((1, 1), (2, 1))")

  testLines("a package that uses another one", "import jez.test.MtLine\nimport jez.test.more.counted",
    """vl line = MtLine[Char]()
      |line.addAll(List('x', 'y', 'x'))
      |print(counted(line)['x'])""".stripMargin
  )("2")

  testStop("while an object is created", "import jez.test.MtLine", "vl line = MtLine[Int](0)\nprint(line)")(
    "test.jez:3:11: the limit of an MtLine must be at least 1"
  )

  testStop("in a method", "import jez.test.MtLine", "vl line = MtLine[Int](1)\nline.add(1)\nline.add(2)")("test.jez:5:1: this MtLine is full")

  testStop("in a function value of the library", "import jez.test.MtLine", "vl line = MtLine[Int](1)\nline.addAll(List(1, 2))")(
    "test.jez:4:1: this MtLine is full"
  )

  testStop("in a function of the same package", "import jez.test.Tally", "vl tally = Tally[Int]()\nprint(tally.add(1, times = 0))")(
    "test.jez:4:7: 'times' must be at least 1, not 0"
  )

  testErrors("what is inside a type", "import jez.test.Tally",
    """vl a = Tally(Map("a" -> 5))
      |vl b = Tally[Int](_counts = Map(1 -> 5))
      |vl c = Tally[Int]()
      |print(c._counts)
      |print(c.copy())""".stripMargin
  )(
    "test.jez:3:14: 'Tally' takes no arguments, not 1",
    "test.jez:4:19: 'Tally' has no parameter '_counts'",
    "test.jez:6:7: Tally[Int] has no member '_counts'",
    "test.jez:7:7: Tally[Int] has no member 'copy'"
  )

  testErrors("a pattern with the inside of a type", "import jez.test.Tally", "Tally[Int]() match { case Tally(counts) => print(counts) }")(
    "test.jez:3:27: 'Tally' can't be taken apart, because its content is hidden"
  )

  testErrors("keys and positions", "import jez.test.{Tally, MtLine}",
    """vl a = Tally[Array[Int]]()
      |vl b = Set(MtLine[Int]())
      |vl c = Tally[Int]()
      |print(c.sorted)
      |print(c[0:1])
      |print(Tally.from(List(MtLine[Int]())).size)""".stripMargin
  )(
    "test.jez:3:8: Array[Int] can't be the key of a map or an element of a set, because the content of Array[Int] can change",
    "test.jez:4:8: MtLine[Int] can't be the key of a map or an element of a set, because the content of MtLine[Int] can change",
    "test.jez:6:7: Tally[Int] has no member 'sorted'",
    "test.jez:7:7: '[:]' doesn't work on Tally[Int]",
    "test.jez:8:7: MtLine[Int] can't be the key of a map or an element of a set, because the content of MtLine[Int] can change"
  )

  testErrors("a private function of a package", "import jez.test._checkTimes", "()")("test.jez:1:17: '_checkTimes' is private in the package 'jez.test'")

  // A program only checks the library functions that it uses.
  test("all code of the library is valid") {
    Library.standard.checkAll()
  }

  test("a package can have several files") {
    val names = Library.standard.definitions(List("jez", "test")).get
    assertEquals(names.filter(!_._2).keySet, Set("Tally", "MtLine", "_noCounts"))
  }
