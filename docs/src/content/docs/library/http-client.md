---
title: HTTP clients
description: Sending requests, and reading the answers.
---

A `Client` sends requests to other servers, and turns JSON into records:

```jez
import jez.http.*

record Tea(name: String, price: Double)

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 0)
  server.get("/teas/{name}") { (name: String) => if (name == "mint") Some(Tea(name, 4.5)) else None }
  vl address = server.open()?
  vl running = Future { server.run() }

  vl api = Client("http://$address")
  print(api.get("/teas/mint").json[Tea]()?)
  api.get("/teas/soup") match {
    case Ok(answer) => print(answer.status)
    case Err(error) => print("${error.status}: ${error.message}")
  }
  server.stop()
  running.await()?
  Ok(())
}
```

```text title="Output"
Tea(mint, 4.5)
404: GET /teas/soup: 404 Not Found
```

The server in this sample is only there so that it can run anywhere.

## Clients

`Client(base, timeout = 30.seconds, headers = Headers(), limits = HttpLimits(), redirects = 10, trust = None)` puts `base` before each path, so with `https://a.example/v1` the path `/users` is `https://a.example/v1/users`. A path can also be a complete address, and without a `base` it has to be.

| | |
| --- | --- |
| `client.get(path, query, headers)` | `query = Vector("name" -> "Anna")` is written behind the path. `delete` is the same |
| `client.post(path, body, headers)` | Sends the body as JSON. There are also `put` and `patch` |
| `.json[User]()` | Reads the answer from JSON, directly on the result of these |
| `client.send(request)` | Sends any `Request` |

All but `send` give an `HttpError` for a status from 400 on. Its `response` is what the server answered. `send` gives back every answer, and only has an error if there is none.

- **Connections stay open** for up to 30 seconds and are used again. Several `Future`s can share a client.
- **Answers with gzip** are asked for and unpacked, up to the limit `bodySize`.
- **`timeout` is for all of a request,** with connecting, redirects and the whole answer.
- **Redirects** are followed, up to 10. After 303, and for a `POST` after 301 or 302, the client goes on with `GET` and without a body. After 307 and 308, it sends the same request again. It can't do that with a body in parts, so then it gives back the answer with the redirect.
- **`headers` only go to the server of `base`,** so a key for it is safe there. After a redirect to another server, `Authorization` and `Cookie` aren't sent either.
- **If a connection that was open already ends without an answer,** the client tries once more with a new one. It doesn't do that for `POST` and `PATCH`, because the server could have done the work.

`Url.encode(text)` makes a text safe for a part of a path, and `Url.query("name" -> "Anna", …)` makes a query.
