---
title: HTTP streams and WebSockets
description: Bodies of any size, server-sent events, and messages in both directions.
---

| To … | Use |
| --- | --- |
| read or send a body that is too large for the memory | [`Stream[Bytes]`](#bodies-as-streams) |
| send many values, one after the other | [`Stream[Order]`](#bodies-as-streams) as a line of JSON each |
| tell a page about news | [server-sent events](#answers-in-parts) |
| send messages in both directions | [WebSockets](#websockets) |

## Bodies as streams

A parameter `Stream[Bytes]` gets the body while the client sends it, and a result can be a [stream](/docs/library/streams/) too. So bodies of any size go through a server that needs little memory:

```jez
import jez.http.*
import jez.stream.*

record Order(id: Int, item: String)

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 0)
  server.post("/size") { (body: Stream[Bytes]) =>
    body.foldLeft(0L, (n, part) => n + part.size.toLong).map(n => "$n bytes").mapErr(e => HttpError(400, e.message))
  }
  server.post("/orders") { (orders: Stream[Order]) => orders.filter(o => o.item != "tea") }
  vl address = server.open()?
  vl running = Future { server.run() }

  vl client = Client("http://$address")
  vl parts = Stream.iterate("some text\n".toBytes, b => b).take(100000)
  print(client.send(Request.ofStream("POST", "/size", parts))?.text?)
  vl orders = Stream(Order(1, "tea"), Order(2, "milk"))
  vl answer = client.stream(Request.ofJsonStream("POST", "/orders", orders))?
  answer.jsonStream[Order]().foreach(o => print(o))?
  server.stop()
  running.await()?
  Ok(())
}
```

```text title="Output"
1000000 bytes
Order(2, milk)
```

- **`Stream[Order]` as a parameter** reads a value of JSON from each line. The client has to send `application/jsonl`.
- **[Steps](/docs/library/http/#steps-around-requests) run before the body is read,** so a sign-in can refuse a request without it. They see an empty `body`.
- **`bodySize` doesn't count here.** Each part has to arrive within `idle`. To limit the size, count it as above.
- **A body in parts can be read once.** If nobody reads all of it, an HTTP/1.1 connection ends after the answer.
- **If the stream of an answer ends with an error,** the connection breaks off, because the status is out already. So the client knows that something is missing. `recover` can send something else instead.
- **`Response.ofStream(stream, kind, status)`, `Response.ofJsonStream` and `Response.ofEvents`** make such answers with more headers or another status.

For clients:

| | |
| --- | --- |
| `Request.ofStream(method, path, stream, kind)` | Sends a body in parts, with `client.send` or `client.stream` |
| `Request.ofJsonStream(method, path, stream)` | Sends a value as JSON on each line |
| `client.stream(request)` | The answer as soon as its headers are there. `response.stream` has the body, `response.jsonStream[T]()` its lines and `response.events` server-sent events |

`client.stream` takes a connection for itself, which ends with the stream. Its `timeout` is for the headers and then for each part. Both use HTTP/1.1.

## Answers in parts

`Response.inParts(kind) { out => … }` sends what the function gives to `out.send(text)`, `out.sendBytes(bytes)` or `out.sendJson(value)`, at once. These give back false when the client is gone. `out.sendJson` puts each value on a line of its own, so `Response.inParts("application/jsonl")` can send any number of them. For values that are already there, `Response.ofJsonLines(values)` is simpler, and `jsonLines[T]()` reads such a body.

`Response.events { out => … }` is for server-sent events, which a page gets with `EventSource`:

```jez
import jez.http.*
import jez.time.*

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 0)
  server.get("/clock") { (from: Int) => Response.events { out =>
    mt n = from
    while (out.send(Event("$n", "tick", id = "$n"))) {
      n += 1
      sleep(10.milliseconds)
    }
  } }
  vl address = server.open()?
  vl running = Future { server.run() }

  vl api = Client("http://$address")
  api.events(Request("GET", "/clock?from=5"), event => {
    print("${event.name} ${event.data}")
    event.data != "7"
  })?
  server.stop(1.seconds)
  running.await()?
  Ok(())
}
```

```text title="Output"
tick 5
tick 6
tick 7
```

`Event(data, name = "message", id = "", retry = None)` is one message. After a lost connection, a browser asks again and sends the last `id` in the header `Last-Event-ID`. `out.keepAlive()` sends something that clients ignore, so that others in between don't close the connection in a long silence.

A `Client` reads events with `client.events(request, use)`, and any body in parts with `client.receive(request, use)`, until `use` gives back false. Its `timeout` is then for each part.

## WebSockets

On a WebSocket, both sides can send messages at any time. `server.socket` has a function for each connection, which lasts as long as the function runs. This is a chat with a [topic](/docs/library/streams/#one-sender-many-readers) for each message that somebody sends:

```jez
import jez.http.*
import jez.stream.*
import jez.time.*

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 0)
  vl room = Topic[String]()
  server.socket("/chat/{name}") { socket =>
    vl name = socket.request.params["name"]
    vl news = Future { room.stream.foreach(text => { socket.send(text); () }) }
    vl _ = socket.texts.foreach(text => room.send("$name: $text"))
    news.cancel()
  }
  vl address = server.open()?
  vl running = Future { server.run() }

  vl client = Client("ws://$address")
  vl anna = client.socket("/chat/anna")?
  vl ben = client.socket("/chat/ben")?
  while (room.readers < 2) sleep(1.milliseconds)
  anna.send("hello")
  print(ben.texts.headOption())
  ben.send("hi")
  print(anna.texts.take(2).toVector())
  anna.close()
  ben.close()
  server.stop()
  running.await()?
  Ok(())
}
```

```text title="Output"
Ok(Some(anna: hello))
Ok(Vector(anna: hello, ben: hi))
```

Both sides have the same `WebSocket`, and several `Future`s can use it at once:

| | |
| --- | --- |
| `socket.texts` | A stream of the texts that arrive |
| `socket.jsonMessages[T]()` | The same, with each one read from JSON |
| `socket.messages` | Texts and bytes, as `Message.Text(text)` and `Message.Binary(bytes)` |
| `socket.send(text)`, `sendBytes`, `sendJson` | Send a message, and give back whether the connection is still open |
| `socket.close(code = 1000, reason = "")` | Says goodbye, and waits up to 2 seconds for the answer |
| `socket.closing` | The `code` and `reason` of the other side, after it has closed |
| `socket.request` | The request that began this, with `params`, headers and what steps have noted |

- **The streams end when the connection closes.** They end with an error if it broke off, or if the other side broke the rules.
- **Nothing piles up.** If this side doesn't read, the other one has to wait, and `send` waits if the other side is slower.
- **[Steps](/docs/library/http/#steps-around-requests) run before a connection opens,** so a sign-in works as for all other routes.
- **Only pages of the same host can connect.** Browsers send cookies with these requests too, so the page of a stranger could otherwise act for the user. `server.socket(path, chat, origins = Vector("https://example.com"))` allows others, and `"*"` all of them. Programs that aren't browsers can always connect.
- **`protocols = Vector("chat.v2", "chat.v1")`** names what the messages can mean. The connection gets the first one that the client knows, as `socket.protocol`.
- **A message can have up to `bodySize`,** which is 10 MB if the server's `limits` don't say otherwise.
- **After a silence as long as `idle`,** each side asks whether the other one still lives. If no answer comes in the same time, the connection ends.
- **When a server stops,** it says goodbye with the code 1001.

A client also knows the addresses `wss://…`, `http://…` and `https://…`. In a browser, it is `new WebSocket("wss://example.com/chat/anna")`. WebSockets use HTTP/1.1, which browsers choose by themselves, and messages aren't compressed.
