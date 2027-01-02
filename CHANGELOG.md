# Changes

[tools/RELEASE.md](tools/RELEASE.md) tells how to publish a version. The editors have [their](editors/vscode/CHANGELOG.md) [own](editors/zed/CHANGELOG.md) [lists](editors/intellij/CHANGELOG.md).

## Next

- A `Future` that has waited no longer has to wait for its core: if another one calculates there, a free core takes over after about a millisecond. In a test with two calculations of 300 ms next to 64 `Future`s that sleep for 5 ms at a time, the latest one went on about 1 ms late instead of 298 ms. It also holds for connections of servers and clients. Not yet on Windows and Macs with an Intel processor. [More](https://jezlang.org/docs/library/concurrency/#waiting)
- On a busy computer, a `Future` that can go on no longer waits while its idle core looks for other work. Of uploads that take 50 ms, about one in twenty took a second before.
- Packages of everyone can have functions in C, with `c = 1` in `project.jp`. Whoever uses one from the network allows its address with `allow-c`. [How it works](https://jezlang.org/docs/start/packages/#functions-in-c)
- `jez sql check` checks exactly the queries that the program runs, now also those of `db.from` with `where`, `join`, `groupBy`, `update` and `delete`. [How it works](https://jezlang.org/docs/library/migrations/#checking-queries)
- Patterns can take texts apart: `case "add $name for $price" => …`. Each hole ends where the text behind it comes first. [How it works](https://jezlang.org/docs/language/enums/#match)
- `embedText`, `embedBytes` and `embedFolder` in `jez.io` put files into the program when it is compiled. [How they work](https://jezlang.org/docs/library/files/#files-inside-the-program)
- `File.setPermissions` and `Folder.setPermissions` with `"rwxr-xr-x"` or `"755"`, and `permissionText` in `info()`. `File.locked` does some work while no other program does. [How they work](https://jezlang.org/docs/library/files/#permissions)
- `Listener.openLocal` and `Connection.openLocal` connect programs on one computer over a path instead of a port. [How they work](https://jezlang.org/docs/library/network/#inside-one-computer)
- `jez.terminal` gives single keys as soon as somebody types them, and the size of the terminal. [How it works](https://jezlang.org/docs/library/terminal/)
- `jez.diff` finds what has changed between two maps, vectors or texts, makes the same changes elsewhere or takes them back, and merges two changes of the same thing, as Git does. [How it works](https://jezlang.org/docs/library/diff/)
- `jez.nearest` has `SpatialIndex` for the closest places, and `MtVectorIndex` for the most similar vectors. [How it works](https://jezlang.org/docs/library/nearest/)
- `SparseMatrix` in `jez.math.tensor` for matrices that are mostly zeros. [How it works](https://jezlang.org/docs/library/tensors/#mostly-zeros)
- Programs give back the memory of `Future`s that nothing has needed for a second. After 3,000 at once with deep recursion, a program kept 576 MB before, and keeps 3 MB now.
- `vl ys = xs.map(x => x * 3 + 1)` followed by `ys[i] + ys.sum` keeps no collection any more in release builds, which halves the memory. Until now, a product of whole numbers prevented that.
- `jez repl` runs code line by line and keeps the values, without running anything twice. It works with the code and the packages of a project, too. The tab key completes names, Ctrl-R searches in the lines of earlier runs, and the code has colors. An entry such as `.map(…)` goes on with the last value. [How it works](https://jezlang.org/docs/start/repl/) There is also a [REPL in the browser](https://jezlang.org/docs/browser-repl/), which needs no installation.
- `jez.http` and `Listener.serve` spread connections evenly over the processor cores. With many connections to a route that calculates something, a server answers 2 to 5 times as many requests as before, measured on an Apple M4 Pro. If all answers are short, a server with many requests finds out by itself how few cores are enough, and uses only those. If answers then suddenly take longer, it spreads the connections again at once. While an answer calculates for long, a free core takes over the other requests that arrive on the same one: with four answers of 20 ms at a time, the slowest 1% of the short ones took 0.1 ms instead of 19 to 37 ms. [Numbers](https://github.com/jez-lang/jez/blob/main/benchmarks/web/README.md)
- Faster release builds, measured on an Apple M4 Pro: programs that free long linked lists and trees take up to 19% less time, those with `MtLruCache` 30%, with `BiMap` 16% and with `OrderedMap` 12%. `MtDeque` is a ring now, and takes 55% less time in `benchmarks/deques.jez`. `BitSet` takes 10% less time in `benchmarks/bitsets.jez`, and `MtDisjointSet` 14% less in `benchmarks/disjointsets.jez`.
- Programs with a `Future` need less time to keep track of the memory that they free. Loops with many small objects are about 5% faster in them.
- Large programs build faster while you change them: after a few builds, a program with 2 MB of LLVM code takes 0.35 instead of 0.5 seconds on an Apple M4 Pro. For this, the compiler in the background needs about 500 instead of 300 MB.
- The extensions for VS Code, IntelliJ IDEA and Zed start a debugger with a click, for the program or a single test. It is `jez debug --adapter`, which works with every editor that knows the Debug Adapter Protocol. [How it works](https://jezlang.org/docs/reference/commands/#in-an-editor)
- `jez.math.tensor` has `Tensor`, numbers with several axes as in NumPy: parts such as `t[0, 1:3]`, operators that stretch shapes, calculations along an axis, products of matrices on all cores, and linear algebra. [How it works](https://jezlang.org/docs/library/tensors/)
- It also has `MtTensor`, which changes in place (`m[1:, 0] += row`), moving windows, `convolved`, `einsum`, `eigen` for any square matrix, `fft`, `placesFor`, `interpolated`, results without `NaN`, and `.npy` files.
- Parts of a `Tensor` and its `transposed` share the numbers instead of copying them, and `compact` copies. Products of matrices use FMA, and are 1.5 times as fast on all cores.
- `jez.regex` has `Regex` with `matches`, `find`, `findAll`, `replace`, `split` and groups, and no pattern makes it slow. [How it works](https://jezlang.org/docs/library/regex/)
- `jez.math.statistics` has `mean`, `median`, `quantile`, `variance`, `deviation`, `covariance`, `correlation` and `histogram` for all collections. `jez.math.complex` has complex numbers and `fft`, and `jez.math.polynomial` polynomials with `roots` and `fit`.
- `Random` has `exponential`, `poisson`, `binomial`, `gamma`, and `pickBy` and `picksBy` with weights.
- `join` with a text works for a collection of `Char`, which stopped the compiler before.
- `jez.text` has `Rope`, a long text that changes quickly in the middle, normal forms with `text.normalized()`, and `text.graphemes` for what a reader sees as one character. [How it works](https://jezlang.org/docs/library/text/)
- `History` in `jez.collections` keeps the states of something for undo and redo. [How it works](https://jezlang.org/docs/library/more-collections/#undo-and-redo)
- `TypeShape.of[Item]` in `jez.json` tells what a type looks like in files, so that programs can write formats that jez doesn't know. [How it works](https://jezlang.org/docs/library/json-tools/#formats-of-your-own)
- `jez.telemetry` can send on a timer: `Otlp.start` gives a sender that takes spans with `add`, sends them and the metrics every few seconds, and keeps them while the collector can't be reached. [How it works](https://jezlang.org/docs/library/telemetry/#send-on-a-timer)
- Every value has `pipe` and `tap`: `line.trim.pipe(parse)?.tap(order => print(order)).pipe(limit(_, 10))` writes steps in the order in which they happen. [How they work](https://jezlang.org/docs/language/more-functions/#one-step-after-another)
- A [playground](https://jezlang.org/docs/playground/) on the website: write and run programs in the browser, and share them as a link. Most samples in the documentation have a button that runs them too.
- `for (x : xs while x < 3) { … }` ends the loop with the first element that doesn't fit, and `else { … }` after a `for` runs if there was no round. [How it works](https://jezlang.org/docs/language/loops/#ending-a-loop-early)
- [Time series](https://jezlang.org/docs/library/time-series/) in `Dataset`: `groupBy(at.floor(15.minutes) as start)` names a calculated key, `trades.joinLatest(quotes, …)` finds the closest earlier or later row, `fillGaps` adds the missing intervals, `lastKnown(x)` keeps the last value that is there, and `Window.orderBy(at).within(1.hours)` moves a window over time.
- `jez.telemetry` has gauges, histograms and labels: `metrics.counter(name, help, labels…)`, `gauge` and `histogram`. `prometheus` writes them, and `Otlp.sendMetrics` sends them to a collector. [How they work](https://jezlang.org/docs/library/telemetry/#metrics)
- An editor with a mistake in a package with C no longer needs more memory with each letter. Large projects show their messages faster, and a build no longer looks through the whole cache each time.

## 0.9.0

- `apt install jez` on Debian and Ubuntu and `dnf install jez` on Fedora, from a signed repository of jez, so that new versions come with the updates of the system. [How to set it up](https://jezlang.org/docs/start/first-program/#debian-and-ubuntu)
- `uses: jez-lang/setup-jez@v1` installs jez in GitHub Actions, and the image `ghcr.io/jez-lang/jez` has it for Docker, on x86-64 and ARM. [How to use them](https://jezlang.org/docs/reference/commands/#on-a-server)
- `people.map(name.toUpperCase)` and `people.filter(age > 18 && name.nonEmpty)` work for all collections and for your own functions: where a function with one parameter is needed, the fields of the parameter can stand alone. [How it works](https://jezlang.org/docs/language/functions/#fields-without-a-parameter)
- `@text amount: Decimal` reads and writes the amount as a text in JSON and other files, `"0.10"`, as many services want it.
- `words.toCounter` and `pairs.toMultiMap`, with `import jez.collections.*`
- `nix run github:jez-lang/jez` and `nix profile install github:jez-lang/jez`
- `fn f() { … }` is short for `fn f(): Unit = { … }`.
- Faster release builds, measured on an Apple M4 Pro:
  - Collections of numbers: `filter`, alone or with a `map` after it, is up to 9 times as fast if the processor can't guess which elements fit.
  - Objects of a class that only one function uses need no memory of their own. A loop that made a small one in each round runs up to 12 times as fast.
  - `xs.parallel.map(f).sum`, `xs.parallel.filter(f).sum` and `.size` make no collection in between, and `xs.parallel.map(f)` of numbers writes straight into its result. For quick functions that is 4 to 8 times as fast, and slow ones take as long as before.
  - Loops such as `for (i : 0 until n by 2)` check their indexes once and not in each round, which makes them up to 8 times as fast.
  - `vl ys = xs.map(f)` with a quick `f` keeps no collection if what follows only reads a few elements or goes through it up to three times, such as for `ys.sum`. That is up to 2.5 times as fast.
  - Arrays and vectors with up to 16 numbers that only the code around them uses, such as those in `xs.flatMap(x => Vector(x, -x)).sum`, need no memory of their own. That makes such a chain up to 20 times as fast.
  - Constant texts next to each other are joined by the compiler.
  - Sorting by two or three keys, such as `people.sorted(p => (p.age, p.name))`, is 3 to 6 times as fast if the first one is a number or a text.
  - `SortedMap` and `SortedSet` with 50,000 numbers find a key nearly twice as fast, `atOrAfter` and `atOrBefore` are 3 to 4 times as fast, and `removed` and `updated` of a key that is there up to 1.4 times. With texts as keys, the gain is up to 10%.
  - `MtPriorityQueue` is about 5 to 10% faster if elements are added while others are taken out, as in a search for the shortest path.
  - Loops that make and free many small objects are up to 10% faster in programs with a `Future`.
  - Short parallel steps, such as `xs.parallel.map(x => x + 1)`, use fewer threads. They are up to 15% faster and need about half the processor time.
  - In programs with several threads, idle ones help to free arrays with 65,536 elements or more. On an M-series Mac with 14 threads, 4 million small objects take 1.9 ms instead of 13 ms.
- The next command in the same folder is much faster on macOS and Linux, because a compiler [waits in the background](https://jezlang.org/docs/reference/commands/#the-compiler-in-the-background) for ten minutes: `jez check` of a small program takes 0.07 instead of 0.3 seconds, and `jez build` 0.12 instead of 0.38. `jez stop` ends it, and with `JEZ_SERVER=off` in the environment none starts.
- `@noAllocation` and `@noWaiting` before a function promise that it never asks for memory or never waits, also in what it calls. Small arrays as in `for (dx : Vector(-1, 0, 1))` are fine for the first one. The compiler checks that, and tells where a promise breaks. [How they work](https://jezlang.org/docs/language/memory/#functions-that-never-ask-for-memory)
- A `Future`, a `Channel` and other work in several threads can use objects with `weak vl` fields, and objects that weak references refer to. [What to look out for](https://jezlang.org/docs/library/sharing/)
- Fixed: `parallel.map` and other parallel steps whose results have weak references, or hold something that is closed at its end, could count their references wrongly. That could keep memory, or free it too early.
- `jez debug` starts a program in lldb or gdb, with steps through the source and stack traces. lldb also shows all variables as jez writes them, and stops where a mistake ends the program. `jez build --debug` makes such a program for the debugger of an editor. [How to use it](https://jezlang.org/docs/reference/commands/#debugging)
- `jez run --memory` names the types and fields that keep objects alive in a circle, such as `Node.parent -> Node.children -> Node`, and not only the number of objects. [What to do about them](https://jezlang.org/docs/language/memory/#objects-that-refer-to-each-other)
- A test can have parameters, and then runs 100 times with random values for them, also of your own records and enums. If one fails, `jez test` looks for the simplest values that still do. [How to use it](https://jezlang.org/docs/start/tests/#random-inputs)
- `@test @simulated` tries many orders of the tasks in a test, and its clock jumps when all of them wait, so `sleep(1.hours)` takes no time. `jez test --seed` repeats a run exactly. [How to use it](https://jezlang.org/docs/start/tests/#tests-with-time-and-tasks)
- Large programs build faster, also for tests. After a change, only the parts that differ are compiled again: a program with 2 MB of LLVM code takes 1.1 instead of 3.0 seconds on an Apple M4 Pro, and 0.5 with the compiler in the background. In development builds, such programs run up to about 10% slower than before. Release builds stay as they were.
- If a function of the library divides by zero, the message names its place in the library. Before, that place and those of some other mistakes in the library didn't exist in the program.

## 0.8.0

- An installer for Windows, `jez-…-windows-x64-setup.exe`, with all that jez needs: also Java and `clang`. `scoop install https://github.com/jez-lang/jez/releases/latest/download/jez.json` installs the same. The command is a real program now, `jez.exe`.
- `curl -fsSL https://github.com/jez-lang/jez/releases/latest/download/install.sh | sh` installs jez on macOS and Linux without Java. The archives for one system each, such as `jez-…-linux-arm64.tar.gz`, have a small Java inside, with which jez also starts faster.
- Faster programs, measured on an Apple M4 Pro: maps and other collections with hash tables by up to 28%, sorted collections with texts as keys by 25% to 50%, `IntervalIndex` by 50%, and building long texts and going through their characters by up to 70%. Programs that go through many linked objects again and again can be twice as fast, because freed memory is put in order earlier.

## 0.7.0

- A preview of jez for Windows 10 and 11: the language and its library, with `Future`, HTTP, https and other programs. Packages work too, and those with libraries of others, such as `duckdb`, need the DLLs of these. [How to install it](https://jezlang.org/docs/start/first-program/#windows)
- `Path` knows drives such as `C:/` and paths with `\` on Windows. jez prints `/` on every system.

## 0.6.0

Programs from before may need changes for the first one:

- Versions follow Semantic Versioning strictly: `01.2.0`, `1.0.0-rc..1` and `1.0.0-rc.01` are errors. If a package has the tags `v1.2.0` and `1.2.0`, the first one counts.
- `jez.tables`: whole numbers beyond 2^53 stay exact next to decimal ones, and in comparisons. `1` and `1.0` are the same key. `NaN` is after all other numbers in order, and not equal to them. `to[T]` converts only the rows that need it in another way.
- Quantities in files: a `Quantity[m, Int]` rejects each number that isn't whole, and numbers that are too large are errors instead of `Infinity`.
- `Duration`: factors and ratios are exact for negative and very long ones, and the longest one can be read again.
- `db.migrate` always reports an unfinished migration, also if no file is new.
- The editors no longer rename `km` along with a unit `k` of your own.
- Nested comparisons are checked quickly with `import jez.tables.*`.
- Packages for Debian, Ubuntu and Fedora, which also install Java and `clang`
- jez finds `clang-15` and newer ones by their names if `clang` is older, as on Debian 12 and Ubuntu 22.04, and says so if there is none.
- `project.lock` is replaced as a whole.
- The package `pubsub`, from version 0.1.1 on, and `Otlp` take only a status of success as one, and no redirect.

## 0.5.0

Programs from before may need changes for the first one:

- The endings `d`, `l`, `D` and `F` of numbers are gone, since `2d` means two days now. Write `2.0`, `5L` and `1.5f`. `5l` and `5F` are liters and farads.
- Units of time behind a number, with `import jez.time.*`: `10s`, `90min`, `1.5h`, `1 day`, `2 weeks`. `6h / 2h` is a number, and `2 * 10s`, `10s * 1.5` and `n * 1 day` work.
- `jez.units`: `200m / 10s` is a `Speed`, and `200m + 10s` is an error. `speed.to(km/h)` converts. The numbers can be a `Double`, an `Int` or a `Decimal`.
- `unit mile = 1609.344m` defines a unit, for `5 mile` or `60mile/h`. `sqrt(9m2)` is `3m`, and `Quantity[U*V]` is the type of a product in a function for any units.
- Quantities in JSON, CSV, YAML, HOCON and Avro: `"20.0 m/s"`, and only the number for a field with `@unit("km/h")`, which also works for a `Duration`
- `x between a and b` works for all types that extend `Ordered`, such as `Duration`.
- Comparisons with several values: `age > any(limits)`, and the same with `all`, `none`, `atLeast(2, …)`, `atMost(2, …)` and `exactly(2, …)`
- `value under function { … }` applies a function, then the block, and then goes back with the inverse. `@inverse(other)` says which function that is.
- `using(door) { … }` calls the methods with `@open` and `@close` before and after the block. The closing one can give a `Result` now.
- `jez.tables` with `Dataset.readCsv[Row]`, for files whose columns are only known while the program runs

## 0.4.0

Programs from before may need changes for the first three:

- A `Result` that nothing looks at is an error. Put `?` behind it to pass the error on, or `vl _ =` in front of it to ignore it. This only concerns the files of your own project, not its packages.
- `debug`, `info`, `warn` and `error` of a `Logger` give `Unit`. The first line that can't be written is reported on the error output. `log` still gives the `Result`.
- `Metrics.increment` gives `Unit`, and a wrong name or a negative amount stops the program. `tryIncrement` gives a `Result`.
- If the compiler itself fails, its status is 1 and no longer 0.

## 0.3.0

- The first version to download. [Your first program](https://jezlang.org/docs/start/first-program/) tells how to install it.
- **The language:** records, enums, classes, traits, generics, extensions, `match` that covers every case, `Result` and `?`, optional values, comprehensions, `repeat`, and `weak` fields. Memory is freed without a garbage collector.
- **Numbers:** signed and unsigned ones from 8 bits, `Decimal`, `jez.math` with precise functions and functions for arrays, and `jez.random`
- **Collections:** `Vector`, `Map`, `Set`, sorted ones, `jez.collections` with counters, caches, queues, ranges and prefixes, `jez.graph`, `jez.sketches`, and `Dataset` for tables, also in chunks if they are larger than memory
- **Several threads:** `Future`, `Shared`, `Channel`, parallel collections, `Scope`, `within` and `using`, and cancelling with cleanup. The compiler rejects programs in which two threads could change the same data.
- **Formats:** JSON with paths, schemas and patches, JSONL, CSV, YAML, HOCON and `jez.binary`
- **Web:** `jez.http` with servers, controllers and clients for HTTP/1.1 and HTTP/2, https, WebSockets, files, forms and OpenAPI, and `jez.net` and `jez.stream` below it
- **Databases:** `jez.sql` with queries from code, transactions, migrations, and `jez sql check`
- **Packages:** `postgres`, `mysql`, `sqlite`, `duckdb`, `avro`, `arrow`, `parquet`, `protobuf`, `grpc`, `s3`, `compression`, `kafka`, `pubsub` and `redis`
- **Services:** `@service` and `inject`, which the compiler works out. `jez check --services` shows them.
- **Files, processes and time:** `jez.io`, `jez.process` and `jez.time`
- **Logs and traces:** `jez.logging` and `jez.telemetry`
- **Projects:** `jez new`, packages from folders, Git and an index with `project.lock`, tests with `jez test`, `jez format` and `jez doc`
- **Editors:** a language server, and extensions for VS Code, Zed and IntelliJ IDEA
- **Speed:** chains of steps run as one loop, new data takes the place of old data, and texts are cut without copies. `jez build --report` tells what the compiler could not make faster.
- `jez version`
