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

Apple M4 Pro (10 fast and 4 slow cores), macOS 27.3, Rust 1.101.0 with axum 0.8.9, Go 1.27.5, Java 25.0.5 (Temurin), Node 26.15.1. Load average before the run: 2.6. Each cell is **jez / Rust / Go / Java / Node**. "Mix" is 80% one user, 10% list and 10% POST. "Processor" is the processor time of the server per request, of all its threads.

| scenario | connections | requests/s | p50 µs | p99 µs | p99.9 µs | processor µs per request |
|---|---:|---:|---:|---:|---:|---:|
| one user | 1 | 53k / 56k / 42k / 40k / 54k | 19 / 17 / 23 / 24 / 18 | 24 / 24 / 35 / 32 / 24 | 34 / 35 / 101 / 51 / 47 | 9 / 8 / 24 / 20 / 10 |
| one user | 64 | 192k / 178k / 159k / 168k / 166k | 351 / 357 / 382 / 374 / 368 | 409 / 431 / 1184 / 592 / 731 | 425 / 476 / 1536 / 973 / 817 | 10 / 24 / 48 / 39 / 6 |
| one user | 512 | 209k / 173k / 163k / 168k / 158k | 2548 / 2957 / 3105 / 3039 / 3170 | 3138 / 3121 / 4997 / 4071 / 4211 | 3236 / 3645 / 6308 / 4997 / 4342 | 9 / 26 / 48 / 42 / 6 |
| list of 20 | 1 | 49k / 48k / 34k / 33k / 44k | 20 / 20 / 28 / 30 / 22 | 27 / 28 / 77 / 38 / 30 | 37 / 36 / 151 / 53 / 51 | 11 / 10 / 32 / 24 / 13 |
| list of 20 | 64 | 180k / 179k / 150k / 169k / 121k | 355 / 355 / 366 / 368 / 513 | 499 / 441 / 1520 / 641 / 1018 | 519 / 495 / 1823 / 1014 / 1102 | 11 / 26 / 54 / 40 / 8 |
| list of 20 | 512 | 183k / 173k / 163k / 168k / 119k | 2777 / 2957 / 2712 / 3023 / 4244 | 3629 / 3138 / 7094 / 4276 / 5128 | 3957 / 3711 / 9732 / 6046 / 5489 | 11 / 28 / 53 / 43 / 8 |
| POST | 1 | 54k / 52k / 40k / 36k / 47k | 18 / 19 / 24 / 27 / 21 | 24 / 25 / 39 / 36 / 28 | 34 / 37 / 117 / 52 / 48 | 9 / 12 / 25 / 22 / 12 |
| POST | 64 | 189k / 180k / 159k / 169k / 140k | 355 / 353 / 380 / 372 / 437 | 419 / 431 / 1225 / 592 / 879 | 437 / 484 / 1618 / 985 / 969 | 10 / 26 / 49 / 40 / 7 |
| POST | 512 | 202k / 170k / 162k / 168k / 135k | 2630 / 3006 / 3088 / 3039 / 3727 | 3269 / 3170 / 5816 / 4244 / 4800 | 3383 / 3236 / 6963 / 5390 / 4964 | 10 / 29 / 49 / 42 / 7 |
| health | 1 | 56k / 55k / 45k / 42k / 59k | 18 / 18 / 22 / 23 / 17 | 24 / 24 / 33 / 32 / 22 | 35 / 34 / 100 / 49 / 31 | 8 / 8 / 22 / 20 / 9 |
| health | 64 | 195k / 181k / 161k / 169k / 182k | 333 / 351 / 384 / 372 / 335 | 411 / 423 / 1046 / 616 / 674 | 437 / 462 / 1503 / 956 / 760 | 11 / 22 / 47 / 39 / 5 |
| health | 512 | 203k / 176k / 162k / 167k / 171k | 2580 / 2908 / 3138 / 3039 / 2875 | 3154 / 3072 / 4899 / 3858 / 4121 | 3285 / 3613 / 6275 / 4506 / 4276 | 10 / 24 / 48 / 42 / 6 |
| mix | 1 | 54k / 53k / 42k / 40k / 53k | 18 / 18 / 23 / 24 / 18 | 25 / 31 / 40 / 34 / 26 | 34 / 38 / 116 / 45 / 34 | 9 / 9 / 24 / 20 / 10 |
| mix | 64 | 185k / 180k / 155k / 168k / 151k | 364 / 353 / 382 / 374 / 404 | 419 / 429 / 1315 / 600 / 809 | 435 / 474 / 1634 / 1014 / 891 | 10 / 24 / 49 / 40 / 6 |
| mix | 512 | 203k / 173k / 161k / 168k / 144k | 2630 / 2957 / 3105 / 3039 / 3465 | 3170 / 3121 / 6210 / 4039 / 4768 | 3367 / 3645 / 7389 / 5063 / 5587 | 10 / 26 / 50 / 42 / 7 |

