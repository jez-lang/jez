package jez

import java.net.{InetAddress, ServerSocket}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

import scala.util.{Try, Using}

import jez.lower.BuildMode

/** The packages `redis` and `kafka` with servers in Docker. Kafka also needs librdkafka on this computer. */
class MessagingSuite extends WorkerChecks:

  private val redisImage = "redis:7-alpine"
  private val kafkaImage = "apache/kafka-native:3.9.1"
  private var running = Map.empty[String, (String, Int)]

  private def docker(arguments: String*): (Int, String) =
    val process = ProcessBuilder(("docker" +: arguments)*).redirectErrorStream(true).start()
    val output = String(process.getInputStream.readAllBytes(), UTF_8).trim
    (process.waitFor(), output)

  private lazy val images: String = Try(docker("image", "ls", "--format", "{{.Repository}}:{{.Tag}}")).toOption.collect { case (0, all) => all }.getOrElse("")

  /** The port of a server, which starts for the first test. `isReady` looks at its log. */
  private def portOf(image: String, inside: Int, isReady: String)(settings: Int => List[String]): Int =
    assume(images.linesIterator.contains(image), s"this test needs Docker with $image")
    running.getOrElse(image, {
      val port = Using.resource(ServerSocket(0, 1, InetAddress.getLoopbackAddress))(_.getLocalPort)
      val (status, id) = docker((List("run", "-d", "--rm", "--label", "jez-test", "-p", s"127.0.0.1:$port:$inside") ++ settings(port).flatMap(List("-e", _)) :+ image)*)
      assertEquals(status, 0, id)
      val container = id.linesIterator.toList.last
      running += image -> (container, port)
      val starts = (1 to 300).exists { _ =>
        val isThere = docker("logs", container)._2.contains(isReady)
        if !isThere then TimeUnit.MILLISECONDS.sleep(100)
        isThere
      }
      assert(starts, docker("logs", container)._2)
      (container, port)
    })._2

  override def afterAll(): Unit =
    running.values.foreach((container, _) => docker("kill", container))
    super.afterAll()

  private def redis: Int = portOf(redisImage, 6379, "Ready to accept connections")(_ => Nil)

  private def kafka: Int = portOf(kafkaImage, 9092, "Kafka Server started") { port =>
    List(
      "KAFKA_NODE_ID=1",
      "KAFKA_PROCESS_ROLES=broker,controller",
      "KAFKA_LISTENERS=PLAINTEXT://:9092,CONTROLLER://:9093",
      s"KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://127.0.0.1:$port",
      "KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER",
      "KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT",
      "KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093",
      "KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1",
      "KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1",
      "KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1",
      "KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0"
    )
  }

  private val builds = List((BuildMode.Development, Nil), (BuildMode.Release, List("-fsanitize=thread")), (BuildMode.Release, List("-fsanitize=address")))

  /** The package has no C, so its file can be a part of the program. */
  private def redisProgram(main: String): String = Files.readString(Path.of("packages/redis/src/redis.jez")) + "\n" + main

  test("pubsub: only a status of success is one") {
    val asked = java.util.concurrent.atomic.AtomicInteger()
    val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress(InetAddress.getLoopbackAddress, 0), 0)
    // The path starts with the status, and says whether there is a body.
    server.createContext("/", exchange =>
      asked.incrementAndGet()
      exchange.getRequestBody.readAllBytes()
      val List(status, body) = exchange.getRequestURI.getPath.split('/').toList.slice(1, 3): @unchecked
      val answer = if body != "json" then "" else if exchange.getRequestURI.getPath.endsWith("publish") then "{\"messageIds\":[\"7\"]}" else "{}"
      exchange.getResponseHeaders.add("Location", "/200/json/moved")
      exchange.sendResponseHeaders(status.toInt, if answer.isEmpty then -1 else answer.length)
      if answer.nonEmpty then exchange.getResponseBody.write(answer.getBytes(UTF_8))
      exchange.close()
    )
    server.start()
    try
      val source = Files.readString(Path.of("packages/pubsub/src/pubsub.jez")) +
        s"""
           |fn main(): Unit = for (path : List("200/json", "204/none", "302/json", "303/none", "307/json", "308/none", "404/json", "503/none")) {
           |  vl it = PubSub("p", endpoint = "http://127.0.0.1:${server.getAddress.getPort}/$$path")
           |  vl done = List(it.publish("t", Vector(Message())).isOk, it.pull("s").isOk, it.acknowledge("s", Vector("a")).isOk, it.modifyAckDeadline("s", Vector("a"), 5).isOk)
           |  print("$$path $${done.join(" ")}")
           |}""".stripMargin
      val expected = List("200/json true true true true", "204/none false false true true") ++ List("302/json", "303/none", "307/json", "308/none", "404/json", "503/none").map(_ + " false false false false")
      assertEquals(run(source, BuildMode.Development), Outcome(0, lines(expected), ""))
      assertEquals(asked.get, 32)
    finally server.stop(0)
  }

  test("redis: values, pipelines and errors") {
    val port = redis
    val source = redisProgram(
      s"""fn main(): Result[Unit, Error] = {
        |  vl db = Redis.open(port = $port)?
        |  vl big = (0 until 3000000).toVector.map(i => (i % 251).toByte)
        |  vl w = Stopwatch()
        |  db.set("big", big)?
        |  print(db.get("big")? == Some(big))
        |  print(w.elapsed < 5.seconds)
        |  db.set("empty", Vector[Byte]())?
        |  print("$${db.get("empty")} $${db.get("nothing")}")
        |  vl many = db.pipeline((1 to 100000).toVector.map(i => Vector("INCR".toBytes, "n".toBytes)))?
        |  print("$${many.size} $${many.last}")
        |  print(db.command(Vector("INCR".toBytes, "big".toBytes)))
        |  print(db.command(Vector("EVAL".toBytes, "return {1,{2,'x',{}},false}".toBytes, "0".toBytes)))
        |  print(db.command(Vector[Bytes]()))
        |  print(db.pipeline(Vector[Vector[Bytes]]()))
        |  vl _ = db.command(Vector("DEL".toBytes, "n".toBytes))?
        |  db.close()
        |  print(db.get("a"))
        |  Ok(())
        |}
        |""".stripMargin
    )
    for (mode, options) <- builds; outcome <- runWith(source, mode, List(4), options) do
      assertEquals(
        outcome.output.linesIterator.toList,
        List(
          "true",
          "true",
          "Ok(Some(Vector())) Ok(None)",
          "100000 Number(100000)",
          "Err(RedisError(ERR value is not an integer or out of range))",
          "Ok(Items(Vector(Number(1), Items(Vector(Number(2), Bulk(Vector(120)), Items(Vector()))), Missing)))",
          "Err(RedisError(empty command))",
          "Ok(Vector())",
          "Err(RedisError(the connection is closed))"
        ),
        s"$mode $options ${outcome.errors}"
      )
  }

  private val libraries = List("/opt/homebrew/opt/librdkafka/lib/librdkafka.dylib", "/usr/local/opt/librdkafka/lib/librdkafka.dylib", "/usr/lib/x86_64-linux-gnu/librdkafka.so.1", "/usr/lib/aarch64-linux-gnu/librdkafka.so.1")

  private def checkKafka(source: Int => String)(output: String*)(using munit.Location): Unit =
    val library = sys.env.get("JEZ_LIBRDKAFKA").orElse(libraries.find(file => Files.exists(Path.of(file))))
    assume(library.isDefined, "this test needs librdkafka")
    val code = source(kafka)
    // The library writes notes to the errors.
    // On Linux, librdkafka starts its threads with `thrd_create`. ThreadSanitizer doesn't know that, and crashes in the first one.
    val possible = if Platform.isMac then builds else builds.filter(!_._2.contains("-fsanitize=thread"))
    for (mode, options) <- possible; outcome <- runWith(code, mode, List(1, 4), options, environments = List(Map("JEZ_LIBRDKAFKA" -> library.get))) do
      assertEquals((outcome.status, outcome.output.linesIterator.toList), (0, output.toList), s"$mode $options ${outcome.errors}")

  test("kafka: work that is cancelled loses no messages") {
    checkKafka(port =>
      s"""import kafka.*
        |import jez.time.*
        |fn main(): Result[Unit, Error] = {
        |  vl topic = "t$${Instant.now().toString.replace(":", "-").replace("+", "")}"
        |  vl p = Kafka.producer("127.0.0.1:$port")?
        |  for (i : 0 until 300) p.send(topic, "m$$i".toBytes)?
        |  p.send(topic, Vector[Byte](), "empty".toBytes)?
        |  // Cancelled sends, and closing right after one
        |  for (i : 1 to 30) { vl _ = within((i * 50).microseconds) { p.send("$$topic-x", "x$$i".toBytes) } }
        |  p.close()?
        |  print(p.send(topic, "late".toBytes).isErr)
        |  // Polls that end at any time lose nothing.
        |  vl c = Kafka.consumer("127.0.0.1:$port", "g$$topic", topic, earliest = true)?
        |  print(c.commit())
        |  mt next = 0
        |  mt cut = 0
        |  while (next < 300) {
        |    vl r = within((next % 40 * 25 + 5).microseconds) { c.poll(2000) }
        |    r match {
        |      case Err(_) => cut += 1
        |      case Ok(None) => ()
        |      case Ok(Some(m)) =>
        |        if (m.data.toText?.toString != "m$$next") print("wrong: $${m.data.toText} for $$next")
        |        next += 1
        |        c.commit()?
        |    }
        |  }
        |  print("cut $${cut > 0}")
        |  print(c.poll(5000)?.map(m => "$${m.data.size} $${m.key.toText} $${m.tombstone}"))
        |  print(c.poll(10))
        |  vl long = within(20.milliseconds) { c.commit()?; c.poll(3000) }
        |  print(long.isErr)
        |  vl w = Stopwatch()
        |  c.close()?
        |  print(w.elapsed < 5.seconds)
        |  Ok(())
        |}
        |""".stripMargin
    )("true", "Err(KafkaError(no message to commit))", "cut true", "Some(0 Ok(empty) false)", "Err(KafkaError(commit the previous message before polling again))", "true", "true")
  }

  test("kafka: other work goes on while a call waits") {
    checkKafka(port =>
      s"""import kafka.*
        |import jez.time.*
        |fn main(): Result[Unit, Error] = {
        |  vl c = Kafka.consumer("127.0.0.1:$port", "waits", "quiet")?
        |  while (c.poll(100).isErr) sleep(100.milliseconds)
        |  vl watch = Stopwatch()
        |  print(within(200.milliseconds) { Ok(c.poll(3000)) }.isErr && watch.elapsed < 1.seconds)
        |  vl polls = Future { c.poll(1500) }
        |  vl ticks = Future {
        |    mt worst = Duration.zero
        |    for (i : 1 to 20) { vl t = Stopwatch(); sleep(10.milliseconds); if (t.elapsed > worst) worst = t.elapsed }
        |    worst
        |  }
        |  print(ticks.await() < 500.milliseconds)
        |  print(polls.await())
        |  c.close()?
        |  print(c.close())
        |  Ok(())
        |}
        |""".stripMargin
    )("true", "true", "Ok(None)", "Err(KafkaError(the Kafka client is closed))")
  }
