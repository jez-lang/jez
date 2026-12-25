---
title: HTTP
description: Requests and answers of HTTP/1.1, as a server or as a client.
---

`jez.http` reads and writes the messages of HTTP/1.1. So far, that is the lowest layer: one `HttpConnection` on a [`Connection`](/jez/library/network/). A server with routes, a client for addresses, and https are planned.

```jez
import jez.http.*
import jez.net.*

fn answer(connection: Connection): Unit = {
  vl http = HttpConnection(connection)
  mt goesOn = true
  while (goesOn) http.readRequest() match {
    case Ok(Some(request)) =>
      vl response = request.path match {
        case "/hello" => Response.ofText("Hello, ${request.query}!")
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

## Messages

| | |
| --- | --- |
| `Request(method, target, headers, body)` | `target` is the address without the host, such as `/users?name=Anna`. `path` and `query` are its two parts, still with `%` for special characters |
| `Response(status, headers, body)` | `isSuccess` is true from 200 to 299 |
| `Response.ofText(text, status = 200)` | An answer with text in UTF-8 |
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

## As a server

| | |
| --- | --- |
| `http.readRequest()` | Waits for the next request. `None` if the client has finished, or has sent nothing for a while |
| `http.write(response)` | Answers the last request |
| `http.startParts(response)`, `http.writePart(bytes)`, `http.endParts()` | Answers in parts, if the size isn't known before |
| `http.reject(error)` | Tells the client what was wrong with its request, and ends the connection |
| `http.isOpen` | Whether another message can follow |
| `http.close()` | Ends the connection so that the last answer still arrives. This can wait for the client for up to 2 seconds |

Answers to `HEAD` and those with the status 204 or 304 go out without their body.

## As a client

`http.send(request)` and `http.readResponse()` belong together. If `http.isOpen` is still true after that, the same connection can take the next request.

## Limits

`HttpConnection(connection, HttpLimits(bodySize = 1000000L))` changes one of these:

| Limit | Default | What a client gets that goes over it |
| --- | --- | --- |
| `headSize` | 32,768 bytes for the first line and the headers | 431, or 414 if the address is too long |
| `headerCount` | 100 | 431 |
| `bodySize` | 10 MB | 413 |
| `idle` | 60 seconds without a new request | The connection ends |
| `headTime` | 10 seconds for all of the headers | 408 |
| `bodyTime` | 5 minutes for all of the body | 408 |

The times are for the whole, so sending one byte now and then doesn't help. All limits except `idle` are also for the answers that a client reads. How long it waits for an answer to start is the `timeout` of the connection.

## Errors

An `HttpError` has a `message` and a `status`:

| Status | Meaning |
| --- | --- |
| 400 and others from 400 on | The request is wrong. `reject` answers with this status |
| 408, 504 | The client or the server took too long |
| 502 | The server's answer is wrong |
| 0 | The connection has failed |

If two servers in a row understand a request differently, someone can hide a second request in it. So everything that isn't clear is an error, even if other servers allow it: lines that end without CR LF, headers that go on in the next line, a space before the colon, two lengths, a length together with chunks, a missing or second `Host`, or a length after the body.
