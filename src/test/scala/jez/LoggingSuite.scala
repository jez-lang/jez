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

  testProgram(
    "gauges, histograms and labels",
    """import jez.telemetry.*
      |import jez.time.*
      |fn main(): Unit = {
      |  vl metrics = Metrics()
      |  metrics.increment("old_total")
      |  vl requests = metrics.counter("http_requests_total", "Requests by method and status", "method", "status")
      |  requests.increment("GET", "200")
      |  requests.add(5L, "GET", "200")
      |  requests.increment("p\"o\\s\nt", "")
      |  vl open = metrics.gauge("connections", "Open \"connections\" \\ now\nand then")
      |  open.set(3.0)
      |  open.add(-1.0)
      |  vl limits = metrics.gauge("limits", "", "kind")
      |  limits.set(1.0 / 0.0, "high")
      |  limits.set(-1.0 / 0.0, "low")
      |  limits.set(0.0 / 0.0, "none")
      |  vl sizes = metrics.histogramWithBuckets("sizes", "", Vector(1.0, 2.5), "kind")
      |  for (size : Vector(0.5, 1.0, 2.0, 2.5, 7.0)) sizes.observe(size, "a")
      |  sizes.observe(0.0 / 0.0, "b")
      |  metrics.histogram("took", "Time")
      |  metrics.counter("none_yet", "", "label")
      |  metrics.counter("ready")
      |  print(metrics.prometheus.trim)
      |  // The same name gives the same metric.
      |  metrics.counter("http_requests_total", "", "method", "status").increment("GET", "200")
      |  metrics.counter("old_total").increment()
      |  metrics.increment("ready", 3L)
      |  metrics.gauge("connections").add(1.0)
      |  metrics.histogramWithBuckets("sizes", "", Vector(1.0, 2.5), "kind").observe(1.0, "b")
      |  vl text = metrics.prometheus.split("\n")
      |  print(text.filter(l => l.startsWith("old_total ") || l.startsWith("ready ") || l.startsWith("connections ") || l.startsWith("http_requests_total{method=\"GET\"") || l.startsWith("sizes_count{kind=\"b\"")))
      |  vl other = Metrics()
      |  vl slow = other.histogramWithBuckets("slow", "", Vector(0.001, 100.0), "route")
      |  print(slow.time({
      |    sleep(5.milliseconds)
      |    "done"
      |  }, "/a"))
      |  vl found = other.prometheus.split("\n")
      |  print(found.filter(l => l.startsWith("slow_bucket")))
      |  print(other.prometheus.contains("slow_count{route=\"/a\"} 1"))
      |  for (name : Vector("connections", "http_requests_total", "sizes", "sizes_sum")) print(metrics.tryIncrement(name).mapErr(e => e.message))
      |  print(metrics.tryIncrement("connections", -1L).mapErr(e => e.message))
      |}""".stripMargin
  )(
    "# TYPE old_total counter",
    "old_total 1",
    "# HELP http_requests_total Requests by method and status",
    "# TYPE http_requests_total counter",
    """http_requests_total{method="GET",status="200"} 6""",
    """http_requests_total{method="p\"o\\s\nt",status=""} 1""",
    """# HELP connections Open "connections" \\ now\nand then""",
    "# TYPE connections gauge",
    "connections 2.0",
    "# TYPE limits gauge",
    """limits{kind="high"} +Inf""",
    """limits{kind="low"} -Inf""",
    """limits{kind="none"} NaN""",
    "# TYPE sizes histogram",
    """sizes_bucket{kind="a",le="1.0"} 2""",
    """sizes_bucket{kind="a",le="2.5"} 4""",
    """sizes_bucket{kind="a",le="+Inf"} 5""",
    """sizes_sum{kind="a"} 13.0""",
    """sizes_count{kind="a"} 5""",
    """sizes_bucket{kind="b",le="1.0"} 0""",
    """sizes_bucket{kind="b",le="2.5"} 0""",
    """sizes_bucket{kind="b",le="+Inf"} 1""",
    """sizes_sum{kind="b"} NaN""",
    """sizes_count{kind="b"} 1""",
    "# HELP took Time",
    "# TYPE took histogram",
    """took_bucket{le="0.005"} 0""",
    """took_bucket{le="0.01"} 0""",
    """took_bucket{le="0.025"} 0""",
    """took_bucket{le="0.05"} 0""",
    """took_bucket{le="0.1"} 0""",
    """took_bucket{le="0.25"} 0""",
    """took_bucket{le="0.5"} 0""",
    """took_bucket{le="1.0"} 0""",
    """took_bucket{le="2.5"} 0""",
    """took_bucket{le="5.0"} 0""",
    """took_bucket{le="10.0"} 0""",
    """took_bucket{le="+Inf"} 0""",
    "took_sum 0.0",
    "took_count 0",
    "# TYPE none_yet counter",
    "# TYPE ready counter",
    "ready 0",
    """Vector(old_total 2, http_requests_total{method="GET",status="200"} 7, connections 3.0, sizes_count{kind="b"} 2, ready 3)""",
    "done",
    """Vector(slow_bucket{route="/a",le="0.001"} 0, slow_bucket{route="/a",le="100.0"} 1, slow_bucket{route="/a",le="+Inf"} 1)""",
    "true",
    "Err('connections' is a gauge, so it can't be a counter)",
    "Err('http_requests_total' has the labels (method, status), not ())",
    "Err('sizes' is a histogram, so it can't be a counter)",
    "Err('sizes_sum' is already a part of the histogram 'sizes')",
    "Err(a counter can't go down)"
  )

  private def testStops(name: String, body: String)(message: String)(using munit.Location): Unit =
    test(name) {
      val source = "import jez.telemetry.*\nimport jez.time.*\nfn main(): Unit = {\n  vl m = Metrics()\n" + body + "\n  print(\"went on\")\n}"
      for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1)) do
        assertEquals(outcome.status, 1, outcome.toString)
        assertEquals(outcome.output, "")
        assert(outcome.errors.contains(s": $message\n"), outcome.errors)
    }

  testStops("another kind", "m.counter(\"a\")\nm.gauge(\"a\")")("'a' is a counter, so it can't be a gauge")
  testStops("other labels", "m.gauge(\"a\", \"\", \"x\")\nm.gauge(\"a\", \"\", \"y\")")("'a' has the labels (x), not (y)")
  testStops("other buckets", "m.histogram(\"a\")\nm.histogramWithBuckets(\"a\", \"\", Vector(1.0))")("'a' has other buckets")
  testStops("increment of a gauge", "m.gauge(\"a\")\nm.increment(\"a\")")("'a' is a gauge, so it can't be a counter")
  testStops("a wrong name", "m.gauge(\"1a\")")("'1a' can't be the name of a gauge")
  testStops("a wrong label", "m.counter(\"a\", \"\", \"b-c\")")("'b-c' can't be the name of a label of a counter")
  testStops("a reserved label", "m.counter(\"a\", \"\", \"__b\")")("'__b' can't be the name of a label of a counter")
  testStops("le in a histogram", "m.histogram(\"a\", \"\", \"le\")")("'le' can't be the name of a label of a histogram")
  testStops("a label twice", "m.counter(\"a\", \"\", \"b\", \"b\")")("'a' has the label 'b' twice")
  testStops("buckets that don't increase", "m.histogramWithBuckets(\"a\", \"\", Vector(1.0, 1.0))")("the buckets of 'a' have to be finite and increase, but are (1.0, 1.0)")
  testStops("an infinite bucket", "m.histogramWithBuckets(\"a\", \"\", Vector(1.0 / 0.0))")("the buckets of 'a' have to be finite and increase, but are (Infinity)")
  testStops("a histogram over a name", "m.increment(\"a_count\")\nm.histogram(\"a\")")("the histogram 'a' needs the name 'a_count', which is already taken")
  testStops("too few label values", "m.counter(\"a\", \"\", \"x\").increment()")("wrong number of label values for 'a' with the labels (x): 0")
  testStops("too many label values", "m.gauge(\"a\").set(1.0, \"x\")")("wrong number of label values for 'a' with the labels (): 1")
  testStops("label values of a time", "m.histogram(\"a\", \"\", \"x\").time(print(\"ran\"))")("wrong number of label values for 'a' with the labels (x): 0")
  testStops("a counter that goes down", "m.counter(\"a\").add(-1L)")("a counter can't go down")
  testStops("a negative increment", "m.increment(\"a\", -1L)")("a counter can't go down")

  private val counting =
    """import jez.telemetry.*
      |fn main(): Unit = {
      |  vl metrics = Metrics()
      |  vl requests = metrics.counter("requests", "", "kind")
      |  vl open = metrics.gauge("open")
      |  vl took = metrics.histogramWithBuckets("took", "", Vector(1.0))
      |  vl reader = Future {
      |    // Each snapshot of a histogram agrees with itself.
      |    mt isRight = true
      |    for (i : 1 to 100) {
      |      vl lines = metrics.prometheus.split("\n")
      |      vl all = lines.filter(l => l.startsWith("took_bucket{le=\"+Inf\"}")).map(l => l.split(" ")[1])
      |      vl count = lines.filter(l => l.startsWith("took_count")).map(l => l.split(" ")[1])
      |      vl sum = lines.filter(l => l.startsWith("took_sum")).map(l => l.split(" ")[1] + ".")
      |      isRight = isRight && all == count && sum.size == 1 && sum[0].startsWith("${count[0]}.0")
      |    }
      |    isRight
      |  }
      |  vl work = (1 to 4).toVector.map(i => Future {
      |    for (n : 1 to 2000) {
      |      metrics.increment("plain")
      |      requests.increment("a")
      |      metrics.counter("requests", "", "kind").add(2L, "kind $i")
      |      open.add(1.0)
      |      took.observe(1.0)
      |    }
      |  })
      |  for (one : work) one.await()
      |  print(reader.await())
      |  print(metrics.prometheus.trim)
      |}""".stripMargin
  private val counted = lined(
    List("true", "# TYPE requests counter", """requests{kind="a"} 8000""") ++
      List("# TYPE open gauge", "open 8000.0", "# TYPE took histogram", """took_bucket{le="1.0"} 8000""", """took_bucket{le="+Inf"} 8000""", "took_sum 8000.0", "took_count 8000", "# TYPE plain counter", "plain 8000")*
  )

  // The order of the series from different threads can differ.
  private def withoutKinds(outcome: Outcome): Outcome =
    val (kinds, rest) = outcome.output.linesIterator.toList.partition(_.startsWith("requests{kind=\"kind "))
    assertEquals(kinds.sorted, (1 to 4).toList.map(i => s"requests{kind=\"kind $i\"} 4000"), outcome.toString)
    outcome.copy(output = lines(rest))

  test("metrics from several Futures") {
    for mode <- BuildMode.values; outcome <- runWith(counting, mode, List(1, 4)) do assertEquals(withoutKinds(outcome), counted, mode.toString)
  }

  test("no races in metrics") {
    for outcome <- runWith(counting, BuildMode.Release, List(4), List("-fsanitize=thread")) do assertEquals(withoutKinds(outcome), counted)
  }

  test("metrics for a collector") {
    val source =
      """import jez.http.*
        |import jez.json.*
        |import jez.telemetry.*
        |fn main(): Result[Unit, Error] = {
        |  vl server = Server(port = 0)
        |  vl kept = Shared(MtVector[String]())
        |  server.post("/v1/metrics") { request =>
        |    vl text = request.text.getOrElse("")
        |    vl count = kept.use(all => {
        |      all.add(text)
        |      all.size
        |    })
        |    if (count == 2) Response.ofText("{\"partialSuccess\":{\"rejectedDataPoints\":\"3\",\"errorMessage\":\"no room\"}}")
        |    else if (count == 3) Response(503)
        |    else Response.ofText("{}")
        |  }
        |  vl address = server.open()?
        |  vl running = Future { server.run() }
        |  vl otlp = Otlp("shop", "http://$address")
        |  vl metrics = Metrics()
        |  print(otlp.sendMetrics(metrics))
        |  metrics.counter("unused", "", "x")
        |  print(otlp.sendMetrics(metrics))
        |  vl requests = metrics.counter("requests", "By status", "status")
        |  requests.add(3000000000L, "200")
        |  metrics.gauge("open").set(2.5)
        |  metrics.gauge("odd", "", "k").set(0.0 / 0.0, "v")
        |  vl took = metrics.histogramWithBuckets("took", "", Vector(0.5, 1.0), "route")
        |  for (value : Vector(0.25, 0.75, 0.75, 4.0)) took.observe(value, "/a")
        |  print(otlp.sendMetrics(metrics))
        |  print(otlp.sendMetrics(metrics).mapErr(e => e.message))
        |  print(otlp.sendMetrics(metrics).mapErr(e => e.message))
        |  print(kept.use(all => all.size))
        |  print(kept.use(all => all[0]))
        |  server.stop()
        |  running.await()?
        |  Ok(())
        |}""".stripMargin
    val request =
      """{"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"shop"}}]},"scopeMetrics":[{"scope":{"name":"jez.telemetry"},"metrics":[""" +
        """{"name":"requests","description":"By status","sum":{"dataPoints":[{"attributes":[{"key":"status","value":{"stringValue":"200"}}],"startTimeUnixNano":"T","timeUnixNano":"T","asInt":"3000000000"}],"aggregationTemporality":2,"isMonotonic":true}},""" +
        """{"name":"open","gauge":{"dataPoints":[{"attributes":[],"startTimeUnixNano":"T","timeUnixNano":"T","asDouble":2.5}]}},""" +
        """{"name":"odd","gauge":{"dataPoints":[{"attributes":[{"key":"k","value":{"stringValue":"v"}}],"startTimeUnixNano":"T","timeUnixNano":"T","asDouble":"NaN"}]}},""" +
        """{"name":"took","histogram":{"dataPoints":[{"attributes":[{"key":"route","value":{"stringValue":"/a"}}],"startTimeUnixNano":"T","timeUnixNano":"T","count":"4","sum":5.75,"bucketCounts":["1","2","1"],"explicitBounds":[0.5,1.0]}],"aggregationTemporality":2}}""" +
        """]}]}]}"""
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 4)) do
      assertEquals(
        outcome.copy(output = outcome.output.replaceAll("\"[0-9]{19}\"", "\"T\"")),
        lined("Ok(())", "Ok(())", "Ok(())", "Err(the collector has rejected 3 data points: no room)", "Err(POST /v1/metrics: 503 Service Unavailable)", "3", request),
        mode.toString
      )
  }

  // A collector that keeps the names of the spans that it takes. 'answer' is the status for the next requests.
  private val sending =
    """import jez.http.*
      |import jez.json.*
      |import jez.telemetry.*
      |import jez.time.*
      |record Named(name: String)
      |record Part(spans: Vector[Named])
      |record Service(scopeSpans: Vector[Part])
      |record Sent(resourceSpans: Vector[Service])
      |fn span(name: String): FinishedSpan = Span.start(name).finish()
      |fn waitFor(isThere: => Bool): Unit = while (!isThere) sleep(1.milliseconds)
      |fn main(): Result[Unit, Error] = {
      |  vl server = Server(port = 0)
      |  vl taken = Shared(MtVector[String]())
      |  vl largest = Shared(Array.fill(1, 0))
      |  vl counted = Shared(Array.fill(1, 0))
      |  vl answer = Shared(Array.fill(1, 200))
      |  server.post("/v1/traces") { request =>
      |    vl names = Json.read[Sent](request.text.getOrElse("")) match {
      |      case Ok(sent) => sent.resourceSpans[0].scopeSpans[0].spans.map(one => one.name)
      |      case Err(e)   => Vector[String]()
      |    }
      |    largest.use(most => if (names.size > most[0]) most[0] = names.size)
      |    vl status = answer.use(a => a[0])
      |    if (status != 200) Response(status)
      |    else {
      |      taken.use(all => for (name : names) all.add(name))
      |      Response.ofText(if (names.contains("half")) "{\"partialSuccess\":{\"rejectedSpans\":\"1\",\"errorMessage\":\"no room\"}}" else "{}")
      |    }
      |  }
      |  server.post("/v1/metrics") { request =>
      |    counted.use(c => c[0] += 1)
      |    Response.ofText("{}")
      |  }
      |  vl address = server.open()?
      |  vl running = Future { server.run() }
      |  vl otlp = Otlp("shop", "http://$address")
      |  vl metrics = Metrics()
      |  metrics.increment("jobs")
      |  vl errors = Shared(MtVector[String]())
      |  vl sender = otlp.start(metrics = Some(metrics), every = 1.hours, most = 3, failed = e => errors.use(all => all.add(e.message)))
      |  for (n : 1 to 5) sender.add(span("s$n"))
      |  sender.add(Span.start("unsampled", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-00").finish())
      |  print(sender.dropped)
      |  print(sender.flush())
      |  print("${taken.use(all => all.toVector)} ${counted.use(c => c[0])}")
      |  // After an error that can go away, the spans wait, and the metrics are sent all the same.
      |  answer.use(a => a[0] = 503)
      |  sender.add(span("s4"))
      |  print(sender.flush().mapErr(e => e.message))
      |  print("${sender.dropped} ${counted.use(c => c[0])}")
      |  answer.use(a => a[0] = 200)
      |  sender.add(span("s5"))
      |  print(sender.flush())
      |  print(taken.use(all => all.toVector))
      |  answer.use(a => a[0] = 400)
      |  sender.add(span("refused"))
      |  print(sender.flush().mapErr(e => e.message))
      |  answer.use(a => a[0] = 200)
      |  sender.add(span("half"))
      |  print(sender.flush().mapErr(e => e.message))
      |  sender.add(span("last"))
      |  sender.stop()
      |  sender.stop()
      |  sender.add(span("late"))
      |  print("${sender.dropped} ${sender.flush()}")
      |  print(taken.use(all => all.toVector))
      |  print(errors.use(all => all.toVector))
      |
      |  // A full request doesn't wait for the interval.
      |  taken.use(all => all.clear())
      |  vl big = otlp.start(every = 1.hours)
      |  for (n : 1 to 512) big.add(span("$n"))
      |  waitFor(taken.use(all => all.size) == 512)
      |  for (n : 513 to 1800) big.add(span("$n"))
      |  big.stop()
      |  vl names = taken.use(all => all.toVector)
      |  print("${names.size} ${names.toSet.size} ${largest.use(most => most[0])} ${big.dropped}")
      |
      |  taken.use(all => all.clear())
      |  vl before = counted.use(c => c[0])
      |  // The worker goes on after the time limit of the block that has started it.
      |  vl timed = within(20.milliseconds) { Ok(otlp.start(metrics = Some(metrics), every = 5.milliseconds)) }?
      |  sleep(30.milliseconds)
      |  timed.add(span("timed"))
      |  waitFor(taken.use(all => all.size) == 1 && counted.use(c => c[0]) >= before + 3)
      |  print(taken.use(all => all.toVector))
      |  timed.stop()
      |
      |  using(otlp.start(every = 1.hours)) { one => one.add(span("used")) }
      |  print(taken.use(all => all.toVector))
      |
      |  // One that nothing refers to any more ends too.
      |  otlp.start(every = 1.hours).add(span("forgotten"))
      |
      |  vl nobody = Otlp("shop", "http://127.0.0.1:1").start(every = 5.milliseconds)
      |  nobody.add(span("kept"))
      |  print(nobody.flush().isErr)
      |  sleep(20.milliseconds)
      |  print(nobody.dropped)
      |  nobody.stop()
      |  print(nobody.dropped)
      |  server.stop()
      |  running.await()?
      |  Ok(())
      |}""".stripMargin
  private val sent = List(
    "2",
    "Ok(())",
    "Vector(s1, s2, s3) 1",
    "Err(POST /v1/traces: 503 Service Unavailable)",
    "2 2",
    "Ok(())",
    "Vector(s1, s2, s3, s4, s5)",
    "Err(POST /v1/traces: 400 Bad Request)",
    "Err(the collector has rejected 1 spans: no room)",
    "5 Ok(())",
    "Vector(s1, s2, s3, s4, s5, half, last)",
    "Vector(POST /v1/traces: 503 Service Unavailable, POST /v1/traces: 400 Bad Request, the collector has rejected 1 spans: no room)",
    "1800 1800 512 0",
    "Vector(timed)",
    "Vector(timed, used)",
    "true",
    "0",
    "1"
  )

  private def assertSent(outcome: Outcome, hint: String): Unit =
    assertEquals((outcome.status, outcome.output), (0, lines(sent)), s"$hint: ${outcome.errors}")
    // Only the first error of the sender without its own 'failed' is written.
    assertEquals(outcome.errors.linesIterator.size, 1, outcome.errors)
    assert(outcome.errors.startsWith("spans or metrics can't be sent, and later errors aren't shown: "), outcome.errors)

  test("a sender") {
    for mode <- BuildMode.values; outcome <- runWith(sending, mode, List(1, 4)) do assertSent(outcome, mode.toString)
  }

  test("no races in a sender") {
    for outcome <- runWith(sending, BuildMode.Release, List(4), List("-fsanitize=thread")) do assertSent(outcome, "thread")
  }

  testStops("a sender without an interval", "Otlp(\"a\").start(every = 0.seconds)")("the interval of a sender has to be longer than 0, not PT0S")
  testStops("a sender without room", "Otlp(\"a\").start(most = 0)")("a sender needs room for at least 1 span, not 0")
