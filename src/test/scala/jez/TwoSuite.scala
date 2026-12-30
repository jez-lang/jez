package jez

import java.io.DataInputStream
import java.net.{InetAddress, ServerSocket, Socket, URI}
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.net.http.HttpClient.Version
import java.nio.charset.StandardCharsets.ISO_8859_1
import java.util.concurrent.{CompletableFuture, TimeUnit}
import javax.net.ssl.SSLSocket

import scala.annotation.tailrec
import scala.util.{Try, Using}

import jez.lower.BuildMode

/** HTTP/2, between programs in jez, with Java, and with wrong frames. */
class TwoSuite extends WorkerChecks, Certificates:

  private lazy val talk = program(
    withServer(
      "good",
      s"""|server.get("/slow") { (ms: Int) => { sleep(ms.milliseconds); "done" } }
          |server.get("/parts") { r => Response.inParts("text/plain") { out => for (i : 1 to 50) out.send(long(i * 1000)) } }
          |server.get("/version") { r => Response.ofText("$${r.headers.contains("Connection")} $${r.headers.contains("Host")} $${r.headers.get("Cookie").getOrElse("?")}") }""".stripMargin
    )(
      s"""|show(c.send(Request("GET", "/version", Headers("Cookie" -> "a=1", "Connection" -> "close"), "".toBytes)))
          |vl large = long(3000000)
          |print(c.send(Request("POST", "/same", Headers(), large.toBytes)).map(r => r.text.toOption == Some(large)))
          |print(c.get("/parts").map(r => r.body.size))
          |show(c.send(Request("HEAD", "/hello", Headers(), "".toBytes)))
          |show(c.get("/none"))
          |vl all = (1 to 150).toVector.map(i => Future { c.get("/slow?ms=100").map(r => r.status) == Ok(200) && c.get("/long?size=$${i * 500}").map(r => r.body.size) == Ok(i * 500) })
          |print(all.map(f => f.await()).filter(ok => ok).size)
          |vl short = Client("https://localhost:$$port", trust = Some(trust), timeout = 300.milliseconds)
          |show(short.get("/slow?ms=5000"))
          |show(short.get("/hello"))""".stripMargin
    )
  )
  private val talked = List("200 false true a=1", "Ok(true)", "Ok(1275000)", "200 ", "GET /none: 404 Not Found", "150", "the answer took too long", "200 hi")

  private def withoutPort(outcome: Outcome): Outcome = outcome.copy(output = outcome.output.replaceAll("localhost:\\d+", "localhost"))

  test("a client and a server in jez") {
    for mode <- BuildMode.values; outcome <- runWith(talk, mode, List(1, 4)) do assertEquals(withoutPort(outcome), Outcome(0, talked.map(_ + "\n").mkString, ""), mode.toString)
  }

  test("no races") {
    for outcome <- runWith(talk, BuildMode.Release, List(4), List("-fsanitize=thread")) do assertEquals(withoutPort(outcome), Outcome(0, talked.map(_ + "\n").mkString, ""))
  }

  /** Runs a server, and gives its process and its port to `work`. */
  private def withProgram(certificate: Option[String])(work: (Process, Int) => Unit): Unit = inFolder { place =>
    val source = program(
      s"""|vl server = Server(port = 0, certificate = ${certificate.fold("None")(c => s"Some($c)")}, limits = HttpLimits(headTime = 1.seconds, bodySize = 200000L))
          |server.get("/") { () => "hello" }
          |server.get("/long") { (size: Int) => long(size) }
          |server.get("/slow") { (ms: Int) => { sleep(ms.milliseconds); "done" } }
          |server.get("/sum") { () => Response.inParts("text/plain", out => out.send("hello"), trailers = Some(Headers("sum" -> "5"))) }
          |server.get("/nothing") { () => Response.inParts("text/plain", out => (), trailers = Some(Headers("sum" -> "0"))) }
          |server.post("/size") { r => Response.ofText("$${r.body.size}") }
          |server.get("/headers") { r => Response.ofText("$${r.headers.get("a")} $${r.headers.get("Cookie")}") }
          |print(server.open()?.port)
          |server.run(Some(5.seconds))?""".stripMargin
    )
    val executable = place.resolve("program")
    Compiler().compile("test.jez", source, BuildMode.Release, executable, Packages.none).left.foreach(problems => fail(problems))
    val process = ProcessBuilder(executable.toString).start()
    try
      work(process, process.inputReader.readLine().toInt)
      assert(process.isAlive || process.exitValue == 0)
    finally
      process.destroyForcibly()
      process.waitFor(5, TimeUnit.SECONDS): Unit
  }

  test("a server with Java's client") {
    withProgram(Some(certificate("good"))) { (_, port) =>
      for version <- List(Version.HTTP_2, Version.HTTP_1_1) do
        Using.resource(HttpClient.newBuilder().sslContext(peer).version(version).build()) { client =>
          def ask(path: String, change: HttpRequest.Builder => HttpRequest.Builder = identity): CompletableFuture[HttpResponse[String]] =
            client.sendAsync(change(HttpRequest.newBuilder(URI(s"https://localhost:$port$path"))).build(), HttpResponse.BodyHandlers.ofString())
          val first = ask("/").join()
          assertEquals((first.version, first.statusCode, first.body), (version, 200, "hello"))
          val large = "x" * 150000
          val all = (1 to 90).toList.map { i =>
            if i % 3 == 0 then ask("/size", _.POST(HttpRequest.BodyPublishers.ofString(large))) -> "150000"
            else if i % 3 == 1 then ask("/headers", _.header("a", s"$i").header("Cookie", "b=1")) -> s"Some($i) Some(b=1)"
            else ask(s"/long?size=${i * 1000}") -> ("0123456789" * (i * 100))
          }
          for (answer, expected) <- all do assertEquals(answer.join().body, expected)
          assertEquals(ask("/none").join().statusCode, 404)
          assertEquals(ask("/size", _.POST(HttpRequest.BodyPublishers.ofString("x" * 200001))).handle((r, e) => if e == null then r.statusCode else 413).join(), 413)
          assertEquals(ask("/").join().body, "hello")
        }
    }
  }

  // Frames, one by one

  private val start = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".getBytes(ISO_8859_1)

  private def bytes(numbers: Int*): Array[Byte] = numbers.map(_.toByte).toArray
  private def number(value: Int): Array[Byte] = bytes(value >>> 24, value >>> 16, value >>> 8, value)
  private def frame(kind: Int, flags: Int, stream: Int, content: Array[Byte] = Array.empty): Array[Byte] =
    number(content.length).drop(1) ++ bytes(kind, flags) ++ number(stream) ++ content
  private def header(name: String, value: String): Array[Byte] =
    bytes(0, name.length) ++ name.getBytes(ISO_8859_1) ++ bytes(value.length) ++ value.getBytes(ISO_8859_1)

  private val settings = frame(4, 0, 0)
  private val authority = header(":authority", "a")
  private def get(path: String): Array[Byte] = bytes(0x82, 0x86) ++ header(":path", path) ++ authority
  private val home = bytes(0x82, 0x86, 0x84) ++ authority
  private val post = bytes(0x83, 0x86) ++ header(":path", "/size") ++ authority

  /** Reads frames until `isLast`, or the end, and writes them down, without those that are always there. */
  private def read(in: DataInputStream, isLast: String => Boolean): List[String] =
    def next(): Option[String] = Try {
      val size = in.readUnsignedByte() << 16 | in.readUnsignedShort()
      val (kind, flags, stream) = (in.readUnsignedByte(), in.readUnsignedByte(), in.readInt())
      val content = in.readNBytes(size)
      def at(place: Int): Int = java.nio.ByteBuffer.wrap(content).getInt(place)
      kind match
        case 0 => s"data $stream ${String(content, ISO_8859_1).trim.take(40)}${if (flags & 1) == 1 then " end" else ""}"
        case 1 if (flags & 1) == 1 && content(0) == 0 && content(1) == 3 => s"trailer $stream ${String(content.drop(6), ISO_8859_1)} end"
        case 1 =>
          val status = content(0) match
            case -120 => "200"
            case -116 => "400"
            case -115 => "404"
            case _    => String(content.slice(3, 6), ISO_8859_1)
          s"head $stream${if status == "200" || status == "400" || status == "404" then s" $status" else ""}"
        case 3 => s"reset $stream ${at(0)}"
        case 6 => s"ping $flags"
        case 7 => s"end ${at(0)} ${at(4)}"
        case _ => ""
    }.toOption
    val lines = List.newBuilder[String]
    @tailrec def go(): Unit = next() match
      case None => ()
      case Some(line) =>
        if line != "" then lines += line
        if line == "" || !isLast(line) then go()
    go()
    lines.result()

  test("right and wrong frames") {
    val zeros = new Array[Byte](8)
    val expected = List(
      ("a request", frame(1, 5, 1, home), "head 1 200, data 1 hello end"),
      ("padded", frame(1, 13, 1, bytes(3) ++ home ++ bytes(0, 0, 0)), "head 1 200, data 1 hello end"),
      ("with a priority", frame(1, 0x25, 1, zeros.take(5) ++ home), "head 1 200, data 1 hello end"),
      ("in two frames", frame(1, 1, 1, home.take(2)) ++ frame(9, 4, 1, home.drop(2)), "head 1 200, data 1 hello end"),
      ("an unknown frame", frame(77, 9, 5, zeros) ++ frame(1, 5, 1, home), "head 1 200, data 1 hello end"),
      ("a body", frame(1, 4, 1, post) ++ frame(0, 0, 1, bytes(1, 2)) ++ frame(0, 9, 1, bytes(1, 3, 0)), "head 1 200, data 1 3 end"),
      ("something after the body", frame(1, 4, 1, post) ++ frame(0, 0, 1, bytes(1, 2)) ++ frame(1, 5, 1, header("sum", "1")), "head 1 200, data 1 2 end"),
      ("headers after the answer", frame(1, 5, 1, get("/sum")), "head 1 200, data 1 hello, trailer 1 5 end"),
      ("headers after an empty answer", frame(1, 5, 1, get("/nothing")), "head 1 200, trailer 1 0 end"),
      ("too much padding", frame(1, 13, 1, bytes(255) ++ home), "end 0 1"),
      ("something between headers", frame(1, 1, 1, home.take(2)) ++ frame(6, 0, 0, zeros), "end 0 1"),
      ("the end of nothing", frame(9, 4, 1, home), "end 0 1"),
      ("a stream of the server", frame(1, 5, 2, home), "end 0 1"),
      ("no stream", frame(1, 5, 0, home), "end 0 1"),
      ("a body for nothing", frame(0, 1, 7, bytes(1)), "end 0 1"),
      ("a push", frame(5, 4, 1, zeros), "end 0 1"),
      ("no room", frame(8, 0, 0, number(0)), "end 0 1"),
      ("too much room", frame(8, 0, 0, number(Int.MaxValue)), "end 0 3"),
      ("a wrong setting", frame(4, 0, 0, bytes(0, 4, 255, 255, 255, 255)), "end 0 3"),
      ("a wrong size", frame(6, 0, 0, bytes(1)), "end 0 6"),
      ("a large frame", bytes(255, 255, 255, 0, 0, 0, 0, 0, 1), "end 0 6"),
      ("damaged headers", frame(1, 5, 1, bytes(255, 255, 255, 255, 255, 255)), "end 0 9"),
      ("a flood of headers", frame(1, 1, 1, home) ++ Array.fill(500)(frame(9, 0, 1)).flatten, "end 0 11"),
      ("large letters", frame(1, 5, 1, home ++ header("Foo", "a")), "head 1 400, data 1 the name of a header is wrong end"),
      ("a header of HTTP/1.1", frame(1, 5, 1, home ++ header("connection", "close")), "head 1 400, data 1 it has something that HTTP/2 doesn't all end"),
      ("two paths", frame(1, 5, 1, home ++ bytes(0x84)), "head 1 400, data 1 it has something that HTTP/2 doesn't all end"),
      ("no path", frame(1, 5, 1, bytes(0x82, 0x86)), "head 1 400, data 1 it has something that HTTP/2 doesn't all end"),
      ("a line in a value", frame(1, 5, 1, home ++ header("a", "b\r\nc: d")), "head 1 400, data 1 a header has a character that isn't allo end"),
      ("a wrong length", frame(1, 4, 1, post ++ header("content-length", "2")) ++ frame(0, 1, 1, bytes(1, 2, 3)), "reset 1 1"),
      ("too much at the end", frame(1, 4, 1, post) ++ frame(1, 4, 1, header("sum", "1")), "reset 1 1")
    )
    withProgram(None) { (process, port) =>
      def talk(text: Array[Byte], isLast: String => Boolean): List[String] = Using.resource(Socket("localhost", port)) { socket =>
        socket.setSoTimeout(5000)
        Try(socket.getOutputStream.write(text))
        read(DataInputStream(socket.getInputStream), isLast)
      }
      def ends(line: String): Boolean = line.endsWith(" end") || line.startsWith("end ") || line.startsWith("reset ")
      for (name, frames, answer) <- expected do
        // The last part can come alone, and is empty then.
        assertEquals(talk(start ++ settings ++ frames, ends).filter(_ != "data 1 ").mkString(", "), answer, name)
      assertEquals(talk(start ++ frame(1, 5, 1, home), ends), List("end 0 1"))
      // More at once than allowed, and requests that nobody wants
      val many = (0 until 120).toArray.flatMap(i => frame(1, 5, 2 * i + 1, get("/slow?ms=200")))
      val answers = talk(start ++ settings ++ many ++ frame(6, 0, 0, zeros), { var ended = 0; line => { if line.endsWith("done end") then ended += 1; ended == 100 } })
      assertEquals((answers.count(_.startsWith("reset ")), answers.count(_.endsWith("done end")), answers.count(_ == "ping 1")), (20, 100, 1))
      val unwanted = (0 until 3000).toArray.flatMap(i => frame(1, 5, 2 * i + 1, get("/slow?ms=9000")) ++ frame(3, 0, 2 * i + 1, number(8)))
      assert(talk(start ++ settings ++ unwanted, _ => false).last.endsWith(" 11"))
      // An answer waits for more room.
      Using.resource(Socket("localhost", port)) { socket =>
        socket.setSoTimeout(5000)
        val in = DataInputStream(socket.getInputStream)
        socket.getOutputStream.write(start ++ frame(4, 0, 0, bytes(0, 4, 0, 0, 0, 2)) ++ frame(1, 5, 1, home))
        assertEquals(read(in, _.startsWith("data")), List("head 1 200", "data 1 he"))
        socket.getOutputStream.write(frame(8, 0, 1, number(1)))
        assertEquals(read(in, _.startsWith("data")), List("data 1 l"))
        socket.getOutputStream.write(frame(4, 0, 0, bytes(0, 4, 0, 0, 0, 100)))
        assertEquals(read(in, ends), List("data 1 lo end"))
      }
      // A clean end lets requests finish, and takes no new ones. Java can't ask for one on Windows.
      if !Platform.isWindows then Using.resource(Socket("localhost", port)) { socket =>
        socket.setSoTimeout(5000)
        val in = DataInputStream(socket.getInputStream)
        socket.getOutputStream.write(start ++ settings ++ frame(1, 5, 1, get("/slow?ms=1000")) ++ frame(6, 0, 0, zeros))
        assertEquals(read(in, _.startsWith("ping")), List("ping 1"))
        process.destroy()
        Thread.sleep(200)
        socket.getOutputStream.write(frame(1, 5, 3, home))
        assertEquals(read(in, _.startsWith("end")), List("end 1 0"))
        assertEquals(read(in, _ => false), List("head 1 200", "data 1 done end"))
        assert(process.waitFor(10, TimeUnit.SECONDS))
        assertEquals(process.exitValue, 0)
      }
    }
  }

  test("a client with wrong servers") {
    val ok = frame(1, 4, _: Int, bytes(0x88)) // status 200
    def whole(stream: Int): Array[Byte] = ok(stream) ++ frame(0, 1, stream, "fine".getBytes)
    // For each connection: what to send after each request. The client is the same, so it keeps a connection that still works.
    val connections = List[List[Int => Array[Byte]]](
      List(whole, stream => frame(3, 0, stream, number(7)) ++ frame(7, 0, 0, number(stream) ++ number(0))), // It hasn't looked at the second one, which comes again on a new connection.
      List(whole, whole, stream => frame(7, 0, 0, number(stream - 2) ++ number(0))),
      List(whole, stream => frame(3, 0, stream, number(2)), stream => ok(stream) ++ frame(1, 5, stream, header(":status", "200")), stream => frame(1, 4, stream, bytes(0x88) ++ header("content-length", "9")) ++ frame(0, 1, stream, bytes(1)), stream => frame(0, 1, stream, bytes(1)), whole, _ => frame(1, 5, 2, bytes(0x88))),
      List(whole)
    )
    Using.resource(ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) { listener =>
      def serve(socket: SSLSocket, answers: List[Int => Array[Byte]]): Unit =
        socket.setUseClientMode(false)
        val parameters = socket.getSSLParameters
        parameters.setApplicationProtocols(Array("h2"))
        socket.setSSLParameters(parameters)
        socket.startHandshake()
        val (in, out) = (DataInputStream(socket.getInputStream), socket.getOutputStream)
        assert(in.readNBytes(start.length).sameElements(start))
        out.write(settings)
        def request(): Int =
          val size = in.readUnsignedByte() << 16 | in.readUnsignedShort()
          val (kind, _, stream) = (in.readUnsignedByte(), in.readUnsignedByte(), in.readInt())
          in.readNBytes(size)
          if kind == 1 then stream else request()
        for answer <- answers do
          val stream = request()
          out.write(answer(stream))
          out.flush()
        Try(in.readAllBytes()): Unit
      val problems = java.util.concurrent.ConcurrentLinkedQueue[Throwable]()
      Thread.startVirtualThread { () =>
        for answers <- connections do
          val plain = listener.accept()
          Thread.startVirtualThread { () =>
            try Using.resource(peer.getSocketFactory.createSocket(plain, null, plain.getPort, true).asInstanceOf[SSLSocket])(serve(_, answers))
            catch case problem: Throwable => problems.add(problem): Unit
          }
      }
      val port = listener.getLocalPort
      val source = program(
        s"""|vl c = Client("https://localhost:$port", trust = Some($trust), timeout = 5.seconds)
            |for (_ : 1 to 10) show(c.get("/"))""".stripMargin
      )
      val outcome = withoutPort(run(source, BuildMode.Release))
      assertEquals(problems.toArray.toList, Nil, outcome.output)
      assertEquals(
        outcome,
        Outcome(
          0,
          List(
            "200 fine", // the first connection
            "200 fine", // the second one, for what the first one has refused
            "200 fine",
            "200 fine", // the third one
            "the server has ended the request, with the code 2",
            "the headers after the body are wrong",
            "the body has another length than the headers say",
            "the server has sent a body without headers",
            "200 fine",
            "200 fine" // the fourth one, after an error of the whole connection
          ).map(_ + "\n").mkString,
          ""
        )
      )
    }
  }
