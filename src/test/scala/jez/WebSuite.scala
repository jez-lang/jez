package jez

import java.net.{ServerSocket, URI}
import java.nio.file.Files
import java.util.concurrent.{CompletableFuture, TimeUnit}

import scala.util.Using

import jez.lower.BuildMode

/** What servers have besides routes: steps, files, cookies, forms, gzip, events, a description and a clean end. */
class WebSuite extends WorkerChecks:

  testProgram(
    "steps",
    """|import jez.http.*
       |
       |fn show(r: Response): Unit = print("${r.status} ${r.headers} ${r.text.getOrElse("?").take(30)}")
       |fn main(): Unit = {
       |  vl server = Server()
       |  server.around(logRequests(line => print(line.split(" ").drop(1).take(4).join(" "))))
       |  server.around(cors(Vector("https://a.example"), credentials = true))
       |  server.around(basicAuth((name, password) => name == "anna" && sameSecret(password, "x:y")), under = "/admin")
       |  server.around(bearerAuth(t => if (t == "t1") Some("bo") else None), under = "/api/")
       |  server.around(onlyOwnPages())
       |  server.get("/admin/x") { r => Response.ofText(r.note("user").getOrElse("?")) }
       |  server.get("/api") { r => Response.ofText(r.note("user").getOrElse("?")) }
       |  server.post("/p") { () => "done" }
       |  fn ask(method: String, path: String, headers: (String, String)*): Unit = show(server.answer(Request(method, path, Headers(headers*))))
       |  ask("GET", "/%61dmin/x")
       |  ask("GET", "/admin/x", "Authorization" -> "Basic ${"anna:x:y".toBytes.toBase64()}")
       |  ask("GET", "/admin/x", "Authorization" -> "Basic ${"anna:x".toBytes.toBase64()}")
       |  ask("GET", "/api", "Authorization" -> "Bearer t1", "Origin" -> "https://a.example")
       |  ask("GET", "/api", "Authorization" -> "Bearer t2", "Origin" -> "https://b.example")
       |  ask("OPTIONS", "/api", "Origin" -> "https://a.example", "Access-Control-Request-Method" -> "GET")
       |  ask("OPTIONS", "/api", "Origin" -> "https://b.example", "Access-Control-Request-Method" -> "GET")
       |  ask("POST", "/p", "Origin" -> "https://b.example", "Host" -> "c")
       |  ask("POST", "/p", "Origin" -> "https://c", "Host" -> "c")
       |  ask("POST", "/p", "Sec-Fetch-Site" -> "cross-site")
       |  ask("POST", "/p")
       |}
       |""".stripMargin
  )(
    "- GET /%61dmin/x 401",
    """401 Headers(Content-Type: application/problem+json, WWW-Authenticate: Basic realm="jez", charset="UTF-8", Vary: Origin) {"title":"Unauthorized","statu""",
    "- GET /admin/x 200",
    "200 Headers(Content-Type: text/plain; charset=utf-8, Vary: Origin) anna",
    "- GET /admin/x 401",
    """401 Headers(Content-Type: application/problem+json, WWW-Authenticate: Basic realm="jez", charset="UTF-8", Vary: Origin) {"title":"Unauthorized","statu""",
    "- GET /api 200",
    "200 Headers(Content-Type: text/plain; charset=utf-8, Vary: Origin, Access-Control-Allow-Origin: https://a.example, Access-Control-Allow-Credentials: true) bo",
    "- GET /api 401",
    """401 Headers(Content-Type: application/problem+json, WWW-Authenticate: Bearer error="invalid_token", Vary: Origin) {"title":"Unauthorized","statu""",
    "- OPTIONS /api 204",
    "204 Headers(Vary: Origin, Access-Control-Allow-Origin: https://a.example, Access-Control-Allow-Credentials: true, Access-Control-Allow-Methods: GET, HEAD, POST, PUT, PATCH, DELETE, Access-Control-Allow-Headers: Content-Type, Authorization, Access-Control-Max-Age: 600) ",
    "- OPTIONS /api 403",
    "403 Headers(Vary: Origin) ",
    "- POST /p 403",
    """403 Headers(Content-Type: application/problem+json, Vary: Origin) {"title":"Forbidden","status":""",
    "- POST /p 200",
    "200 Headers(Content-Type: text/plain; charset=utf-8, Vary: Origin) done",
    "- POST /p 403",
    """403 Headers(Content-Type: application/problem+json, Vary: Origin) {"title":"Forbidden","status":""",
    "- POST /p 200",
    "200 Headers(Content-Type: text/plain; charset=utf-8, Vary: Origin) done"
  )

  testProgram(
    "gzip",
    """|import jez.http.*
       |
       |fn main(): Result[Unit, Error] = {
       |  vl server = Server(port = 0)
       |  server.around(compress())
       |  vl long = (1 to 5000).toVector
       |  server.get("/long") { () => long }
       |  server.get("/short") { () => "short" }
       |  server.get("/tag") { r => Response.ofText((1 to 1000).toVector.join(" ")).withHeader("ETag", "\"x\"") }
       |  server.get("/damaged") { r => Response(200, Headers("Content-Encoding" -> "gzip"), "no gzip".toBytes) }
       |  fn ask(path: String, accepted: String): Unit = {
       |    vl r = server.answer(Request("GET", path, Headers("Accept-Encoding" -> accepted)))
       |    print("$path $accepted: ${r.headers.removed("Content-Type")} ${r.body.size < 20000 && r.body.size > 5}")
       |  }
       |  for (a : Vector("gzip", "br, GZIP;q=0.5", "*", "gzip;q=0", "br", "")) ask("/long", a)
       |  ask("/short", "gzip")
       |  ask("/tag", "gzip")
       |  vl address = server.open()?
       |  vl work = Future { server.run() }
       |  vl client = Client("http://$address")
       |  print(client.get("/long")?.json[Vector[Int]]() == Ok(long))
       |  print(client.get("/long")?.headers.removed("Date"))
       |  print(client.send(Request("GET", "/long", Headers("Accept-Encoding" -> "gzip")))?.body.size < 20000)
       |  print(client.get("/damaged"))
       |  print(Client("http://$address", limits = HttpLimits(bodySize = 20000L)).get("/long"))
       |  server.stop()
       |  work.await()?
       |  Ok(())
       |}
       |""".stripMargin
  )(
    "/long gzip: Headers(Vary: Accept-Encoding, Content-Encoding: gzip) true",
    "/long br, GZIP;q=0.5: Headers(Vary: Accept-Encoding, Content-Encoding: gzip) true",
    "/long *: Headers(Vary: Accept-Encoding, Content-Encoding: gzip) true",
    "/long gzip;q=0: Headers(Vary: Accept-Encoding) false",
    "/long br: Headers(Vary: Accept-Encoding) false",
    "/long : Headers(Vary: Accept-Encoding) false",
    "/short gzip: Headers() false",
    """/tag gzip: Headers(Vary: Accept-Encoding, ETag: W/"x", Content-Encoding: gzip) true""",
    "true",
    "Headers(Content-Type: application/json, Vary: Accept-Encoding)",
    "true",
    "Err(HttpError(502, the body of the answer is damaged or too large))",
    "Err(HttpError(502, the body of the answer is damaged or too large))"
  )

  testProgram(
    "cookies and forms",
    """|import jez.http.*
       |import jez.time.*
       |
       |fn main(): Unit = {
       |  vl r = Response(204).withCookie(Cookie("a", "b", Some(1.hours))).withCookie(Cookie("c", "d", path = "/x", domain = Some("e.example"), isSecure = false, isHidden = false, sameSite = "Strict")).withoutCookie("old")
       |  for (c : r.headers.all("Set-Cookie")) print(c)
       |  vl form = Request.ofForm("/", "a" -> "1 & ä", "b" -> "", "a" -> "+")
       |  print(form.text)
       |  print(form.form)
       |  print(Request("POST", "/").form)
       |  vl parts = Request.ofParts("/", FormPart("x", "1\n--jez".toBytes), FormPart("empty", "".toBytes), FormPart("f", "a,b".toBytes, Some("a \"b\";.txt"), "text/csv"))
       |  print(parts.formParts.map(all => all.map(p => (p.name, p.fileName, p.kind, p.text))))
       |  print(parts.form)
       |  fn read(boundary: String, body: String): Unit =
       |    print(Request("POST", "/", Headers("Content-Type" -> "Multipart/Form-Data; charset=x; boundary=$boundary"), body.toBytes).formParts.map(all => all.map(p => (p.name, p.text))))
       |  vl head = "Content-Disposition: form-data; name=a\r\n\r\n"
       |  read("\"b c\"", "before\r\n--b c\r\n${head}1\r\n--b c--\r\nbehind")
       |  read("b", "--b--")
       |  for (body : Vector("", "--b", "--b\r\n", "--b\r\n${head}1", "--b\r\n${head}1\r\n--b", "--b\r\nContent-Disposition: x; name=a\r\n\r\n1\r\n--b--", "--b\r\n\r\n1\r\n--b--", "--b\r\n${head}\r\n--b--")) read("b", body)
       |  read("", "----")
       |}
       |""".stripMargin
  )(
    "a=b; Path=/; Max-Age=3600; Secure; HttpOnly; SameSite=Lax",
    "c=d; Path=/x; Domain=e.example; SameSite=Strict",
    "old=; Path=/; Max-Age=0; Secure; HttpOnly; SameSite=Lax",
    "Ok(a=1%20%26%20%C3%A4&b=&a=%2B)",
    "Ok(Vector((a, 1 & ä), (b, ), (a, +)))",
    "Err(HttpError(415, the body needs to be a form))",
    "Ok(Vector((x, None, text/plain, Ok(1",
    """--jez)), (empty, None, text/plain, Ok()), (f, Some(a "b";.txt), text/csv, Ok(a,b))))""",
    "Ok(Vector((x, 1",
    "--jez), (empty, )))",
    "Ok(Vector((a, Ok(1))))",
    "Ok(Vector())",
    "Err(HttpError(400, the parts of the form are damaged))",
    "Err(HttpError(400, the parts of the form are damaged))",
    "Err(HttpError(400, the parts of the form are damaged))",
    "Err(HttpError(400, the parts of the form are damaged))",
    "Err(HttpError(400, the parts of the form are damaged))",
    "Err(HttpError(400, the parts of the form are damaged))",
    "Err(HttpError(400, the parts of the form are damaged))",
    "Ok(Vector((a, Ok())))",
    "Err(HttpError(400, the parts of the form are damaged))"
  )

  for (name, cookie) <- List("a name" -> "\"a b\", \"c\"", "a value" -> "\"a\", \"b;c\"", "a rule" -> "\"a\", \"b\", sameSite = \"lax\"") do
    test(s"a cookie with $name that isn't allowed") {
      val outcome = runWith(s"import jez.http.*\nfn main(): Unit = print(Response(204).withCookie(Cookie($cookie)))\n", BuildMode.Development, List(1)).head
      assertEquals(outcome.status, 1)
      assert(outcome.errors.contains("cookie") || outcome.errors.contains("sameSite"), outcome.errors)
    }

  test("files") {
    val folder = Files.createTempDirectory("jez-files")
    def write(name: String, text: String): Unit =
      Files.createDirectories(folder.resolve(name).getParent)
      Files.writeString(folder.resolve(name), text): Unit
    write("www/index.html", "<h1>hi</h1>")
    write("www/sub/index.html", "sub")
    write("www/.env", "secret")
    write("www/.git/x", "secret")
    write("www/.well-known/x.txt", "known")
    write("www/big.txt", (1 to 200000).mkString("\n"))
    write("secret.txt", "secret")
    val source =
      s"""|import jez.http.*
          |import jez.time.*
          |
          |fn main(): Result[Unit, Error] = {
          |  vl server = Server(port = 0)
          |  server.files("/", "${Platform.written(folder)}/www")
          |  server.files("/s/", "${Platform.written(folder)}/www/", 1.hours)
          |  fn show(name: String, r: Response): Unit =
          |    print("$$name: $${r.status} $${r.headers.removed("ETag").removed("Last-Modified").removed("X-Content-Type-Options").removed("Accept-Ranges").removed("Date")} $${r.body.size}")
          |  for (p : Vector("/", "/sub?a", "/sub/", "/.env", "/.git/x", "/.well-known/x.txt", "/%2e%2e/secret.txt", "/..%2fsecret.txt", "/s/", "/s", "/big.txt/", "//sub", "/none", "/sub//index.html", "/a%00b", "/%2Fetc/hosts")) show(p, server.answer(Request("GET", p)))
          |  vl address = server.open()?
          |  vl work = Future { server.run() }
          |  vl client = Client("http://$$address")
          |  vl big = client.get("/big.txt")?
          |  vl tag = big.headers.get("ETag").getOrElse("")
          |  vl time = big.headers.get("Last-Modified").getOrElse("")
          |  show("all", big)
          |  fn ask(headers: (String, String)*): Response = client.send(Request("GET", "/big.txt", Headers(headers*))).getOrElse(Response(599))
          |  show("same tag", ask("If-None-Match" -> "\\"x\\", W/$$tag"))
          |  show("other tag", ask("If-None-Match" -> "\\"x\\"", "If-Modified-Since" -> time))
          |  show("same time", ask("If-Modified-Since" -> time))
          |  for (range : Vector("0-4", "-6", "1288000-", "9999999-", "-0", "5-2", "0-1,3-4", "2-99999999", "+1-2", "")) {
          |    vl r = ask("Range" -> "bytes=$$range")
          |    print("$$range: $${r.status} $${r.body.size} $${r.headers.get("Content-Range")}")
          |  }
          |  print(ask("Range" -> "bytes=0-4", "If-Range" -> tag).text)
          |  print(ask("Range" -> "bytes=0-4", "If-Range" -> "\\"x\\"").status)
          |  show("HEAD", client.send(Request("HEAD", "/big.txt"))?)
          |  server.stop()
          |  work.await()?
          |  Ok(())
          |}
          |""".stripMargin
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 4)) do assertEquals(outcome, Outcome(0, files, ""))
  }

  testProgram(
    "events and lines",
    """|import jez.http.*
       |import jez.time.*
       |
       |record Point(x: Int, y: String)
       |
       |fn main(): Result[Unit, Error] = {
       |  vl server = Server(port = 0)
       |  vl sent = Channel[Int](10)
       |  server.get("/events") { r => Response.events { out =>
       |    out.send(Event("a\r\nb\n", "news", "7", Some(2.seconds)))
       |    out.keepAlive()
       |    out.sendJson(Point(1, "ä"))
       |    mt n = 0
       |    while (n < 1000 && out.send(Event("$n"))) {
       |      n += 1
       |      sleep(2.milliseconds)
       |    }
       |    sent.send(n)
       |  } }
       |  server.get("/raw") { r => Response(200, Headers("Content-Type" -> "text/event-stream"), "\uFEFFdata:1\rdata: 2\r\n\r\n: no\nid\nevent: x\n\ndata\n\ndata: lost".toBytes) }
       |  server.get("/lines") { r => Response.inParts("application/jsonl") { out => for (i : 1 to 3) out.sendJson(Point(i, "z")) } }
       |  server.post("/lines") { r => r.jsonLines[Point]() match { case Ok(all) => Response.ofJsonLines(all) case Err(e) => e.toResponse } }
       |  vl address = server.open()?
       |  vl work = Future { server.run() }
       |  vl client = Client("http://$address")
       |  vl all = MtVector[Event]()
       |  print(client.events(Request("GET", "/events"), e => { all.add(e); all.size < 5 }))
       |  for (e : all) print("${e.name} ${e.id} ${e.retry} ${e.data.toBytes.size} ${e.data.split("\n").join("|")}")
       |  print(sent.receive().getOrElse(1000) < 1000)
       |  print(client.events(Request("GET", "/raw"), e => { print(e); true }))
       |  print(client.events(Request("GET", "/none"), e => true))
       |  print(client.get("/lines")?.jsonLines[Point]())
       |  fn post(kind: String, body: String): Unit = print(client.send(Request("POST", "/lines", Headers("Content-Type" -> kind), body.toBytes)).map(r => (r.status, r.text)))
       |  post("application/jsonl", "{\"x\":1,\"y\":\"a\"}\r\n\n{\"x\":2,\"y\":\"b\"}")
       |  post("application/x-ndjson", "{\"x\":true}\n{\"x\":1,\"y\":\"a\"}\n{")
       |  post("application/json", "")
       |  server.stop()
       |  work.await()?
       |  Ok(())
       |}
       |""".stripMargin
  )(
    "Ok(())",
    "news 7 Some(PT2S) 4 a|b|",
    """message 7 None 16 {"x":1,"y":"ä"}""",
    "message 7 None 1 0",
    "message 7 None 1 1",
    "message 7 None 1 2",
    "true",
    "Event(1",
    "2, message, , None)",
    "Event(, message, , None)",
    "Ok(())",
    "Err(HttpError(404, GET /none: 404 Not Found))",
    "Ok(Vector(Point(1, z), Point(2, z), Point(3, z)))",
    """Ok((200, Ok({"x":1,"y":"a"}""",
    """{"x":2,"y":"b"}""",
    ")))",
    """Ok((400, Ok({"title":"Bad Request","status":400,"detail":"line 1: x: expected a whole number, found true (line 1, column 6)\nline 3: the text ends in the middle of a value (line 1, column 2)"})))""",
    """Ok((415, Ok({"title":"Unsupported Media Type","status":415,"detail":"the body needs the 'Content-Type' application/jsonl"})))"""
  )

  testProgram(
    "a description of the routes",
    """|import jez.http.*
       |import jez.json.*
       |import jez.time.*
       |
       |enum Role { case Admin, Guest }
       |record User(id: Int, name: String, role: Role, born: Date+, friends: Vector[User])
       |record NewUser(name: String, role: Role = Role.Guest)
       |record HttpError2(a: Int)
       |
       |@path("/users")
       |class Users() extends Controller {
       |  @get("/{id}") fn find(id: Int): User+ = None
       |  @get fn all(role: Role+, limit: Int = 10, @header("X-Trace") trace: String): Vector[User] = Vector()
       |  @post fn create(user: NewUser): Result[Created[User], HttpError] = Err(HttpError(409, "no"))
       |  @delete("/{id}") fn remove(id: Int): Unit = ()
       |}
       |@path("/others")
       |class Others() extends Controller {
       |  @get("/{id}") fn find(id: String): String = id
       |}
       |fn ping(): String = "pong"
       |
       |fn main(): Unit = {
       |  vl server = Server()
       |  server.add(Users(), under = "/api")
       |  server.add(Others())
       |  server.openApi("Users \"&\" more", "2.1")
       |  server.get("/ping", ping)
       |  server.get("/raw/{rest*}") { r => Response(200) }
       |  server.put("/pic/{n}") { (n: Char, body: Bytes) => body }
       |  server.files("/static", ".")
       |  vl api = Json.parse(server.answer(Request("GET", "/openapi.json")).text.getOrElse("")).getOrElse(Json.Null)
       |  print("${api.openapi} ${api.info}")
       |  api.paths match {
       |    case Json.Object(fields) => for ((path, methods) : fields) methods match {
       |      case Json.Object(all) => for ((method, what) : all) print("$path $method $what")
       |      case _ => ()
       |    }
       |    case _ => ()
       |  }
       |  api.components.schemas match {
       |    case Json.Object(fields) => for ((name, schema) : fields) print("$name $schema")
       |    case _ => ()
       |  }
       |}
       |""".stripMargin
  )(
    """"3.1.0" {"title":"Users \"&\" more","version":"2.1"}""",
    """/api/users get {"tags":["Users"],"operationId":"all","parameters":[{"name":"role","in":"query","schema":{"$ref":"#/components/schemas/Role"}},{"name":"limit","in":"query","schema":{"type":"integer","minimum":-2147483648,"maximum":2147483647}},{"name":"X-Trace","in":"header","required":true,"schema":{"type":"string"}}],"responses":{"200":{"description":"OK","content":{"application/json":{"schema":{"type":"array","items":{"$ref":"#/components/schemas/User"}}}}},"default":{"description":"An error","content":{"application/problem+json":{"schema":{"$ref":"#/components/schemas/HttpError"}}}}}}""",
    """/api/users post {"tags":["Users"],"operationId":"create","requestBody":{"required":true,"content":{"application/json":{"schema":{"$ref":"#/components/schemas/NewUser"}}}},"responses":{"201":{"description":"Created","content":{"application/json":{"schema":{"$ref":"#/components/schemas/User"}}}},"default":{"description":"An error","content":{"application/problem+json":{"schema":{"$ref":"#/components/schemas/HttpError"}}}}}}""",
    """/api/users/{id} delete {"tags":["Users"],"operationId":"remove","parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"integer","minimum":-2147483648,"maximum":2147483647}}],"responses":{"204":{"description":"No Content"},"default":{"description":"An error","content":{"application/problem+json":{"schema":{"$ref":"#/components/schemas/HttpError"}}}}}}""",
    """/api/users/{id} get {"tags":["Users"],"operationId":"find","parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"integer","minimum":-2147483648,"maximum":2147483647}}],"responses":{"200":{"description":"OK","content":{"application/json":{"schema":{"$ref":"#/components/schemas/User"}}}},"404":{"description":"Not Found","content":{"application/problem+json":{"schema":{"$ref":"#/components/schemas/HttpError"}}}},"default":{"description":"An error","content":{"application/problem+json":{"schema":{"$ref":"#/components/schemas/HttpError"}}}}}}""",
    """/others/{id} get {"tags":["Others"],"operationId":"Others_find","parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"string"}}],"responses":{"200":{"description":"OK","content":{"text/plain":{}}},"default":{"description":"An error","content":{"application/problem+json":{"schema":{"$ref":"#/components/schemas/HttpError"}}}}}}""",
    """/pic/{n} put {"parameters":[{"name":"n","in":"path","required":true,"schema":{"type":"string","minLength":1,"maxLength":1}}],"requestBody":{"required":true,"content":{"application/octet-stream":{}}},"responses":{"200":{"description":"OK","content":{"application/octet-stream":{}}},"default":{"description":"An error","content":{"application/problem+json":{"schema":{"$ref":"#/components/schemas/HttpError"}}}}}}""",
    """/ping get {"operationId":"ping","responses":{"200":{"description":"OK","content":{"text/plain":{}}},"default":{"description":"An error","content":{"application/problem+json":{"schema":{"$ref":"#/components/schemas/HttpError"}}}}}}""",
    """/raw/{rest} get {"parameters":[{"name":"rest","in":"path","required":true,"schema":{"type":"string"}}],"responses":{"default":{"description":"Any answer"}}}""",
    """HttpError {"type":"object","properties":{"title":{"type":"string"},"status":{"type":"integer"},"detail":{"type":"string"}},"required":["title","status","detail"]}""",
    """NewUser {"type":"object","properties":{"name":{"type":"string"},"role":{"$ref":"#/components/schemas/Role"}},"required":["name"]}""",
    """Role {"enum":["Admin","Guest"]}""",
    """User {"type":"object","properties":{"id":{"type":"integer","minimum":-2147483648,"maximum":2147483647},"name":{"type":"string"},"role":{"$ref":"#/components/schemas/Role"},"born":{"type":["string","null"],"format":"date"},"friends":{"type":"array","items":{"$ref":"#/components/schemas/User"}}},"required":["id","name","role","friends"]}"""
  )

  test("a step can't use changeable data") {
    val source =
      """|import jez.http.*
         |
         |fn main(): Unit = {
         |  vl seen = MtVector[String]()
         |  vl server = Server()
         |  server.around((request, next) => { seen.add(request.path); next(request) })
         |  server.get("/") { () => "a" }
         |  print(server.answer(Request("GET", "/")).status)
         |}
         |""".stripMargin
    val problems = inFolder(folder => Compiler().compile("test.jez", source, BuildMode.Development, folder.resolve("program"), Packages.none)).left.toOption.map(_.toString).getOrElse("")
    assert(problems.contains("seen"), problems)
  }

  test("nothing leaks, wherever the work is cancelled") {
    val source =
      """|import jez.http.*
         |import jez.time.*
         |
         |fn main(): Result[Unit, Error] = {
         |  vl server = Server(port = 0)
         |  server.around(compress(10))
         |  server.get("/events") { r => Response.events { out => for (i : 1 to 3) out.send(Event("event $i")) } }
         |  server.files("/", ".")
         |  server.openApi("a")
         |  vl address = server.open()?
         |  vl work = Future { server.run(Some(1.seconds)).isOk }
         |  vl client = Client("http://$address")
         |  vl asked = Future { client.events(Request("GET", "/events"), e => true).isOk && client.get("/openapi.json").isOk && client.get("/input").isOk }
         |  sleep(20.milliseconds)
         |  server.stop(5.milliseconds)
         |  Ok(())
         |}
         |""".stripMargin
    val outcomes = runWith(source, BuildMode.Development, List(1, 4), environments = (0 to 80).map(at => Map("JEZ_CANCEL_AT" -> at.toString)).toList)
    assertEquals(outcomes.distinct, List(Outcome(0, "", "")))
  }

  private val ending =
    """|import jez.http.*
       |import jez.time.*
       |
       |fn main(): Result[Unit, Error] = {
       |  vl server = Server(port = 0)
       |  server.get("/slow") { (ms: Int) => { sleep(ms.milliseconds); "done" } }
       |  server.get("/fast") { () => "fast" }
       |  vl address = server.open()?
       |  vl work = Future { server.run() }
       |  vl client = Client("http://$address")
       |  print(client.get("/fast")?.text)
       |  vl short = Future { client.get("/slow?ms=400").map(r => (r.text, r.headers.get("Connection"))) }
       |  vl long = Future { client.get("/slow?ms=60000").isOk }
       |  sleep(150.milliseconds)
       |  vl watch = Stopwatch()
       |  server.stop(1500.milliseconds)
       |  print(short.await())
       |  print(watch.elapsed < 1400.milliseconds)
       |  print("${long.await()} ${work.await()}")
       |  print(watch.elapsed >= 1500.milliseconds && watch.elapsed < 10.seconds)
       |  print(client.get("/fast").isOk)
       |  Ok(())
       |}
       |""".stripMargin

  test("a clean end") {
    val expected = Outcome(0, "Ok(fast)\nOk((Ok(done), Some(close)))\ntrue\nfalse Ok(())\ntrue\nfalse\n", "")
    for mode <- BuildMode.values; outcome <- runWith(ending, mode, List(1, 4)) do assertEquals(outcome, expected)
    for outcome <- runWith(ending, BuildMode.Release, List(4), List("-fsanitize=thread")) do assertEquals(outcome, expected)
  }

  test("nothing waits if all requests are over") {
    val source = ending.replace("ms=60000", "ms=300")
    for outcome <- runWith(source.replace("1500.milliseconds", "30.seconds"), BuildMode.Release, List(1, 4)) do
      assertEquals(outcome.output.linesIterator.toList.slice(1, 4), List("Ok((Ok(done), Some(close)))", "true", "true Ok(())"))
  }

  test("a signal ends the server cleanly") {
    assume(!Platform.isWindows, "Java can't ask a program to end there. 'ProcessSuite' does")
    val port = Using.resource(ServerSocket(0))(_.getLocalPort)
    val source =
      s"""|import jez.http.*
          |import jez.time.*
          |
          |fn main(): Result[Unit, Error] = {
          |  vl server = Server($port)
          |  server.get("/fast") { () => "fast" }
          |  server.get("/slow") { () => { sleep(1.seconds); "done" } }
          |  server.run(Some(20.seconds))?
          |  print("clean")
          |  Ok(())
          |}
          |""".stripMargin
    inFolder { folder =>
      val (executable, output) = (folder.resolve("program"), folder.resolve("output"))
      Compiler().compile("test.jez", source, BuildMode.Release, executable, Packages.none).left.foreach(problems => fail("\n" + problems))
      def ask(path: String) = scala.util.Try(Using.resource(URI(s"http://127.0.0.1:$port$path").toURL.openStream())(stream => String(stream.readAllBytes()))).toOption
      val process = ProcessBuilder(executable.toString).redirectOutput(output.toFile).redirectErrorStream(true).start()
      try
        assert((1 to 200).exists(_ => ask("/fast").contains("fast") || { Thread.sleep(25); false }), "the server doesn't start")
        val slow = CompletableFuture.supplyAsync(() => ask("/slow"))
        Thread.sleep(300)
        process.destroy() // this sends SIGTERM
        assertEquals(slow.get(20, TimeUnit.SECONDS), Some("done"))
        assert(process.waitFor(20, TimeUnit.SECONDS), "the server doesn't end")
        assertEquals((process.exitValue(), Files.readString(output)), (0, "clean\n"))
      finally process.destroyForcibly(): Unit
    }
  }

  private lazy val files =
    """|/: 200 Headers(Content-Type: text/html; charset=utf-8, Cache-Control: no-cache) 11
       |/sub?a: 308 Headers(Location: /sub/?a) 0
       |/sub/: 200 Headers(Content-Type: text/html; charset=utf-8, Cache-Control: no-cache) 3
       |/.env: 404 Headers(Content-Type: application/problem+json) 78
       |/.git/x: 404 Headers(Content-Type: application/problem+json) 78
       |/.well-known/x.txt: 200 Headers(Content-Type: text/plain; charset=utf-8, Cache-Control: no-cache) 5
       |/%2e%2e/secret.txt: 400 Headers(Content-Type: application/problem+json) 65
       |/..%2fsecret.txt: 400 Headers(Content-Type: application/problem+json) 65
       |/s/: 200 Headers(Content-Type: text/html; charset=utf-8, Cache-Control: public, max-age=3600) 11
       |/s: 308 Headers(Location: /s/) 0
       |/big.txt/: 404 Headers(Content-Type: application/problem+json) 78
       |//sub: 404 Headers(Content-Type: application/problem+json) 78
       |/none: 404 Headers(Content-Type: application/problem+json) 78
       |/sub//index.html: 404 Headers(Content-Type: application/problem+json) 78
       |/a%00b: 400 Headers(Content-Type: application/problem+json) 65
       |/%2Fetc/hosts: 400 Headers(Content-Type: application/problem+json) 65
       |all: 200 Headers(Content-Length: 1288894, Content-Type: text/plain; charset=utf-8, Cache-Control: no-cache) 1288894
       |same tag: 304 Headers(Cache-Control: no-cache) 0
       |other tag: 200 Headers(Content-Length: 1288894, Content-Type: text/plain; charset=utf-8, Cache-Control: no-cache) 1288894
       |same time: 304 Headers(Cache-Control: no-cache) 0
       |0-4: 206 5 Some(bytes 0-4/1288894)
       |-6: 206 6 Some(bytes 1288888-1288893/1288894)
       |1288000-: 206 894 Some(bytes 1288000-1288893/1288894)
       |9999999-: 416 89 Some(bytes */1288894)
       |-0: 416 89 Some(bytes */1288894)
       |5-2: 200 1288894 None
       |0-1,3-4: 200 1288894 None
       |2-99999999: 206 1288892 Some(bytes 2-1288893/1288894)
       |+1-2: 200 1288894 None
       |: 200 1288894 None
       |Ok(1
       |2
       |3)
       |200
       |HEAD: 200 Headers(Content-Length: 1288894, Content-Type: text/plain; charset=utf-8, Cache-Control: no-cache) 0
       |""".stripMargin
