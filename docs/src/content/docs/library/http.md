---
title: HTTP servers
description: Routes as functions or controllers, steps, files, cookies and OpenAPI.
---

`jez.http` has servers and clients. The routes of a server are functions for paths, or classes with annotations. Both speak HTTP/1.1 and [HTTP/2](/docs/library/http-details/#http2), also as [https](/docs/library/http-details/#https).

This is a whole server. Every request to `/hello/…` gets an answer, and all others a 404:

```jez title="Needs a free port"
import jez.http.*

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 8080)
  server.get("/hello/{name}") { (name: String) => "Hello, $name!" }
  server.run()
}
```

While it runs, `curl localhost:8080/hello/Ann` prints `Hello, Ann!`.

## A larger one

A controller keeps the routes for one thing together. This program is its own client, to show the answers:

```jez
import jez.http.*
import jez.json.*

record User(id: Int, name: String)
record NewUser(name: String)

class Store {
  mt users = Map(1 -> User(1, "Anna"))
}

@path("/users")
class Users(store: Shared[Store]) extends Controller {
  @get("/{id}")
  fn find(id: Int): User+ = store.use { s => s.users.get(id) }

  @get
  fn search(name: String+, limit: Int = 20): Vector[User] =
    store.use { s => s.users.values.toVector }.filter(u => name.isEmpty || name == Some(u.name)).take(limit)

  @post
  fn create(user: NewUser): Created[User] = {
    vl made = store.use { s =>
      vl one = User(s.users.size + 1, user.name)
      s.users = s.users.updated(one.id, one)
      one
    }
    Created(made, Some("/users/${made.id}"))
  }
}

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 0)
  server.add(Users(Shared(Store())))
  server.get("/health") { () => "ok" }
  server.get("/twice/{n}") { (n: Int) => n * 2 }
  vl address = server.open()?
  vl running = Future { server.run() }

  vl api = Client("http://$address")
  print(api.get("/twice/21")?.text)
  print(api.post("/users", NewUser("Bo")).json[User]())
  print(api.get("/users", Vector("name" -> "Bo")).json[Vector[User]]())
  print(api.get("/users/3"))
  server.stop()
  running.await()?
  Ok(())
}
```

```text title="Output"
Ok(42)
Ok(User(2, Bo))
Ok(Vector(User(2, Bo)))
Err(HttpError(404, GET /users/3: 404 Not Found))
```

A program that is only a server needs neither `open` nor a `Future`: `server.run()` goes on until something calls `stop`.

## Routes

`Server(port = 8080, host = "127.0.0.1", limits = HttpLimits(), connections = 10000, certificate = None)` only takes connections from the same computer. `host = "0.0.0.0"` takes them from everywhere. With port 0, the system chooses a free one.

| | |
| --- | --- |
| `server.get(path) { … }` | Answers `GET` for this path with a function, and `HEAD` too. There are also `post`, `put`, `patch` and `delete` |
| `server.route(method, path) { … }` | The same for any method |
| `server.add(controller, under = "")` | Adds all routes of a [controller](#controllers). With `under = "/api"`, their paths start with that. It also takes a `List` of controllers |
| `server.open()` | Takes the port and gives back the address. `run` does this too |
| `server.around(step, under = "")` | Puts a [step](#steps-around-requests) around the routes, for example to sign in |
| `server.files(path, folder)` | Answers with the [files](#files) of a folder |
| `server.openApi(title)` | Answers with a [description](#openapi) of all routes |
| `server.run(grace = None)` | Answers requests until `stop`. It is an error if the port isn't free |
| `server.renew(certificate)` | Uses another certificate for [https](/docs/library/http-details/#https) from now on |
| `server.stop(grace = Duration.zero)` | Ends `run` and all connections, after [this time](#a-clean-end) for requests that aren't answered yet |
| `server.answer(request)` | What the server would answer, without a connection. This is useful for tests |

A path can have names for its parts:

| Path | Fits |
| --- | --- |
| `/users/me` | Only this |
| `/users/{id}` | Any one part that isn't empty. `%20` and the like are already read |
| `/files/{path*}` | All parts that are left, also none |

If several fit, a written part goes before `{id}`, and that before `{path*}`. The order of the routes doesn't matter. Two routes for the same requests stop the program, unless the compiler already sees them in one controller, and so does a route that comes after the start. `/users` and `/users/` are different paths.

The server answers these itself, with JSON such as `{"title":"Not Found","status":404,"detail":"…"}` (RFC 9457):

| Status | When |
| --- | --- |
| 400 | The path has a wrong `%`, a control character, or `.` or `..` as a part |
| 404 | No route has this path |
| 405 | Routes have this path, but not with this method. `Allow` has those that are there, as for `OPTIONS` |

Over the limit of `connections`, a new one gets 503 and ends.

Many requests run at the same time, so a route can only use what can't change, and `Shared`. That is the rule of a [`Future`](/docs/library/concurrency/). A stop of the program in a route, for example for a wrong index, ends the whole server. Return a `Result` for errors that you expect.

## Parameters

The compiler sees the names and types of a function's parameters, and makes the code that reads them. The function can be written in the call, or be one with a name, as in `server.get("/users/{id}", find)`. A parameter gets its value from the first of these that fits:

| Parameter | Value |
| --- | --- |
| Has `@header("X-Reason")` or `@cookie("session")` before it | That header or cookie |
| Is a `Request` | All of the request. A function that has only this one can leave out its type: `r => …` |
| Has the name of a part of the path | That part |
| Is a number, `Bool`, text, date, or an enum whose cases have no fields | From the query, as in `?limit=5` |
| Is `Bytes` | The body as it is |
| Is anything else | The body, from JSON |

An optional one can be missing, and one with a default too. `@name("page-size")` before a parameter gives it another name in the query or the path. Annotations are only possible in functions with a name.

If values are missing or wrong, the client gets the status 400 with all of these mistakes at once. A body without `Content-Type: application/json` gives 415. A page of a stranger can make a browser send a body, but not with this type.

It is an error of the program, which the compiler reports, if a part of the path has no parameter, if two parameters would be the body, or if a type can't be read. For this, the path has to be written in the call.

## Results

| Result | Answer |
| --- | --- |
| `String`, `Bytes` | 200 with the text or the bytes |
| `T+` | 404 for `None` |
| `Unit` | 204 without a body |
| `Created[T]` | 201 with the value as JSON. `Created(user, Some("/users/7"))` also sends the address as `Location` |
| `Result[T, E]` | The answer for the value, or for the error |
| `Stream[T]` | A value as JSON on each line, while they come. `Stream[Bytes]` sends the bytes, and `Stream[Event]` server-sent events |
| `Response` | Exactly this |
| Anything else | 200 with JSON |

An error needs `fn status: Int`, or it is an `HttpError`. If it has a `message`, the client gets that, so it should say nothing secret:

```jez
import jez.http.*

enum ShopError extends Error {
  case Closed, SoldOut
  fn status: Int = this match { case Closed => 503; case SoldOut => 409 }
  fn message: String = this match { case Closed => "we open at 9"; case SoldOut => "nothing is left" }
}

fn buy(item: String, count: Int = 1): Result[String, ShopError] =
  if (count > 5) Err(ShopError.SoldOut) else Ok("$count x $item")

fn main(): Unit = {
  vl server = Server()
  server.post("/buy/{item}", buy)
  for (target : Vector("/buy/tea", "/buy/tea?count=9", "/buy/tea?count=many")) {
    vl answer = server.answer(Request("POST", target))
    print("${answer.status} ${answer.text.getOrElse("")}")
  }
}
```

```text title="Output"
200 1 x tea
409 {"title":"Conflict","status":409,"detail":"nothing is left"}
400 {"title":"Bad Request","status":400,"detail":"count: expected a whole number, found \"many\""}
```

## Controllers

A controller is a class that extends `Controller`, and only a class can be one. Its routes are the methods with one of the annotations `@get`, `@post`, `@put`, `@patch` and `@delete`. They have a path, or answer at the path of the class. `@path("/users")` before the class is what all of its paths start with.

What the class needs are its arguments, as in `Users(store)`, so `main` shows how the parts of a program belong together. With [`@service`](/docs/language/services/) before the classes, the compiler does this, and `server.add` can take all controllers of the project at once. One object answers all requests, also at the same time. So it can't have fields that change, only `Shared`, and the compiler checks that.

`Controller` is also a type like others, so a function can choose one, and a list can hold several:

```jez
import jez.http.*

class Health extends Controller {
  @get("/health")
  fn health(): String = "fine"
}

@path("/teas")
class Teas(names: Vector[String]) extends Controller {
  @get("/{id}")
  fn find(id: Int): String+ = if (id < names.size) Some(names[id]) else None
}

fn controllers(names: Vector[String]): List[Controller] = List(Health(), Teas(names))

fn main(): Unit = {
  vl server = Server()
  server.add(controllers(Vector("Mint", "Rooibos")), under = "/api")
  print(server.answer(Request("GET", "/api/health")).text)
  print(server.answer(Request("GET", "/api/teas/1")).text)
}
```

```text title="Output"
Ok(fine)
Ok(Rooibos)
```

## Steps around requests

`server.around(step, under = "")` puts a function around all routes, or those whose path starts with `under`. It gets the request and a function for the rest of the way. So it can answer itself, change the request or change the answer. The first step is around all others.

```jez
import jez.http.*
import jez.json.*

record Order(id: Int, tea: String, count: Int = 1)

fn main(): Unit = {
  vl server = Server()
  server.around(logRequests(line => print("log: ${line.split(" ").drop(2).take(3).join(" ")}")))
  server.around(bearerAuth(token => if (sameSecret(token, "t-123")) Some("anna") else None), under = "/orders")
  server.around((request, next) => next(request).withHeader("X-Shop", "tea"))
  server.get("/orders/{id}") { (id: Int, request: Request) => Order(id, "for ${request.note("user")}") }
  server.openApi("Tea shop")

  print(server.answer(Request("GET", "/orders/7")).status)
  vl answer = server.answer(Request("GET", "/orders/7", Headers("Authorization" -> "Bearer t-123")))
  print(answer.headers.get("X-Shop"))
  print(answer.json[Order]())
  vl api = server.answer(Request("GET", "/openapi.json")).json[Json]().getOrElse(Json.Null)
  print(api.components.schemas.Order.required)
}
```

```text title="Output"
log: GET /orders/7 401
401
log: GET /orders/7 200
Some(tea)
Ok(Order(7, for Some(anna), 1))
log: GET /openapi.json 200
["id","tea"]
```

| Step | What it does |
| --- | --- |
| `logRequests(write = print)` | Gives `write` a line with the time, the client, the method, the path, the status and how long it took. The query isn't in it, because it can have secrets |
| `basicAuth((name, password) => …, realm = "jez")` | Asks for a name and a password. Without a right one, the answer is 401. `request.note("user")` is the name |
| `bearerAuth(token => …)` | The same for a token. The function gives back whose it is, or `None` |
| `cors(origins, methods, headers, exposed, credentials = false, maxAge = 10.minutes)` | Lets pages of other origins, such as `https://app.example.com`, use the server. `"*"` stands for all |
| `onlyOwnPages(trusted = Vector())` | Answers 403 if a page of another site has made a browser send a request that changes something. A server that knows its users by a cookie needs this |
| `compress(least = 1000)` | Sends texts from this size on with gzip, to those who can read it |

`sameSecret(a, b)` compares two texts in a time that doesn't say how much of them is the same. `request.withNote(name, text)` leaves a note for the steps and routes behind, and `request.note(name)` reads it. `request.remote` is the address of the client.

`under` compares the parts of a path as the routes do, so `/%6frders/7` can't get around a step. Steps are used by many requests at once, so the compiler checks them like routes.

## Files

`server.files("/static", "public", maxAge = 1.hours)` answers with the files in the folder `public`. For a folder in it, that is its `index.html`.

- **Browsers ask each time** whether a file has changed, and get 304 if not. With `maxAge`, they don't ask for that long.
- **Parts:** a client can go on with a download, or jump in a video.
- **Large files** go out in parts and need no memory for the whole.
- **Hidden files** such as `.env` aren't there for clients, except in `.well-known`. No path leads out of the folder. But a link in the folder can, if someone has put it there.

`Response.ofFile(path, request, kind = "")` answers with one file. Without `request`, it can't answer with 304 or a part. The `Content-Type` comes from the name, or is `kind`.

## Cookies and forms

`response.withCookie(Cookie("session", token, Some(8.hours)))` sends a cookie, and `response.withoutCookie("session")` makes a browser forget it. `Cookie(name, value, maxAge = None, path = "/", domain = None, isSecure = true, isHidden = true, sameSite = "Lax")` has safe rules by default: it only comes back over https, scripts can't read it, and forms of other sites don't send it. `request.cookie("session")` reads it.

| | |
| --- | --- |
| `request.form` | The fields of a form, as pairs of texts |
| `request.formParts` | All parts of a form with files. A `FormPart` has `name`, `body`, `fileName` and `kind`. `fileName` is what the client says, so it isn't safe as a path |
| `Request.ofForm(path, "name" -> "Anna")` | A request with a form, for `client.send` |
| `Request.ofParts(path, FormPart("photo", bytes, Some("a.png"), "image/png"))` | The same with files |

## A clean end

`server.stop()` ends everything at once. `server.stop(10.seconds)` takes no new requests, and gives those that have started this time to finish. `run` gives back when all of them are over.

`server.run(Some(10.seconds))` does the same when the system ends the program (SIGTERM), or for Ctrl-C. So a new version of a server can take over without losing a request. A second Ctrl-C ends the program at once.

## OpenAPI

`server.openApi("Tea shop", version = "1.0.0", path = "/openapi.json")` answers with a description of all routes in OpenAPI 3.1. Other programs make documentation or clients of it. The compiler knows the parameters, bodies and results of the routes, so nothing has to be written twice. Annotations such as `@name` count too.

- **A route that gives back a `Response`** has an unknown answer there.
- **Files** and the description itself aren't in it.
- **The names** of functions and methods are the `operationId`, and the class of a controller is the tag.

## All functions

The API has everything about [`jez.http`](/docs/api/jez.http/).
