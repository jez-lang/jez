# A small web API

The same API in jez (`jez.http`, release build), in Rust (axum with tokio and serde), in Go (only `net/http` and `encoding/json`), in Java (only the JDK: `com.sun.net.httpserver` with virtual threads) and in Node (only `http`, **one process**). It compares requests per second, latency, processor time and memory.

```sh
python3 benchmarks/web/run.py          # about 5 minutes, and the time to build the compiler
python3 benchmarks/web/run.py --quick  # about a minute, with rough numbers
```

It needs sbt, clang, `cargo`, `go`, `javac`, `jlink`, `java` and `node`, and runs on macOS and Linux (only tried on macOS). `--jez FILE` takes an installed compiler instead of building one, `--java-option=-Xmx64m` gives Java more options, and `--raw FILE` keeps all samples. Close other programs first. Cargo gets the packages for Rust from crates.io, in the versions of `rust/Cargo.lock`.

## The API

A store with 10,000 users in memory: `GET /users/{id}`, `GET /users?limit=20`, `POST /users` (reads JSON, answers 201) and `GET /health`. The new users take the ids 10001 to 11000 in turn, so the store stays small. Before measuring, `run.py` asks all servers the same requests and compares status, `Content-Type` and body.

The headers aren't quite the same. Node also sends `Connection` and `Keep-Alive`, so its answers are about 50 bytes longer. Wrong bodies of `POST` get different texts, which the load doesn't send.

## How it measures

`load.c` opens 1, 64 or 512 connections and keeps one request on its way on each (closed loop, no pipelining). After a warmup, it counts for 0.8 seconds, checks the status and the length of each answer, and puts the times into a histogram with buckets of at most 0.8%. Each server takes its turn three times, and the tables have the medians. It runs on the same computer as the servers, with 4 threads.

## Results

Apple M4 Pro (10 fast and 4 slow cores), macOS 27.3, Rust 1.101.0 with axum 0.8.9, Go 1.27.5, Java 25.0.5 (Temurin), Node 26.15.1. Load average before the run: 1.5. Each cell is **jez / Rust / Go / Java / Node**. "Mix" is 80% one user, 10% list and 10% POST. "Processor" is the processor time of the server per request, of all its threads.

| scenario | connections | requests/s | p50 µs | p99 µs | p99.9 µs | processor µs per request |
|---|---:|---:|---:|---:|---:|---:|
| one user | 1 | 54k / 57k / 42k / 40k / 54k | 18 / 17 / 23 / 25 / 18 | 26 / 22 / 34 / 32 / 23 | 42 / 32 / 104 / 52 / 46 | 9 / 8 / 24 / 20 / 10 |
| one user | 64 | 195k / 177k / 159k / 167k / 168k | 345 / 359 / 384 / 376 / 366 | 415 / 431 / 1184 / 588 / 727 | 433 / 478 / 1544 / 936 / 805 | 10 / 24 / 48 / 40 / 6 |
| one user | 512 | 209k / 169k / 161k / 166k / 165k | 2531 / 3023 / 3154 / 3072 / 3039 | 3154 / 3170 / 4964 / 3891 / 4170 | 3318 / 3613 / 6242 / 4538 / 4473 | 9 / 27 / 48 / 43 / 6 |
| list of 20 | 1 | 49k / 48k / 35k / 34k / 45k | 20 / 20 / 27 / 29 / 22 | 26 / 29 / 75 / 36 / 27 | 36 / 36 / 147 / 49 / 48 | 11 / 10 / 32 / 23 / 13 |
| list of 20 | 64 | 177k / 177k / 148k / 169k / 122k | 362 / 359 / 372 / 372 / 509 | 486 / 441 / 1511 / 604 / 1010 | 519 / 495 / 1782 / 1006 / 1077 | 11 / 26 / 54 / 40 / 8 |
| list of 20 | 512 | 185k / 168k / 164k / 166k / 120k | 2777 / 3039 / 2728 / 3056 / 4211 | 3645 / 3187 / 6668 / 4055 / 5358 | 3973 / 3613 / 9470 / 5947 / 5620 | 11 / 29 / 54 / 44 / 8 |
| POST | 1 | 54k / 53k / 42k / 38k / 48k | 18 / 18 / 23 / 26 / 21 | 23 / 24 / 36 / 33 / 26 | 31 / 35 / 105 / 41 / 39 | 9 / 12 / 24 / 22 / 12 |
| POST | 64 | 191k / 176k / 158k / 168k / 138k | 355 / 362 / 382 / 374 / 445 | 417 / 439 / 1225 / 592 / 891 | 435 / 488 / 1585 / 1006 / 1042 | 9 / 26 / 49 / 40 / 7 |
| POST | 512 | 209k / 168k / 162k / 167k / 138k | 2499 / 3056 / 3105 / 3056 / 3678 | 3170 / 3203 / 5882 / 4244 / 4637 | 3400 / 3744 / 6865 / 6144 / 5292 | 9 / 30 / 50 / 43 / 7 |
| health | 1 | 56k / 57k / 45k / 41k / 57k | 18 / 17 / 22 / 24 / 17 | 23 / 22 / 32 / 30 / 22 | 34 / 32 / 98 / 46 / 28 | 8 / 8 / 22 / 20 / 9 |
| health | 64 | 203k / 179k / 159k / 168k / 190k | 325 / 357 / 386 / 376 / 323 | 404 / 425 / 1053 / 629 / 649 | 419 / 466 / 1495 / 956 / 702 | 9 / 23 / 48 / 39 / 5 |
| health | 512 | 206k / 174k / 162k / 168k / 180k | 2548 / 2957 / 3138 / 3023 / 2761 | 3154 / 3105 / 4899 / 3809 / 4088 | 3220 / 3695 / 6111 / 4374 / 4137 | 9 / 24 / 47 / 40 / 6 |
| mix | 1 | 54k / 54k / 42k / 39k / 53k | 18 / 18 / 23 / 25 / 19 | 24 / 31 / 41 / 34 / 25 | 32 / 36 / 118 / 39 / 29 | 9 / 9 / 25 / 21 / 10 |
| mix | 64 | 188k / 177k / 154k / 168k / 153k | 359 / 359 / 382 / 374 / 402 | 415 / 433 / 1315 / 637 / 809 | 435 / 476 / 1634 / 981 / 899 | 10 / 25 / 50 / 40 / 6 |
| mix | 512 | 209k / 171k / 161k / 166k / 147k | 2548 / 2990 / 3105 / 3056 / 3416 | 2974 / 3154 / 6013 / 4186 / 4637 | 3301 / 3711 / 7455 / 5882 / 5554 | 9 / 27 / 50 / 43 / 7 |

