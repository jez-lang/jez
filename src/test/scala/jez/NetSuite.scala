package jez

import java.net.{InetAddress, ServerSocket}

import jez.lower.BuildMode

/** Connections over TCP, with programs that talk to themselves and with one that talks to Java. */
class NetSuite extends WorkerChecks:

  private val echo =
    """|fn answer(connection: Connection): Unit = {
       |  mt goesOn = true
       |  while (goesOn) connection.readBytes() match {
       |    case Ok(Some(bytes)) => goesOn = connection.writeBytes(bytes).isOk
       |    case _               => goesOn = false
       |  }
       |}
       |// A text of one character.
       |fn long(text: String, size: Int): String = {
       |  mt result = text
       |  while (result.size * 2 <= size) result = "$result$result"
       |  "$result${result.take(size - result.size)}"
       |}
       |""".stripMargin

  private def program(body: String, more: String = ""): String =
    s"""|import jez.net.*
        |import jez.time.*
        |$echo$more
        |fn main(): Result[Unit, Error] = {
        |  vl listener = Listener.open(0)?
        |  vl port = listener.address.port
        |${body.linesIterator.map("  " + _).mkString("\n")}
        |  Ok(())
        |}
        |""".stripMargin

  private def check(name: String, source: String, output: String): Unit =
    test(name) {
      for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 2, 8)) do assertEquals(outcome, Outcome(0, output, ""), mode.toString)
    }
    test(s"$name has no races") {
      for outcome <- runWith(source, BuildMode.Release, List(1, 8), List("-fsanitize=thread")) do assertEquals(outcome, Outcome(0, output, ""))
    }

  private val talk = program(
    """|vl server = Future { listener.serve(answer) }
       |vl c = Connection.open("localhost", port)?
       |c.write("héllo")?
       |print(c.readBytes()?.map(b => b.toText))
       |c.write("")?
       |print(c.remote.port == port && c.local.port != port)
       |print(c.remote.host)
       |c.finish()?
       |print(c.readBytes()?)
       |c.close()
       |print(c.readBytes())
       |print(c.write("x"))
       |listener.close()
       |server.await()
       |print(listener.accept().isErr)""".stripMargin
  )

  check("a server and a client talk to each other", talk, """|Some(Ok(héllo))
       |true
       |127.0.0.1
       |None
       |Err(NetError(Closed, it is closed))
       |Err(NetError(Closed, it is closed))
       |true
       |""".stripMargin)

  check("much data goes both ways at once, in parts", program(
    """|vl server = Future { listener.serve(answer) }
       |vl clients = (1 to 4).map(n => Future { send(port, n) })
       |for (c : clients) print(c.await())
       |listener.close()
       |server.await()""".stripMargin,
    """|fn send(port: Int, n: Int): Result[Int, NetError] = {
       |  vl c = Connection.open("127.0.0.1", port)?
       |  // The connection was opened here, but two others use it.
       |  vl text = long("$n", 3000000)
       |  vl writer = Future {
       |    vl result = c.write(text)
       |    vl _ = c.finish()
       |    result
       |  }
       |  vl reader = Future {
       |    mt size = 0
       |    mt isRight = true
       |    mt goesOn = true
       |    while (goesOn) c.readBytes() match {
       |      case Ok(Some(bytes)) =>
       |        size += bytes.size
       |        if (bytes.exists(b => b.toInt != 48 + n)) isRight = false
       |      case _ => goesOn = false
       |    }
       |    if (isRight) size else -1
       |  }
       |  writer.await()?
       |  Ok(reader.await())
       |}
       |""".stripMargin), "Ok(3000000)\n" * 4)

  check("errors say what is wrong", program(
    """|print(Listener.open(port).mapErr(e => e.problem).isErr)
       |Listener.open(port) match {
       |  case Err(e) => print(e.problem)
       |  case Ok(_)  => print("both")
       |}
       |vl c = Connection.open("127.0.0.1", port, timeout = 50.milliseconds)?
       |vl start = Stopwatch()
       |print(c.readBytes())
       |print(start.elapsed >= 50.milliseconds)
       |// Nobody reads this.
       |print(c.write(long("x", 30000000)))
       |listener.close()
       |Connection.open("127.0.0.1", port) match {
       |  case Err(e) => print(e.problem)
       |  case Ok(_)  => print("still open")
       |}
       |print(Connection.open("", 80))""".stripMargin), """|true
       |InUse
       |Err(NetError(TimedOut, nothing happened within PT0.05S))
       |true
       |Err(NetError(TimedOut, nothing happened within PT0.05S))
       |Refused
       |Err(NetError(UnknownHost, can't connect to :80: there is no such host))
       |""".stripMargin)

  check("cancelling ends what waits, and closes the connection", program(
    """|vl waits = Future { listener.accept() }
       |sleep(20.milliseconds)
       |waits.cancel()
       |vl c = Connection.open("127.0.0.1", port)?
       |vl server = Future {
       |  vl other = listener.accept()
       |  other.map(o => o.readBytes())
       |}
       |c.write("a")?
       |print(server.await().isOk)
       |vl second = Connection.open("127.0.0.1", port)?
       |vl accepted = Channel[Int](1)
       |vl reader = Future {
       |  vl other = listener.accept()
       |  accepted.send(1)
       |  other.map(o => o.readBytes())
       |}
       |accepted.receive()
       |sleep(20.milliseconds)
       |reader.cancel()
       |print(second.readBytes())""".stripMargin), "true\nOk(None)\n")

  check("closing ends what waits in other Futures", program(
    """|vl c = Connection.open("127.0.0.1", port)?
       |vl other = listener.accept()?
       |vl readers = (1 to 3).map(_ => Future { c.readBytes() })
       |vl acceptors = (1 to 3).map(_ => Future { listener.accept().isErr })
       |sleep(20.milliseconds)
       |c.close()
       |for (r : readers) print(r.await())
       |listener.close()
       |for (a : acceptors) print(a.await())
       |print(other.readBytes())""".stripMargin), "Err(NetError(Closed, it is closed))\n" * 3 + "true\n" * 3 + "Ok(None)\n")

  check("each of several that wait gets something", program(
    """|vl taken = (1 to 4).map(_ => Future { listener.accept() })
       |sleep(20.milliseconds)
       |vl clients = (1 to 4).map(n => Future {
       |  vl c = Connection.open("127.0.0.1", port)
       |  c.map(o => o.readBytes().map(b => b.map(x => x.toText)))
       |})
       |vl servers = taken.map(f => f.await())
       |for (s : servers) s match {
       |  case Ok(connection) => connection.write("hi")?
       |  case Err(e)         => print(e)
       |}
       |for (c : clients) print(c.await())""".stripMargin), "Ok(Ok(Some(Ok(hi))))\n" * 4)

  check("many connections at the same time", program(
    """|vl server = Future { listener.serve(answer) }
       |vl clients = (1 to 100).map(n => Future { ask(port, n) })
       |mt right = 0
       |for (c : clients) if (c.await().contains("n$right")) right += 1
       |print(right)""".stripMargin,
    """|fn ask(port: Int, n: Int): String+ = Connection.open("127.0.0.1", port) match {
       |  case Err(_) => None
       |  case Ok(c) =>
       |    vl _ = c.write("n${n - 1}")
       |    sleep(100.milliseconds)
       |    c.readBytes() match {
       |      case Ok(Some(bytes)) => bytes.toText.toOption
       |      case _               => None
       |    }
       |}
       |""".stripMargin), "100\n")

  test("main can end while others still wait") {
    val source = program("vl server = Future { listener.serve(answer) }\nvl c = Connection.open(\"127.0.0.1\", port)?\nvl r = Future { c.readBytes() }\nsleep(10.milliseconds)")
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 8)) do assertEquals(outcome, Outcome(0, "", ""))
  }

  test("nothing leaks, wherever the work is cancelled") {
    val source = program(
      """|vl server = Future { listener.serve(answer) }
         |vl clients = (1 to 3).map(n => Future {
         |  vl c = Connection.open("localhost", port, 5.seconds)
         |  c.map(o => {
         |    vl reader = Future { o.readBytes().map(b => b.map(x => x.toText)) }
         |    vl _ = o.write("text $n")
         |    vl first = reader.await()
         |    "$first ${o.write(long("x", 400000)).isOk} ${o.readBytes().isOk} ${Connection.open("127.0.0.1", port).isOk}"
         |  })
         |})
         |sleep(20.milliseconds)""".stripMargin)
    val outcomes = runWith(source, BuildMode.Development, List(1, 4), environments = (0 to 80).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    assertEquals(outcomes.distinct, List(Outcome(0, "", "")))
  }

  // Programs run one after another in the same folder, so each has to clean up.
  check(
    "sockets with a path",
    s"""|import jez.io.*
        |import jez.net.*
        |$echo
        |fn main(): Result[Unit, Error] = {
        |  print(Connection.openLocal("s.sock").mapErr(e => e.problem).isOk)
        |  vl listener = Listener.openLocal("s.sock")?
        |  print(listener.address)
        |  vl server = Future { listener.serve(answer) }
        |  vl answers = (1 to 20).map(i => Future {
        |    Connection.openLocal("s.sock").flatMap(c => {
        |      vl text = long("$$i,", 100000)
        |      vl writing = Future { c.write(text).isOk }
        |      mt size = 0
        |      while (size < text.size) size += c.readBytes().getOrElse(None).map(b => b.size).getOrElse(text.size + 1)
        |      print(if (size == text.size && writing.await()) "right" else "wrong")
        |      Ok(())
        |    }).isOk
        |  })
        |  print(answers.map(a => a.await()).count(a => a))
        |  print(Listener.openLocal("s.sock").mapErr(e => "$${e.problem} $${e.message}"))
        |  listener.close()
        |  server.await()
        |  print(File("s.sock").exists)
        |  File("plain").write("x")?
        |  print(Listener.openLocal("plain").mapErr(e => e.problem))
        |  print(File("plain").read()?)
        |  File("plain").delete()?
        |  print(Listener.openLocal(long("a", 300)).isOk)
        |  Ok(())
        |}
        |""".stripMargin,
    "false\n./s.sock\n" + "right\n" * 20 + "20\nErr(InUse can't listen at s.sock: Address already in use)\nfalse\nErr(InUse)\nx\nfalse\n"
  )

  test("a socket that a stopped program has left") {
    val source = "import jez.net.*\nfn main(): Result[Unit, Error] = {\n  vl listener = Listener.openLocal(\"left.sock\")?\n  print(listener.address)\n  print(List[Int]()[0])\n  Ok(())\n}"
    for outcome <- runWith(source, BuildMode.Release, List(1, 1, 1)) do assertEquals(outcome.output, "./left.sock\n")
  }

  test("a program without Futures can use the network too") {
    val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    val thread = Thread(() =>
      for _ <- 1 to 2 do
        val socket = server.accept()
        val line = socket.getInputStream.readNBytes(3)
        socket.getOutputStream.write(line.reverse)
        socket.close()
    )
    thread.start()
    val source =
      s"""|import jez.net.*
          |import jez.time.*
          |
          |fn main(): Result[Unit, Error] = {
          |  vl c = Connection.open("localhost", ${server.getLocalPort})?
          |  print(c.within(20.milliseconds).readBytes())
          |  c.write("abc")?
          |  print(c.readBytes(2)?.map(b => b.toText))
          |  print(c.readBytes()?.map(b => b.toText))
          |  print(c.readBytes()?)
          |  Ok(())
          |}
          |""".stripMargin
    val expected = "Err(NetError(TimedOut, nothing happened within PT0.02S))\nSome(Ok(cb))\nSome(Ok(a))\nNone\n"
    try for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, expected, ""))
    finally server.close()
  }

  private def problemsOf(source: String): String =
    inFolder(folder => Compiler().compile("test.jez", source, BuildMode.Development, folder.resolve("program"), Packages.none).left.getOrElse(""))

  test("what several connections use can't change") {
    val counting = program("mt count = 0\nvl seen = MtVector[Int]()\nlistener.serve(c => seen.add(1))")
    assert(problemsOf(counting).contains("can't use 'seen'"), problemsOf(counting))
    val locked = program("vl all = Shared(MtVector[Int]())\nall.use(a => listener.accept().isOk)")
    assert(problemsOf(locked).contains("can't wait"), problemsOf(locked))
  }
