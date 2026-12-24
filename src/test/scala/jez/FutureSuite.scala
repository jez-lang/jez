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
  private def runWith(source: String, mode: BuildMode, workers: List[Int], options: List[String] = Nil, input: String = "", environments: List[Map[String, String]] = List(Map.empty)): List[Outcome] =
    inFolder { folder =>
      val executable = folder.resolve("program")
      Compiler(checkMemory = mode == BuildMode.Development, options = options)
        .compile("test.jez", source, mode, executable, Packages.none).left.foreach(problems => fail("\n" + problems))
      val inputFile = Files.writeString(folder.resolve("input"), input)
      for count <- workers; environment <- environments yield
        val (output, errors) = (folder.resolve("output"), folder.resolve("errors"))
        val builder = ProcessBuilder(executable.toString).directory(folder.toFile).redirectInput(inputFile.toFile).redirectOutput(output.toFile).redirectError(errors.toFile)
        builder.environment().put("JEZ_WORKERS", count.toString)
        environment.foreach(builder.environment().put(_, _))
        val process = builder.start()
        if !process.waitFor(60, TimeUnit.SECONDS) then
          process.destroyForcibly().waitFor()
          fail(s"the program doesn't end with $count workers")
        Outcome(process.exitValue(), Files.readString(output), Files.readString(errors))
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
    """vl first = Future { sleep(20.milliseconds); 1 }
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
    "the end of 'main' cancels what is left",
    """vl slow = Future { sleep(1.minutes); print("done") }
      |vl endless = Future { while (true) Future.check() }
      |vl all = (1 to 100).map(i => Future { sleep((i % 3).milliseconds); slow.await() })
      |sleep(2.milliseconds)
      |print("end")"""
  )("end")

  testFuture(
    "cancel",
    """vl clock = Stopwatch()
      |fn deep(n: Int, text: String): Int = if (n == 0) { sleep(1.minutes); 1 } else { vl longer = "$text $n"; deep(n - 1, longer) + longer.size }
      |vl all = (1 to 50).map(i => Future { deep(i, "x") })
      |sleep(1.milliseconds)
      |for (f : all) f.cancel()
      |vl calculates = Future { mt n = 0L; while (n >= 0L) { n += 1L; Future.check() }; n }
      |sleep(5.milliseconds)
      |calculates.cancel()
      |vl done = Future { 3 }
      |print(done.await())
      |done.cancel()
      |print(done.await())
      |print(clock.elapsed < 20.seconds)"""
  )("3", "3", "true")

  testFuture(
    "one that nothing refers to any more is cancelled",
    """fn start(): Int = { vl lost = Future { sleep(1.minutes); print("lost") }; 1 }
      |print(start())
      |vl parent = Future { vl child = Future { sleep(1.minutes); print("child") }; child.await(); 1 }
      |print(parent.await(3.milliseconds))
      |parent.cancel()
      |sleep(20.milliseconds)
      |vl held = Vector(Future { sleep(5.milliseconds); 1 }, Future { 2 })
      |sleep(10.milliseconds)
      |print(held.map(f => f.await()))
      |fn passed(): Future[Int] = { vl f = Future { sleep(3.milliseconds); 7 }; f }
      |print(passed().await())"""
  )("1", "None", "Vector(1, 2)", "7")

  testFuture(
    "time limits",
    """vl slow = Future { sleep(1.minutes); 1 }
      |vl quick = Future { sleep(2.milliseconds); 2 }
      |print("${slow.await(1.milliseconds)} ${quick.await(1.minutes)} ${quick.await(0.seconds)} ${slow.await(0.seconds)}")
      |vl inside = Future { (1 to 100).map(i => slow.await((i % 5).milliseconds)).filter(x => x == None).size }
      |print(inside.await())
      |vl close = (1 to 300).map(i => Future { sleep(3.milliseconds); i })
      |print(close.map(f => { f.await(3.milliseconds); f.await() }).sum)
      |print(close.map(f => Future { f.await(1.milliseconds).getOrElse(0) }).map(f => f.await()).sum)"""
  )("None Some(2) Some(2) None", "100", "45150", "45150")

  testFuture(
    "cancelling and finishing at the same time",
    """mt sum = 0
      |for (round : 1 to 300) {
      |  vl f = Future { sleep(((round % 4) * 50).microseconds); "text $round" }
      |  vl waits = Future { f.await(((round % 3) * 60).microseconds); 1 }
      |  if (round % 2 == 0) sleep(((round % 5) * 40).microseconds)
      |  if (round % 3 == 0) waits.cancel() else sum += waits.await()
      |}
      |print(sum)"""
  )("200")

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

  private val everything =
    """record Row(id: Int, name: String)
      |record Wrapped(text: String) { fn toString: String = { Future.check(); "<$text>" } }
      |trait Step { fn run(text: String): String }
      |class Slow(vl name: String) extends Step { fn run(text: String): String = { Future.check(); "$name $text" } }
      |class Quick(vl name: String) extends Step { fn run(text: String): String = "$name $text" }
      |fn tried(n: Int): Result[String, String] = { Future.check(); if (n % 3 == 0) Err("no $n") else Ok("yes $n") }
      |fn both(n: Int): Result[String, String] = { vl a = tried(n)?; vl b = tried(n + 1)?; Ok(a + b) }
      |fn paused[T](x: T): T = { Future.check(); x }
      |fn work(name: String): String = {
      |  vl counts = MtMap[String, Vector[String]]()
      |  mt parts = Vector[String]()
      |  for (i : 1 to 3) {
      |    vl text = "$name $i"
      |    parts = parts.append(paused(text))
      |    counts[text] = Vector(text, paused("$i"))
      |    if (i == 2) counts[paused(text)] = parts.map(p => paused(p + "!"))
      |  }
      |  vl steps = List[Step](Slow("a"), Quick("b"), Slow("c"))
      |  mt text = name
      |  for (step : steps) text = step.run(text)
      |  vl sorted = Vector("c $name", "a $name", "d $name", "b $name", "e $name", "z", "y", "x", "w", "v").sorted(x => paused(x))
      |  vl rows = Dataset(Row(1, "one $name"), Row(2, "two $name"), Row(3, "three")).filter(r => paused(r.id) > 1).toVector
      |  vl groups = sorted.groupBy(x => paused(x.size))
      |  vl results = (1 to 4).map(i => both(i).getOrElse("none $i"))
      |  vl child = Future { paused("child $name") + paused("!") }
      |  vl children = (1 to 3).map(i => Future { sleep(10.microseconds); "$i ${child.await()}" })
      |  mt n = 0
      |  while (paused(n) < 3 && paused("$name $n").size > 0) n += 1
      |  vl maybe: String+ = Some(paused("some $name"))
      |  vl found = maybe match { case Some(x) => paused(x + x) case None => "" }
      |  "${Wrapped(text)} ${counts.size} $sorted $rows ${groups.size} $results ${children.map(f => f.await())} $found $n"
      |}
      |fn main(): Unit = {
      |  vl works = Vector("first", "second").map(name => Future { work(name) })
      |  vl clock = Stopwatch()
      |  sleep(15.milliseconds)
      |}
      |""".stripMargin

  test("nothing leaks, wherever the work is cancelled") {
    val outcomes = runWith("import jez.time.*\n" + everything, BuildMode.Development, List(1, 4), environments = (0 to 160).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    assertEquals(outcomes.distinct, List(Outcome(0, "", "")))
  }

  test("awaiting a cancelled one stops the program") {
    val body = "vl f = Future { sleep(1.minutes); 1 }\nf.cancel()\nprint(f.await())"
    for outcome <- runWith(program(body), BuildMode.Release, List(1, 8)) do
      assertEquals(outcome, Outcome(1, "", "test.jez:32:7: this Future was cancelled, so it has no result\n"))
  }

  test("work that can't be left early") {
    // The sorting has to end before the work can. After 'main', it never gets the result.
    val body =
      """vl slow = Future { sleep(1.minutes); 1 }
        |vl sorts = Future { Vector("b", "a", "c").sorted(x => slow.await()) }
        |vl other = Future { Vector("b", "a", "c").sorted(x => { sleep(1.milliseconds); x }) }
        |sleep(1.milliseconds)
        |other.cancel()
        |sleep(5.milliseconds)
        |print("end")""".stripMargin
    for outcome <- runWith(program(body), BuildMode.Release, List(1, 8)) do assertEquals(outcome, Outcome(0, "end\n", ""))
  }

  test("the program ends while a Future waits for a line") {
    val body = "vl line = Future { input() }\nsleep(20.milliseconds)\nline.cancel()\nvl next = Future { input(\"? \") }\nsleep(300.milliseconds)\nprint(\"end\")"
    inFolder { folder =>
      val executable = folder.resolve("program")
      Compiler().compile("test.jez", program(body), BuildMode.Release, executable).left.foreach(problems => fail(problems))
      // Its input stays open.
      val process = ProcessBuilder(executable.toString).start()
      if !process.waitFor(20, TimeUnit.SECONDS) then
        process.destroyForcibly()
        fail("the program doesn't end")
      assertEquals(String(process.getInputStream.readAllBytes()), "? end\n")
    }
  }

  testRejected("a time limit without 'jez.time'", "print(Future { 1 }.await(5))")("expected Duration")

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

  // Shared

  testFuture(
    "a Shared counts what several do",
    """vl counts = Shared(MtMap[String, Int]())
      |vl words = Vector("a", "b", "a", "c", "a")
      |vl all = (1 to 100).map(i => Future { for (w: words) counts.use { m => m[w] = m.get(w).getOrElse(0) + 1 } })
      |for (f: all) f.await()
      |print(counts.use { m => m.toVector.sorted(x => x[0]) })"""
  )("Vector((a, 300), (b, 100), (c, 100))")

  testFuture(
    "a Shared of a class and of collections in collections",
    """vl box = Shared(Box(0))
      |vl rows = Shared(MtMap[Int, Vector[Row]]())
      |vl all = (0 to 59).map(i =>
      |  Future {
      |    vl row = Row(i, "name $i")
      |    rows.use { m => m[i % 4] = m.get(i % 4).getOrElse(Vector()).append(row) }
      |    box.use { b => b.n = b.n + row.name.size }
      |    rows.use { m => m[i % 4].last }.name.size
      |  }
      |)
      |print(all.map(f => f.await()).sum > 0)
      |print(box.use { b => b.n })
      |print(rows.use { m => m.toVector.map(p => p[1].map(r => r.id).sum).sum })
      |print(rows.use { m => m[1] }.map(r => r.id).toVector.sorted(x => x).last)"""
  )("true", "410", "1770", "57")

  testFuture(
    "what a Shared gives back stays the same",
    """vl s = Shared(MtMap[Int, Vector[Int]]())
      |vl writer = Future { for (i: 0 to 999) s.use { m => m[i % 7] = Vector(i, i) } }
      |vl readers = (1 to 4).map(i => Future { mt sum = 0; for (i: 0 to 999) sum = sum + s.use { m => m.toVector }.map(x => x[1][0] - x[1][1]).sum; sum })
      |writer.await()
      |print(readers.map(f => f.await()).sum)"""
  )("0")

  testFuture(
    "a Shared in a Shared, and weak references in one",
    """vl inner = Shared(Box(1))
      |vl outer = Shared(MtMap[Int, Shared[Box]]())
      |outer.use { m => m[1] = inner }
      |vl all = (1 to 20).map(i => Future { outer.use { m => m[1] }.use { b => b.n = b.n + 1 } })
      |for (f: all) f.await()
      |print(inner.use { b => b.n })
      |vl family = Shared(MtMap[Int, Parent]())
      |vl children = (0 to 19).map(i => Future { family.use { m => vl p = Parent("p$i"); vl c = Child("c", Some(p)); m[i % 3] = p; c.parent.map(x => x.name).getOrElse("none").size } })
      |print(children.map(f => f.await()).sum)"""
  )("21", "50")

  testFuture(
    "a Shared of data that weak references point to",
    """vl parent = Shared(Parent("p"))
      |vl child = Shared { vl p = Parent("q"); Child("c", Some(p)) }
      |vl work = Shared(Future { 1 })
      |vl all = (1 to 8).map(i => Future {
      |  mt sum = 0
      |  for (j: 1 to 500) {
      |    sum = sum + parent.use { p => vl same = p; vl c = Child("c", Some(same)); c.parent.map(x => x.name).getOrElse("none").size }
      |    sum = sum + child.use { c => c.parent.map(x => x.name).getOrElse("none").size }
      |    work.use { f => vl same = f; 1 }
      |  }
      |  sum
      |})
      |print(all.map(f => f.await()).sum)"""
  )("20000")

  test("many Futures count to a million") {
    val body =
      """vl counts = Shared(Box(0))
        |vl last = Shared(MtMap[Int, Vector[Int]]())
        |vl all = (1 to 1000).map(i => Future {
        |  for (j: 1 to 1000) counts.use { b => b.n = b.n + 1 }
        |  // Objects that one thread creates and another one frees.
        |  for (j: 1 to 100) last.use { m => m[j] = Vector(i, j) }
        |})
        |for (f: all) f.await()
        |print(counts.use { b => b.n })
        |print(last.use { m => m.size })"""
    for mode <- BuildMode.values; outcome <- runWith(program(body), mode, List(1, 2, 14)) do assertEquals(outcome, Outcome(0, "1000000\n100\n", ""), mode)
  }

  testRejected("a map of a Shared", "vl m = MtMap[String, Int]()\nvl s = Shared(m)\nprint(s.use { x => x.size })")("the start of a Shared can't use 'm', because the content of MtMap[String, Int] can change")
  testRejected("changeable data out of a Shared", "vl s = Shared(Box(1))\nprint(s.use { b => b }.n)")("a 'use' of a Shared can't give back Box, because 'n' of Box can change")
  testRejected("a function out of a Shared", "vl s = Shared(Box(1))\nvl g = s.use { b => () => b.n }\nprint(g())")("a 'use' of a Shared can't give back () => Int, because 'n' of Box can change")
  testRejected("changeable data into a Shared", "vl s = Shared(MtMap[Int, Box]())\nvl b = Box(1)\ns.use { m => m[1] = b }")("a 'use' of a Shared can't use 'b', because 'n' of Box can change")
  testRejected("changeable data outside of functions in a Shared", "vl s = Shared(Box(1))\nprint(s.use { b => b.n + numbers[0] })")("a 'use' of a Shared can't use 'numbers'")
  testRejected("a function value that uses changeable data", "vl s = Shared(Box(1))\nvl o = Box(2)\nvl f = (b: Box) => o.n\nprint(s.use(f))")("a 'use' of a Shared can't use 'f'")
  testRejected("a Future that takes data out of a Shared", "vl s = Shared(Box(1))\nprint(s.use { b => Future { b.n } }.await())")("a Future can't use 'b', because 'n' of Box can change")
  testRejected("waiting in a Shared", "vl s = Shared(Box(1))\nvl f = Future { 1 }\nprint(s.use { b => f.await() })")("a 'use' of a Shared can't wait, because the others need the data in the meantime")
  testRejected("sleeping in a function in a Shared", "vl s = Shared(Box(1))\nfn nap(): Int = { sleep(1.milliseconds); 1 }\nprint(s.use { b => nap() })")("a 'use' of a Shared can't wait")

  test("a Shared in itself stops the program") {
    for outcome <- runWith(program("vl s = Shared(Box(1))\nprint(s.use { b => s.use { c => c.n } })"), BuildMode.Development, List(1, 4)) do
      assertEquals(outcome.status, 1)
      assert(outcome.errors.contains("this Shared is already in use here"), outcome.errors)
      assert(outcome.errors.contains("test.jez:"), outcome.errors)
  }
