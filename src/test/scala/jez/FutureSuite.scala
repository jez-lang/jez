package jez

import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

import jez.lower.BuildMode

/** Work that runs at the same time as the rest of the program. A program that never ends counts as wrong. */
class FutureSuite extends ProgramChecks:

  private val types =
    """import jez.time.*
      |import jez.random.Random
      |import jez.io.File
      |class Box(mt n: Int)
      |record Row(id: Int, name: String)
      |class Holder(vl name: String, vl box: Box)
      |record Pair(a: Int, xs: Array[Int])
      |trait Shape { fn area: Int }
      |class Square(mt side: Int) extends Shape { fn area: Int = side * side }
      |class Dot() extends Shape { fn area: Int = 0 }
      |class Parent(vl name: String)
      |class Child(vl name: String, start: Parent+) { weak vl parent: Parent+ = start }
      |class Account(mt sum: Int) { fn later: Future[Int] = Future { sum } }
      |class Safe(vl sum: Int) { fn later: Future[Int] = Future { sum * 2 } }
      |vl numbers = Array(1, 2)
      |vl fixed = Vector(1, 2)
      |fn total: Int = numbers.sum
      |fn twice(f: Int => Int): Int = f(1) + f(2)
      |fn started[T](x: T): Future[T] = Future { x }
      |fn fib(n: Int): Int = if (n < 2) n else fib(n - 1) + fib(n - 2)
      |fn parallelFib(n: Int): Int =
      |  if (n < 10) fib(n)
      |  else {
      |    vl a = Future { parallelFib(n - 1) }
      |    vl b = parallelFib(n - 2)
      |    a.await() + b
      |  }
      |fn say(n: Int): Int = { print("inner $n"); n }
      |""".stripMargin

  private def program(body: String): String = s"${types}fn main(): Unit = {\n${body.stripMargin}\n}\n"

  private def inFolder[A](use: Path => A): A =
    val folder = Files.createTempDirectory("jez-futures")
    try use(folder)
    finally
      Files.list(folder).forEach(Files.delete(_))
      Files.delete(folder)

  /** Compiles a program, and runs it once for each number of workers. */
  private def runWith(source: String, mode: BuildMode, workers: List[Int], options: List[String] = Nil, input: String = ""): List[Outcome] =
    inFolder { folder =>
      val executable = folder.resolve("program")
      Compiler(checkMemory = mode == BuildMode.Development, options = options)
        .compile("test.jez", source, mode, executable, Packages.none).left.foreach(problems => fail("\n" + problems))
      val inputFile = Files.writeString(folder.resolve("input"), input)
      workers.map { count =>
        val (output, errors) = (folder.resolve("output"), folder.resolve("errors"))
        val builder = ProcessBuilder(executable.toString).directory(folder.toFile).redirectInput(inputFile.toFile).redirectOutput(output.toFile).redirectError(errors.toFile)
        builder.environment().put("JEZ_WORKERS", count.toString)
        val process = builder.start()
        if !process.waitFor(60, TimeUnit.SECONDS) then
          process.destroyForcibly().waitFor()
          fail(s"the program doesn't end with $count workers")
        Outcome(process.exitValue(), Files.readString(output), Files.readString(errors))
      }
    }

  /** Runs the program with one, two and eight workers, and looks for races. */
  private def testFuture(name: String, body: String, input: String = "")(lines: String*)(using munit.Location): Unit =
    val expected = Outcome(0, lines.map(_ + "\n").mkString, "")
    test(name) {
      for mode <- BuildMode.values; outcome <- runWith(program(body), mode, List(1, 2, 8), input = input) do assertEquals(outcome, expected, mode)
    }
    test(s"$name has no races") {
      for outcome <- runWith(program(body), BuildMode.Release, List(4), List("-fsanitize=thread"), input) do assertEquals(outcome, expected)
    }

  private def testRejected(name: String, body: String)(message: String)(using munit.Location): Unit =
    test(s"rejected: $name") {
      inFolder { folder =>
        val result = Compiler().compile("test.jez", program(body), BuildMode.Development, folder.resolve("program"), Packages.none)
        val problems = result.left.getOrElse(fail("the program compiles"))
        assert(problems.contains(message), problems)
      }
    }

  testFuture(
    "a result",
    """vl words = Vector("a", "b")
      |vl longer = Future { words.append("c") }
      |print("${longer.await()} $words ${longer.await().size}")
      |Future { print("inside") }.await()"""
  )("Vector(a, b, c) Vector(a, b) 3", "inside")

  testFuture("nested ones", "print(parallelFib(22))")("17711")

  testFuture(
    "ones that wait for each other",
    """vl first = Future { sleep((20).milliseconds); 1 }
      |vl all = (1 to 50).map(i => Future { first.await() + i })
      |print(all.map(f => f.await()).sum)
      |print(Future { Future { 3 } }.await().await())"""
  )("1325", "3")

  testFuture(
    "sleep",
    """mt all = Vector[Future[Int]]()
      |for (i : 1 to 200) all = all.append(Future { sleep((200 - i).milliseconds); i })
      |print(all.map(f => f.await()).sum)"""
  )("20100")

  testFuture(
    "work that 'main' doesn't wait for",
    """vl slow = Future { sleep((50).milliseconds); print("done") }
      |print("end")"""
  )("end", "done")

  testFuture(
    "data that never changes",
    """vl m = Map("a" -> fixed)
      |vl s = SortedSet(3, 1)
      |vl add = (i: Int) => i + s.size
      |vl d = Dataset(1, 2, 3).filter(x => x > 1)
      |print(Future { "$m $s ${twice(add)} ${d.toVector} ${started(5).await()}" }.await())
      |vl shape: Future[Dot] = Future { Dot() }
      |print(shape.await().area)
      |print(Safe(4).later.await())
      |vl maybe: Future[Int]+ = Some(Future { 3 })
      |print(maybe.map(f => f.await()))
      |vl result = Future { if (fixed.size == 2) Ok(1) else Err("no") }
      |print(result.await())
      |mt n = 1
      |n += 1
      |vl later = Future { n + 1 }
      |n = 5
      |print(later.await())"""
  )("Map(a -> Vector(1, 2)) SortedSet(1, 3) 7 Vector(2, 3) 5", "0", "8", "Some(3)", "Ok(1)", "3")

  testFuture(
    "data of its own can change",
    """vl sums = (1 to 40).map(i => Future {
      |  vl counts = MtMap[Int, Int]()
      |  for (k : 1 to 500) counts[k] = k * i
      |  vl xs = Array(3, i)
      |  xs[0] = Random.int(1 to 1)
      |  counts.values.sum + xs.sum
      |})
      |print(sums.map(f => f.await()).sum)"""
  )("102705860")

  testFuture(
    "lines don't mix",
    """vl all = (1 to 300).map(i => Future { print("a ${i / 1000} ${i > 0} c") })
      |for (f : all) f.await()
      |print("outer ${say(1)} and ${say(2)}")"""
  )(List.fill(300)("a 0 true c") ++ List("inner 1", "inner 2", "outer 1 and 2")*)

  testFuture(
    "a text can wait for others",
    """vl all = (1 to 100).map(i => Future {
      |  vl one = Future { sleep((i % 7).milliseconds); i }
      |  "<$i ${one.await()} ${Future { "in ${one.await()}" }.await()}>"
      |})
      |vl texts = all.map(f => f.await())
      |print("${texts.size} ${texts[41]}")"""
  )("100 <42 42 in 42>")

  testFuture(
    "input doesn't stop other work",
    """vl line = Future { (input(), input()) }
      |vl other = Future { fib(15) }
      |print("${other.await()} ${line.await()}")""",
    "one\ntwo\n"
  )("610 (Some(one), Some(two))")

  testFuture(
    "files",
    """vl all = (1 to 20).map(i => Future {
      |  vl file = File("test$i.csv")
      |  vl written = file.write("id,name\n" + (0 until 200).map(k => "${k * i},name $k\n").join)
      |  vl again = file.read().map(text => text.trim.split("\n").size).getOrElse(0)
      |  Dataset.readCsv[Row]("test$i.csv").map(rows => rows.toVector.map(r => r.id).sum).getOrElse(0) + again
      |})
      |print(all.map(f => f.await()).sum)"""
  )("4183020")

  testFuture(
    "deep calls",
    """fn down(n: Int): Int = if (n == 0) 0 else 1 + down(n - 1) + n % 2
      |print(Future { down(5000) }.await())"""
  )("7500")

  test("many that wait at the same time") {
    // Linux can only protect the ends of about 32,000 stacks, unless it is new.
    val body = "vl all = (1 to 20000).map(i => Future { sleep(1.seconds); 1 })\nprint(all.map(f => f.await()).sum)"
    assertEquals(runWith(program(body), BuildMode.Release, List(8)), List(Outcome(0, "20000\n", "")))
  }

  test("a mistake stops the whole program") {
    val body = "vl bad = Future { vl xs = Vector(1); xs[3] }\nsleep(30.seconds)\nprint(bad.await())"
    for outcome <- runWith(program(body), BuildMode.Release, List(1, 8)) do
      assertEquals(outcome.status, 1)
      assert(outcome.errors.endsWith("there is no element 3, because the size is 1\n"), outcome.errors)
  }

  testRejected("an array", "vl xs = Array(1)\nprint(Future { xs[0] }.await())")("a Future can't use 'xs', because the content of Array[Int] can change")
  testRejected("a map", "vl m = MtMap[String, Int]()\nprint(Future { m.size }.await())")("a Future can't use 'm', because the content of MtMap[String, Int] can change")
  testRejected("a class", "vl b = Box(1)\nprint(Future { b.n }.await())")("a Future can't use 'b', because 'n' of Box can change")
  testRejected("a class in a class", "vl h = Holder(\"a\", Box(1))\nprint(Future { h.name }.await())")("a Future can't use 'h', because 'n' of Box can change")
  testRejected("a record", "vl p = Pair(1, Array(1))\nprint(Future { p.a }.await())")("a Future can't use 'p', because the content of Array[Int] can change")
  testRejected("elements", "vl v = Vector(Array(1))\nprint(Future { v.size }.await())")("a Future can't use 'v', because the content of Array[Int] can change")
  testRejected("behind a trait", "vl shapes = Vector[Shape](Dot(), Square(2))\nprint(Future { shapes[0].area }.await())")("a Future can't use 'shapes', because 'side' of Square can change")
  testRejected("behind a function", "vl xs = Array(1)\nvl f = (i: Int) => xs[0] + i\nprint(Future { f(2) }.await())")("a Future can't use 'f', because the content of Array[Int] can change")
  testRejected("in a local function", "vl xs = Array(1)\nfn inner(i: Int): Int = xs[0] + i\nprint(Future { inner(1) }.await())")("a Future can't use 'xs', because")
  testRejected("in a dataset", "vl xs = Array(1)\nvl d = Dataset(1, 2).filter(x => x > xs[0])\nprint(Future { d.toVector }.await())")("a Future can't use 'd', because")
  testRejected("outside of functions", "print(Future { numbers[0] }.await())")("a Future can't use 'numbers', because the content of Array[Int] can change")
  testRejected("in a function that it calls", "print(Future { total }.await())")("a Future can't use 'numbers', because the content of Array[Int] can change")
  testRejected("through a type parameter", "print(started(Box(1)).await().n)")("a Future can't use 'x', because 'n' of Box can change")
  testRejected("the object around it", "print(Account(1).later.await())")("a Future can't use 'this', because 'sum' of Account can change")
  testRejected("a generator", "vl r = Random(5)\nprint(Future { r.int(1 to 6) }.await())")("a Future can't use 'r', because Random can change")
  testRejected("a weak reference", "vl c = Child(\"c\", None)\nprint(Future { c.name }.await())")("a Future can't use 'c', because 'parent' of Child is a weak reference")
  testRejected("what weak references point to", "vl p = Parent(\"p\")\nvl c = Child(\"c\", Some(p))\nprint(Future { p.name }.await())\nprint(c.name)")("a Future can't use 'p', because there are weak references to Parent")
  testRejected("a result that changes", "print(Future { Array(1) }.await().size)")("a Future can't give back Array[Int], because the content of Array[Int] can change")
  testRejected("a local value that changes", "mt n = 1\nvl f = Future { n = 2; n }\nprint(f.await())")("a function can't change 'n', because it is defined outside it")
  testRejected("one that nothing uses", "Future { 1 }\nprint(1)")("nothing uses this Future")
  testRejected("one that nothing uses at the end", "Future { print(1) }")("nothing uses this Future")
