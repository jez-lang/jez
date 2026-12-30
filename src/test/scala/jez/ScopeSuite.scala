package jez

import jez.lower.BuildMode

/** `Scope.run`, tasks and `Future.all`. */
class ScopeSuite extends WorkerChecks:

  private def check(name: String, source: String, options: List[String] = Nil, modes: Seq[BuildMode] = BuildMode.values.toSeq)(output: String*)(using munit.Location): Unit = test(name) {
    for mode <- modes; outcome <- runWith(source.stripMargin, mode, List(1, 4), options = options) do
      assertEquals(outcome, Outcome(0, output.map(_ + "\n").mkString, ""), s"$mode")
  }

  private val start =
    """import jez.time.*
      |record Bad(message: String) extends Error
      |fn load(n: Int, isGood: Bool = true): Result[Int, Error] = { sleep(n.milliseconds); if (isGood) Ok(n) else Err(Bad("no $n")) }
      |"""

  check(
    "results and errors",
    """import jez.time.*
      |record Bad(message: String) extends Error
      |fn load(n: Int, isGood: Bool = true): Result[Int, Error] = { sleep(n.milliseconds); if (isGood) Ok(n) else Err(Bad("no $n")) }
      |fn main(): Unit = {
      |  vl w = Stopwatch()
      |  print(Scope.run(s => { vl a = s.start { load(10) }; vl b = s.start { load(20) }; Ok(a.await() + b.await()) }))
      |  print(Scope.run(s => { vl a = s.start { load(5000) }; vl b = s.start { load(20, false) }; Ok(a.await() + b.await()) }))
      |  vl begun = Shared(MtVector[Int]())
      |  print(Scope.run(s => { s.start { using(1, x => { sleep(10.milliseconds); print("closed") }) { x => { begun.use(b => b.add(x)); load(5000) } } }; while (begun.use(b => b.isEmpty)) sleep(1.milliseconds); vl n = load(1, false)?; Ok(n) }))
      |  print(Scope.run(s => { s.start { s.start { load(20)?; print("inner"); Ok(1) }; Ok(2) }; Ok(3) }))
      |  print(Scope.run(s => { s.start { load(20, false) }; Ok(3) }))
      |  print(within(20.milliseconds) { Scope.run(s => { vl a = s.start { using(1, x => print("closed late")) { x => load(5000) } }; Ok(a.await()) }) })
      |  print(Future { Scope.run(s => { vl a = s.start { load(7) }; Ok(a.await()) }) }.await())
      |  print(Future.all((1 to 5).toVector.map(i => Future { load(i) })))
      |  print(Future.all(Vector(Future { load(5000) }, Future { load(5, false) })))
      |  print(Future.all(List(Future { if ("a".size > 3) Ok("x") else Err(3) })))
      |  print(w.elapsed < 2.seconds)
      |}
      |"""
  )("Ok(30)", "Err(Bad(no 20))", "closed", "Err(Bad(no 1))", "inner", "Ok(3)", "Err(Bad(no 20))", "closed late", "Err(TimeoutError(PT0.02S))", "Ok(7)", "Ok(Vector(1, 2, 3, 4, 5))", "Err(Bad(no 5))", "Err(3)", "true")

  check(
    "who waits for a task that has failed",
    start + """fn main(): Unit = {
      |  // In cleanup, in another Future, and in another task.
      |  print(Scope.run(s => {
      |    vl bad = s.start { load(5, false) }
      |    vl other = Future { print(bad.await()); print("never") }
      |    s.start { using(1, x => { print("cleans"); print(bad.await()); print("never") }) { x => load(5000) } }
      |    using(1, x => { print(bad.await()); print("never") }) { x => load(5000) }
      |  }))
      |  // A Future outside of the scope that waits for a failed task still has time to clean up.
      |  vl tasks = Shared(MtVector[Task[Int]]())
      |  vl closed = Channel[Int](1)
      |  vl outside = Future { using(1, x => { sleep(5.milliseconds); print("closed"); closed.send(1) }) { x => while (tasks.use(all => all.size) == 0) sleep(1.milliseconds); print(tasks.use(all => all[0]).await()) } }
      |  print(Scope.run(s => { vl t = s.start { load(20, false) }; tasks.use(all => all.add(t)); load(5000) }))
      |  print(closed.receive())
      |  // The scope inside ends, and the one around it goes on.
      |  print(Scope.run(s => {
      |    vl inner = Scope.run(t => { vl a = t.start { load(2, false) }; vl b = t.start { load(5000) }; Ok(a.await() + b.await()) })
      |    vl c = s.start { load(3) }
      |    print(inner)
      |    Ok(c.await())
      |  }))
      |  // Changeable data is fine in the function of the scope, and a result can be used later.
      |  vl seen = MtVector[Int]()
      |  vl done = Scope.run(s => { vl a = s.start { load(1) }; seen.add(a.await()); Ok(a) })
      |  print("${done.map(t => t.await())} ${seen.size}")
      |}
      |"""
  )("cleans", "Err(Bad(no 5))", "Err(Bad(no 20))", "closed", "Some(1)", "Err(Bad(no 2))", "Ok(3)", "Ok(1) 1")

  check(
    "many tasks, also some that start others",
    start + """fn count(s: Scope, n: Int, sum: Shared[MtVector[Int]]): Result[Int, Error] = {
      |  sum.use(all => all.add(n))
      |  if (n > 1) { s.start { count(s, n / 2, sum) }; s.start { count(s, n - n / 2, sum) } }
      |  Ok(n)
      |}
      |fn main(): Unit = {
      |  vl sum = Shared(MtVector[Int]())
      |  print(Scope.run(s => count(s, 5000, sum)))
      |  print(sum.use(all => all.filter(n => n == 1).size))
      |  print(Scope.run(s => { mt total = 0; for (i : 1 to 20000) { vl t = s.start { Ok(i % 3) }; if (i % 100 == 0) total += t.await() }; Ok(total) }))
      |  print(Future.all((1 to 5000).toVector.map(i => Future { load(1).map(n => i) })).map(all => all.sum))
      |  print(Future.all(Vector[Future[Result[Int, String]]]()))
      |}
      |"""
  )("Ok(5000)", "5000", "Ok(201)", "Ok(12502500)", "Ok(Vector())")

  for (name, body, message) <- List(
      ("a scope after its end", "vl kept = Scope.run(s => Ok(s))\n  print(kept.map(s => s.start { Ok(1) }).isOk)", "this Scope has ended, so it can't start anything"),
      ("a task without a result", "vl tasks = Shared(MtVector[Task[Int]]())\n  vl r = Scope.run(s => { vl t = s.start { load(1, false) }; tasks.use(all => all.add(t)); load(50) })\n  print(tasks.use(all => all[0]).await())", "this task has no result, because its Scope has ended"),
      ("a scope that is stuck", "vl c = Channel[Int](1)\n  print(Scope.run(s => { s.start { Ok(c.receive()) }; Ok(1) }))", "the program is stuck, because everything waits for something else")
    )
  do
    test(s"the program stops: $name") {
      val outcome = runWith(s"${start.stripMargin}fn main(): Unit = {\n  $body\n}", BuildMode.Development, List(2)).head
      assertEquals(outcome.status, 1)
      assert(outcome.errors.contains(message), outcome.errors)
    }

  test("a task can't use changeable data") {
    val executable = java.nio.file.Files.createTempFile("jez-test", "")
    def problems(body: String) =
      try Compiler().compile("test.jez", s"fn main(): Unit = {\n  vl counts = MtMap(\"a\" -> 1)\n  $body\n}", BuildMode.Development, executable, Packages.none).left.getOrElse("").linesIterator.next()
      finally java.nio.file.Files.deleteIfExists(executable): Unit
    assertEquals(problems("print(Scope.run(s => { s.start { Ok(counts.size) }; Ok(1) }))"), "test.jez:3:26: a task of a Scope can't use 'counts', because the content of MtMap[String, Int] can change")
    assertEquals(problems("print(Scope.run(s => { vl t = s.start { Ok(MtMap(1 -> 2)) }; Ok(t.await().size) }))"), "test.jez:3:33: a task of a Scope can't give back MtMap[Int, Int], because the content of MtMap[Int, Int] can change")
  }

  // Tasks fail at about the time when others and the function end.
  private def rounds(count: Int) =
    start.stripMargin + s"""fn work(round: Int, i: Int): Result[Int, Error] =
       |  using("$$round.$$i", name => sleep(10.microseconds)) { name =>
       |    sleep((i * 13 % 50).microseconds)
       |    if ((round + i) % 7 == 0) Err(Bad(name)) else Ok(name.size)
       |  }
       |fn once(round: Int): Result[Int, Error] = Scope.run(s => {
       |  vl first = (1 to round % 9).toVector.map(i => s.start { work(round, i) })
       |  vl inner = s.start { Scope.run(t => { vl a = t.start { work(round, 3) }; t.start { work(round, 4) }; Ok(a.await()) }) }
       |  sleep((round % 40).microseconds)
       |  vl all = Future.all((10 to 12).toVector.map(i => Future { work(round, i) }))?
       |  if (round % 11 == 0) Err(Bad("own")) else Ok(first.map(t => t.await()).size + inner.await() + all.size)
       |})
       |fn main(): Unit = {
       |  mt wrong = 0
       |  mt failed = 0
       |  for (round : 1 to $count) {
       |    vl other = Future { once(round) }
       |    vl limited = within((round % 100).microseconds) { once(round) }
       |    // It has to fail for these, and the size of the result is known for the others.
       |    vl numbers = (1 to round % 9).toVector ++ Vector(3, 4, 10, 11, 12)
       |    vl fails = round % 11 == 0 || numbers.exists(i => (round + i) % 7 == 0)
       |    for (one : Vector(once(round), other.await())) one match {
       |      case Ok(n)  => if (fails || n != round % 9 + 3 + "$$round.3".size) wrong += 1
       |      case Err(e) => { failed += 1; if (!fails) wrong += 1 }
       |    }
       |  }
       |  print("$$wrong $${failed > 100}")
       |}
       |""".stripMargin.replace("(1 to round % 9).toVector ++ Vector(3, 4, 10, 11, 12)", "(1 to round % 9).toVector + Vector(3, 4, 10, 11, 12)")

  check("failing at any time leaks nothing", rounds(400), modes = List(BuildMode.Development))("0 true")
  for name <- List("thread", "address") do check(s"scopes with the $name sanitizer", rounds(300), List(s"-fsanitize=$name"), List(BuildMode.Release))("0 true")

  // With the shorter time, `main` ends while the tasks do.
  for time <- List("30.milliseconds", "3500.microseconds") do test(s"nothing leaks, wherever the work is cancelled, with $time") {
    val source = start.stripMargin +
      """fn main(): Unit = {
        |  vl works = Vector(1, 2).map(n => Future {
        |    Scope.run(s => {
        |      vl a = s.start { using("a", x => sleep(1.milliseconds)) { x => sleep(1.milliseconds); load(1) } }
        |      vl b = s.start { Scope.run(t => { t.start { load(2) }; load(1) }) }
        |      vl c = Future.all(Vector(Future { load(1) }, Future { load(2) }))?
        |      s.start { load(3, false) }
        |      Ok(a.await() + b.await() + c.size)
        |    })
        |  })
        |  sleep(TIME)
        |}
        |""".stripMargin.replace("TIME", time)
    val outcomes = runWith(source, BuildMode.Development, List(1, 4), environments = (0 to 120).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    assertEquals(outcomes.distinct, List(Outcome(0, "", "")))
  }