| | jez | Rust | Go | Java | Node |
|---|---:|---:|---:|---:|---:|
| to ship | 0.6 MB | 1.9 MB | 9.3 MB | 47 MB | 114 MB |
| start to first answer | 9 ms | 9 ms | 13 ms | 86 ms | 62 ms |
| memory at rest after start | 4 MB | 5 MB | 11 MB | 59 MB | 49 MB |
| largest under load | 19 MB | 22 MB | 43 MB | 541 MB | 149 MB |
| 3 seconds after the load | 12 MB | 22 MB | 43 MB | 552 MB | 96 MB |

- **To ship:** jez, Rust and Go are one program that only needs the system's library. Java is a runtime made with `jlink` for `java.base` and `jdk.httpserver`, and the classes. Node is `node` with the libraries that don't come with the system, as Homebrew installs it. A download from nodejs.org has another size.
- **Memory** is the resident set size from `ps`, read every 0.1 seconds. It includes code of shared libraries, and memory that is free again but not yet given back to the system. It leaves out memory that the system has compressed or moved to disk.
- **Java's memory** is mostly room that its garbage collector takes because it may: the default heap can grow to a quarter of the computer's memory, and all scenarios run in one process, one after the other. With `--java-option=-Xmx64m`, the peak was 170 MB, with about the same requests per second (a `--quick` run on a busier computer).

## What the results say

- **jez and Rust are close to each other** in start, memory and latency, and with one connection also in the rest. With many connections, jez needs less than half of Rust's processor time. jez is the smallest to ship.
- **Node uses the least processor time** per request with many connections: 5 to 8 µs. jez needs 9 to 11, Rust 23 to 30, Java 39 to 44 and Go 47 to 55. Node does its work on one core, so its requests per second are for one core, and the others can use 14. To use them, Node needs several processes, which weren't measured.
- **With many connections, the requests per second differ little:** jez has 177,000 to 209,000, and Rust, Go and Java 148,000 to 179,000, whatever the route. The computer's network code and the load generator take most of it. With 64 connections, jez has up to 13% more than Rust, and the same for the list. With 512, it has 10 to 25% more. With one connection, jez, Rust and Node are close.
- **The slowest 1% of the answers** differ more. With 512 connections, they take at least 3.0 to 3.6 ms in jez, 3.1 to 3.2 in Rust, 3.8 to 4.2 in Java, 4.1 to 5.4 in Node and 4.9 to 6.7 in Go.
- **These are the plain servers** of Go and the JDK. Java's has two settings that aren't the default (`nodelay`, and room for 512 idle connections). It says little about servers such as Netty, and Go has faster packages for JSON.
- **jez uses only as many cores as it needs.** Until 0.9.0, a few threads got most of the connections by chance, so a route that calculates more was limited by the busiest core. Now jez spreads connections evenly, and such a route answers 2 to 5 times as many requests. If a server has many requests and all answers are short, it tries fewer threads, and keeps them as long as it answers as many requests. Those threads seldom sleep, which saves most of the processor time here: with even spreading alone, these routes took 22 to 33 µs, and answered 9 to 21% fewer requests (in the run before this one, in which Rust, Go and Java also answered up to 6% fewer, and Node 11 to 17%). The price is that requests can wait longer for a moment if short answers suddenly become long ones.

## What the numbers don't say

- **Requests per second depend on the load generator.** It shares the computer with the server, and fewer threads of it gave more. Before jez spread its connections, for `/health` with 64 connections, jez answered 275,000 requests per second to 1 thread, 234,000 to 2, 193,000 to 4 and 181,000 to 8. For Node, it was 207,000, 178,000, 160,000 and 161,000. So read small differences with care, and don't take a number as the most that a server can do.
- **This measures the servers more than the routes.** Each request does very little, so most of the time is in the system's network code. There is no TLS, no database, and no network between the computers.
- **A closed loop** sends less when the server is slow, so the latencies don't show what happens when requests come at a fixed rate.

## Checks of the load generator

- **Compared with `ab`** (`ab -k -c 64`, on `/health`, 300,000 requests): `ab` found 197,000 requests per second for Node, and `load.c` with one thread 207,000. For jez, it was 165,000 and 275,000, because `ab` is one thread and then the limit.
- **Wrong answers:** against a small server that answers with a wrong status, a wrong or missing length, more bytes than announced, `Connection: close`, no answer or half of one, `load.c` counted errors each time.
- **Not the limit:** with 6 or 8 threads, or two generators at the same time, the servers didn't answer more than with 4, so more power to make requests doesn't raise the numbers. The column "load busy" of `run.py` is the processor time of the busiest thread of the generator, and near 100% it would be suspect. It was at most 74% of a core in the run above.
