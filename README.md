<h1 align="center">
  <picture alt="logotype designed by Gaba Ochalik @och.gabaochalik (gabaochalik.pl)">
    <source media="(prefers-color-scheme: dark)" srcset="docs/jez-logotype-dark.svg">
    <img src="docs/jez-logotype-light.svg" alt="jez" width="160">
  </picture>
</h1>

[![CI](https://github.com/jez-lang/jez/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/jez-lang/jez/actions/workflows/ci.yml)
[![License: MPL 2.0](https://img.shields.io/badge/license-MPL--2.0-blue.svg)](LICENSE)
[![Documentation](https://img.shields.io/badge/docs-jezlang.org-blue.svg)](https://jezlang.org/docs/)
[![Platforms](https://img.shields.io/badge/platforms-macOS%20%7C%20Linux%20%7C%20Windows%20(preview)-lightgrey.svg)](#build)
[![Status: work in progress](https://img.shields.io/badge/status-work%20in%20progress-orange.svg)](https://jezlang.org/docs/start/status/)

Logo and logotype designed by [Gaba Ochalik](https://gabaochalik.pl) [@och.gabaochalik](https://instagram.com/och.gabaochalik)

**Where does the hedgehog patter off to at night?**

A programming language with syntax close to Scala's, compiled to native code. It supports object-oriented and functional styles, frees memory without a garbage collector, and aims for a speed close to C++ and Rust.

```scala
record Sale(product: String, amount: Int, price: Double)

fn main(): Unit = {
  vl sales = Vector(Sale("tea", 3, 4.5), Sale("coffee", 1, 9.0), Sale("tea", 2, 4.5))
  vl income = sales.filter(_.product == "tea").map(s => s.amount.toDouble * s.price).sum
  print("Tea brought in $income")
}
```

A web server takes a few lines:

```scala
import jez.http.*

@service @path("/teas")
class Teas extends Controller {
  @get("/{name}")
  fn price(name: String): Double+ = Map("mint" -> 4.5, "rooibos" -> 5.0).get(name)
}

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 8080)
  server.add(inject[List[Controller]]())
  server.run()
}
```

Try it in the [playground](https://jezlang.org/docs/playground/), which runs programs in the browser without installing anything. There is a [REPL in the browser](https://jezlang.org/docs/browser-repl/), too. With jez installed, `jez repl` runs code [line by line](https://jezlang.org/docs/start/repl/).

jez is still being built. [What works today](https://jezlang.org/docs/start/status/) has the whole list, and the compiler reports everything that can't run yet.

## What it has

- **Types:** records, enums, classes, traits, generics, `match` that must cover every case, `Result` and optional values instead of exceptions and `null`
- **Short steps:** `people.filter(age > 18).map(name)` for collections, `line.trim.pipe(parse)?` for single values, and `for (x : xs while x < 3) { … } else { … }`
- **Numbers:** signed and unsigned from 8 bits, `Decimal` with 38 digits, and checks for overflow in development builds
- **Collections:** `List`, `Vector`, `Map`, `Set`, sorted and changeable versions, counters, caches, spans and graphs
- **Tables:** `Dataset` with groups, joins and windows, also for files that are larger than memory, and for [time series](https://jezlang.org/docs/library/time-series/)
- **Memory:** data is freed after its last use, without a garbage collector. `@noAllocation` and `@noWaiting` let the compiler check that a function never asks for memory or never waits.
- **Several threads:** `Future`, `Shared`, `Channel`, `xs.parallel` and streams. `Scope`, `within` and `using` end work together, in time and with cleanup. The compiler rejects programs in which two threads could change the same data.
- **Web:** servers and clients for HTTP/1.1 and HTTP/2, with controllers, https, WebSockets and OpenAPI
- **Databases:** `jez.sql` with packages for PostgreSQL, SQLite, MySQL and MariaDB, whose queries `jez sql check` compares with the database, and for [DuckDB](packages/duckdb/README.md)
- **Other services:** packages for [Kafka](packages/kafka/README.md), [Google Cloud Pub/Sub](packages/pubsub/README.md), [Redis](packages/redis/README.md), [gRPC](packages/grpc/README.md) and [S3](packages/s3/README.md)
- **Logs, traces and metrics:** `jez.logging` writes lines of JSON. `jez.telemetry` has spans, counters, gauges and histograms for OpenTelemetry and Prometheus.
- **Services:** `@service` and `inject` create the parts of a program and pass them to each other, all decided by the compiler
- **Formats:** JSON, YAML, HOCON, CSV and binary data, and packages for Avro, Protocol Buffers, Arrow, Parquet and compression
- **Files and processes:** folders, streams of large files, safe replacing, and other programs with time limits
- **Time, units, math and random numbers:** `jez.time`, `jez.units` with `200m / 10s`, `jez.math` and `jez.random`
- **Tests:** also with random inputs, which jez makes simpler until the mistake is easy to see, and with a clock that jumps and many orders of the tasks
- **Tools:** projects, packages, a formatter, a debugger with `jez debug`, reports on slow loops, and a language server for VS Code, Zed, IntelliJ IDEA and other editors

The [changelog](CHANGELOG.md) lists under "Next" what is here but not in a release yet.

## Install

With [Homebrew](https://brew.sh), on macOS and Linux:

```sh
brew install jez-lang/tap/jez
```

With `apt` on Debian and Ubuntu, and `dnf` on Fedora, after [two lines](https://jezlang.org/docs/start/first-program/#debian-and-ubuntu) that tell them where jez is:

```sh
sudo apt install jez
sudo dnf install jez
```

On any other macOS or Linux, without Java:

```sh
curl -fsSL https://github.com/jez-lang/jez/releases/latest/download/install.sh | sh
```

| For | |
| --- | --- |
| Windows 10 and 11, as a [preview](https://jezlang.org/docs/start/first-program/#windows) | The installer `jez-…-windows-x64-setup.exe` from the [releases](https://github.com/jez-lang/jez/releases), or Scoop |
| [Nix](https://jezlang.org/docs/start/first-program/#nix) | `nix profile install github:jez-lang/jez` |
| [Docker](https://jezlang.org/docs/start/first-program/#docker) | The image `ghcr.io/jez-lang/jez` |
| [GitHub Actions](https://jezlang.org/docs/reference/commands/#on-a-server) | `uses: jez-lang/setup-jez@v1` |

On macOS and Linux, jez needs `clang` 15 or newer, which the packages for `apt`, `dnf` and Nix bring. [Your first program](https://jezlang.org/docs/start/first-program/) has the details of each way.

## Build

You need JDK 17 or newer, [sbt](https://www.scala-sbt.org/) and `clang` on your `PATH`.

```
sbt test
```

`sbt install` puts the `jez` command into `~/.local/bin`, and what it needs into `~/.local/lib/jez`. Repeat it after changing the compiler. `sbt "install /usr/local"` uses another folder. `src/main/launcher/jez.sh` is the script behind the command.

The C code that programs share is compiled once and kept in `~/Library/Caches/jez` on macOS and `~/.cache/jez` on Linux, or in the folder that `JEZ_CACHE` names. What nothing uses for a month is removed. The folder can be deleted at any time.

The tests parse the language document's examples, check the code samples in the documentation, and compile programs to native executables and run them.

## Use

```
fn fib(n: Int): Int = if (n < 2) n else fib(n - 1) + fib(n - 2)

fn main(): Unit = print("fib(30) is ${fib(30)}")
```

With this in `fib.jez`:

```
jez run fib.jez               # compile and run
jez build --release fib.jez   # write the executable `fib`
jez debug fib.jez             # run it in lldb or gdb
jez tree fib.jez              # print the syntax tree
```

Larger programs are projects, with [packages](https://jezlang.org/docs/start/packages/) and [tests](https://jezlang.org/docs/start/tests/):

```
jez new shop && cd shop
jez add https://github.com/ann/money
jez test
jez run
jez check --services          # show what `inject` creates
jez doc                       # write pages about what others can use
```

`jez help` lists all commands. On macOS and Linux, a compiler waits in the background for ten minutes, so the next command in the same folder is faster. `jez stop` ends it.

Without installing it, `sbt "run run fib.jez"` does the same as `jez run fib.jez`.

Without `--release`, a whole number that gets too big stops the program. With it, the number wraps around.

The folders [`editors/vscode`](editors/vscode), [`editors/zed`](editors/zed) and [`editors/intellij`](editors/intellij) have extensions for VS Code, Zed and IntelliJ IDEA, with errors, completion, rename and fixes while you type. After changing the compiler, `sbt install` also updates the language server that they start. [Editors](https://jezlang.org/docs/start/editors/) tells how to install them. `jez format` writes the files of a project in one style.

## Documentation

The documentation is at https://jezlang.org/docs/, with a [playground](https://jezlang.org/docs/playground/) to run programs in the browser. The pages in `docs` describe the whole decided language and mark what doesn't run yet. The [API](https://jezlang.org/docs/api/jez/) has every type and function of the library, made from its source. [docs/README.md](docs/README.md) explains how to build the site and how its samples are tested.

## Speed

[benchmarks](benchmarks/README.md) has the same 32 programs in jez, Rust, Go and Java. On an Apple M4 Pro, Rust takes 1.35 times as long as jez on average, Java 1.79 and Go 1.88 times. Rust is faster in 8 of them, and much of the rest depends on its memory allocator, so read the notes there. `python3 benchmarks/run.py` compares them. Each round is timed on its own, without printing, and all languages count once they are warm. `--kernels` compares a chain of steps with C, and `--builds` times the compiler. `python3 benchmarks/math/run.py` compares ways to calculate the functions of `jez.math`, and `benchmarks/math/results.csv` has the numbers behind the current choice. `python3 benchmarks/web/run.py` compares a small [web API](benchmarks/web/README.md) in jez, Rust, Go, Java and Node: requests per second, latency and memory.

## How the compiler works

A source file goes through these steps, joined together in `src/main/scala/jez/Compiler.scala`:

- `Loader.scala`: finds the other files that the program uses
- `jez/syntax`: the lexer and the parser, which build the syntax tree
- `jez/typed`: looks up names, checks types and finds missing cases. It also writes the code for annotations, such as routes and services
- `jez/lower`: turns jez's rules, such as those for overflow, into machine operations, and makes a copy of generic code for each type
- `jez/core`: the internal program tree, a check that it is well formed, loops without needless index checks, functions that `?` can end, reference counting, new data in the memory of old data, and parts of texts that need no copy
- `jez/llvm`: LLVM text output and the call to `clang`

For the playground, the same steps up to `jez/core` run in the browser, without those that only help machine code. `web` has what comes after them: JavaScript in place of LLVM, and the C files as WebAssembly. [docs/README.md](docs/README.md#the-playground) says more.

`jez/lsp` is the language server, which uses the same steps up to the types.

`src/main/resources/jez` holds the library. `library.jez` has the collections and their methods, written in jez itself. Packages that programs import have files of their own, such as `io.jez` for `jez.io`, and `packages.txt` lists them. A package can have several files. `core-math` has functions such as `sin` from [CORE-MATH](https://core-math.gitlabpages.inria.fr/), and `vector.c` those that go through a whole array with SIMD instructions. A program gets only those that it uses, and on x86-64 some of them twice, for processors with and without FMA. Both give the same results. The compiler reads only the packages that a program imports, and it checks and compiles only the functions that the program uses. Each function gets a copy for each lambda that it is called with, so `xs.map(_ + 1)` is as fast as a loop. Chains such as `xs.filter(_ > 0).map(_ * 2).sum` become one loop too, if nobody can notice. `sql/rows.c` reads and writes values as PostgreSQL does, `sql/others.c` brings those of other databases into that form and translates queries from code, and `SqlCode.scala` makes the code that turns a row into a record. The other C files are linked into every program. They print and read numbers, take JSON apart, hand out memory, work with text and stop the program on an error.

[`packages`](packages/README.md) contains independent projects. Those for Redis, Pub/Sub and Protocol Buffers are written in jez alone. The others also have C, and the compiler treats them as a part of the library, so they can use its private functions and the headers in `src/main/resources/jez/native`. `packages/interface-2.txt` lists what they use, and a test compares that with the library. `interface-1.txt` is what already published packages need. The tests for PostgreSQL and MySQL start servers in Docker, and are skipped without it. In CI, the job `services` runs those for MySQL, Redis, Kafka and the debugger, and fails if one is skipped.

Records and enum values are stored in place if they are small. Large ones, and types that contain themselves, live on the heap. An optional reference takes no more memory than a reference, and the fields of a record are ordered by size in memory, so that there are no gaps. The program counts the references to them and frees them as soon as nothing uses them. Objects of a class, arrays and strings always live there. Objects that refer to each other in a circle are only freed if one of the fields on the way around is `weak`.

A variable keeps its object until the end of its block if a `weak` field could refer to it. Other data is freed after its last use, which no program can notice.

The compiler sees the whole program, so it knows every type behind a trait and every function behind a function type. A call through either one is a choice between direct calls, not a call to an address that is looked up.

`src/main/scala/jez/llvm/Threads.scala` prepares programs for several threads, and `src/main/resources/jez/futures.c` runs their `Future`s. With `net.c`, they also wait for the network. Only programs that use a `Future`, `parallel` or a `Dataset` get this, or all of them with `JEZ_THREADS=several`. `JEZ_WORKERS=2` lets a program use two threads instead of one for each core. Each thread then hands out memory from its own lists. Data that several threads can use has a reference count below 0, and only that is counted with atomic operations. The tests should pass with and without it.

Values outside functions are worked out before `main` starts. The compiler finds out which ones each value can read, also through function values and traits, and puts those first. The program holds them until it ends.

To count less, functions only borrow what they just read, and data that nothing else refers to is taken apart without counting. New data of the same size then takes its place, so inserting into a tree changes the nodes on the way instead of making new ones. Small objects come from jez's own lists of free memory, which are reused but not given back to the system before the program ends.

A `Vector` keeps its elements next to each other. `append` and `updated` change it in place if nothing else uses the old version, and copy it otherwise. Maps and sets work the same way. They keep their entries next to each other too, and a table of hashes tells where each one is. That table compares a part of the hash for 16 entries at once. Strings are hashed with [rapidhash](https://github.com/Nicoshev/rapidhash).

A `Dataset` stores each field of its records in an array of its own. The steps of a chain are joined into loops that take 1,024 rows at a time and read only the columns they use.

An index outside an array always stops the program, in release builds too. Loops over a range test their indexes once, before they start, where the compiler can see that this is enough.

## Contributing

[CONTRIBUTING.md](CONTRIBUTING.md) explains how to take part, and [plans](plans) has what comes next.

## License

Copyright 2026 Milosz Szymczak and the contributors to jez.

This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy of the MPL was not distributed with this file, You can obtain one at https://mozilla.org/MPL/2.0/. This applies to all files in this repository, except the [code of others](THIRD-PARTY.md) and the [extension for Zed](editors/zed), which has the Apache License 2.0.

In short: anyone may use and change jez, also in companies. Whoever distributes jez with changed files has to share the source code of those files under the same license. Programs written in jez belong to their authors, who choose their license, as the [runtime exception](RUNTIME-EXCEPTION.md) says.

The license doesn't cover the name. Please give a changed version that you distribute another name than jez. [CONTRIBUTING.md](CONTRIBUTING.md) explains how to take part.
