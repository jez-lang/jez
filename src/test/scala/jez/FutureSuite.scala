package jez

import java.util.concurrent.TimeUnit

import jez.lower.BuildMode

/** Work that runs at the same time as the rest of the program. A program that never ends counts as wrong. */
class FutureSuite extends WorkerChecks:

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
      |class Loose(vl name: String) { weak mt parent: Parent+ = None }
      |class Leaf(start: Account) { weak vl account: Account+ = Some(start) }
      |trait Place { fn name: String }
      |class Town(vl name: String, vl streets: Vector[String]) extends Place
      |class House(vl number: Int, town: Place) { weak vl place: Place+ = Some(town) }
      |class Node(vl id: Int, around: Node+) { weak vl parent: Node+ = around; vl children: Shared[Vector[Node]] = Shared(Vector[Node]()) }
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
      assertEquals(outcome, Outcome(1, "", "test.jez:38:7: this Future was cancelled, so it has no result\n"))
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

  private val moving =
    """|import jez.time.*
       |import jez.io.File
       |
       |fn busy(time: Duration): Long = {
       |  vl watch = Stopwatch()
       |  mt x = 1L
       |  while (watch.elapsed < time) {
       |    for (i : 0 until 1000) x = (x * 31L + 7L) % 1000003L
       |  }
       |  x
       |}
       |""".stripMargin

  test("a Future that has waited goes on elsewhere if its core has something else to do") {
    assume(llvm.Threads.movesWork, "here, each Future stays where it started")
    val source = moving +
      """|fn latest(): Duration = {
         |  mt most = 0ms
         |  for (i : 0 until 20) {
         |    vl watch = Stopwatch()
         |    sleep(5ms)
         |    vl late = watch.elapsed - 5ms
         |    if (late > most) most = late
         |  }
         |  most
         |}
         |
         |fn main(): Unit = {
         |  vl all = (0 until 32).toVector.map(_ => Future(latest()))
         |  sleep(2ms)
         |  vl long = Future(busy(1000ms))
         |  print(all.map(f => f.await()).max < 700ms)
         |  print(long.await() != 0L)
         |}
         |""".stripMargin
    assertEquals(runWith(source, BuildMode.Release, List(2)), List(Outcome(0, "true\ntrue\n", "")))
  }

  // With this, idle workers take over whatever they can, without waiting until it is late.
  private val moves = List(Map("JEZ_MOVES" -> "1"))

  test("what moves to other cores keeps its data") {
    val source = moving +
      """|class Kept(vl name: String, vl parts: MtVector[String])
         |
         |fn work(n: Int, sums: Shared[MtVector[Int]], path: String): Int = {
         |  vl kept = Kept("work $n", MtVector())
         |  mt sum = 0
         |  for (i : 0 until 12) {
         |    vl text = "${kept.name} ${{ if (i % 3 == 0) sleep(1ms); i }}"
         |    kept.parts.add(text)
         |    vl inner = Future(text.size + i)
         |    if (i % 4 == 0) { vl _ = busy(1ms) }
         |    sum += inner.await()
         |    if (i % 6 == 0) sum += File(path).read().getOrElse("").size
         |    vl ended = within(1ms) { sleep(if (i % 2 == 0) 0ms else 50ms); Ok(1) }
         |    if (i % 2 == 1 && ended.isOk) print("too long")
         |    sums.use(all => { all.add(i) })
         |  }
         |  if (kept.parts.size != 12 || kept.parts[11] != "work $n 11") print("lost: ${kept.parts}")
         |  sum
         |}
         |
         |fn main(): Unit = {
         |  vl path = "moving.txt"
         |  vl _ = File(path).write("12345")
         |  vl sums = Shared(MtVector[Int]())
         |  vl values = Channel[Int](2)
         |  vl adding = Future { mt all = 0; for (value : values) all += value; all }
         |  vl each = (0 until 24).toVector.map(n => Future { vl sum = work(n, sums, path); vl _ = values.send(sum); sum })
         |  vl total = each.map(f => f.await()).sum
         |  values.close()
         |  print(total == adding.await())
         |  print(sums.use(all => all.sum))
         |}
         |""".stripMargin
    val expected = Outcome(0, "true\n1584\n", "")
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(2, 6), environments = Map.empty[String, String] :: moves) do assertEquals(outcome, expected)
    if !Platform.isWindows then
      for name <- List("thread", "address"); outcome <- runWith(source, BuildMode.Release, List(4), List(s"-fsanitize=$name"), environments = moves) do assertEquals(outcome, expected)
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
  testRejected("a weak reference that can change", "vl c = Loose(\"c\")\nprint(Future { c.name }.await())")("a Future can't use 'c', because 'parent' of Loose can change")
  testRejected("a weak reference to what can change", "vl a = Leaf(Account(1))\nprint(Future { a.account.map(x => x.sum) }.await())")("a Future can't use 'a', because 'sum' of Account can change")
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

  testFuture(
    "weak references in several threads",
    """vl p = Parent("p")
      |vl children = Vector(Child("a", Some(p)), Child("b", Some(p)), Child("c", None))
      |vl all = (1 to 20).map(i => Future {
      |  mt sum = 0
      |  for (j: 1 to 500, c: children) {
      |    sum += c.parent.map(x => x.name.size).getOrElse(0)
      |    vl own = Child("own", Some(p))
      |    sum += own.parent.map(x => x.name.size).getOrElse(0)
      |  }
      |  sum
      |})
      |print(all.map(f => f.await()).sum)
      |print(p.name)
      |vl town = Town("Gdynia", Vector("Long", "Short"))
      |vl house = House(3, town)
      |print(Future { house.place.map(x => x.name) }.await())
      |print(town.streets.size)"""
  )("50000", "p", "Some(Gdynia)", "2")

  testFuture(
    "data that ends while others ask for it",
    """fn round(i: Int): Int = {
      |  // Only the first Future keeps the parent alive, so the others find it or nothing.
      |  vl (first, child) = { vl p = Parent("p$i"); (Future { mt n = 0; for (k: 1 to i % 40) n += k; p.name.size + n - n }, Child("c", Some(p))) }
      |  vl others = (1 to 3).map(k => Future {
      |    mt wrong = 0
      |    mt isGone = false
      |    for (j: 1 to 60) child.parent match {
      |      case Some(found) => if (isGone || found.name != "p$i") wrong += 1
      |      case None        => isGone = true
      |    }
      |    wrong
      |  })
      |  first.await() * 0 + others.map(f => f.await()).sum
      |}
      |print((1 to 1500).map(i => round(i)).sum)
      |vl left = { vl p = Parent("short"); Child("c", Some(p)) }
      |print(Future { left.parent.map(x => x.name) }.await())"""
  )("0", "None")

  test("others that ask for data never read it after its end") {
    val body =
      """vl wrong = (1 to 1500).map(i => {
        |  vl (first, child) = { vl p = Parent("p$i"); (Future { p.name.size }, Child("c", Some(p))) }
        |  vl others = (1 to 3).map(k => Future { mt bad = 0; for (j: 1 to 60) if (!child.parent.forall(p => p.name == "p$i")) bad += 1; bad })
        |  first.await() * 0 + others.map(f => f.await()).sum
        |})
        |print(wrong.sum)"""
    for outcome <- runWith(program(body), BuildMode.Release, List(2, 8), List("-fsanitize=address", "-DJEZ_FINDS_LATE_READS")) do assertEquals(outcome, Outcome(0, "0\n", ""))
  }

  // Data that weak references can refer to is given up at the end of a function, and not before.
  test("parallel steps that make data for weak references have no races") {
    val body =
      """vl numbers = (1 to 70000).toArray
        |mt found = 0
        |for (r : 1 to 25) found += numbers.parallel.map(i => Town("number $i", Vector("a $i", "b"))).count(x => x.streets.size == 2)
        |print(found)
        |vl town = Town("Gdynia", Vector("Long"))
        |print(House(3, town).place.exists(x => x.name == town.name))"""
    for outcome <- runWith(program(body), BuildMode.Release, List(3, 8, 14), List("-fsanitize=thread")) do assertEquals(outcome, Outcome(0, "1750000\ntrue\n", ""))
  }

  testFuture(
    "long arrays that several threads free",
    """vl town = Town("Gdynia", Vector("Long", "Short"))
      |vl shared = Child("shared", None)
      |Future { shared.name.size }.await()
      |fn text(i: Int): String = "number $i with a longer name"
      |vl n = 70000
      |print(Array.tabulate(n, i => text(i)).size)
      |print((1 to n).toArray.parallel.map(i => Town(text(i), Vector(text(i), "b"))).count(x => x.streets.size == 2))
      |// Some of these have several references, from here or from each other.
      |vl kept = Array.tabulate(n, i => House(i, if (i % 50 == 0) town else Town(text(i), Vector("a"))))
      |print(kept.count(x => x.place.exists(y => y.name == "Gdynia")))
      |vl first = kept[0]
      |vl twice = { vl one = Town(text(1), Vector("c")); Array.tabulate(n, i => if (i % 100 < 2) one else Town(text(i), Vector("d"))) }
      |print(twice.map(x => x.streets.size).sum)
      |print(Array.tabulate(n, i => if (i % 3 == 0) shared else Child(text(i), None)).count(x => x.name == "shared"))
      |// Many references to one object, but not at the start
      |print(Array.tabulate(n, i => if (i < 9000) Town(text(i), Vector("e")) else town).count(x => x.name == "Gdynia"))
      |vl nested = Array.tabulate(3, k => Array.tabulate(n, i => (text(i + k), i, if (i % 2 == 0) Some(text(i)) else None)))
      |print(nested.map(x => x.count(y => y[2].exists(z => z.size > 5))).sum)
      |vl deep = Array.tabulate(n, i => if (i == 69000) Array.tabulate(n, k => text(k)).toVector else Vector(text(i)))
      |print(deep.map(x => x.size).sum)
      |vl parents = Array.tabulate(n, i => Parent(text(i)))
      |vl children = Array.tabulate(n, i => Child("c", Some(parents[n - 1 - i])))
      |print(children.count(x => x.parent.exists(y => y.name.size > 5)))
      |vl several = (1 to 4).map(k => Future { Array.tabulate(n, i => Town(text(i + k), Vector("f"))).count(x => x.name.size > 5) })
      |print(several.map(f => f.await()).sum)
      |print(first.number + town.streets.size + shared.name.size)"""
  )("70000", "70000", "1400", "70000", "23334", "61000", "105000", "139999", "70000", "280000", "8")

  test("long arrays that several threads free are never read after that") {
    val body =
      """vl config = Town("one", Vector("a"))
        |for (r : 1 to 20) {
        |  vl all = Array.tabulate(70000, i => House(i, if (i % 200 == 0) config else Town("number $i", Vector("street $r"))))
        |  vl made = (1 to 70000).toArray.parallel.map(i => (config, "text $i"))
        |  if (all.size != made.size) print("wrong")
        |}
        |print(config.streets.size)"""
    for outcome <- runWith(program(body), BuildMode.Release, List(2, 8), List("-fsanitize=address", "-DJEZ_FINDS_LATE_READS")) do assertEquals(outcome, Outcome(0, "1\n", ""))
  }

  testFuture(
    "links that several threads make at once",
    """vl all = (1 to 300).map(i => {
      |  vl p = Parent("p$i")
      |  vl made = (1 to 4).map(k => Future { vl c = Child("c$k", Some(p)); (c, c.parent.map(x => x.name.size).getOrElse(-1000)) })
      |  vl found = made.map(f => f.await())
      |  found.map(x => x[1]).sum / 4 - p.name.size + found.count(x => x[0].parent.exists(y => y.name == p.name)) - 4
      |})
      |print(all.sum)"""
  )("0")

  testFuture(
    "a tree with parents that several threads grow",
    """vl root = Node(0, None)
      |fn grow(node: Node, depth: Int): Unit = if (depth > 0) {
      |  vl work = (1 to 3).map(i => Future {
      |    vl child = Node(node.id * 3 + i, Some(node))
      |    node.children.use { all => vl more = all.append(child); () }
      |    grow(child, depth - 1)
      |    child
      |  })
      |  vl made = work.map(f => f.await()).toVector
      |  print(made.forall(c => c.parent.map(x => x.id) == Some(node.id)))
      |}
      |grow(root, 1)
      |print(root.id)"""
  )("true", "0")

  test("a program gives back the memory of stacks that it no longer needs") {
    assume(!Platform.isWindows, "there is no 'ps'")
    val source =
      """import jez.io.*
        |import jez.process.*
        |import jez.time.*
        |fn deep(n: Int): Int = if (n == 0) { sleep(20.milliseconds); 0 } else deep(n - 1) * 31 % 1000 + n
        |fn kilobytes(): Int = Command("sh", "-c", "ps -o rss= -p \$PPID").run().map(r => r.output.trim.toInt.getOrElse(0)).getOrElse(0)
        |fn main(): Unit = {
        |  for (round : 0 until 2) {
        |    vl all = (0 until 500).map(i => Future { deep(20000) }).toVector
        |    for (f : all) f.await()
        |  }
        |  vl before = kilobytes()
        |  sleep(2500.milliseconds)
        |  vl after = kilobytes()
        |  print("${before > 50000} ${0 < after < 30000}")
        |  // And then new ones work as before.
        |  print((0 until 500).map(i => Future { i }).map(f => f.await()).sum)
        |}""".stripMargin
    assertEquals(run(source, BuildMode.Release), Outcome(0, "true true\n124750\n", ""))
  }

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

  // Channels

  testFuture(
    "a channel keeps the order",
    """vl numbers = Channel[Int](4)
      |vl sender = Future { for (i: 1 to 1000) numbers.send(i); numbers.close() }
      |mt sum = 0
      |mt last = 0
      |mt isSorted = true
      |for (n: numbers) { sum += n; if (n != last + 1) isSorted = false; last = n }
      |print(sum)
      |print(isSorted)
      |print(numbers.receive())
      |sender.await()"""
  )("500500", "true", "None")

  testFuture(
    "nothing in a channel is lost or doubled",
    """vl texts = Channel[Vector[String]](3)
      |vl sums = Channel[(Int, Int)](1)
      |vl senders = (0 to 5).map(k => Future { for (i: 1 to 200) texts.send(Vector("${k * 200 + i}", "x")) })
      |vl receivers = (1 to 5).map(k => Future {
      |  mt count = 0
      |  mt sum = 0
      |  for (t: texts) { count += 1; sum += t[0].toInt.getOrElse(0) }
      |  sums.send((count, sum))
      |})
      |for (s: senders) s.await()
      |texts.close()
      |vl all = (1 to 5).map(i => sums.receive().getOrElse((0, 0)))
      |print(all.map(p => p[0]).sum)
      |print(all.map(p => p[1]).sum)
      |for (r: receivers) r.await()"""
  )("1200", "720600")

  testFuture(
    "a channel in one Future after the other",
    """vl start = Channel[Int](1)
      |vl squares = Channel[Int](1)
      |vl texts = Channel[String](1)
      |vl first = Future { for (i: 1 to 100) start.send(i); start.close() }
      |vl second = Future { for (i: start if i % 2 == 0) squares.send(i * i); squares.close() }
      |vl third = Future { for (i: squares) texts.send("<$i>"); texts.close() }
      |vl all = for (t: texts) yield t.size
      |print(all.size)
      |print(all.sum)
      |vl two = Channel[Int](2)
      |two.send(1)
      |two.send(2)
      |two.close()
      |print(for (x: two, y: Vector(1, 2)) yield x * y)
      |print(two.receive())
      |for (f: Vector(first, second, third)) f.await()"""
  )("50", "281", "Vector(1, 2, 2, 4)", "None")

  testFuture(
    "what is left in a channel is freed, and Futures in one can be cancelled",
    """vl left = Channel[Vector[String]](5)
      |left.send(Vector("a", "b").map(x => x + "c"))
      |vl works = Channel[Future[Int]](2)
      |works.send(Future { sleep(1.minutes); 1 })
      |works.send(Future { 2 })
      |vl first = works.receive()
      |print(works.receive().map(f => f.await()))"""
  )("Some(2)")

  testFuture(
    "answers through a channel",
    """vl questions = Channel[(Int, Channel[Int])](2)
      |vl server = Future { for (q: questions) q[1].send(q[0] * 2) }
      |vl clients = (1 to 30).map(i => Future {
      |  vl answer = Channel[Int](1)
      |  questions.send((i, answer))
      |  answer.receive().getOrElse(0)
      |})
      |print(clients.map(c => c.await()).sum)
      |questions.close()
      |server.await()"""
  )("930")

  testFuture(
    "a cancelled receiver passes on its call",
    """for (round: 1 to 300) {
      |  vl values = Channel[Int](1)
      |  vl count = Shared(Box(0))
      |  vl a = Future { if (values.receive().nonEmpty) count.use { b => b.n = b.n + 1 } }
      |  vl b = Future { if (values.receive().nonEmpty) count.use { b => b.n = b.n + 1 } }
      |  if (round % 2 == 0) sleep(20.microseconds)
      |  values.send(1)
      |  a.cancel()
      |  while (count.use { b => b.n } == 0) sleep(10.microseconds)
      |  values.close()
      |  b.await()
      |}
      |print("end")"""
  )("end")

  testFuture(
    "waiting senders end when they are cancelled",
    """vl values = Channel[String](1)
      |vl senders = (1 to 20).map(i => Future { values.send("a $i"); values.send("b $i") })
      |sleep(1.milliseconds)
      |for (s: senders) s.cancel()
      |mt seen = 0
      |sleep(1.milliseconds)
      |values.close()
      |for (v: values) seen += 1
      |print(seen < 3)"""
  )("true")

  private val exchange =
    """fn main(): Unit = {
      |  vl words = Channel[Vector[String]](2)
      |  vl sizes = Channel[Int](1)
      |  vl work = Future {
      |    vl senders = (1 to 3).map(k => Future { for (i: 1 to 4) words.send(Vector("word $k", "$i")) })
      |    vl counts = (1 to 2).map(k => Future { for (w: words) { vl text = w.join(" $k "); sizes.send(text.size) } })
      |    vl total = Future { mt sum = 0; for (s: sizes) sum += s; sum }
      |    for (s: senders) s.await()
      |    words.close()
      |    for (c: counts) c.await()
      |    sizes.close()
      |    vl all = Channel[String](3)
      |    all.send("left ${total.await()}")
      |    (for (w: words) yield w.size).size + all.receive().getOrElse("").size
      |  }
      |  vl clock = Stopwatch()
      |  sleep(10.milliseconds)
      |}
      |""".stripMargin

  test("nothing in a channel leaks, wherever the work is cancelled") {
    val outcomes = runWith("import jez.time.*\n" + exchange, BuildMode.Development, List(1, 4), environments = (0 to 90).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    assertEquals(outcomes.distinct, List(Outcome(0, "", "")))
  }

  private def testStops(name: String, body: String)(line: Int, message: String)(using munit.Location): Unit =
    test(name) {
      val first = program("").linesIterator.indexWhere(_.startsWith("fn main")) + 1
      for outcome <- runWith(program(body), BuildMode.Release, List(1, 2, 8)) do
        assertEquals(outcome.status, 1)
        assert(outcome.errors.startsWith(s"test.jez:${first + line}:"), outcome.errors)
        assert(outcome.errors.endsWith(s": $message\n"), outcome.errors)
    }

  private val stuck = "the program is stuck, because everything waits for something else"

  testStops("nobody sends", "vl c = Channel[Int](1)\nvl f = Future { c.receive() }\nprint(f.await())")(3, stuck)
  testStops("nobody receives", "vl c = Channel[Int](1)\nc.send(1)\nc.send(2)")(3, stuck)
  testStops("nobody receives, with a Future that has ended", "vl c = Channel[Int](1)\nvl f = Future { c.send(1) }\nf.await()\nc.send(2)")(4, stuck)
  testStops("the last sender ends", "vl c = Channel[Int](1)\nvl f = Future { sleep(3.milliseconds); c.send(1) }\nfor (x: c) print(x)\nf.await()")(3, stuck)
  testStops("two wait for each other", "vl a = Channel[Int](1)\nvl b = Channel[Int](1)\nvl f = Future { a.receive(); b.send(1) }\nvl g = Future { b.receive(); a.send(1) }\nf.await()\ng.await()")(5, stuck)
  testStops("sending into a closed channel", "vl c = Channel[Int](1)\nc.close()\nc.close()\nc.send(1)")(4, "this Channel is closed, so it takes no more values")
  testStops("closing while one sends", "vl c = Channel[Int](1)\nc.send(1)\nvl f = Future {\nc.send(2) }\nsleep(2.milliseconds)\nc.close()\nf.await()")(4, "this Channel is closed, so it takes no more values")
  testStops("a channel without room", "vl c = Channel[Int](0)\nc.close()")(1, "a Channel needs room for at least 1 value, not 0")

  test("waiting for time or for others is not stuck") {
    val body =
      """vl c = Channel[Int](1)
        |vl d = Channel[Int](1)
        |vl late = Future { sleep(5.milliseconds); c.send(1); d.receive() }
        |print(c.receive())
        |print(late.await(5.milliseconds))
        |d.send(2)
        |print(late.await())
        |for (round: 1 to 2000) {
        |  vl a = Channel[Int](1)
        |  vl f = Future { a.receive() }
        |  vl g = Future { a.send(round) }
        |  if (f.await() != Some(round)) print("wrong")
        |  g.await()
        |}""".stripMargin
    for mode <- BuildMode.values; outcome <- runWith(program(body), mode, List(1, 2, 8)) do assertEquals(outcome, Outcome(0, "Some(1)\nNone\nSome(2)\n", ""), mode)
  }

  testRejected("changeable data in a channel", "vl c = Channel[Box](1)\nc.send(Box(1))")("a Channel can't take Box, because 'n' of Box can change")
  testRejected("an array in a channel", "vl c = Channel[Vector[Array[Int]]](1)\nc.close()")("a Channel can't take Vector[Array[Int]], because the content of Array[Int] can change")
  testRejected("sending in a Shared", "vl s = Shared(Box(1))\nvl c = Channel[Int](1)\ns.use { b => c.send(b.n) }")("a 'use' of a Shared can't wait")

  // Parallel collections

  testFuture(
    "parallel gives the same results",
    """fn slow(n: Int): Int = { mt x = n; for (i: 1 to 300) x = (x * 31 + i) % 1000003; x }
      |vl xs = (1 to 3000).toVector
      |vl texts = xs.map(x => "text $x")
      |vl offset = 5
      |print(xs.parallel.map(x => slow(x) + offset) == xs.map(x => slow(x) + offset))
      |print(xs.parallel.filter(x => slow(x) % 3 == 0) == xs.filter(x => slow(x) % 3 == 0))
      |print(xs.parallel.flatMap(x => Vector("a ${slow(x)}", "b")) == xs.flatMap(x => Vector("a ${slow(x)}", "b")))
      |print(xs.parallel.count(x => slow(x) % 3 == 0) == xs.count(x => slow(x) % 3 == 0))
      |print(texts.parallel.map(t => "${slow(t.size)} $t").parallel.reduce((a, b) => if (a < b) b else a) == texts.map(t => "${slow(t.size)} $t").reduce((a, b) => if (a < b) b else a))
      |print(xs.parallel.sum == xs.sum)
      |vl decimals = xs.map(x => 1.0 / x.toDouble)
      |print(decimals.parallel.sum == decimals.sum)
      |vl seen = Shared(MtMap[Int, Int]())
      |texts.parallel.foreach(t => { vl y = slow(t.size) % 10; seen.use { m => m[y] = m.get(y).getOrElse(0) + 1 } })
      |print(seen.use { m => m.toVector.map(p => p[1]).sum })
      |print(texts.size)"""
  )("true", "true", "true", "true", "true", "true", "true", "3000", "3000")

  testFuture(
    "parallel on every kind of collection",
    """print((1 to 4).parallel.map(x => x * 2))
      |print(List(1, 2, 3).parallel.map(x => "<$x>"))
      |vl array = Array(3, 1, 2)
      |print(array.parallel.filter(x => x > 1))
      |array[0] = 7
      |print(array)
      |print(Map("a" -> 1, "b" -> 2).parallel.count(p => p[1] > 1))
      |print(Set(1, 2, 3).parallel.map(x => x % 2).size)
      |vl changing = MtVector[Int]()
      |changing.add(1)
      |print(changing.parallel.sum)
      |changing.add(2)
      |print(changing.parallel.map(x => x + 1).size)
      |print(Vector[Int]().parallel.map(x => x + 1))
      |print(Vector[Int]().parallel.sum)
      |vl boxes = (1 to 40).parallel.map(x => { sleep(20.microseconds); Box(x) })
      |for (b: boxes) b.n = b.n + 1
      |print(boxes.map(b => b.n).sum)"""
  )("Vector(2, 4, 6, 8)", "List(<1>, <2>, <3>)", "Array(3, 2)", "Array(7, 1, 2)", "1", "2", "1", "2", "Vector()", "0", "860")

  testFuture(
    "parallel in parallel and in Futures, also when it waits",
    """vl sums = (1 to 12).parallel.map(i => (1 to 50).parallel.map(j => { sleep(10.microseconds); i * j }).sum)
      |print(sums.sum)
      |vl all = (1 to 5).map(i => Future { (1 to 60).parallel.map(j => { sleep(10.microseconds); "$i $j" }).join("").size })
      |print(all.map(f => f.await()).sum)
      |vl c = Channel[Int](1000)
      |(1 to 100).parallel.foreach(i => { sleep(5.microseconds); c.send(i) })
      |c.close()
      |print((for (x: c) yield x).sum)"""
  )("99450", "1155", "5050")

  test("parallel doesn't need a free core") {
    // All workers calculate for longer than the test may take.
    val body =
      """vl busy = (1 to 8).map(i => Future { mt n = 0L; vl w = Stopwatch(); while (w.elapsed < 1.minutes) { n += 1L; Future.check() }; n })
        |sleep(5.milliseconds)
        |print((1 to 100).parallel.map(x => { vl w = Stopwatch(); while (w.elapsed < 20.microseconds) (); x }).sum)
        |print(busy.size)""".stripMargin
    for outcome <- runWith(program(body), BuildMode.Release, List(1, 4)) do assertEquals(outcome, Outcome(0, "5050\n8\n", ""))
  }

  test("parallel work leaks nothing, wherever it is cancelled") {
    val source =
      """import jez.time.*
        |fn step(text: String): String = { sleep(4.microseconds); "$text!" }
        |fn main(): Unit = {
        |  vl work = Future {
        |    vl texts = (1 to 30).map(i => "text $i")
        |    vl changed = texts.parallel.map(t => step(t))
        |    vl parts = changed.parallel.flatMap(t => Vector(t, step(t))).parallel.filter(t => step(t).size > 7)
        |    parts.parallel.reduce((a, b) => step(if (a < b) a else b))
        |  }
        |  vl clock = Stopwatch()
        |  sleep(12.milliseconds)
        |}
        |""".stripMargin
    val outcomes = runWith(source, BuildMode.Development, List(1, 4), environments = (0 to 200 by 2).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    assertEquals(outcomes.distinct, List(Outcome(0, "", "")))
  }

  testStops("a mistake in parallel work", "vl xs = (1 to 1000).toVector\nprint(xs.parallel.map(x => {\nsleep(1.microseconds)\nxs[x] }).size)")(4, "there is no element 1000, because the size is 1000")

  test("reduce without elements in parallel") {
    for outcome <- runWith(program("print(Vector[Int]().parallel.reduce((a, b) => a + b))"), BuildMode.Release, List(1)) do
      assertEquals(outcome.status, 1)
      assert(outcome.errors.endsWith("'reduce' needs at least one element\n"), outcome.errors)
  }

  testRejected("changeable data in parallel work", "vl b = Box(1)\nprint(Vector(1).parallel.map(x => x + b.n))")("the work of 'parallel' can't use 'b', because 'n' of Box can change")
  testRejected("changeable data outside of functions in parallel work", "print(Vector(1).parallel.map(x => x + numbers[0]))")("the work of 'parallel' can't use 'numbers'")
  testRejected("a function value in parallel work", "vl b = Box(1)\nvl f = (x: Int) => x + b.n\nprint(Vector(1).parallel.map(f))")("the work of 'parallel' can't use 'f'")
  testRejected("changeable elements in parallel work", "print(Vector(Box(1)).parallel.count(b => b.n > 0))")("'parallel' can't work with Box, because 'n' of Box can change")
  testRejected("a variable in parallel work", "mt n = 0\nVector(1).parallel.foreach(x => n = x)")("a function can't change 'n', because it is defined outside it")
  testRejected("parallel work that waits in a Shared", "vl s = Shared(Box(1))\ns.use { b => Vector(1).parallel.map(x => { sleep(1.seconds); x }).sum }")("a 'use' of a Shared can't wait")
  testRejected("parallel alone", "print(Vector(1).parallel)")("'parallel' needs an operation after it, such as in 'xs.parallel.map(f)'")
  testRejected("an operation that parallel doesn't have", "print(Vector(1).parallel.sorted)")("'parallel' has no 'sorted', only map, filter, flatMap, reduce, sum, count and foreach")
  testRejected("parallel texts can't be added", "print(Vector(\"a\").parallel.sum)")("'sum' doesn't work here, because String is not a number")
  testRejected("parallel on a single value", "print(5.parallel.map(x => x))")("has no member 'parallel'")

  for name <- List("thread", "address") do
    test(s"parts that write to one collection, with the $name sanitizer") {
      val source =
      """fn main(): Unit = {
        |  vl xs = (0 until 200000).toVector
        |  mt s = 0L
        |  for (r : 0 until 30) {
        |    vl ys = xs.parallel.map(x => x * 3 + r)
        |    s += ys[r].toLong + ys.sum.toLong + xs.parallel.map(x => x.toLong).sum + xs.parallel.filter(x => x % 3 == 0).size.toLong + xs.parallel.filter(x => x > r).sum.toLong
        |  }
        |  print(s)
        |}""".stripMargin
      assertEquals(runWith(source, BuildMode.Release, List(1, 4), List(s"-fsanitize=$name")), List.fill(2)(Outcome(0, "551942638535\n", "")))
    }
