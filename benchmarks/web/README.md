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

Apple M4 Pro (10 fast and 4 slow cores), macOS 27.3, Rust 1.101.0 with axum 0.8.9, Go 1.27.5, Java 25.0.5 (Temurin), Node 26.15.1. Load average before the run: 2.9. Each cell is **jez / Rust / Go / Java / Node**. "Mix" is 80% one user, 10% list and 10% POST. "Processor" is the processor time of the server per request, of all its threads.

| scenario | connections | requests/s | p50 µs | p99 µs | p99.9 µs | processor µs per request |
|---|---:|---:|---:|---:|---:|---:|
| one user | 1 | 60k / 59k / 41k / 40k / 62k | 16 / 17 / 23 / 25 / 15 | 23 / 24 / 57 / 37 / 25 | 55 / 43 / 120 / 83 / 67 | 8 / 8 / 26 / 21 / 9 |
| one user | 64 | 164k / 173k / 156k / 165k / 143k | 388 / 368 / 388 / 382 / 421 | 448 / 460 / 1241 / 682 / 809 | 480 / 517 / 1610 / 1018 / 952 | 24 / 24 / 47 / 39 / 7 |
| one user | 512 | 166k / 164k / 157k / 162k / 139k | 3088 / 3121 / 3203 / 3138 / 3580 | 3383 / 3301 / 5849 / 4211 / 4506 | 3613 / 3793 / 7356 / 5915 / 4571 | 25 / 28 / 48 / 42 / 7 |
| list of 20 | 1 | 54k / 52k / 33k / 35k / 48k | 18 / 19 / 28 / 27 / 20 | 27 / 28 / 88 / 40 / 30 | 59 / 49 / 155 / 88 / 73 | 10 / 10 / 35 / 23 / 12 |
| list of 20 | 64 | 161k / 173k / 145k / 164k / 109k | 396 / 368 / 380 / 380 / 559 | 466 / 476 / 1577 / 711 / 1094 | 521 / 547 / 1905 / 1110 / 1208 | 30 / 27 / 53 / 40 / 9 |
| list of 20 | 512 | 161k / 163k / 159k / 163k / 107k | 3170 / 3138 / 2499 / 3121 / 4702 | 3400 / 3350 / 9536 / 4538 / 5652 | 3613 / 3809 / 12747 / 5947 / 6767 | 33 / 32 / 52 / 44 / 10 |
| POST | 1 | 60k / 51k / 39k / 38k / 52k | 16 / 19 / 24 / 25 / 19 | 24 / 30 / 62 / 38 / 28 | 55 / 63 / 123 / 82 / 81 | 8 / 13 / 27 / 22 / 11 |
| POST | 64 | 165k / 172k / 154k / 164k / 122k | 386 / 370 / 390 / 382 / 503 | 435 / 472 / 1282 / 686 / 989 | 472 / 539 / 1708 / 1026 / 1110 | 24 / 28 / 49 / 40 / 8 |
| POST | 512 | 165k / 162k / 158k / 162k / 121k | 3105 / 3170 / 3154 / 3121 / 4170 | 3367 / 3383 / 6537 / 4407 / 5030 | 3826 / 3793 / 7946 / 5685 / 5194 | 26 / 32 / 49 / 43 / 8 |
| health | 1 | 65k / 59k / 42k / 39k / 65k | 15 / 17 / 23 / 25 / 15 | 23 / 24 / 55 / 36 / 21 | 55 / 50 / 111 / 81 / 32 | 7 / 8 / 24 / 21 / 8 |
| health | 64 | 164k / 176k / 157k / 164k / 158k | 388 / 362 / 390 / 382 / 380 | 450 / 441 / 1110 / 670 / 739 | 476 / 495 / 1577 / 989 / 854 | 22 / 22 / 47 / 38 / 6 |
| health | 512 | 168k / 164k / 159k / 163k / 150k | 3056 / 3138 / 3170 / 3138 / 3367 | 3252 / 3285 / 6144 / 4137 / 4170 | 3400 / 3383 / 7619 / 5390 / 4244 | 24 / 28 / 45 / 41 / 7 |
| mix | 1 | 59k / 55k / 39k / 39k / 58k | 16 / 17 / 24 / 25 / 16 | 24 / 30 / 64 / 39 / 26 | 44 / 54 / 131 / 82 / 65 | 8 / 9 / 28 / 21 / 10 |
| mix | 64 | 166k / 175k / 155k / 167k / 133k | 386 / 364 / 380 / 376 / 462 | 443 / 454 / 1348 / 707 / 903 | 470 / 507 / 1716 / 997 / 1034 | 24 / 25 / 46 / 37 / 7 |
| mix | 512 | 168k / 164k / 158k / 165k / 130k | 3056 / 3121 / 3072 / 3088 / 3842 | 3285 / 3301 / 7127 / 4637 / 4702 | 3678 / 3367 / 8552 / 6111 / 4800 | 25 / 29 / 46 / 40 / 8 |

