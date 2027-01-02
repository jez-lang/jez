package jez

import java.net.{InetAddress, ServerSocket, Socket}
import java.nio.charset.StandardCharsets.ISO_8859_1

import scala.util.Using

import jez.lower.BuildMode

/** Messages of HTTP/1.1. Java sends the bytes to a server in jez and answers a client in jez, so that they can be wrong in any way. */
class HttpSuite extends WorkerChecks:

  // It says what it has understood: "method target [headers] body;" for each request, or the status and reason of an error.
  private val server =
    """|import jez.http.*
       |import jez.net.*
       |import jez.time.*
       |
       |fn answer(connection: Connection, listener: Listener): Unit = {
       |  vl limits = HttpLimits(headSize = 300, headerCount = 5, bodySize = 20L, idle = 300.milliseconds, headTime = 300.milliseconds, bodyTime = 300.milliseconds)
       |  vl http = HttpConnection(connection, limits)
       |  mt goesOn = true
       |  while (goesOn) http.readRequest() match {
       |    case Ok(Some(r)) =>
       |      if (r.path == "/stop") listener.close()
       |      vl shown = "${r.method} ${r.path} ${r.queryText} [${r.headers.map(h => "${h[0]}=${h[1]}").join("|")}] ${r.body.toText.getOrElse("?")};"
       |      goesOn = (r.path match {
       |        case "/parts" =>
       |          vl _ = http.startParts(Response(200))
       |          vl _ = http.writePart("one".toBytes)
       |          vl _ = http.writePart("".toBytes)
       |          vl _ = http.writePart("a long second part".toBytes)
       |          http.endParts()
       |        case "/none"   => http.write(Response(204, body = "x".toBytes))
       |        case "/inject" => http.write(Response(200, Headers("X" -> "a\r\nSet-Cookie: b\u0000", "Content-Length" -> "99", "Connection" -> "close"), "ok".toBytes))
       |        case _         => http.write(Response.ofText(shown))
       |      }).isOk && http.isOpen
       |    case Ok(None) => goesOn = false
       |    case Err(e) =>
       |      http.reject(e)
       |      goesOn = false
       |  }
       |  http.close()
       |}
       |
       |fn main(): Result[Unit, Error] = {
       |  vl listener = Listener.open(0)?
       |  print(listener.address.port)
       |  vl ready = Future { sleep(1.milliseconds) }
       |  ready.await()
       |  listener.serve(connection => answer(connection, listener))
       |  Ok(())
       |}
       |""".stripMargin

  /** Starts the server, and gives `use` a way to send bytes to it. It has to end without errors. */
  private def withServer(mode: BuildMode, options: List[String] = Nil)(use: ((String, Boolean) => String) => Unit): Unit =
    assume(!Platform.isWindows || options.isEmpty, "MinGW has no sanitizers")
    inFolder { folder =>
      val executable = folder.resolve("program")
      Compiler(checkMemory = mode == BuildMode.Development, options = options)
        .compile("test.jez", server, mode, executable, Packages.none).left.foreach(problems => fail("\n" + problems))
      val process = ProcessBuilder(executable.toString).start()
      try
        val port = process.inputReader.readLine().toInt
        def send(text: String, inBytes: Boolean): String = Using.resource(Socket(InetAddress.getByName("127.0.0.1"), port)) { socket =>
          socket.setSoTimeout(10000)
          socket.setTcpNoDelay(true)
          val out = socket.getOutputStream
          if inBytes then text.getBytes(ISO_8859_1).foreach(b => { out.write(b.toInt); out.flush() }) else out.write(text.getBytes(ISO_8859_1))
          socket.shutdownOutput()
          String(socket.getInputStream.readAllBytes(), ISO_8859_1)
        }
        use(send)
        send("GET /stop HTTP/1.1\r\nHost: a\r\n\r\n", false): Unit
        assertEquals(process.waitFor(), 0)
        assertEquals(String(process.getErrorStream.readAllBytes()), "")
      finally process.destroyForcibly(): Unit
    }

  /** The answers without the headers that are always the same. */
  private def short(answers: String): String =
    answers.replaceAll("Date: [^\r]*\r\n", "").replaceAll("Content-Type: text/plain; charset=utf-8\r\n", "")

  /** Bytes, and what the server says to them: the text of each answer, or the status and the text of an error. */
  private val cases: List[(String, String, List[String])] =
    val host = "Host: a\r\n"
    def get(rest: String) = s"GET / HTTP/1.1\r\n$host$rest\r\n"
    def post(rest: String) = s"POST / HTTP/1.1\r\n$host$rest"
    def chunks(body: String) = post(s"Transfer-Encoding: chunked\r\n\r\n$body")
    val plain = "GET /  [Host=a] ;"
    val chunked = "POST /  [Host=a|Transfer-Encoding=chunked]"
    val lineEnd = List("400 a line doesn't end with CR LF")
    val first = List("400 the first line is wrong")
    val name = List("400 the name of a header is wrong")
    val character = List("400 a header has a character that isn't allowed")
    val badHost = List("400 it needs exactly one correct 'Host'")
    val length = List("400 'Content-Length' is wrong")
    val chunk = List("400 a chunk is wrong")
    val coding = List("501 'chunked' is the only known 'Transfer-Encoding'")
    List(
      ("one", get(""), List(plain)),
      ("two at once", get("") + get(""), List(plain, plain)),
      ("an empty line before", "\r\n" + get(""), List(plain)),
      ("two empty lines before", "\r\n\r\n" + get(""), first),
      ("a query", s"GET /a%20b?c=d?e HTTP/1.1\r\n$host\r\n", List("GET /a%20b c=d?e [Host=a] ;")),
      ("a full address", "GET http://a/b HTTP/1.1\r\nHost: A\r\n\r\n", List("GET /b  [Host=A] ;")),
      ("spaces around a value", get("X: \t b c \t\r\n"), List("GET /  [Host=a|X=b c] ;")),
      ("a value without UTF-8", get("X: \u00e9\r\n"), List("GET /  [Host=a|X=\u00c3\u00a9] ;")),
      ("a body", post("Content-Length: 5\r\n\r\nhello") + get(""), List("POST /  [Host=a|Content-Length=5] hello;", plain)),
      ("chunks", chunks("5\r\nhello\r\n00A;x=\"y\"\r\n, 23456789\r\n0\r\nT: 1\r\n\r\n") + get(""), List(s"$chunked hello, 23456789;", plain)),
      ("no chunks", chunks("0\r\n\r\n") + get(""), List(s"$chunked ;", plain)),
      ("the last one", get("Connection: x, Close\r\n") + get(""), List("GET /  [Host=a|Connection=x, Close] ;")),
      ("HTTP/1.0", "GET / HTTP/1.0\r\n\r\n" + get(""), List("GET /  [] ;")),
      ("HTTP/1.0 that stays", "GET / HTTP/1.0\r\nConnection: keep-alive\r\n\r\n" + get(""), List("GET /  [Connection=keep-alive] ;", plain)),
      ("OPTIONS", s"OPTIONS * HTTP/1.1\r\n$host\r\n", List("OPTIONS *  [Host=a] ;")),
      ("nothing", "", Nil),
      // The first line
      ("only LF", "GET / HTTP/1.1\nHost: a\n\n", lineEnd),
      ("only LF later", "GET / HTTP/1.1\r\nHost: a\nX: b\r\n\r\n", lineEnd),
      ("only LF at the end", s"GET / HTTP/1.1\r\n$host\n", lineEnd),
      ("CR in a line", get("X: a\rY: b\r\n"), character),
      ("two spaces", s"GET  / HTTP/1.1\r\n$host\r\n", first),
      ("a tab", s"GET\t/ HTTP/1.1\r\n$host\r\n", first),
      ("a space at the end", s"GET / HTTP/1.1 \r\n$host\r\n", first),
      ("no version", s"GET /\r\n$host\r\n", first),
      ("another version", s"GET / HTTP/1.2\r\n$host\r\n", List("505 the version is not HTTP/1.0 or HTTP/1.1")),
      ("HTTP/2", "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n", List("505 the version is not HTTP/1.0 or HTTP/1.1")),
      ("small letters", s"GET / http/1.1\r\n$host\r\n", first),
      ("a wrong method", s"G@T / HTTP/1.1\r\n$host\r\n", first),
      ("TLS", "\u0016\u0003\u0001\u0002\u0000", first),
      ("no slash", s"GET a HTTP/1.1\r\n$host\r\n", first),
      ("a fragment", s"GET /#a HTTP/1.1\r\n$host\r\n", first),
      ("bytes in the address", s"GET /\u00e9 HTTP/1.1\r\n$host\r\n", first),
      ("CONNECT", s"CONNECT a:443 HTTP/1.1\r\n$host\r\n", List("501 CONNECT is not supported")),
      // Headers
      ("a space before the colon", get("X : b\r\n"), name),
      ("no name", get(": b\r\n"), name),
      ("no colon", get("X\r\n"), name),
      ("a second line", get("X: b\r\n c\r\n"), List("400 a header goes on in the next line")),
      ("a space at first", s"GET / HTTP/1.1\r\n $host\r\n", List("400 a header goes on in the next line")),
      ("a zero", get("X: a\u0000b\r\n"), character),
      ("no host", "GET / HTTP/1.1\r\n\r\n", badHost),
      ("two hosts", get("host: a\r\n"), badHost),
      ("a wrong host", "GET / HTTP/1.1\r\nHost: a/b\r\n\r\n", badHost),
      ("another host", "GET http://b/ HTTP/1.1\r\nHost: a\r\n\r\n", badHost),
      ("a user in the host", "GET http://b@a/ HTTP/1.1\r\nHost: b@a\r\n\r\n", badHost),
      ("too many headers", get("A: 1\r\nB: 2\r\nC: 3\r\nD: 4\r\nE: 5\r\n"), List("431 there are too many headers")),
      ("too large headers", get(s"A: ${"x" * 300}\r\n"), List("431 the headers are too large")),
      ("a too long address", s"GET /${"x" * 300} HTTP/1.1\r\n$host\r\n", List("414 the address is too long")),
      ("another Expect", get("Expect: tea\r\n"), List("417 '100-continue' is the only known 'Expect'")),
      // How long the body is
      ("both", post("Content-Length: 4\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n"), List("400 it has 'Content-Length' and 'Transfer-Encoding'")),
      ("both the other way", post("Transfer-Encoding: chunked\r\nContent-Length: 4\r\n\r\n0\r\n\r\n"), List("400 it has 'Content-Length' and 'Transfer-Encoding'")),
      ("two lengths", post("Content-Length: 1\r\nContent-Length: 1\r\n\r\na"), length),
      ("a list", post("Content-Length: 1, 1\r\n\r\na"), length),
      ("a plus", post("Content-Length: +1\r\n\r\na"), length),
      ("a minus", post("Content-Length: -1\r\n\r\na"), length),
      ("hexadecimal", post("Content-Length: 0x1\r\n\r\na"), length),
      ("no length", post("Content-Length:\r\n\r\na"), length),
      ("a huge length", post("Content-Length: 18446744073709551617\r\n\r\na"), length),
      ("a large length", post("Content-Length: 21\r\n\r\n"), List("413 the body is too large")),
      ("another coding", post("Transfer-Encoding: gzip, chunked\r\n\r\n0\r\n\r\n"), coding),
      ("a hidden coding", post("Transfer-Encoding: \u000bchunked\r\n\r\n0\r\n\r\n"), character),
      ("identity", post("Transfer-Encoding: identity\r\n\r\n"), coding),
      ("two codings", post("Transfer-Encoding: chunked\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n"), coding),
      ("chunks in HTTP/1.0", "POST / HTTP/1.0\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n", List("400 'Transfer-Encoding' needs HTTP/1.1")),
      ("a short body", post("Content-Length: 5\r\n\r\nhell"), List("400 the connection ended in the middle of the body")),
      ("half a header", "GET / HTT", List("400 the connection ended in the middle of the headers")),
      // Chunks
      ("no size", chunks("\r\n\r\n"), chunk),
      ("only an extension", chunks(";a\r\n\r\n"), chunk),
      ("a size with 0x", chunks("0x5\r\nhello\r\n0\r\n\r\n"), chunk),
      ("a space after the size", chunks("5 \r\nhello\r\n0\r\n\r\n"), chunk),
      ("a minus in the size", chunks("-5\r\nhello\r\n0\r\n\r\n"), chunk),
      ("LF after the size", chunks("5\nhello\r\n0\r\n\r\n"), chunk),
      ("LF in an extension", chunks("5;a\nb\r\nhello\r\n0\r\n\r\n"), chunk),
      ("CR in an extension", chunks("5;a\rb\r\nhello\r\n0\r\n\r\n"), chunk),
      ("a longer chunk", chunks("4\r\nhello\r\n0\r\n\r\n"), chunk),
      ("a shorter chunk", chunks("6\r\nhello\r\n0\r\n\r\n"), chunk),
      ("LF after a chunk", chunks("5\r\nhello\n0\r\n\r\n"), chunk),
      ("a huge size", chunks("10000000000000005\r\nhello\r\n0\r\n\r\n"), chunk),
      ("a large size", chunks("7fffffff\r\n"), List("413 the body is too large")),
      ("many chunks", chunks("8\r\n12345678\r\n" * 3 + "0\r\n\r\n"), List("413 the body is too large")),
      ("a wrong trailer", chunks("0\r\na b: c\r\n\r\n"), name),
      ("a length after the chunks", chunks("0\r\ncontent-LENGTH: 5\r\n\r\nhello"), List("400 a header that matters for the whole message comes after its body")),
      ("a long trailer", chunks(s"0\r\n${"x" * 40}: c\r\n\r\n"), List(s"$chunked ;")),
      ("LF after a trailer", chunks("0\r\na: c\n\r\n"), character),
      ("LF at the end of the chunks", chunks("0\r\n\n"), name),
      ("chunks without an end", chunks("5\r\nhello\r\n0\r\n"), List("400 the connection ended in the middle of the body"))
    )

  /** Takes the answers apart by their lengths. */
  private def bodies(answers: String): List[String] =
    if answers.isEmpty then Nil
    else
      val (head, rest) = answers.splitAt(answers.indexOf("\r\n\r\n") + 4)
      val size = "Content-Length: (\\d+)".r.findFirstMatchIn(head).get.group(1).toInt
      val status = head.slice(9, 12)
      val body = rest.take(size)
      (if status == "200" then body else s"$status ${body.stripLineEnd}") :: bodies(rest.drop(size))

  test("messages are read as they should be, or rejected") {
    withServer(BuildMode.Development) { send =>
      for (name, bytes, expected) <- cases do assertEquals(bodies(send(bytes, false)), expected, name)
    }
  }

  test("it doesn't matter in which parts they arrive") {
    withServer(BuildMode.Release) { send =>
      for (name, bytes, expected) <- cases do assertEquals(bodies(send(bytes, true)), expected, name)
    }
  }

  test("there are no races") {
    withServer(BuildMode.Release, List("-fsanitize=thread")) { send =>
      cases.grouped(8).foreach { some =>
        val threads = some.map((name, bytes, expected) => Thread(() => assertEquals(bodies(send(bytes, false)), expected, name)))
        threads.foreach(_.start())
        threads.foreach(_.join())
      }
    }
  }

  test("answers") {
    def get(path: String, version: String = "1.1", method: String = "GET") = s"$method $path HTTP/$version\r\nHost: a\r\n\r\n"
    withServer(BuildMode.Development) { send =>
      def check(bytes: String, expected: String) = assertEquals(short(send(bytes, false)), expected)
      check(get("/a"), "HTTP/1.1 200 OK\r\nContent-Length: 18\r\n\r\nGET /a  [Host=a] ;")
      check(get("/a", method = "HEAD") + get("/a"), "HTTP/1.1 200 OK\r\nContent-Length: 19\r\n\r\nHTTP/1.1 200 OK\r\nContent-Length: 18\r\n\r\nGET /a  [Host=a] ;")
      check(get("/parts"), "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\none\r\n12\r\na long second part\r\n0\r\n\r\n")
      check(get("/parts", method = "HEAD"), "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n")
      check(get("/parts", "1.0"), "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\nonea long second part")
      check(get("/none"), "HTTP/1.1 204 No Content\r\n\r\n")
      check(get("/inject"), "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nX: a  Set-Cookie: b \r\nConnection: close\r\n\r\nok")
      check("GET / HTTP/1.0\r\nConnection: keep-alive\r\n\r\n", "HTTP/1.1 200 OK\r\nContent-Length: 35\r\nConnection: keep-alive\r\n\r\nGET /  [Connection=keep-alive] ;".replace("35", "32"))
      check("POST / HTTP/1.1\r\nHost: a\r\nExpect: 100-continue\r\nContent-Length: 2\r\n\r\n", "HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 400 Bad Request\r\nContent-Length: 50\r\nConnection: close\r\n\r\nthe connection ended in the middle of the body\n".replace("50", "47"))
    }
  }

  test("slow clients don't stay forever") {
    val source = server.replace("listener.serve(connection => answer(connection, listener))", """for (start : Vector("", "GET / HTTP/1.1\r\n", "POST / HTTP/1.1\r\nHost: a\r\nContent-Length: 20\r\n\r\nabc")) {
      |    vl c = Connection.open("127.0.0.1", listener.address.port)?
      |    vl other = listener.accept()?
      |    vl work = Future { answer(other, listener) }
      |    c.write(start)?
      |    vl watch = Stopwatch()
      |    // Something always happens, but the whole takes too long.
      |    vl more = Future { for (i : 0 until 20) { sleep(50.milliseconds); if (!start.isEmpty) { vl _ = c.write("a") } } }
      |    print(c.readBytes()?.map(b => b.toText.getOrElse("").split("\r\n")[0]))
      |    print(watch.elapsed > 250.milliseconds && watch.elapsed < 900.milliseconds)
      |    c.close()
      |  }""".stripMargin).replace("  print(listener.address.port)\n", "")
    for outcome <- runWith(source, BuildMode.Development, List(1, 4)) do
      assertEquals(outcome, Outcome(0, "None\ntrue\nSome(HTTP/1.1 408 Request Timeout)\ntrue\nSome(HTTP/1.1 408 Request Timeout)\ntrue\n", ""))
  }

  /** Answers of a server, and what the client makes of them. It sends two requests on one connection if it can. */
  private val answers = List(
    ("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nX: y\r\n\r\nok", "200 Headers(Content-Length: 2, X: y) ok open"),
    ("HTTP/1.1 200\r\nContent-Length: 0\r\n\r\n", "200 Headers(Content-Length: 0)  open"),
    ("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nok\r\n0\r\n\r\n", "200 Headers(Transfer-Encoding: chunked) ok open"),
    ("HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 103 Early Hints\r\nLink: a\r\n\r\nHTTP/1.1 404 No\r\nContent-Length: 1\r\n\r\nx", "404 Headers(Content-Length: 1) x open"),
    ("HTTP/1.1 200 OK\r\n\r\nuntil the end", "200 Headers() until the end closed"),
    ("HTTP/1.0 200 OK\r\nContent-Length: 2\r\n\r\nok", "200 Headers(Content-Length: 2) ok closed"),
    ("HTTP/1.1 204 No Content\r\n\r\n", "204 Headers()  open"),
    ("HTTP/1.1 304 Not Modified\r\nContent-Length: 9\r\n\r\n", "304 Headers(Content-Length: 9)  open"),
    ("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nContent-Length: 2\r\n\r\nok", "200 Headers(Content-Length: 2, Content-Length: 2) ok open"),
    ("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nokHTTP/1.1 200 OK\r\n", "200 Headers(Content-Length: 2) ok closed"),
    ("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok", "200 Headers(Content-Length: 2, Connection: close) ok closed"),
    ("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nContent-Length: 3\r\n\r\nok", "HttpError(502, 'Content-Length' is wrong)"),
    ("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nTransfer-Encoding: chunked\r\n\r\nok", "HttpError(502, it has 'Content-Length' and 'Transfer-Encoding')"),
    ("HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\nok", "HttpError(502, the connection ended in the middle of the body)"),
    ("HTTP/1.1 101 Switching Protocols\r\n\r\n", "HttpError(502, the server never answers with a final status)"),
    ("HTTP/1.1 2000 OK\r\n\r\n", "HttpError(502, the first line is wrong)"),
    ("HTTP/1.1 200 OK\nContent-Length: 2\n\nok", "HttpError(502, a line doesn't end with CR LF)"),
    ("SSH-2.0-OpenSSH\r\n\r\n", "HttpError(502, the first line is wrong)"),
    ("", "HttpError(0, the server has closed the connection)")
  )

  test("a client understands answers") {
    Using.resource(ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) { listener =>
      @volatile var asked = Vector.empty[String]
      val thread = Thread(() =>
        for _ <- BuildMode.values; (answer, _) <- answers do
          Using.resource(listener.accept()) { socket =>
            val in = socket.getInputStream
            var head = ""
            while !head.endsWith("\r\n\r\nbody") do head += in.read().toChar
            asked = asked :+ head
            socket.getOutputStream.write(answer.getBytes(ISO_8859_1))
          }
      )
      thread.start()
      val source =
        s"""|import jez.http.*
            |import jez.net.*
            |
            |fn main(): Result[Unit, Error] = {
            |  for (i : 0 until ${answers.size}) {
            |    vl http = HttpConnection(Connection.open("127.0.0.1", ${listener.getLocalPort})?)
            |    http.send(Request("POST", "/a b?é=\\r\\n#c", Headers("X-Y" -> "1\\r\\n2"), "body".toBytes))?
            |    http.readResponse() match {
            |      case Ok(r)  => print("$${r.status} $${r.headers} $${r.text.getOrElse("?")} $${if (http.isOpen) "open" else "closed"}")
            |      case Err(e) => print(e)
            |    }
            |  }
            |  Ok(())
            |}
            |""".stripMargin
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, answers.map(_._2 + "\n").mkString, ""))
      thread.join()
      assertEquals(asked.distinct, Vector(s"POST /a%20b?%C3%A9=%0D%0A%23c HTTP/1.1\r\nHost: 127.0.0.1:${listener.getLocalPort}\r\nContent-Length: 4\r\nX-Y: 1  2\r\n\r\nbody"))
    }
  }

  private val talk =
    """|import jez.http.*
       |import jez.net.*
       |import jez.time.*
       |
       |fn answer(connection: Connection): Unit = {
       |  vl http = HttpConnection(connection)
       |  mt goesOn = true
       |  while (goesOn) http.readRequest() match {
       |    case Ok(Some(r)) => goesOn = http.write(Response(201, r.headers, r.body)).isOk && http.isOpen
       |    case _           => goesOn = false
       |  }
       |}
       |fn ask(port: Int, n: Int): Result[Bool, Error] = {
       |  vl http = HttpConnection(Connection.open("127.0.0.1", port)?)
       |  mt isRight = true
       |  for (size : Vector(0, 1, 1000, 70000, 3000000, 5)) {
       |    vl body = (0 until size).map(i => ((i * 7 + n) % 256).toByte).toVector
       |    http.send(Request("PUT", "/", Headers("N" -> "$n"), body))?
       |    vl answer = http.readResponse()?
       |    if (answer.body != body || answer.headers.get("n") != Some("$n") || answer.status != 201) isRight = false
       |  }
       |  Ok(isRight)
       |}
       |""".stripMargin

  private val talking = talk +
    """|fn main(): Result[Unit, Error] = {
       |  vl listener = Listener.open(0)?
       |  vl server = Future { listener.serve(answer) }
       |  vl all = (1 to 5).map(n => Future { ask(listener.address.port, n) })
       |  print(all.map(f => f.await()))
       |  listener.close()
       |  server.await()
       |  Ok(())
       |}
       |""".stripMargin

  test("both sides together, with small and large bodies") {
    val expected = Outcome(0, s"Vector(${List.fill(5)("Ok(true)").mkString(", ")})\n", "")
    for mode <- BuildMode.values; outcome <- runWith(talking, mode, List(1, 4)) do assertEquals(outcome, expected)
    for outcome <- runWith(talking, BuildMode.Release, List(4), List("-fsanitize=thread")) do assertEquals(outcome, expected)
  }

  test("nothing leaks, wherever the work is cancelled") {
    val source = talk.replace("70000, 3000000, 5", "70000, 5") +
      """|fn main(): Result[Unit, Error] = {
         |  vl listener = Listener.open(0)?
         |  vl server = Future { listener.serve(answer) }
         |  vl all = (1 to 2).map(n => Future { ask(listener.address.port, n).isOk })
         |  sleep(20.milliseconds)
         |  Ok(())
         |}
         |""".stripMargin
    val outcomes = runWith(source, BuildMode.Development, List(1, 4), environments = (0 to 80).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    assertEquals(outcomes.distinct, List(Outcome(0, "", "")))
  }

  test("headers") {
    val source =
      """|import jez.http.*
         |
         |fn main(): Unit = {
         |  vl h = Headers("Accept" -> "a", "X" -> "1", "accept" -> "b")
         |  print("${h.get("ACCEPT")} ${h.all("accept")} ${h.get("Y")} ${h.contains("x")}")
         |  print(h.updated("Accept", "c"))
         |  print(h.removed("accept").add("Z", "a\nb"))
         |  print(h)
         |  print(h == Headers("Accept" -> "a", "X" -> "1", "accept" -> "b"))
         |  print(h.add("a b", "c"))
         |}
         |""".stripMargin
    for mode <- BuildMode.values do
      val outcome = run(source, mode)
      assertEquals(outcome.output, "Some(a) Vector(a, b) None true\nHeaders(X: 1, Accept: c)\nHeaders(X: 1, Z: a b)\nHeaders(Accept: a, X: 1, accept: b)\ntrue\n")
      assert(outcome.errors.contains("a header can't have the name 'a b'"), outcome.errors)
  }
