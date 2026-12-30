package jez

import jez.lower.BuildMode

/** Checks `jez.logging` and `jez.telemetry`. */
class LoggingSuite extends WorkerChecks:

  private def lined(expected: String*): Outcome = Outcome(0, lines(expected), "")

  testProgram(
    "levels, fields and errors",
    """import jez.json.*
      |import jez.logging.*
      |record Full(message: String) extends Error
      |fn show(line: String): Result[Unit, Error] = {
      |  vl event = Json.read[LogEvent](line)?
      |  print("${event.level} ${event.message} ${event.fields} ${event.time.endsWith("Z")} ${line.contains("\n")}")
      |  Ok(())
      |}
      |fn main(): Result[Unit, Error] = {
      |  vl log = Logger(sink = line => show(line)).withField("id", "1")
      |  log.debug("nothing")
      |  log.info("two\nlines", "a" -> "\"")
      |  log.warn("other", "id" -> "2")
      |  log.error("bad")
      |  log.log(Level.Debug, "nothing")?
      |  print("${log.writes(Level.Debug)} ${log.writes(Level.Info)}")
      |  print(Logger(sink = line => Err(Full("full"))).log(Level.Warn, "a").mapErr(e => e.message))
      |  Ok(())
      |}""".stripMargin
  )(
    "Info two\nlines Map(id -> 1, a -> \") true false",
    "Warn other Map(id -> 2) true false",
    "Error bad Map(id -> 1) true false",
    "false true",
    "Err(full)"
  )

  private val async =
    """import jez.io.File
      |import jez.logging.*
      |import jez.time.*
      |record Full(message: String) extends Error
      |fn main(): Result[Unit, Error] = File.temporary[Unit](file => {
      |  vl output = AsyncLog(Logger.file(file.path), 3)
      |  vl log = output.logger
      |  vl work = (1 to 8).toVector.map(i => Future { (1 to 50).toVector.filter(n => log.log(Level.Info, "$i $n").isOk).size })
      |  print(work.map(one => one.await()).sum)
      |  output.close()?
      |  output.close()?
      |  print(file.read()?.trim.split("\n").size)
      |  print(log.log(Level.Info, "late").mapErr(e => e.message))
      |  // Whoever is in the middle of it gets its line out or an error.
      |  vl count = Shared(MtVector[Int]())
      |  vl slow = AsyncLog(Logger(sink = line => {
      |    sleep(1.milliseconds)
      |    count.use(all => all.add(1))
      |    Ok(())
      |  }), 1)
      |  vl busy = slow.logger
      |  vl writers = (1 to 20).toVector.map(i => Future { busy.log(Level.Info, "$i").isOk })
      |  sleep(3.milliseconds)
      |  slow.close()?
      |  print(writers.map(one => one.await()).filter(ok => ok).size == count.use(all => all.size))
      |  // A writer that is cancelled doesn't keep the log from closing.
      |  vl stuck = AsyncLog(Logger(sink = line => {
      |    sleep(20.milliseconds)
      |    Ok(())
      |  }), 1)
      |  vl other = stuck.logger
      |  print(within(5.milliseconds) { for (i : 1 to 9) other.log(Level.Info, "a")?; Ok(()) }.isErr)
      |  stuck.close()?
      |  vl broken = AsyncLog(Logger(sink = line => Err(Full("full"))))
      |  print(broken.logger.log(Level.Info, "a"))
      |  print(broken.close().mapErr(e => e.message))
      |  Ok(())
      |})""".stripMargin
  private val written = lined("400", "400", "Err(the log is closed)", "true", "true", "Ok(())", "Err(full)")

  test("a log on another thread") {
    for mode <- BuildMode.values; outcome <- runWith(async, mode, List(1, 4)) do assertEquals(outcome, written, mode.toString)
  }

  // The program goes on, but a full disk doesn't stay unseen.
  test("only the first line that can't be written is reported") {
    val source =
      """import jez.logging.*
        |record Full(message: String) extends Error
        |fn main(): Unit = {
        |  vl log = Logger(sink = line => Err(Full("full")))
        |  log.debug("nothing")
        |  for (n : 1 to 3) log.info("$n")
        |  log.error("a")
        |  print("goes on")
        |}""".stripMargin
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1)) do
      assertEquals(outcome, Outcome(0, "goes on\n", "a line of the log can't be written, and others may be missing too: full\n"), mode.toString)
  }

  test("no races in a log") {
    for outcome <- runWith(async, BuildMode.Release, List(4), List("-fsanitize=thread")) do assertEquals(outcome, written)
  }

  testProgram(
    "spans",
    """import jez.telemetry.*
      |fn main(): Unit = {
      |  vl start = Span.start("one")
      |  vl child = start.child("two")
      |  print("${start.traceparent.size} ${start.parent.isEmpty} ${child.trace == start.trace} ${child.parent == start.id} ${child.id != start.id}")
      |  vl done = child.finish("a" -> "b")
      |  print("${done.end >= child.start} ${child.start > 1700000000000000000L} ${done.attributes} ${done.error}")
      |  print(start.fail("no").error)
      |  vl trace = "0af7651916cd43dd8448eb211c80319c"
      |  vl id = "b7ad6b7169203331"
      |  for (header : Vector("00-$trace-$id-01", "00-$trace-$id-00", "00-$trace-$id-02", "cc-$trace-$id-01-more")) {
      |    vl span = Span.start("in", header)
      |    print("${span.trace == trace} ${span.parent == id} ${span.isSampled} ${span.traceparent.endsWith(if (span.isSampled) "-01" else "-00")} ${span.child("a").isSampled}")
      |  }
      |  vl zeros = "0000000000000000"
      |  for (header : Vector("", "00", "ff-$trace-$id-01", "00-$trace-$id-01-more", "00-$zeros$zeros-$id-01", "00-$trace-$zeros-01", "00-${trace.toUpperCase}-$id-01", "00-$trace-$id-1"))
      |    print(Span.start("in", header).parent.isEmpty)
      |}""".stripMargin
  )(
    List("55 true true true true", "true true Vector((a, b)) None", "Some(no)", "true true true true true", "true true false true false", "true true false true false", "true true true true true") ++ List.fill(8)("true")*
  )

  testProgram(
    "spans for a collector",
    """import jez.http.*
      |import jez.json.*
      |import jez.telemetry.*
      |fn main(): Result[Unit, Error] = {
      |  vl server = Server(port = 0)
      |  vl kept = Shared(MtVector[String]())
      |  server.post("/v1/traces") { request =>
      |    vl text = request.text.getOrElse("")
      |    kept.use(all => all.add(text))
      |    vl answer = if (text.contains("rejected")) "{\"partialSuccess\":{\"rejectedSpans\":\"1\",\"errorMessage\":\"no room\"}}" else "{\"partialSuccess\":{}}"
      |    if (text.contains("moved")) Response(307, body = answer.toBytes)
      |    else if (request.headers.get("key") == Some("k")) Response(200, body = answer.toBytes) else Response(403)
      |  }
      |  vl address = server.open()?
      |  vl running = Future { server.run() }
      |  vl otlp = Otlp("shop", "http://$address", Headers("key" -> "k"))
      |  vl span = Span.start("one")
      |  print(otlp.send(Vector(span.child("two").fail("late", "n" -> "1"), span.finish())))
      |  print(otlp.send(Vector(Span.start("rejected").finish())).mapErr(e => e.message))
      |  print(otlp.send(Vector(Span.start("moved").finish())).mapErr(e => e.message))
      |  print(otlp.send(Vector(Span.start("a", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-00").finish())))
      |  print(otlp.send(Vector[FinishedSpan]()))
      |  print(Otlp("shop", "http://$address").send(Vector(span.finish())).isErr)
      |  vl sent = kept.use(all => all.toVector)
      |  print(sent.size)
      |  vl json = Json.parse(sent[0])?.resourceSpans[0]
      |  print(json.resource)
      |  vl spans = json.scopeSpans[0].spans
      |  print("${spans[0].name} ${spans[0].attributes} ${spans[0].status}")
      |  print("${spans[1].name} ${spans[1].parentSpanId} ${spans[1].status} ${spans[1].spanId == spans[0].parentSpanId}")
      |  server.stop()
      |  running.await()?
      |  Ok(())
      |}""".stripMargin
  )(
    "Ok(())",
    "Err(the collector has rejected 1 spans: no room)",
    "Err(the collector answered with the status 307)",
    "Ok(())",
    "Ok(())",
    "true",
    "4",
    """{"attributes":[{"key":"service.name","value":{"stringValue":"shop"}}]}""",
    """"two" [{"key":"n","value":{"stringValue":"1"}}] {"code":2,"message":"late"}""",
    """"one" "" {"code":0,"message":""} true"""
  )

  testProgram(
    "counters",
    """import jez.telemetry.*
      |fn main(): Unit = {
      |  vl metrics = Metrics()
      |  vl work = (1 to 4).toVector.map(i => Future { for (n : 1 to 100) metrics.increment("jobs:done_2") })
      |  for (one : work) one.await()
      |  metrics.increment("b", 0L)
      |  print(metrics.prometheus)
      |  for (name : Vector("", "1a", "a b", "é")) print(metrics.tryIncrement(name).mapErr(e => e.message))
      |  print(metrics.tryIncrement("b", -1L).mapErr(e => e.message))
      |}""".stripMargin
  )(
    "# TYPE jobs:done_2 counter\njobs:done_2 400\n# TYPE b counter\nb 0\n",
    "Err('' can't be the name of a counter)",
    "Err('1a' can't be the name of a counter)",
    "Err('a b' can't be the name of a counter)",
    "Err('é' can't be the name of a counter)",
    "Err(a counter can't go down)"
  )
