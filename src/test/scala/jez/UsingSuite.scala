package jez

import jez.lower.BuildMode

/** `using`, whose cleanup also runs in cancelled work. */
class UsingSuite extends WorkerChecks:

  private val start =
    """import jez.time.*
      |class Lock(vl name: String) {
      |  print("+ $name")
      |  fn close(): Unit = print("- $name")
      |  fn closeSlowly(time: Duration): Unit = { sleep(time); print("- $name") }
      |}
      |class Slow(vl name: String) {
      |  @close fn close(): Result[Unit, String] = { sleep(5.milliseconds); print("closed $name"); Err("late") }
      |}
      |fn odd(n: Int): Result[Int, String] = if (n % 2 == 0) Err("$n is even") else Ok(n)
      |""".stripMargin

  private def check(name: String, body: String)(output: String*)(using munit.Location): Unit = test(name) {
    val source = s"$start${"fn main(): Unit = {\n"}${body.stripMargin}\n}\n"
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 4)) do assertEquals(outcome, Outcome(0, output.map(_ + "\n").mkString, ""), s"$mode")
  }

  testProgram(
    "without any Future",
    start +
      """fn both(n: Int): Result[Int, String] =
        |  using(Lock("a"), a => a.close()) { a =>
        |    using(Lock("b"), b => b.close()) { b => vl x = odd(n)?; Ok(x + a.name.size + b.name.size) }
        |  }
        |fn main(): Unit = {
        |  print(both(1))
        |  print(both(2))
        |  using(3, n => print("close $n")) { n => print("use $n") }
        |  vl kept = using(Vector("x"), all => ()) { all => all }
        |  print(kept)
        |}
        |""".stripMargin
  )("+ a", "+ b", "- b", "- a", "Ok(3)", "+ a", "+ b", "- b", "- a", "Err(2 is even)", "use 3", "close 3", "Vector(x)")

  check(
    "cancelled work closes, the last one first, and can wait for that",
    """|  vl job = Future {
       |    using(Lock("a"), a => a.close()) { a =>
       |      using(Lock("b"), b => { print(Future { sleep(5.milliseconds); 7 }.await()); b.closeSlowly(10.milliseconds) }) { b => sleep(1.minutes); print("never") }
       |      print("never")
       |    }
       |    print("never")
       |  }
       |  sleep(200.milliseconds)
       |  job.cancel()
       |  sleep(200.milliseconds)
       |  print("end")"""
  )("+ a", "+ b", "7", "- b", "- a", "end")

  check(
    "what is there counts, even if something cancels the cleanup",
    """|  vl job = Future { vl n = using(Lock("a"), a => a.closeSlowly(400.milliseconds)) { a => 7 }; print("has $n"); sleep(1.minutes) }
       |  sleep(200.milliseconds)
       |  job.cancel()
       |  sleep(500.milliseconds)
       |  print("end")"""
  )("+ a", "- a", "has 7", "end")

  check(
    "in the function of a Shared and in main",
    """|  vl counts = Shared(MtMap("a" -> 1))
       |  print(Future { counts.use(c => using(Lock("in"), l => l.close()) { l => c["b"] = 2; c.size }) }.await())
       |  using(Lock("main"), l => l.closeSlowly(5.milliseconds)) { l => sleep(5.milliseconds) }"""
  )("+ in", "- in", "2", "+ main", "- main")

  test("the end of the program waits for cleanup, which can still use other Futures") {
    val source = start +
      """class Echo(vl to: Channel[Int], vl from: Channel[Int]) { fn ask(n: Int): Int = { to.send(n); from.receive().getOrElse(-1) } }
        |vl echo = Echo(Channel[Int](1), Channel[Int](1))
        |vl kept = Shared(MtVector[Future[Unit]]())
        |fn main(): Unit = {
        |  kept.use(k => k.add(Future { for (n : echo.to) echo.from.send(n * 2) }))
        |  kept.use(k => k.add(Future { using(Lock("a"), a => { print(echo.ask(4)); a.close() }) { a => sleep(1.minutes) } }))
        |  sleep(30.milliseconds)
        |  print("end")
        |}
        |""".stripMargin
    for outcome <- BuildMode.values.toList.flatMap(runWith(source, _, List(1, 4))) do assertEquals(outcome.output, "+ a\nend\n8\n- a\n")
  }

  // The end of the program cancels the inner one first. The outer one waits for it, and still has time to clean up.
  test("work that waits for something cancelled at the end cleans up") {
    val source = start +
      """vl kept = Shared(MtVector[Future[Int]]())
        |fn main(): Unit = {
        |  vl inner = Future { using(Lock("a"), a => a.close()) { a => sleep(1.minutes); 1 } }
        |  kept.use(k => k.add(Future { using(Lock("b"), b => b.closeSlowly(20.milliseconds)) { b => inner.await() } }))
        |  sleep(30.milliseconds)
        |}
        |""".stripMargin
    for outcome <- BuildMode.values.toList.flatMap(runWith(source, _, List(1, 4))) do
      assertEquals(outcome.output.linesIterator.toList.sorted, List("+ a", "+ b", "- a", "- b"))
  }

  // It is cancelled at 50 ms, so the two that never end stop 5 seconds later, both together.
  test("cleanup in cancelled work has 5 seconds in total") {
    val source = start +
      """fn main(): Unit = {
        |  vl channel = Channel[Int](1)
        |  vl job = Future {
        |    using(Lock("a"), a => { print("too late"); sleep(1.minutes); print("never") }) { a =>
        |      using(Lock("b"), b => { print(channel.receive()); print("never") }) { b => sleep(1.minutes) }
        |    }
        |  }
        |  sleep(50.milliseconds)
        |  job.cancel()
        |  print(job.await(4500.milliseconds))
        |  sleep(700.milliseconds)
        |  print("end")
        |}
        |""".stripMargin
    assertEquals(runWith(source, BuildMode.Development, List(2)), List(Outcome(0, "+ a\n+ b\nNone\ntoo late\nend\n", "")))
  }

  private val everywhere =
    start +
      """fn paused[T](x: T): T = { Future.check(); x }
        |fn work(name: String): Int = {
        |  mt sum = 0
        |  for (i : 1 to 2) {
        |    vl texts = Vector("$name $i", paused("x"))
        |    sum += using(Lock("$name$i"), l => { paused(l); l.closeSlowly(1.milliseconds) }) { l =>
        |      vl inside = Future { using(Lock("$name$i in"), l => l.close()) { l => sleep(1.milliseconds); paused(texts).size } }
        |      vl all = using(Lock("$name$i.b"), l => { paused(texts); l.close() }) { l => paused(texts).map(t => paused(t + l.name)) }
        |      all.size + inside.await()
        |    }
        |  }
        |  paused(sum)
        |}
        |fn main(): Unit = {
        |  vl works = Vector("p", "q").map(name => Future { work(name) })
        |  sleep(40.milliseconds)
        |}
        |""".stripMargin

  /** Each lock closes once, and in the opposite order within the same work. */
  private def checkLocks(outcome: Outcome)(using munit.Location): Unit =
    assertEquals(outcome.copy(output = ""), Outcome(0, "", ""))
    val lines = outcome.output.linesIterator.toList
    val (opened, closed) = lines.partition(_.startsWith("+"))
    assertEquals(closed.map(_.drop(2)).sorted, opened.map(_.drop(2)).sorted)
    for line <- lines if line.startsWith("- ") && line.endsWith(".b") do assert(lines.indexOf(line) < lines.indexOf(line.stripSuffix(".b")), outcome.output)

  test("everything closes once and nothing leaks, wherever the work is cancelled") {
    val outcomes = runWith(everywhere, BuildMode.Development, List(1, 4), environments = (0 to 90).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    outcomes.foreach(checkLocks)
    // The places are different ones.
    assert(outcomes.map(_.output.linesIterator.size).distinct.size > 4)
  }

  for name <- List("thread", "address") do
    test(s"cancelling with the $name sanitizer") {
      val source = start +
        """fn main(): Unit = {
          |  for (round : 1 to 20) {
          |    vl all = (1 to 10).toVector.map(i => Future { using(Lock("$round.$i"), l => l.closeSlowly(100.microseconds)) { l => sleep((i * 50).microseconds); i } })
          |    sleep(300.microseconds)
          |    for (one : all) one.cancel()
          |  }
          |}
          |""".stripMargin
      runWith(source, BuildMode.Release, List(4), options = List(s"-fsanitize=$name")).foreach(checkLocks)
    }

  testProgram(
    "a type that says itself how its use starts and ends",
    """class Door(vl name: String, breaks: Bool = false, stuck: Bool = false) {
      |  @open fn unlock(): Result[Unit, String] = if (stuck) Err("stuck") else { print("unlock $name"); Ok(()) }
      |  @close fn lock(): Result[Unit, String] = { print("lock $name"); if (breaks) Err("broken") else Ok(()) }
      |}
      |trait Ends { @close fn stop(): Unit }
      |class Lamp extends Ends { override fn stop(): Unit = print("off") }
      |fn both[T: Ends](x: T): Int = using(x) { _ => 5 }
      |fn go(): Result[Int, String] = {
      |  vl n = using(Door("q")) { d => 7 }?
      |  Ok(n + 1)
      |}
      |fn main(): Unit = {
      |  print(using(Door("a")) { d => d.name.size })
      |  print(using(Door("b", breaks = true)) { d => d.name.size })
      |  print(using(Door("c", stuck = true)) { d => print("no"); 1 })
      |  print(using(Door("d", breaks = true)) { d => vl x: Result[Int, String] = Err("work"); x })
      |  print(using(Door("e")) { d => vl x: Result[Int, String] = Ok(3); Ok(x? + 1) }.isOk)
      |  using(Lamp()) { l => print("on") }
      |  print(using(Lamp()) { _ => 3 })
      |  print(both(Lamp()))
      |  print(go())
      |  vl _ = using(Door("z")) { d => print("in") }
      |}""".stripMargin
  )("unlock a", "lock a", "Ok(1)", "unlock b", "lock b", "Err(broken)", "Err(stuck)", "unlock d", "lock d", "Err(work)", "unlock e", "lock e", "true", "on", "off", "off", "3", "off", "5", "unlock q", "lock q", "Ok(8)", "unlock z", "in", "lock z")

  check(
    "a type that says itself how its use ends, in cancelled work",
    """|  vl job = Future { using(Channel[Int](1)) { c => c.send(1); sleep(1.minutes) }; print("never") }
       |  vl other = Future { vl _ = using(Slow("s")) { s => sleep(1.minutes) }; print("never") }
       |  sleep(20.milliseconds)
       |  job.cancel()
       |  other.cancel()
       |  sleep(60.milliseconds)
       |  print("end")"""
  )("closed s", "end")

  testMistakes(
    "types that don't say it, or wrongly",
    """class Box { fn a(): Unit = () }
      |class Two {
      |  @close fn a(): Unit = ()
      |  @close fn b(): Unit = ()
      |  @open fn c: Int = 3
      |  @open fn d(x: Int): Unit = ()
      |  @open private fn e(): Unit = ()
      |}
      |@close fn i(): Unit = ()
      |fn main(): Unit = {
      |  using(Box()) { b => b.a() }
      |  using(Two()) { t => 3 }
      |  using(3)
      |}""".stripMargin
  )(
    "test.jez:4:3: 'Two' already has '@close' at 'a'",
    "test.jez:5:3: 'c' needs parentheses, because it does something",
    "test.jez:6:3: 'using' can't give arguments to 'd', so its parameters need defaults",
    "test.jez:7:3: 'using' can't call 'e', because it is private",
    "test.jez:9:1: '@close' needs a method, which 'using' calls on its value",
    "test.jez:11:9: 'using' doesn't know how to end Box. Mark one of its methods with '@close', or pass a function, as in 'using(x, _.close()) { x => ... }'",
    "test.jez:13:3: 'using' needs a value and a block, as in 'using(x) { x => ... }', or also a function between them that ends the use"
  )
