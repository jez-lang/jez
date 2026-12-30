# gRPC over HTTP/2 for jez

```sh
jez add grpc
```

```jez
import grpc.*
import jez.http.Server

fn bytes(value: Bytes): Result[Bytes, Error] = Ok(value)

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 0)
  server.post("/demo.Test/Echo", GrpcService.unary[Bytes, Bytes](bytes, bytes, bytes))
  vl address = server.open()?
  vl running = Future { server.run() }
  vl client = Grpc("http://$address")
  vl result = client.unary[Bytes, Bytes]("/demo.Test/Echo", Bytes(8, 42), bytes, bytes)
  server.stop()
  running.await()?
  print(result?)
  Ok(())
}
```

The package needs libcurl with HTTP/2 support. macOS and most kinds of Linux have it. On Windows, use the one from curl.se or MSYS2, because the one of Git may lack HTTP/2. Set `JEZ_LIBCURL` to a shared library path to override discovery. HTTPS negotiates HTTP/2. Plain HTTP requires prior knowledge.

The client accepts metadata, a `timeout` and a response byte limit including frames. `unary` takes serializer and parser functions, such as those of a Protobuf Codec. Register the server adapter with `Server.post`. Use `GrpcService.respond` and `client.call` for multiple replies. Both materialize the message vector. This version supports one request per call, uncompressed messages and buffered server streams. Each call uses a separate transfer worker and connection. The transport reports grpc-status through GrpcError.

Run `jez test` here. The package uses [MPL 2.0](LICENSE).
