# Plan: jez.http

A server and a client for HTTP, on the `Future`s and the JSON that jez has. All stages are done.

## Decisions

Decided on 2026-12-25:

- **Server and client together.** Each tests the other.
- **TLS with OpenSSL 3** on both systems, as it is installed there. A program loads it when it first uses https, so all others don't need it. Apple's Network framework was the first choice on a Mac, but it doesn't take a socket that is already open, so https would have needed a second way through everything.
- **HTTP/1.1 first, then HTTP/2,** without changing programs. HTTP/3 isn't planned.
- **Routes** are functions for paths. They can also be methods of a class that extends `Controller`, with annotations as in Spring Boot.

## Controllers

```jez
@path("/users")
class Users(store: Shared[Store]) extends Controller {
  @get("/{id}")
  fn find(id: Int): User+ = store.use(_.users.get(id))        // 200, or 404 for None

  @get
  fn search(name: String+, limit: Int = 20): Vector[User] = …  // ?name=…&limit=…

  @post
  fn create(user: NewUser): Created[User] = …                  // body as JSON, 201

  @delete("/{id}")
  fn remove(id: Int, @header("X-Reason") reason: String+): Unit = …  // 204
}

fn main(): Unit = {
  vl server = Server(port = 8080)
  server.add(Users(Shared(Store())))
  server.get("/health") { () => "ok" }
  server.run()
}
```

What differs from Spring Boot:

| | Spring Boot | jez |
| --- | --- | --- |
| Annotations | Read when the program starts | Read by the compiler. A path without a parameter for `{id}`, two methods for the same route or a type that can't be read are errors before the program runs. |
| Dependencies | Injected | Arguments of the class, so they are visible in `main` |
| Data of a controller | Can break when two requests change it | The compiler only allows data that can't change, and `Shared`, as in a `Future` |
| `@RequestParam`, `@PathVariable`, `@RequestBody` | Needed | Not needed, see below |

Where a parameter comes from, in this order:

1. Its name is in the path: from the path.
2. It has `@header("…")` or `@cookie("…")`: from there.
3. It is a `Request`: all of it.
4. It is a number, text, enum, date or an optional one of these: from the query. One with a default can be missing.
5. It is anything else: the body, as JSON. Only one parameter can be that.

What a method gives back:

| Result | Answer |
| --- | --- |
| A record, collection or number | 200 with JSON |
| `String`, `Bytes` | 200 with text or bytes |
| `T+` | 404 for `None` |
| `Unit` | 204 |
| `Result[T, E]` | `E` has a `status`, and is sent as JSON (RFC 9457) |
| `Response` | Exactly this |

A controller can be inside another path: `server.add(Users(store), under = "/api/v1")`.

## The client

```jez
vl api = Client("https://api.example.com", timeout = 5.seconds)
vl user = api.get("/users/7").json[User]()?      // Result[User, HttpError]
vl made = api.post("/users", body = NewUser("Anna")).json[User]()?
```

It keeps connections open and uses them again, follows redirects, and gives an error for a status from 400 on, with the status and the body in it.

## What the language needs

Annotations exist, but only on records, enums, fields and cases. They have to work on classes, methods and parameters too. The compiler makes the code that reads the parameters, as it does for JSON.

## How it works

