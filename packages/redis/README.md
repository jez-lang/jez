# Redis for Jez

A RESP2 client written in Jez. Add a local dependency under `dependencies` in your project's `project.jp` with `redis { folder = "../jez/packages/redis" }`. Adjust the relative path to your checkout.

```jez
import redis.Redis

fn main(): Result[Unit, Error] = {
  vl db = Redis.open()?
  vl result = db.set("greeting", "Hello".toBytes).flatMap(_ => db.get("greeting"))
  db.close()
  print(result?.map(bytes => bytes.toText))
  Ok(())
}
```

`Redis.open(host, port, tls, timeout)` defaults to 127.0.0.1, 6379, plain TCP and 30 seconds. Set `tls = true` for TLS. For an ACL user, send `db.command(Vector("AUTH".toBytes, user.toBytes, password.toBytes))?` over a secure connection before other commands.

- `get` distinguishes a missing key from an empty binary value. Use `command` with a vector of byte strings for arbitrary binary keys and values.
- `pipeline` sends a vector of commands in one write and returns replies in order. A Redis error becomes `Reply.Failure` in that position. A single `command` returns the error directly.
- Replies include simple strings, integers, bulk bytes, nested arrays and null. Use commands with one RESP2 reply each. Switching to RESP3, subscribing, streaming, cluster redirects and automatic retries are outside this client.
- Use one owner per connection. Close it when finished. Transport or framing errors close it automatically, and so does a `cancel()` or a `within` that ends a command before its reply. After an interrupted write, check the operation's outcome before retrying.

Run `jez test` here for local socket tests. The package uses the [RESP specification](https://redis.io/docs/latest/develop/reference/protocol-spec/) and is licensed under [MPL 2.0](LICENSE).
