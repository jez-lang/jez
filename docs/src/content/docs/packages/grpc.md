---
title: gRPC and Protocol Buffers
description: Calls between programs, and the compact messages that they use.
---

## Protocol Buffers

A message in this format has numbers for its fields instead of names. `jez add protobuf` adds the package. A `Codec` says which field of a record has which number:

```jez
import protobuf.*

record Point(x: Long, name: String)

vl points = Codec[Point](
  p => Vector(Field.Varint(1, p.x), Field.Data(2, p.name.toBytes)),
  fields => {
    mt point = Point(0, "")
    for (field : fields) field match {
      case Field.Varint(1, x)   => point = point.copy(x = x)
      case Field.Data(2, bytes) => point = point.copy(name = bytes.toText?)
      case _                    => ()
    }
    Ok(point)
  }
)

fn main(): Result[Unit, Error] = {
  vl bytes = points.encode(Point(150, "A"))?
  print(bytes.toHex)
  print(points.decode(bytes)?)
  Ok(())
}
```

```text title="Output"
089601120141
Point(150, A)
```

- **Numbers are for ever.** Other programs and old files know a field by its number, so never give it to another one.
- **Unknown fields** end up in the `case _`, so a message of a newer program can still be read.
- **`Field`** has the four forms of the format: `Varint` for whole numbers, `Bool` and enums, `Data` for texts, bytes, other messages and packed lists, and `Fixed32` and `Fixed64`.
- **`sint32` and `sint64`** need `Proto.zigZag(n)` for writing and `Proto.signed(n)` for reading.
- **Not in it yet:** reading `.proto` files.

The API has everything about [`protobuf`](/docs/api/protobuf/).

## gRPC

`jez add grpc` adds the package. It uses libcurl with HTTP/2, which macOS and most kinds of Linux have. The variable `JEZ_LIBCURL` can name another one. Windows needs that: the libcurl of Git may lack HTTP/2, and the one from [curl.se](https://curl.se/windows/) or MSYS2 has it.

A method is a route of a [server](/docs/library/http/). Three functions say how to read the message, what to do, and how to write the answer. This one answers with the bytes in reverse:

```jez title="Needs libcurl"
import grpc.*
import jez.http.Server

fn same(bytes: Bytes): Result[Bytes, Error] = Ok(bytes)

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 0)
  server.post("/demo.Texts/Turn", GrpcService.unary[Bytes, Bytes](same, bytes => Ok(bytes.reversed), same))
  vl address = server.open()?
  vl running = Future { server.run() }

  vl client = Grpc("http://$address")
  print(client.unary[Bytes, Bytes]("/demo.Texts/Turn", Bytes(1, 2, 3), same, same)?)
  server.stop()
  running.await()?
  Ok(())
}
```

With a `Codec`, `codec.decode` and `codec.encode` take the places of `same`.

- **`Grpc(endpoint, timeout, maxBytes, metadata)`** is a client. `metadata` is a map of what goes along with each call, such as a token.
- **Several answers:** `GrpcService.respond` gives any number of them, and `client.call` reads them. Both have all of them in memory.
- **Errors** are a `GrpcError` with the `code` of gRPC.
- **Not in it yet:** several messages in one request, and compressed ones.

The API has everything about [`grpc`](/docs/api/grpc/).