| | jez | Rust | Go | Java | Node |
|---|---:|---:|---:|---:|---:|
| to ship | 0.6 MB | 1.9 MB | 9.3 MB | 47 MB | 114 MB |
| start to first answer | 5 ms | 5 ms | 7 ms | 73 ms | 50 ms |
| memory at rest after start | 4 MB | 5 MB | 12 MB | 60 MB | 49 MB |
| largest under load | 16 MB | 17 MB | 42 MB | 534 MB | 143 MB |
| 3 seconds after the load | 16 MB | 17 MB | 42 MB | 534 MB | 140 MB |

- **To ship:** jez, Rust and Go are one program that only needs the system's library. Java is a runtime made with `jlink` for `java.base` and `jdk.httpserver`, and the classes. Node is `node` with the libraries that don't come with the system, as Homebrew installs it. A download from nodejs.org has another size.
- **Memory** is the resident set size from `ps`, read every 0.1 seconds. It includes code of shared libraries, and memory that is free again but not yet given back to the system. It leaves out memory that the system has compressed or moved to disk.
- **Java's memory** is mostly room that its garbage collector takes because it may: the default heap can grow to a quarter of the computer's memory, and all scenarios run in one process, one after the other. With `--java-option=-Xmx64m`, the peak was 170 MB, with about the same requests per second (a `--quick` run on a busier computer).

## What the results say

- **jez and Rust are close to each other** in nearly everything: start, memory, latency and processor time. jez is the smallest to ship.
- **Node uses the least processor time** per request with many connections: 6 to 10 µs. jez needs 22 to 33, Rust 22 to 32, Java 37 to 44 and Go 45 to 53. Node does its work on one core, so its requests per second are for one core, and the others can use 14. To use them, Node needs several processes, which weren't measured.
- **With many connections, the requests per second say little:** jez, Rust, Go and Java have 145,000 to 176,000, whatever the route. The computer's network code and the load generator take most of it. With 64 connections, Rust has 4 to 7% more than jez, and with 512, jez has up to 3% more than Rust, except for the list. With one connection, jez and Node have the most.
- **The slowest 1% of the answers** differ more. With 512 connections, they take at least 3.3 to 3.4 ms in jez and Rust, 4.1 to 4.6 in Java, 4.2 to 5.7 in Node and 5.8 to 9.5 in Go.
- **These are the plain servers** of Go and the JDK. Java's has two settings that aren't the default (`nodelay`, and room for 512 idle connections). It says little about servers such as Netty, and Go has faster packages for JSON.
- **jez spreads connections evenly over its cores,** which costs something here and helps elsewhere. Until 0.9.0, a few threads got most of the connections. They always had the next request waiting, so they seldom slept, and these small routes took 10 to 17 µs of processor time instead of 22 to 34, with up to 20% more requests per second (two `--quick` runs, one after the other). But the p99 with 512 connections was 4.6 to 5.8 ms instead of 3.3 to 3.4, and a route that calculates more was limited by the busiest core: now it answers 2 to 5 times as many requests.

## What the numbers don't say

- **Requests per second depend on the load generator.** It shares the computer with the server, and fewer threads of it gave more. Before jez spread its connections, for `/health` with 64 connections, jez answered 275,000 requests per second to 1 thread, 234,000 to 2, 193,000 to 4 and 181,000 to 8. For Node, it was 207,000, 178,000, 160,000 and 161,000. So read small differences with care, and don't take a number as the most that a server can do.
- **This measures the servers more than the routes.** Each request does very little, so most of the time is in the system's network code. There is no TLS, no database, and no network between the computers.
- **A closed loop** sends less when the server is slow, so the latencies don't show what happens when requests come at a fixed rate.

## Checks of the load generator

- **Compared with `ab`** (`ab -k -c 64`, on `/health`, 300,000 requests): `ab` found 197,000 requests per second for Node, and `load.c` with one thread 207,000. For jez, it was 165,000 and 275,000, because `ab` is one thread and then the limit.
- **Wrong answers:** against a small server that answers with a wrong status, a wrong or missing length, more bytes than announced, `Connection: close`, no answer or half of one, `load.c` counted errors each time.
- **Not the limit:** with 6 or 8 threads, or two generators at the same time, the servers didn't answer more than with 4, so more power to make requests doesn't raise the numbers. The column "load busy" of `run.py` is the processor time of the busiest thread of the generator, and near 100% it would be suspect. It was at most 78% of a core in the run above.
