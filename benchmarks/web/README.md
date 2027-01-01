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

Apple M4 Pro (10 fast and 4 slow cores), macOS 27.3, Java 25.0.5 (Temurin), Node 26.15.1. Load average before the run: 5.5, so other programs took a part of the processor. Each cell is **jez / Java / Node**. "Mix" is 80% one user, 10% list and 10% POST. "Processor" is the processor time of the server per request, of all its threads.

| scenario | connections | requests/s | p50 µs | p99 µs | p99.9 µs | processor µs per request |
|---|---:|---:|---:|---:|---:|---:|
| one user | 1 | 51k / 36k / 52k | 18 / 25 / 18 | 42 / 58 / 41 | 71 / 104 / 95 | 9.5 / 22.4 / 10.6 |
| one user | 64 | 163k / 170k / 126k | 388 / 364 / 539 | 474 / 739 / 748 | 567 / 1094 / 1085 | 24.9 / 35.1 / 7.8 |
| one user | 512 | 166k / 171k / 122k | 3072 / 2974 / 4374 | 3465 / 4211 / 4833 | 3776 / 5718 / 5030 | 26.3 / 37.6 / 8.2 |
| list of 20 | 1 | 48k / 32k / 44k | 19 / 30 / 21 | 44 / 62 / 47 | 101 / 98 / 119 | 11.1 / 24.9 / 13.2 |
| list of 20 | 64 | 161k / 172k / 99k | 392 / 362 / 674 | 637 / 731 / 1022 | 1274 / 1038 / 1380 | 30.8 / 36.8 / 10.1 |
| list of 20 | 512 | 164k / 171k / 90k | 3121 / 2941 / 5685 | 3449 / 4735 / 6242 | 3842 / 5980 / 6341 | 33.2 / 39.3 / 11.0 |
| POST | 1 | 53k / 35k / 47k | 18 / 27 / 20 | 42 / 58 / 46 | 101 / 109 / 134 | 9.5 / 23.3 / 12.0 |
| POST | 64 | 165k / 170k / 110k | 386 / 362 / 600 | 462 / 764 / 948 | 515 / 1053 / 1249 | 24.1 / 36.3 / 9.0 |
| POST | 512 | 165k / 171k / 106k | 3072 / 2974 / 4932 | 5456 / 4374 / 5620 | 8946 / 5915 / 5882 | 25.9 / 37.7 / 9.5 |
| health | 1 | 59k / 38k / 56k | 15 / 25 / 16 | 33 / 50 / 39 | 83 / 92 / 105 | 7.8 / 21.6 / 9.3 |
| health | 64 | 165k / 170k / 143k | 384 / 368 / 484 | 460 / 707 / 707 | 503 / 985 / 1002 | 22.6 / 36.4 / 6.9 |
| health | 512 | 168k / 171k / 133k | 3023 / 2957 / 4006 | 3514 / 4276 / 4473 | 3711 / 5652 / 5390 | 23.6 / 36.6 / 7.4 |
| mix | 1 | 54k / 35k / 50k | 17 / 26 / 18 | 39 / 59 / 42 | 83 / 118 / 99 | 9.3 / 23.3 / 11.1 |
| mix | 64 | 165k / 171k / 117k | 384 / 364 / 571 | 462 / 735 / 866 | 495 / 1034 / 1184 | 24.2 / 36.3 / 8.5 |
| mix | 512 | 167k / 171k / 111k | 3056 / 2957 / 4702 | 3383 / 4407 / 5226 | 3531 / 5947 / 5521 | 26.9 / 37.9 / 9.0 |

| | jez | Java | Node |
|---|---:|---:|---:|
| to ship | 0.6 MB | 47 MB | 114 MB |
| start to first answer | 5 ms | 79 ms | 54 ms |
| memory at rest after start | 4 MB | 60 MB | 50 MB |
| peak with 1 or 64 connections | 16 MB | 543 MB | 144 MB |
| peak with 512 connections | 16 MB | 543 MB | 143 MB |
| 3 seconds after the load | 16 MB | 543 MB | 141 MB |

- **To ship:** jez is one program that only needs the system's library. Java is a runtime made with `jlink` for `java.base` and `jdk.httpserver`, and the classes. Node is `node` with the libraries that don't come with the system, as Homebrew installs it. A download from nodejs.org has another size.
- **Memory** is the resident set size from `ps`, read every 0.1 seconds. It includes code of shared libraries, and memory that is free again but not yet given back to the system. It leaves out memory that the system has compressed or moved to disk.
- **Java's memory** is mostly room that its garbage collector takes because it may: the default heap can grow to a quarter of the computer's memory, and all scenarios run in one process, one after the other. With `--java-option=-Xmx64m`, the peak was 170 MB, with about the same requests per second (a `--quick` run on a busier computer).

## What the results say

- **Memory, start and size** are where jez is far ahead.
- **Node uses the least processor time** per request with many connections: 7 to 11 µs, and jez 23 to 33 µs. With one connection, jez needs a little less than Node. Node does its work on one core, so its requests per second are for one core, and jez and Java can use 14. To use them, Node needs several processes, which weren't measured.
- **Java has the most requests per second** with many connections, 2 to 7% more than jez. jez has 15 to 82% more than Node there. With one connection, jez and Node are ahead of Java.
- **Java needs 35 to 39 µs of processor time** per request with many connections, up to 1.6 times as much as jez. This is the server of the JDK with its default settings except two (`nodelay`, and room for 512 idle connections). It isn't a tuned one, and says little about Java servers such as Netty.
- **jez spreads connections evenly over its cores,** which costs something here and helps elsewhere. Until 0.9.0, a few threads got most of the connections. They always had the next request waiting, so they seldom slept, and these small routes took 10 to 17 µs of processor time instead of 22 to 34, with up to 20% more requests per second (two `--quick` runs, one after the other). But the p99 with 512 connections was 4.6 to 5.8 ms instead of 3.3 to 3.4, and a route that calculates more was limited by the busiest core: now it answers 2 to 5 times as many requests.

## What the numbers don't say

- **Requests per second depend on the load generator.** It shares the computer with the server, and fewer threads of it gave more. Before jez spread its connections, for `/health` with 64 connections, jez answered 275,000 requests per second to 1 thread, 234,000 to 2, 193,000 to 4 and 181,000 to 8. For Node, it was 207,000, 178,000, 160,000 and 161,000. So read small differences with care, and don't take a number as the most that a server can do.
- **This measures the servers more than the routes.** Each request does very little, so most of the time is in the system's network code. There is no TLS, no database, and no network between the computers.
- **A closed loop** sends less when the server is slow, so the latencies don't show what happens when requests come at a fixed rate.
- Rust isn't here, because its standard library has no HTTP server.

## Checks of the load generator

- **Compared with `ab`** (`ab -k -c 64`, on `/health`, 300,000 requests): `ab` found 197,000 requests per second for Node, and `load.c` with one thread 207,000. For jez, it was 165,000 and 275,000, because `ab` is one thread and then the limit.
- **Wrong answers:** against a small server that answers with a wrong status, a wrong or missing length, more bytes than announced, `Connection: close`, no answer or half of one, `load.c` counted errors each time.
- **Not the limit:** with 6 or 8 threads, or two generators at the same time, the servers didn't answer more than with 4, so more power to make requests doesn't raise the numbers. The column "load busy" of `run.py` is the processor time of the busiest thread of the generator, and near 100% it would be suspect. It was at most 65% of a core in the run above.
