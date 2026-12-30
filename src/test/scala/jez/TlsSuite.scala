package jez

import java.net.{InetAddress, ServerSocket, Socket, SocketException}
import java.nio.charset.StandardCharsets.ISO_8859_1
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

import scala.util.Using

import jez.lower.BuildMode

/** Connections with TLS, and https. The certificates are made here, by the `keytool` of Java. */
class TlsSuite extends WorkerChecks, Certificates:

  private lazy val talk = program(withServer("good")(
    s"""|show(c.get("/hello"))
        |vl large = long(3000000)
        |print(c.get("/long?size=3000000").map(r => r.text.toOption == Some(large)))
        |print(c.send(Request("POST", "/same", Headers(), large.toBytes)).map(r => r.text.toOption == Some(large)))
        |show(Client("https://127.0.0.1:$$port", trust = Some(trust)).get("/hello"))
        |vl all = (1 to 8).toVector.map(i => Future { (1 to 20).toVector.map(n => c.get("/long?size=$${i * n * 100}").map(r => r.body.size) == Ok(i * n * 100)) })
        |print(all.map(f => f.await().filter(ok => ok).size))""".stripMargin
  ))
  private val talked = List("200 hi", "Ok(true)", "Ok(true)", "200 hi", "Vector(20, 20, 20, 20, 20, 20, 20, 20)")

  test("a client and a server with https")(check(talk, talked*))

  test("https has no races") {
    for outcome <- runWith(talk, BuildMode.Release, List(4), List("-fsanitize=thread")) do assertEquals(outcome, Outcome(0, talked.map(_ + "\n").mkString, ""))
  }

  test("both directions of a connection at once") {
    val source = program(
      s"""|vl listener = Listener.open(0)?
          |vl certificate = ${certificate("good")}
          |vl server = Future { listener.serve(plain => { vl _ = plain.secureAs(certificate).map(c => echo(c)) }) }
          |vl c = Connection.openSecure("localhost", listener.address.port, trust = Some($trust))?
          |vl text = long(5000000)
          |vl sent = Future { c.write(text).isOk && c.finish().isOk }
          |mt parts = Vector[Bytes]()
          |mt goesOn = true
          |while (goesOn) c.readBytes() match {
          |  case Ok(Some(bytes)) => parts = parts.append(bytes)
          |  case other           => { print(other); goesOn = false }
          |}
          |print(sent.await())
          |print(parts.map(p => p.toText.getOrElse("?")).join("") == text)
          |print(c.write("x").isOk)
          |print(c.secure("localhost").isOk)
          |c.close()
          |print(c.readBytes())
          |listener.close()""".stripMargin,
      """|fn echo(c: Connection): Unit = {
         |  mt goesOn = true
         |  while (goesOn) c.readBytes() match {
         |    case Ok(Some(bytes)) => goesOn = c.writeBytes(bytes).isOk
         |    case _               => { vl _ = c.finish(); goesOn = false }
         |  }
         |}""".stripMargin
    )
    check(source, "Ok(None)", "true", "true", "false", "false", "Err(NetError(Closed, it is closed))")
  }

  test("a client accepts only the right certificate") {
    for (name, reason) <- List("old" -> "certificate has expired", "other" -> "hostname mismatch", "foreign" -> "self-signed certificate") do
      check(program(withServer(name)("""show(c.get("/hello").mapErr(e => HttpError(0, e.message.split("$port").join("PORT"))))""")), s"can't connect to localhost:PORT: the certificate can't be trusted: $reason")
    val source = program(withServer("good")(
      """|show(Client("https://localhost:$port").get("/hello").mapErr(e => HttpError(0, e.message.split("$port").join("PORT"))))
         |print(Connection.openSecure("127.0.0.1", port, trust = Some(trust)).isOk)
         |print(Connection.open("127.0.0.1", port)?.secure("example.com", Some(trust)).mapErr(e => e.problem).map(x => 1))
         |print(Connection.open("127.0.0.1", port)?.secure("", Some(trust)).isOk)""".stripMargin
    ))
    check(source, "can't connect to localhost:PORT: the certificate can't be trusted: unable to get local issuer certificate", "true", "Err(Untrusted)", "false")
  }

  test("a server can get a new certificate") {
    val body = s"""|show(c.get("/hello"))
                   |server.renew(${certificate("foreign")})
                   |show(c.get("/hello"))
                   |print(Client("https://localhost:$$port", trust = Some(trust)).get("/hello").isOk)
                   |print(Client("https://localhost:$$port", trust = Some(Trust.read("${Platform.written(folder)}/foreign.pem")?)).get("/hello").isOk)""".stripMargin
    check(program(withServer("good")(body)), "200 hi", "200 hi", "false", "true")
  }

  test("wrong files for certificates") {
    val body = s"""|fn say[T](r: Result[T, NetError]): Unit = print(r.mapErr(e => e.message.split("${Platform.written(folder)}/").join("")).map(x => 1))
                   |say(Certificate.read("${Platform.written(folder)}/good.pem", "${Platform.written(folder)}/old.key"))
                   |say(Certificate.read("${Platform.written(folder)}/no.pem", "${Platform.written(folder)}/old.key"))
                   |say(Certificate.read("${Platform.written(folder)}/good.key", "${Platform.written(folder)}/good.key"))
                   |say(Trust.read("${Platform.written(folder)}/good.key"))""".stripMargin
    for mode <- BuildMode.values; outcome <- runWith(program(body), mode, List(1)) do
      assertEquals((outcome.status, outcome.errors), (0, ""))
      val lines = outcome.output.linesIterator.toList
      assertEquals(lines(0), "Err(can't use the certificate in good.pem with the key in old.key: OpenSSL says 'key values mismatch')")
      assertEquals(lines(1), "Err(can't read no.pem: No such file or directory)")
      assert(lines(2).startsWith("Err(can't use the certificate in good.key with the key in good.key: OpenSSL says "), lines(2))
      assert(lines(3).startsWith("Err(can't use the certificates in good.key: OpenSSL says "), lines(3))
  }

  /** Answers each connection with a function, which gets the socket before TLS. */
  private def withJava(answers: (Socket => Unit)*)(use: Int => Unit): Unit =
    Using.resource(ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) { listener =>
      val thread = Thread(() => for answer <- answers do Using.resource(listener.accept()) { socket => socket.setSoTimeout(5000); answer(socket) })
      thread.setDaemon(true)
      thread.start()
      use(listener.getLocalPort)
      thread.join(10000)
    }

  private def secured(plain: Socket, version: String): SSLSocket =
    val socket = peer.getSocketFactory.createSocket(plain, "localhost", plain.getPort, false).asInstanceOf[SSLSocket]
    socket.setUseClientMode(false)
    socket.setEnabledProtocols(Array(version))
    val text = StringBuilder()
    while !text.endsWith("\r\n\r\n") do text += socket.getInputStream.read().toChar
    socket

  private def send(socket: Socket, text: String): Unit =
    socket.getOutputStream.write(text.getBytes(ISO_8859_1))
    socket.getOutputStream.flush()

  test("a client with servers in Java") {
    val untilEnd = "HTTP/1.1 200 OK\r\n\r\nall of it"
    for mode <- BuildMode.values do
      withJava(
        plain => { val s = secured(plain, "TLSv1.3"); send(s, untilEnd); s.close() },
        plain => { val s = secured(plain, "TLSv1.2"); send(s, untilEnd); s.close() },
        plain => send(secured(plain, "TLSv1.3"), untilEnd), // Someone could have cut off the rest.
        plain => { val s = secured(plain, "TLSv1.3"); send(s, "HTTP/1.1 302 Found\r\nLocation: http://localhost/\r\nContent-Length: 0\r\n\r\n"); s.close() },
        plain => send(plain, "HTTP/1.1 400 Bad Request\r\n\r\n"),
        _ => (),
        _ => Thread.sleep(700)
      ) { port =>
        val source = program(
          s"""|vl c = Client("https://localhost:$port", trust = Some($trust))
              |for (_ : 1 to 6) show(c.get("/").mapErr(e => HttpError(0, e.message.split(":$port").join(""))))
              |print(Connection.openSecure("localhost", $port, 300.milliseconds).mapErr(e => e.problem).map(x => 1))""".stripMargin
        )
        val outcome = run(source, mode)
        assertEquals((outcome.status, outcome.errors), (0, ""))
        val lines = outcome.output.linesIterator.toList
        assertEquals(lines.take(4), List("200 all of it", "200 all of it", "the connection ended without a word", "302 "))
        // Windows forgets what has arrived when the other side then breaks the connection off.
        assert(lines(4).startsWith(s"can't connect to localhost: ${if Platform.isWindows then "" else "OpenSSL says "}"), lines(4))
        assert(lines(5).startsWith("can't connect to localhost: "), lines(5))
        assertEquals(lines.drop(6), List("Err(TimedOut)"))
      }
  }

  test("a server with clients in Java") {
    inFolder { place =>
      val source =
        s"""|import jez.http.*
            |import jez.net.*
            |import jez.time.*
            |fn main(): Result[Unit, Error] = {
            |  vl server = Server(port = 0, certificate = Some(${certificate("good")}), limits = HttpLimits(headTime = 500.milliseconds))
            |  server.post("/size") { r => Response.ofText("$${r.body.size}") }
            |  print(server.open()?.port)
            |  server.run()?
            |  Ok(())
            |}
            |""".stripMargin
      val executable = place.resolve("program")
      Compiler().compile("test.jez", source, BuildMode.Release, executable, Packages.none).left.foreach(problems => fail(problems))
      val process = ProcessBuilder(executable.toString).start()
      try
        val port = process.inputReader.readLine().toInt
        def ask(version: String): String = Using.resource(peer.getSocketFactory.createSocket("localhost", port).asInstanceOf[SSLSocket]) { socket =>
          socket.setSoTimeout(5000)
          socket.setEnabledProtocols(Array(version))
          send(socket, s"POST /size HTTP/1.1\r\nHost: a\r\nConnection: close\r\nContent-Length: 100000\r\n\r\n${"x" * 100000}")
          String(socket.getInputStream.readAllBytes(), ISO_8859_1)
        }
        for version <- List("TLSv1.3", "TLSv1.2") do
          val answer = ask(version)
          assert(answer.startsWith("HTTP/1.1 200 OK") && answer.endsWith("\r\n\r\n100000"), answer)
        // Whoever says nothing, or something else, loses the connection, and the server goes on.
        for text <- List("", "GET / HTTP/1.1\r\n\r\n") do
          Using.resource(Socket("localhost", port)) { socket =>
            socket.setSoTimeout(5000)
            send(socket, text)
            val answer = try socket.getInputStream.readAllBytes().length catch case _: SocketException => 0
            assert(answer < 100, answer.toString)
          }
        assert(ask("TLSv1.3").endsWith("100000"))
        assert(process.isAlive)
      finally
        process.destroy()
        process.waitFor(5, TimeUnit.SECONDS): Unit
    }
  }

  test("a name for something that closes itself, out of a tuple") {
    val source = """|import jez.net.*
                    |record Both(count: Int, listener: Listener+)
                    |fn work(all: Vector[Both]): Unit = {
                    |  vl (n, first) = all.map(b => (b.count, b.listener))[0]
                    |  vl isReady = n <= 2 && (first match {
                    |    case Some(l) => l.address.port > 0
                    |    case None    => false
                    |  })
                    |  if (!isReady) print("no") else print(first.isEmpty)
                    |}
                    |fn main(): Result[Unit, Error] = {
                    |  vl l = Listener.open(0)?
                    |  work(Vector(Both(1, Some(l))))
                    |  work(Vector(Both(3, Some(l))))
                    |  work(Vector(Both(1, None)))
                    |  Ok(())
                    |}
                    |""".stripMargin
    check(source, "false", "no", "no")
  }
