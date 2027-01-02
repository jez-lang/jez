---
title: HTTP in detail
description: https, HTTP/2, requests and responses, limits and errors.
---

This holds for [servers](/docs/library/http/) and [clients](/docs/library/http-client/).

## Messages

| | |
| --- | --- |
| `Request(method, target, headers, body)` | `target` is the address without the host, such as `/users?name=Anna` |
| `request.path`, `request.queryText` | The two parts of `target`, still with `%` for special characters |
| `request.query("name")` | The first value with this name in the query, or `None`. `queries` has all pairs |
| `request.params["id"]` | A part of the path, in a server with routes |
| `request.cookie("session")` | The first cookie with this name |
| `request.json[NewUser]()` | The body from JSON. The error is 400 with all mistakes, or 415 without `Content-Type: application/json` |
| `Response(status, headers, body)` | `isSuccess` is true from 200 to 299 |
| `Response.ofText(text, status = 200)` | An answer with text in UTF-8 |
| `Response.ofJson(value, status = 200)` | An answer with JSON |
| `response.json[User]()` | The body from JSON, with the error 502 if it is wrong |
| `text` | The body of either as text, or an error if it isn't UTF-8 |

`response.withHeader(name, value)` gives back the answer with another header.

Headers and body can be left out. The body of a request is always there as a whole, as `Bytes`.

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

## https

A `Client` only needs an address with `https://`. For a server, `Certificate.read` of [`jez.net`](/docs/library/network/#tls) reads its certificate and key:

```jez
import jez.http.*
import jez.net.*

fn serve(): Result[Unit, Error] = {
  vl certificate = Certificate.read("cert.pem", "key.pem")?
  vl server = Server(port = 8443, certificate = Some(certificate))
  server.get("/hello") { () => "Hello" }
  server.run()
}

fn main(): Unit = serve() match {
  case Ok(_)  => ()
  case Err(e) => print(e.message)
}
```

```text title="Output"
can't read cert.pem: No such file or directory
```

- **A client checks who the server is.** Its certificate has to be for this name, not too old, and signed by someone the system trusts. `Client(base, trust = Some(Trust.read("company.pem")?))` also trusts the certificates in a file. The check can't be switched off.
- **A redirect from https to http** isn't followed. The client gives back the answer with the redirect.
- **A new certificate** doesn't need a new start of the server: read it and call `server.renew(certificate)`. Requests on open connections go on.
- **A server speaks either https or http.** For both, run two of them.

https needs OpenSSL 3, as [Network](/docs/library/network/#tls) explains.

## HTTP/2

Programs don't have to do anything for it:

- **With https,** both sides agree on it while they greet each other. Browsers, `curl` and the `Client` of jez all use HTTP/2 then.
- **Without https,** a server also understands clients that start with HTTP/2, as with `curl --http2-prior-knowledge`. That is for proxies in front of it. A `Client` uses HTTP/1.1 for `http://`.

Many requests share a connection, and answers come in any order. A server works on up to 100 requests of one connection at the same time, each in its own `Future`. If a client gives up a request, its `Future` is cancelled. The order of the work on a connection isn't fixed, unlike with HTTP/1.1.

Handlers see the same `Request`, with a `Host`. `client.stream`, `client.receive`, `client.events`, bodies in parts from a client and `HttpConnection` stay with HTTP/1.1.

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

With HTTP/2, these also hold for each request, and headers that are much too large end the connection. Unfinished bodies on one connection share `bodySize`: over that, only the oldest one goes on.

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

## One connection

Below servers and clients is `HttpConnection`, for one [`Connection`](/docs/library/network/). It is useful for something that `Server` can't do, such as an answer in parts:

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