| | jez | Rust | Go | Java | Node |
|---|---:|---:|---:|---:|---:|
| to ship | 0.7 MB | 1.9 MB | 9.3 MB | 47 MB | 114 MB |
| start to first answer | 9 ms | 9 ms | 14 ms | 90 ms | 70 ms |
| memory at rest after start | 4 MB | 5 MB | 12 MB | 59 MB | 50 MB |
| largest under load | 20 MB | 21 MB | 42 MB | 563 MB | 145 MB |
| 3 seconds after the load | 13 MB | 21 MB | 42 MB | 563 MB | 95 MB |

- **To ship:** jez, Rust and Go are one program that only needs the system's library. Java is a runtime made with `jlink` for `java.base` and `jdk.httpserver`, and the classes. Node is `node` with the libraries that don't come with the system, as Homebrew installs it. A download from nodejs.org has another size.
- **Memory** is the resident set size from `ps`, read every 0.1 seconds. It includes code of shared libraries, and memory that is free again but not yet given back to the system. It leaves out memory that the system has compressed or moved to disk.
- **Java's memory** is mostly room that its garbage collector takes because it may: the default heap can grow to a quarter of the computer's memory, and all scenarios run in one process, one after the other. With `--java-option=-Xmx64m`, the peak was 170 MB, with about the same requests per second (a `--quick` run on a busier computer).

## What the results say

- **jez and Rust are close to each other** in start, memory and latency, and with one connection also in the rest. With many connections, jez needs less than half of Rust's processor time. jez is the smallest to ship.
- **Node uses the least processor time** per request with many connections: 5 to 8 µs. jez needs 9 to 11, Rust 22 to 29, Java 39 to 43 and Go 47 to 54. Node does its work on one core, so its requests per second are for one core, and the others can use 14. To use them, Node needs several processes, which weren't measured.
- **With many connections, the requests per second differ little:** jez has 180,000 to 209,000, and Rust, Go and Java 150,000 to 181,000, whatever the route. The computer's network code and the load generator take most of it. With 64 connections, jez has up to 8% more than Rust, and the same for the list. With 512, it has 6 to 21% more. With one connection, jez, Rust and Node are close.
- **The slowest 1% of the answers** differ more. With 512 connections, they take at least 3.1 to 3.6 ms in jez, 3.1 to 3.2 in Rust, 3.9 to 4.3 in Java, 4.1 to 5.1 in Node and 4.9 to 7.1 in Go.
- **These are the plain servers** of Go and the JDK. Java's has two settings that aren't the default (`nodelay`, and room for 512 idle connections). It says little about servers such as Netty, and Go has faster packages for JSON.
- **jez uses only as many cores as it needs.** Until 0.9.0, a few threads got most of the connections by chance, so a route that calculates more was limited by the busiest core. Now jez spreads connections evenly, and such a route answers 2 to 5 times as many requests. If a server has many requests and all answers are short, it tries fewer threads, and keeps them as long as it answers as many requests. Those threads seldom sleep, which saves most of the processor time here: with even spreading alone, these routes took 22 to 33 µs, and answered 9 to 21% fewer requests (in an earlier run, in which Rust, Go and Java also answered up to 6% fewer, and Node 11 to 17%). The price is that requests can wait longer for a moment if short answers suddenly become long ones.

## What the numbers don't say

- **Requests per second depend on the load generator.** It shares the computer with the server, and fewer threads of it gave more. Before jez spread its connections, for `/health` with 64 connections, jez answered 275,000 requests per second to 1 thread, 234,000 to 2, 193,000 to 4 and 181,000 to 8. For Node, it was 207,000, 178,000, 160,000 and 161,000. So read small differences with care, and don't take a number as the most that a server can do.
- **This measures the servers more than the routes.** Each request does very little, so most of the time is in the system's network code. There is no TLS, no database, and no network between the computers.
- **A closed loop** sends less when the server is slow, so the latencies don't show what happens when requests come at a fixed rate.

## Checks of the load generator

- **Compared with `ab`** (`ab -k -c 64`, on `/health`, 300,000 requests): `ab` found 197,000 requests per second for Node, and `load.c` with one thread 207,000. For jez, it was 165,000 and 275,000, because `ab` is one thread and then the limit.
- **Wrong answers:** against a small server that answers with a wrong status, a wrong or missing length, more bytes than announced, `Connection: close`, no answer or half of one, `load.c` counted errors each time.
- **Not the limit:** with 6 or 8 threads, or two generators at the same time, the servers didn't answer more than with 4, so more power to make requests doesn't raise the numbers. The column "load busy" of `run.py` is the processor time of the busiest thread of the generator, and near 100% it would be suspect. It was at most 75% of a core in the run above.
