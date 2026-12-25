---
title: HTTP
description: Servers with a function for each path, and clients.
---

`jez.http` has servers with a function for each path, and clients. They speak HTTP/1.1. https, annotations for routes and HTTP/2 are planned.

```jez
import jez.http.*
import jez.json.*

record User(id: Int, name: String)
record NewUser(name: String)

class Store {
  mt users = Map(1 -> User(1, "Anna"))
}

fn find(store: Shared[Store], id: Int): Response = store.use { s => s.users.get(id) } match {
  case Some(user) => Response.ofJson(user)
  case None       => HttpError(404, "there is no user $id").toResponse
}

fn create(store: Shared[Store], request: Request): Response = request.json[NewUser]() match {
  case Err(e)   => e.toResponse
  case Ok(made) =>
    vl user = store.use { s =>
      vl user = User(s.users.size + 1, made.name)
      s.users = s.users.updated(user.id, user)
      user
    }
    Response.ofJson(user, 201)
}

fn main(): Result[Unit, Error] = {
  vl store = Shared(Store())
  vl server = Server(port = 0)
  server.get("/health") { r => Response.ofText("ok") }
  server.get("/users/{id}") { r => find(store, r.params["id"].toInt.getOrElse(0)) }
  server.post("/users") { r => create(store, r) }
  vl address = server.open()?
  vl running = Future { server.run() }

  vl api = Client("http://$address")
  print(api.get("/health")?.text)
  print(api.post("/users", NewUser("Bo")).json[User]())
  print(api.get("/users/2").json[User]())
  print(api.get("/users/3"))
  server.stop()
  running.await()?
  Ok(())
}
```

```text title="Output"
Ok(ok)
Ok(User(2, Bo))
Ok(User(2, Bo))
Err(HttpError(404, GET /users/3: 404 Not Found))
```

A program that is only a server needs neither `open` nor a `Future`: `server.run()` goes on until something calls `stop`.

## Servers

`Server(port = 8080, host = "127.0.0.1", limits = HttpLimits(), connections = 10000)` only takes connections from the same computer. `host = "0.0.0.0"` takes them from everywhere. With port 0, the system chooses a free one.

| | |
| --- | --- |
| `server.get(path) { request => … }` | Answers `GET` for this path, and `HEAD` too. There are also `post`, `put`, `patch` and `delete` |
| `server.route(method, path) { request => … }` | The same for any method |
| `server.open()` | Takes the port and gives back the address. `run` does this too |
| `server.run()` | Answers requests until `stop`. It is an error if the port isn't free |
| `server.stop()` | Ends `run` and all connections, also those with a request that isn't answered yet |
| `server.answer(request)` | What the server would answer, without a connection. This is useful for tests |

A path can have names for its parts, and `request.params` has what was there:

| Path | Fits |
| --- | --- |
| `/users/me` | Only this |
| `/users/{id}` | Any one part that isn't empty. `%20` and the like are already read |
| `/files/{path*}` | All parts that are left, also none |

If several fit, a written part goes before `{id}`, and that before `{path*}`. The order of the routes doesn't matter. Two routes for the same requests stop the program, and so does a route that comes after the start. `/users` and `/users/` are different paths.

The server answers these itself, with JSON such as `{"title":"Not Found","status":404,"detail":"…"}` (RFC 9457):

| Status | When |
| --- | --- |
| 400 | The path has a wrong `%`, a control character, or `.` or `..` as a part |
| 404 | No route has this path |
| 405 | Routes have this path, but not with this method. `Allow` has those that are there, as for `OPTIONS` |

Over the limit of `connections`, a new one gets 503 and ends.

Many requests run at the same time, so a route can only use what can't change, and `Shared`. That is the rule of a [`Future`](/jez/library/concurrency/). A stop of the program in a route, for example for a wrong index, ends the whole server. Return an `HttpError` with `toResponse` for errors that you expect.

## Clients

`Client(base, timeout = 30.seconds, headers = Headers(), limits = HttpLimits(), redirects = 10)` puts `base` before each path. A path can also be a complete address, and without a `base` it has to be.

| | |
| --- | --- |
| `client.get(path, query, headers)` | `query = Vector("name" -> "Anna")` is written behind the path. `delete` is the same |
| `client.post(path, body, headers)` | Sends the body as JSON. There are also `put` and `patch` |
| `.json[User]()` | Reads the answer from JSON, directly on the result of these |
| `client.send(request)` | Sends any `Request` |

All but `send` give an `HttpError` for a status from 400 on. Its `response` is what the server answered. `send` gives back every answer, and only has an error if there is none.

- **Connections stay open** for up to 30 seconds and are used again. Several `Future`s can share a client.
- **`timeout` is for all of a request,** with connecting, redirects and the whole answer.
- **`headers` only go to the server of `base`,** so a key for it is safe there. After a redirect to another server, `Authorization` and `Cookie` aren't sent either.
- **If a connection that was open already ends without an answer,** the client tries once more with a new one. It doesn't do that for `POST` and `PATCH`, because the server could have done the work.

`Url.encode(text)` makes a text safe for a part of a path, and `Url.query("name" -> "Anna", …)` makes a query.

## Messages