- **Each connection is a `Future`.** One that waits for the network needs no core and little memory. Each worker waits with a `kqueue` or `epoll` of its own when it has nothing to do, see [below](#what-stage-0-showed).
- **A stop of the program in one request** ends the whole server, as everywhere in jez. Expected errors are a `Result`.
- **Limits from the start:** size of the header and the body, time for each part, number of connections. What two servers could understand differently (request smuggling) is rejected.
- **One layer for bytes** below HTTP: read, write, close. Plain sockets, TLS and tests implement it.

## OpenSSL

- **On Linux** it is almost always there. **On a Mac** it comes from Homebrew (`brew install openssl@3`), because macOS has none that programs can use. Without it, the first use of https gives an error that says so.
- **It never waits for the socket.** OpenSSL reads and writes through two functions of jez that only take what is there, and the `Future` waits. So waiting, time limits and cancelling work as without TLS.
- **Security updates** come from the system or Homebrew, without building programs again.
- **Trusted certificates** are those of the installed OpenSSL. On a Mac, that isn't the keychain, so a certificate that a company added there is unknown. A program can name a file with more of them.

## What stage 0 showed

Measured on 2026-12-25 on a Mac with 14 cores: a small server in C on the real `Future`s, with one `Future` for each connection, and a client on the same computer. The answer was always the same 13 bytes, so routes and JSON aren't in these numbers.

| | Mac | Mac, TLS 1.3 | Linux | Linux, TLS 1.3 |
| --- | --- | --- | --- | --- |
| Requests per second, 32 connections | About 120,000 to 150,000 | About 110,000 to 120,000 | 685,000 | 465,000 |
| Half of the answers within, 32 connections | 0.2 to 0.25 ms | 0.25 ms | 0.03 ms | 0.04 ms |
| Requests per second, 16 sent at once | 2,000,000 | Not measured | 8,500,000 | Not measured |
| Memory for a connection that waits | 20 KB | 55 KB | 8 KB | 25 KB |
| Connections that waited at once | 5,000 | 5,000 | 10,000 | 10,000 |

Linux ran in a virtual machine with 4 of the same cores (Debian 12, OpenSSL 3.0), which the client shared. There, the system needs 2 to 4 KB more for each connection, for its tables of memory.

- **The limit was the Mac's network or the test client,** not the server. Node.js got 115,000 to 125,000 too, and 330,000 with 16 at once. Of the 11 µs of processor time for each request, about 1.3 are outside of the system.
- **A `kqueue` or `epoll` for each worker** was 10 to 15% faster than one thread that waits for all on the Mac, and 25 to 70% on Linux. It fits, because a `Future` stays on its worker.
- **5,000 connections, not 10,000:** this Mac allows 20,480 open files for all programs together, and both ends count. Other requests stayed as fast while the 5,000 waited.
- **Cancelling and time limits** ended all connections that waited, on both systems.
- **OpenSSL** loads in 3 to 6 ms. HTTP/2 and HTTP/1.1 can be agreed on, certificates from PEM files work, and `curl` accepts the server with the right certificate and rejects it without.

What this means for the next stages:

- **Buffers belong to the thread,** not to the stack of each `Future`. With 17 KB on each stack, a connection with TLS needed 86 KB.
- **A server has to keep the `Future`s of its connections,** because one that nothing refers to is cancelled. Stage 3 needs a place for them that forgets those that have ended.
- **No free files:** `accept` then has to wait, not try again at once. The prototype just ended.
- **A connection can move** from the `Future` that opened it to another one, and HTTP/2 reads and writes in two of them. So stage 1 needs a rule for which worker waits for it, and a lock where the prototype has none.

- **No races** were found on the Mac, with and without TLS. ThreadSanitizer didn't start in the virtual machine, but stage 1 has made up for that.

## What stage 1 built

`jez.net` has `Connection`, `Listener`, `Address` and `NetError`. The page `library/network` of the docs describes them.

- **Only one function waits,** `jez_net_wait`. All others answer at once, so cancelling can't lose a connection that has just been made.
- **A socket closes when nothing refers to it any more,** like a `Future` is cancelled. `close` ends the calls that wait in other `Future`s, and the last of them closes the file.
- **The worker that waits also asks the system.** If another one waits for the same connection later, the connection moves to its `kqueue` or `epoll`. A program only makes them when it first waits for the network, for all workers at once, so that connections can't take the files for them.
- **`listener.serve` keeps the `Future`s of its connections,** by the number of the socket. A number is only used again when the work for it has ended.
- **Names of hosts** are looked up on a helper thread. The wait for it can end early.
- **Without `Future`s,** a program waits with `poll`, and needs no threads.
- **Without free files,** `accept` tries again every 20 ms. macOS would drop a connection then, so the library looks for a free file first. A server with room for 100 files went on working after that, and needed under 1% of a core.

Measured on 2026-12-25 like the prototype, with a server written in jez:

| | Mac | Linux |
| --- | --- | --- |
| Requests per second, 32 connections | 114,000 to 127,000 | 650,000 |
| Connections that waited at once | 5,000 | 10,000 |
| Memory for each of them | 20 KB | 5 KB, and 4 KB in the system's tables |

The programs of `NetSuite` give the same results on both systems, with 1 to 8 workers. ThreadSanitizer found no races on either.

## What stage 2 built

`jez.http` has `Request`, `Response`, `Headers`, `HttpLimits`, `HttpError` and `HttpConnection`, which is the server's or the client's side of one connection. The page `library/http` of the docs describes them. The parser is in C (`http/messages.c`), and everything else in jez.

- **Strict:** what isn't clear is an error. In requests, that is also two equal lengths, and a host in the address that differs from `Host`.
- **What comes after a body in chunks** is read, checked and dropped. A length, `Connection`, `Host` or `Expect` there is an error, because other servers could follow it. Comparing with Node.js showed that.
- **Closing waits for the client** for up to 2 seconds. If a server closes while the client still sends, the client can lose the last answer. The tests found that.
- **Bodies are always whole** when a program gets them. Since stage 6, a client can read them in parts.

Checked on 2026-12-25, only on the Mac:

- 7,000 damaged messages went to jez and to Node.js 26. None was understood in two ways: both saw the same requests with the same bodies, as far as both read. The rest are messages that only one of them rejects, or after which only one ends the connection. jez rejects more, such as a wrong `Host`. It accepts methods that Node.js doesn't know, and goes on after some requests with `Expect: 100-continue` where Node.js ends the connection.
- 85 correct and wrong messages have a fixed answer in `HttpSuite`, whole and byte by byte. ThreadSanitizer found no races, and nothing leaks when the work is cancelled.
- 93,000 to 100,000 requests per second with 32 and 256 connections. 2,000 open connections needed 49 MB.

## What stage 3 built

`jez.http` has `Server`, `Client` and `Url`. The page `library/http` of the docs describes them. Both are in jez, on top of `HttpConnection`.

- **A route is a function from `Request` to `Response`.** Those with other parameters and results come with stage 4, because the compiler has to make the code for them.
- **Routes are a tree,** so their number and order don't matter for the speed and the result.
- **The compiler checks routes like a `Future`.** Before, it didn't look into records of library packages, so a function in one of them could have hidden changeable data.
- **JSON needs its `Content-Type`,** or the answer is 415. This keeps pages of strangers from sending it with somebody's browser.
- **A client keeps connections,** not more than 100 and not longer than 30 seconds. Before it uses one again, it looks whether the server has closed it.
- **`stop` ends requests that aren't answered yet.** Since stage 6, it can give them time.

Checked on 2026-12-25, only on the Mac:

- `curl` and the client get the same answers from a server, also for wrong paths. `ServerSuite` has the routes, redirects, closed connections and time limits. ThreadSanitizer found no races with 8 `Future`s on one client, and nothing leaks when the work is cancelled.
- 121,000 requests per second with 64 connections and 52 routes, for a path without a route. The client was on the same computer.
- A client on its own made 24,000 requests with JSON per second one after the other, and 82,000 with 64 `Future`s at once.

## What stage 4 built

Functions for paths can have parameters and results of their own, and `server.add` takes controllers. `Routes.scala` makes the code from the names and types, and `http/routes.jez` has what that code calls. The page `library/http` of the docs describes both.

- **The rules above hold,** with these additions: `Bytes` as a parameter is the whole body, `@name` gives a parameter another name, and an error needs `fn status: Int`. A `GET` request has no body, so a parameter that would need one is an error of the program.
- **Collections in the query,** such as `?tag=a&tag=b`, aren't built. `request.queries` has them.
- **All mistakes in a request** are in one answer, from the path, the query, headers, cookies and the body.
- **A controller is one object for all requests.** The compiler rejects one with a field that can change.
- **Annotations** can now stand before classes, functions and their parameters. `@name` works for parameters too, and all others only where they mean something. The grammars for editors didn't need a change.

Checked on 2026-12-25, only on the Mac: `ControllerSuite` has the arguments, the results and the errors of the compiler. ThreadSanitizer found no races with 6 `Future`s that use one controller. A controller that reads a number from the query and answers with JSON gave 140,000 requests per second with 64 connections.

## What stage 5 built

`jez.net` has TLS (`tls.c`), and `Server` and `Client` use it for https. The page `library/network` of the docs describes the first, and `library/http` the second.

- **OpenSSL uses the socket through two functions** that never wait. That needs no copy in memory, so a connection that waits takes 32 KB instead of the 55 KB of the prototype. What the system doesn't take at once stays with the connection.
- **The check of certificates can't be switched off.** A program can trust more of them with `Trust.read`. A client doesn't follow a redirect from https to http.
- **An end without the goodbye of TLS** is an error, unless the length was known.
- **`server.renew`** changes the certificate while the server runs.
- **Not built:** certificates of clients, going on with an earlier session as a client, and HTTP/2 in the greeting, which belongs to stage 7.
- **Found on the way:** the compiler lost a name for something that closes itself, such as a socket, if it came out of a tuple. And a request that came right after `stop` could still get an answer.

Checked on 2026-12-25, only on the Mac with OpenSSL 3.5: `TlsSuite` has old, foreign and wrong certificates, clients and servers in Java with TLS 1.2 and 1.3, connections that are cut off, and 5 MB in both directions at once. ThreadSanitizer found no races, and `curl` agrees. The server gave 112,000 to 121,000 requests per second with 64 connections, and accepted 2,000 new ones in a second from one thread.

## What stage 6 built

The page `library/http` of the docs describes all of it. Except for gzip, dates and the search in forms, it is in jez.

- **A step is a function** from a request and the rest of the way to an answer. `logRequests`, `basicAuth`, `bearerAuth`, `cors`, `onlyOwnPages` and `compress` are such functions, and programs write their own.
- **`under` compares the parts of a path** after `%` is read, as the routes do. Comparing the text would let `/%61dmin` get around the sign-in for `/admin`.
- **Answers can go out in parts,** for events, lines of JSON and files. Bodies of requests still have to fit into memory, up to `bodySize`.
- **Files** are read in parts of 64 KB. Hidden ones, `..` and an encoded `/` get no answer.
- **A clean end** marks each connection. One without a request closes at once, and the others after their answer. A signal writes a byte to a socket that `run` waits for.
- **The compiler describes each route** with a function that only runs for `openApi`. Two types with the same name get different ones in the document.
- **Not built:** requests with bodies in parts, going on with events after a lost connection in the client, texts that explain a route in OpenAPI, and other ways to pack than gzip.

Checked on 2026-12-25, only on the Mac: `WebSuite` has all of it, with damaged forms and gzip, and paths that try to leave the folder. ThreadSanitizer found no races in a clean end, and nothing leaks when the work is cancelled. With three steps, the server gave 122,000 requests per second with 64 connections, and 125,000 without any.

## What stage 7 built

Programs don't change. A server speaks HTTP/2 if the client asks for it: in the greeting of TLS, or without TLS by starting with it. A client offers it for https. `http://` stays HTTP/1.1.

- **C packs and unpacks the headers,** in `http/two.c`. The frames and the state of a connection are in jez, in `http/two.jez`.
- **One `Future` reads and one writes,** for each connection. Each request on a server runs in one of its own, so a slow one holds up no other. If the client cancels a request, its `Future` is cancelled too.
- **Only the writer counts what the other side allows,** at the moment when it takes a part. So a cancelled request can't break a frame or lose room for the others. Large answers take turns.
- **Headers that are sent only use the fixed table.** That costs a few bytes for each request, and needs no order between requests.
- **Limits against floods:** 100 requests at once for each connection, 1,000 cancelled ones, 10,000 waiting replies, and the limits of `HttpLimits` for headers and bodies. Unfinished bodies of one connection share `bodySize`, and then only the oldest goes on.
- **A client shares one connection** for all requests to a server, and opens another one when that is full. If the server says that it hasn't looked at a request, the client sends it again, also a `POST`.
- **Not built:** the `Upgrade` from HTTP/1.1, which RFC 9113 dropped, pushes and priorities, and HTTP/2 for `HttpConnection`, `client.receive` and `client.events`.

Checked on 2026-12-25, only on the Mac: the header packing agrees with Java's in both directions for 6,000 random blocks, `curl`, Node.js and Java's client can talk to the server, and `TwoSuite` has wrong frames for both sides. After 55,000 connections with random frames, the server still answered with 21 MB of memory. It gave 177,000 requests per second with 8 connections and 10 requests at once on each, and 111,000 with HTTP/1.1 and 64 connections.

## Stages

| Stage | Content | Done when |
| --- | --- | --- |
| 0, done | Prototype in C: many connections on `Future`s, OpenSSL loaded while the program runs | The numbers with and without TLS are known, and HTTP/2 can be agreed on |
| 1, done | `jez.net`: connections, listeners, names of hosts, time limits, cancelling | 10,000 open connections, no races, on both systems |
| 2, done | HTTP/1.1: reading and writing messages, bodies in chunks, limits | Agrees with other servers on hostile messages too |
| 3, done | `Server` with functions for paths, and `Client`, both without TLS | They talk to each other and to `curl` |
| 4, done | Annotations on classes, methods and parameters, `Controller` | The example above runs |
| 5, done | https for both | Certificates are checked, also wrong, old and foreign ones |
| 6, done | Steps around each request (logs, sign-in, CORS), files, gzip, cookies, forms, server-sent events, JSONL bodies, a clean end, OpenAPI | `curl` and the client agree on all of it |
| 7, done | HTTP/2 | The same programs run with it |

WebSockets and bodies as streams followed in [their own plan](streams.md). Later, if something needs them: gRPC, HOCON's includes from URLs, Avro's registry.

## Defaults chosen here

Easy to change before their stage:

| Question | Default |
| --- | --- |
| Names of the annotations | `@path`, `@get`, `@post`, `@put`, `@patch`, `@delete`, `@header`, `@cookie`, in small letters like `@name` |
| Unknown keys in a JSON body | Ignored, as in `Json.read` |
| A wrong body or parameter | 400 with all mistakes, from `Json.validate` |
| Largest body | 10 MB |
| Addresses that a server listens on | Only this computer (`127.0.0.1`), until the program says otherwise |
