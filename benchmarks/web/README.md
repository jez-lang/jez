# A small web API

The same API in jez (`jez.http`, release build), in Java (only the JDK: `com.sun.net.httpserver` with virtual threads) and in Node (only `http`, **one process**). It compares requests per second, latency, processor time and memory.

```sh
python3 benchmarks/web/run.py          # about 3 minutes, and the time to build the compiler
python3 benchmarks/web/run.py --quick  # under a minute, with rough numbers
```

It needs sbt, clang, `javac`, `jlink`, `java` and `node`, and runs on macOS and Linux (only tried on macOS). `--jez FILE` takes an installed compiler instead of building one, `--java-option=-Xmx64m` gives Java more options, and `--raw FILE` keeps all samples. Close other programs first.

## The API

A store with 10,000 users in memory: `GET /users/{id}`, `GET /users?limit=20`, `POST /users` (reads JSON, answers 201) and `GET /health`. The new users take the ids 10001 to 11000 in turn, so the store stays small. Before measuring, `run.py` asks all servers the same requests and compares status, `Content-Type` and body.

The headers aren't quite the same. Node also sends `Connection` and `Keep-Alive`, so its answers are about 50 bytes longer. Wrong bodies of `POST` get different texts, which the load doesn't send.

## How it measures

`load.c` opens 1, 64 or 512 connections and keeps one request on its way on each (closed loop, no pipelining). After a warmup, it counts for 0.8 seconds, checks the status and the length of each answer, and puts the times into a histogram with buckets of at most 0.8%. Each server takes its turn three times, and the tables have the medians. It runs on the same computer as the servers, with 4 threads.

## Results

Apple M4 Pro (10 fast and 4 slow cores), macOS 27.3, Java 25.0.5 (Temurin), Node 26.14.0. Load average before the run: 2.6. Each cell is **jez / Java / Node**. "Mix" is 80% one user, 10% list and 10% POST. "Processor" is the processor time of the server per request, of all its threads.

| scenario | connections | requests/s | p50 µs | p99 µs | p99.9 µs | processor µs per request |
|---|---:|---:|---:|---:|---:|---:|
| one user | 1 | 53k / 40k / 53k | 19 / 24 / 18 | 25 / 33 / 25 | 37 / 63 / 55 | 8.9 / 20.8 / 10.2 |
| one user | 64 | 182k / 165k / 147k | 357 / 380 / 404 | 530 / 649 / 797 | 555 / 997 / 989 | 10.5 / 39.0 / 6.7 |
| one user | 512 | 197k / 167k / 130k | 2794 / 3056 / 4039 | 4833 / 4571 / 4669 | 5095 / 6210 / 4833 | 15.5 / 40.3 / 7.7 |
| list of 20 | 1 | 48k / 34k / 43k | 21 / 29 / 23 | 30 / 48 / 32 | 52 / 100 / 85 | 11.2 / 24.0 / 13.7 |
| list of 20 | 64 | 171k / 168k / 107k | 357 / 372 / 576 | 515 / 707 / 1110 | 539 / 1053 / 1331 | 11.6 / 39.6 / 9.2 |
| list of 20 | 512 | 176k / 166k / 110k | 2810 / 3056 / 4506 | 4571 / 4276 / 5816 | 4932 / 5947 / 6898 | 11.3 / 42.6 / 9.1 |
| POST | 1 | 52k / 37k / 46k | 19 / 26 / 21 | 34 / 38 / 33 | 66 / 85 / 92 | 9.4 / 22.7 / 12.2 |
| POST | 64 | 185k / 167k / 115k | 364 / 374 / 563 | 503 / 674 / 944 | 563 / 1061 / 1249 | 10.1 / 38.1 / 8.7 |
| POST | 512 | 201k / 168k / 121k | 2499 / 3023 / 4055 | 5325 / 5063 / 5325 | 5816 / 7225 / 6275 | 14.2 / 40.2 / 8.2 |
| health | 1 | 55k / 40k / 55k | 18 / 25 / 18 | 30 / 38 / 28 | 54 / 85 / 64 | 8.0 / 20.7 / 9.6 |
| health | 64 | 191k / 164k / 170k | 355 / 380 / 355 | 486 / 637 / 707 | 505 / 969 / 801 | 9.7 / 39.3 / 5.9 |
| health | 512 | 198k / 163k / 163k | 2580 / 3138 / 2990 | 4899 / 4022 / 4211 | 5063 / 4932 / 4309 | 9.9 / 42.6 / 6.2 |
| mix | 1 | 53k / 38k / 50k | 19 / 25 / 19 | 26 / 35 / 27 | 36 / 56 / 46 | 9.2 / 21.6 / 11.2 |
| mix | 64 | 185k / 165k / 142k | 362 / 384 / 431 | 620 / 588 / 862 | 657 / 997 / 973 | 10.0 / 40.1 / 7.0 |
| mix | 512 | 198k / 163k / 137k | 2712 / 3138 / 3662 | 4604 / 3957 / 4735 | 4997 / 4800 / 4866 | 14.6 / 43.1 / 7.3 |

