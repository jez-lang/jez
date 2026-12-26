package jez

import jez.lower.BuildMode

/** `within` and `Deadline`. */
class LimitSuite extends WorkerChecks:

  private def check(name: String, source: String, options: List[String] = Nil, modes: Seq[BuildMode] = BuildMode.values.toSeq)(output: String*)(using munit.Location): Unit = test(name) {
    for mode <- modes; outcome <- runWith(source.stripMargin, mode, List(1, 4), options = options) do
      assertEquals(outcome, Outcome(0, output.map(_ + "\n").mkString, ""), s"$mode")
  }

  check(
    "limits in main and in a Future, also inside each other",
    """import jez.time.*
      |fn slow(n: Int): Result[Int, Error] = { sleep(n.milliseconds); Ok(n) }
      |fn main(): Unit = {
      |  vl w = Stopwatch()
      |  print(within(50.milliseconds) { slow(1) })
      |  print(within(20.milliseconds) { slow(10000) })
      |  print(within(20.milliseconds) { print(within(1.minutes) { slow(10000) }); slow(1) })
      |  print(within(1.minutes) { print(within(20.milliseconds) { slow(10000) }); slow(1) })
      |  print(within(20.milliseconds) { using(1, n => { sleep(30.milliseconds); print("closed") }) { n => slow(10000) } })
      |  print(within(20.milliseconds) { using(1, n => { print(within(10.milliseconds) { slow(10000) }); print("closed") }) { n => slow(10000) } })
      |  print(Future { within(20.milliseconds) { vl f = Future { slow(10000) }; f.await() } }.await())
      |  print(within(20.milliseconds) { Channel[Int](1).receive(); Ok(1) })
      |  print(Deadline.left)
      |  print(within(1.minutes) { Ok(Future { Deadline.left.getOrElse(0.seconds) > 50.seconds }.await()) })
      |  print(within(0.seconds) { Future.check(); Ok(1) })
      |  vl all = MtMap("a" -> 1)
      |  print(within(20.milliseconds) { all["b"] = 2; sleep(1.minutes); Ok(1) }); print(all.size)
      |  print(w.elapsed < 3.seconds)
      |  sleep(10.milliseconds)
      |}
      |"""
  )("Ok(1)", "Err(TimeoutError(PT0.02S))", "Err(TimeoutError(PT0.02S))", "Err(TimeoutError(PT0.02S))", "Ok(1)", "closed", "Err(TimeoutError(PT0.02S))", "Err(TimeoutError(PT0.01S))", "closed", "Err(TimeoutError(PT0.02S))", "Err(TimeoutError(PT0.02S))", "Err(TimeoutError(PT0.02S))", "None", "Ok(true)", "Err(TimeoutError(PT0S))", "Err(TimeoutError(PT0.02S))", "2", "true")

  check(
    "whatever waits ends in time",
    """import jez.time.*
      |import jez.net.*
      |import jez.process.*
      |import jez.stream.*
      |fn tried(work: => Result[Int, Error]): Unit = {
      |  vl watch = Stopwatch()
      |  vl result = within(50.milliseconds, work)
      |  print("${result.isErr} ${watch.elapsed < 1.seconds}")
      |}
      |fn main(): Result[Unit, Error] = {
      |  vl listener = Listener.open(0)?
      |  tried({ vl c = listener.accept()?; Ok(1) })
      |  tried({ vl c = Connection.open("127.0.0.1", listener.address.port)?; vl b = c.readBytes()?; Ok(1) })
      |  tried({ vl o = Command("sleep", "20").run()?; Ok(1) })
      |  tried({ vl l = Command("sh", "-c", "echo a; sleep 20").lines().toVector()?; Ok(1) })
      |  tried({ vl all = (1 to 1000).toVector.map(i => Future { sleep(1.minutes); i }); Ok(all.map(f => f.await()).sum) })
      |  tried({ vl s = Vector(3, 1, 2).toStream.mapParallel(2, x => { sleep(1.minutes); x }).toVector()?; Ok(1) })
      |  tried({ vl s = (1 to 100000).toVector.parallel.map(x => { if (x % 1000 == 0) sleep(1.seconds); x }).sum; Ok(s) })
      |  Ok(())
      |}
      |"""
  )(List.fill(7)("true true")*)

  check(
    "a client still works after requests that ran out of time",
    """import jez.http.*
      |import jez.time.*
      |fn main(): Result[Unit, Error] = {
      |  vl server = Server(port = 0)
      |  server.get("/{n}") { r => sleep(1.milliseconds); Response.ofText("n ${r.params["n"]}") }
      |  vl client = Client("http://${server.open()?}")
      |  vl running = Future { server.run() }
      |  mt bad = 0
      |  mt late = 0
      |  for (i : 0 to 150) {
      |    within((i * 20).microseconds) { Ok(client.get("/$i")?.text?) } match {
      |      case Ok(text) => if (text != "n $i") bad += 1
      |      case Err(e)   => late += 1
      |    }
      |  }
      |  vl all = (1 to 20).toVector.map(i => Future { client.get("/$i").map(r => r.text.getOrElse("?")).getOrElse("failed") })
      |  print("$bad ${late > 20} ${all.map(f => f.await()).toSet.size} ${client.get("/x")?.text?}")
      |  Ok(())
      |}
      |"""
  )("0 true 20 n x")

  check(
    "a limit in cleanup counts, and a cleanup has time of its own",
    """import jez.time.*
      |fn forever(): Result[Int, Error] = { sleep(1.minutes); Ok(1) }
      |fn main(): Unit = {
      |  vl job = Future {
      |    using(1, n => { print(within(10.milliseconds, forever())); sleep(10.milliseconds); print("closed") }) { n => within(1.minutes, forever()) }
      |  }
      |  sleep(20.milliseconds)
      |  job.cancel()
      |  sleep(100.milliseconds)
      |  for (i : 1 to 3)
      |    print(within(5.milliseconds) { using(i, n => { sleep(10.milliseconds); print("closed $n") }) { n => forever() } }.isErr)
      |  vl kept = within(10.milliseconds) { vl n = using(1, n => sleep(20.milliseconds)) { n => 5 }; Ok(n) }
      |  print(kept)
      |  // An error is not from the limit.
      |  print(within(1.seconds) { vl n = "x".toInt.getOrElse(0); if (n == 0) Err(TimeoutError(9.seconds)) else Ok(n) })
      |}
      |"""
  )("Err(TimeoutError(PT0.01S))", "closed", "closed 1", "true", "closed 2", "true", "closed 3", "true", "Ok(5)", "Err(TimeoutError(PT9S))")

  check(
    "in the function of a Shared, and without a wait",
    """import jez.time.*
      |fn main(): Unit = {
      |  vl counts = Shared(MtMap("a" -> 1))
      |  vl done = within(0.seconds) { Ok(counts.use(c => { c["b"] = 2; c.size })) }
      |  print(done)
      |  print(counts.use(c => c.size))
      |  print(Deadline.left)
      |}
      |"""
  )("Ok(2)", "2", "None")

  test("Deadline without any other threads") {
    assertEquals(runWith("import jez.time.*\nfn main(): Unit = print(Deadline.left)", BuildMode.Release, List(1)), List(Outcome(0, "None\n", "")))
  }

  /** Each round ends at another place, in `main` and in a `Future`. */
  private def rounds(count: Int, step: Int) =
    s"""import jez.time.*
       |fn paused[T](x: T): T = { Future.check(); x }
       |fn work(name: String): Result[Int, Error] = {
       |  vl channel = Channel[String](1)
       |  vl sender = Future { for (i : 1 to 5) channel.send("$$name $$i"); channel.close() }
       |  vl counts = MtMap[String, Vector[String]]()
       |  for (text : channel) counts[paused(text)] = Vector(text, paused("$$text!")).map(t => paused(t + t))
       |  vl sorted = counts.keys.toVector.sorted(x => paused(x))
       |  vl size = using("r $$name", r => { sleep(20.microseconds); paused(r) }) { r => sorted.map(s => paused(s + r)).size }
       |  sleep(50.microseconds)
       |  vl count = counts.size
       |  Ok(size + Future { paused(count) }.await())
       |}
       |fn main(): Unit = {
       |  mt bad = 0
       |  mt ended = 0
       |  for (i : 0 to $count) {
       |    vl other = Future { within((i * $step).microseconds, work("f$$i")) }
       |    vl all = Vector(within((i * $step).microseconds) { work("m$$i") }, other.await())
       |    for (one : all) one match { case Ok(n) => { ended += 1; if (n != 10) bad += 1 } case Err(e) => () }
       |  }
       |  print("$$bad $${within(1.minutes, work("last"))} $${ended < $count * 2}")
       |}
       |"""

  check("nothing leaks, wherever the time is up", rounds(400, 2), modes = List(BuildMode.Development))("0 Ok(10) true")
  for name <- List("thread", "address") do check(s"limits with the $name sanitizer", rounds(200, 4), List(s"-fsanitize=$name"), List(BuildMode.Release))("0 Ok(10) true")

  test("limits in work that is cancelled anywhere") {
    val source = rounds(3, 150).stripMargin.replace("print(\"$bad", "print(\"$bad").replace("other.await()", "other.await(1.seconds).getOrElse(Ok(10))")
    val outcomes = runWith(source, BuildMode.Development, List(1, 4), environments = (1 to 60).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    // Awaiting something that is cancelled stops the program, but it never leaks or hangs.
    for outcome <- outcomes do assert(outcome.errors.isEmpty || outcome.errors.contains("was cancelled"), outcome.toString)
  }