| | |
| --- | --- |
| `Request(method, target, headers, body)` | `target` is the address without the host, such as `/users?name=Anna` |
| `request.path`, `request.queryText` | The two parts of `target`, still with `%` for special characters |
| `request.query("name")` | The first value with this name in the query, or `None`. `queries` has all pairs |
| `request.params["id"]` | A part of the path, in a server with routes |
| `request.json[NewUser]()` | The body from JSON. The error is 400 with all mistakes, or 415 without `Content-Type: application/json`. A page of a stranger can make a browser send a body, but not with this type |
| `Response(status, headers, body)` | `isSuccess` is true from 200 to 299 |
| `Response.ofText(text, status = 200)` | An answer with text in UTF-8 |
| `Response.ofJson(value, status = 200)` | An answer with JSON |
| `response.json[User]()` | The body from JSON, with the error 502 if it is wrong |
| `text` | The body of either as text, or an error if it isn't UTF-8 |

Headers and body can be left out. A body is always there as a whole, as `Bytes`.

`Headers` keep their order. Small and capital letters are the same in names, and a name can be there several times:

```jez
import jez.http.*

fn main(): Unit = {
  vl headers = Headers("Accept" -> "text/html", "accept" -> "text/plain")
  print(headers.get("ACCEPT"))
  print(headers.all("Accept"))
  print(headers.updated("Accept", "*/*").add("X-Id", "7"))
}
```

```text title="Output"
Some(text/html)
Vector(text/html, text/plain)
Headers(Accept: */*, X-Id: 7)
```

Line ends in a value become spaces, so nobody can add a header with them. A wrong name stops the program.

`HttpConnection` writes `Content-Length`, `Transfer-Encoding` and `Connection` itself. It leaves out your own, except that `"Connection" -> "close"` ends the connection after the message. It also adds `Date` or `Host` if you don't.

## One connection

Below servers and clients is `HttpConnection`, for one [`Connection`](/jez/library/network/). It is useful for something that `Server` can't do, such as an answer in parts:

```jez
import jez.http.*
import jez.net.*

fn answer(connection: Connection): Unit = {
  vl http = HttpConnection(connection)
  mt goesOn = true
  while (goesOn) http.readRequest() match {
    case Ok(Some(request)) =>
      vl response = request.path match {
        case "/hello" => Response.ofText("Hello, ${request.queryText}!")
        case _        => Response(404)
      }
      goesOn = http.write(response).isOk && http.isOpen
    case Ok(None) => goesOn = false
    case Err(e) =>
      http.reject(e)
      goesOn = false
  }
  http.close()
}

fn main(): Result[Unit, Error] = {
  vl listener = Listener.open(0)?
  vl server = Future { listener.serve(answer) }

  vl http = HttpConnection(Connection.open("localhost", listener.address.port)?)
  http.send(Request("GET", "/hello?Anna"))?
  vl response = http.readResponse()?
  print("${response.status} ${response.text}")
  http.send(Request("GET", "/other"))?
  print(http.readResponse()?.status)
  Ok(())
}
```

```text title="Output"
200 Ok(Hello, Anna!)
404
```

As a server:

| | |
| --- | --- |
| `http.readRequest()` | Waits for the next request. `None` if the client has finished, or has sent nothing for a while |
| `http.write(response)` | Answers the last request |
| `http.startParts(response)`, `http.writePart(bytes)`, `http.endParts()` | Answers in parts, if the size isn't known before |
| `http.reject(error)` | Tells the client what was wrong with its request, and ends the connection |
| `http.isOpen` | Whether another message can follow |
| `http.close()` | Ends the connection so that the last answer still arrives. This can wait for the client for up to 2 seconds |

Answers to `HEAD` and those with the status 204 or 304 go out without their body.

As a client, `http.send(request)` and `http.readResponse()` belong together. If `http.isOpen` is still true after that, the same connection can take the next request.

## Limits

`HttpLimits(bodySize = 1000000L)` changes one of these. `Server`, `Client` and `HttpConnection` take it as `limits`:

| Limit | Default | What a client gets that goes over it |
| --- | --- | --- |
| `headSize` | 32,768 bytes for the first line and the headers | 431, or 414 if the address is too long |
| `headerCount` | 100 | 431 |
| `bodySize` | 10 MB | 413 |
| `idle` | 60 seconds without a new request | The connection ends |
| `headTime` | 10 seconds for all of the headers | 408 |
| `bodyTime` | 5 minutes for all of the body | 408 |

The times are for the whole, so sending one byte now and then doesn't help. All limits except `idle` are also for the answers that a client reads. A `Client` has its `timeout` instead of the times. An `HttpConnection` waits for the start of an answer for the `timeout` of the connection.

## Errors

An `HttpError` has a `message`, a `status`, and for a `Client` the `response` of the server if there was one:

| Status | Meaning |
| --- | --- |
| 400 and others from 400 on | The request is wrong. `reject` answers with this status |
| 408, 504 | The client or the server took too long |
| 502 | The server's answer is wrong |
| 0 | The connection has failed, or the address is wrong |

If two servers in a row understand a request differently, someone can hide a second request in it. So everything that isn't clear is an error, even if other servers allow it: lines that end without CR LF, headers that go on in the next line, a space before the colon, two lengths, a length together with chunks, a missing or second `Host`, or a length after the body.