| | jez | Java | Node |
|---|---:|---:|---:|
| to ship | 0.6 MB | 47 MB | 115 MB |
| start to first answer | 11 ms | 90 ms | 88 ms |
| memory at rest after start | 4 MB | 60 MB | 51 MB |
| peak with 1 or 64 connections | 10 MB | 564 MB | 145 MB |
| peak with 512 connections | 17 MB | 564 MB | 146 MB |
| 3 seconds after the load | 11 MB | 564 MB | 146 MB |

- **To ship:** jez is one program that only needs the system's library. Java is a runtime made with `jlink` for `java.base` and `jdk.httpserver`, and the classes. Node is `node` with the libraries that don't come with the system, as Homebrew installs it. A download from nodejs.org has another size.
- **Memory** is the resident set size from `ps`, read every 0.1 seconds. It includes code of shared libraries, and memory that is free again but not yet given back to the system. It leaves out memory that the system has compressed or moved to disk.
- **Java's memory** is mostly room that its garbage collector takes because it may: the default heap can grow to a quarter of the computer's memory, and all scenarios run in one process, one after the other. With `--java-option=-Xmx64m`, the peak was 170 MB, with about the same requests per second (a `--quick` run on a busier computer).

## What the results say

- **Memory, start and size** are where jez is far ahead.
- **Node uses the least processor time** per request with many connections: 6 to 9 µs, and jez 10 to 16 µs. With one connection, jez needs a little less than Node. Node does its work on one core, so its requests per second are for one core, and jez and Java can use 14. To use them, Node needs several processes, which weren't measured.
- **jez has the most requests per second** here, but often not by much. With one connection, Node is about as fast for one user and `/health`.
- **Java needs about 40 µs of processor time** per request with many connections, three to four times as much as jez. This is the server of the JDK with its default settings except two (`nodelay`, and room for 512 idle connections). It isn't a tuned one, and says little about Java servers such as Netty.
- **jez doesn't spread connections evenly over its cores.** A connection stays on the core that took it first. In one run with 512 connections, one thread of the server used 8.5 seconds of processor time, two used 5.4 and 3.2, four less than 1, and the others none. With routes that calculate more than these, the busiest core would be the limit. In some runs, the p99 was also far above the p50, such as 6 ms and 1 ms, which this is the likely cause of.

## What the numbers don't say

- **Requests per second depend on the load generator.** It shares the computer with the server, and fewer threads of it gave more. For `/health` with 64 connections, jez answered 275,000 requests per second to 1 thread, 234,000 to 2, 193,000 to 4 and 181,000 to 8. For Node, it was 207,000, 178,000, 160,000 and 161,000. So read small differences with care, and don't take a number as the most that a server can do.
- **This measures the servers more than the routes.** Each request does very little, so most of the time is in the system's network code. There is no TLS, no database, and no network between the computers.
- **A closed loop** sends less when the server is slow, so the latencies don't show what happens when requests come at a fixed rate.
- Rust isn't here, because its standard library has no HTTP server.

## Checks of the load generator

- **Compared with `ab`** (`ab -k -c 64`, on `/health`, 300,000 requests): `ab` found 197,000 requests per second for Node, and `load.c` with one thread 207,000. For jez, it was 165,000 and 275,000, because `ab` is one thread and then the limit.
- **Wrong answers:** against a small server that answers with a wrong status, a wrong or missing length, more bytes than announced, `Connection: close`, no answer or half of one, `load.c` counted errors each time.
- **Not the limit:** with 6 or 8 threads, or two generators at the same time, the servers didn't answer more than with 4, so more power to make requests doesn't raise the numbers. The column "load busy" of `run.py` is the processor time of the busiest thread of the generator, and near 100% it would be suspect. It was at most 86% of a core in the run above.
