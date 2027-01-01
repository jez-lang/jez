# Later

What is still open from finished plans and reviews, whose results are in the [changelog](../CHANGELOG.md). Nothing here is decided or scheduled. The names such as P07 are those of the first proposals for the library.

## 1. Editing and versions

| Proposal | Note |
| --- | --- |
| P07 History, with undo and redo | Small. With a `SortedMap` inside, old versions are cheap; with a large `Map`, each kept version costs a full copy. |
| P05 Diff and Patch | Start with maps. Wait for a program that needs it. |
| P06 Three-way merge | Only after P05 |
| P09 Rope, as `jez.text.Rope` | For editors. Can reuse the B-tree idea from `SortedMap`. |

## 2. Numbers and space

| Proposal | Note |
| --- | --- |
| D03 NDArray, as `jez.math.tensor` | A large project. `jez.math.vector` is the base. Decide first whether jez should compete here. |
| D04 SparseMatrix | Only after D03 |
| D05 SpatialIndex | Points first, with a k-d tree |
| D06 VectorIndex | Exact search is a loop over `dot`. Only an approximate index would need a library. |

## 3. Waiting for a real use

| Proposal | What would bring it back |
| --- | --- |
| C17 SlotMap | A game or simulation in which objects refer to each other in circles, where `weak` fields get in the way |
| D01 MultiIndex | A program that keeps three or more maps over the same records in step |
| G06 Tree | Building a tree from rows with parent IDs. An enum or a record that contains itself already covers the rest. |
| X03 Incremental computation graph | A user interface library for jez |
| Sketches in files | A program that joins sketches from several runs |
| Groups of a `Dataset` that are larger than memory | They would need temporary files |
| `Future.first`, retries, and a limit on the tasks of a `Scope` | `mapParallel` of streams has such a limit |
| bzip2 and xz in Avro, and sorting by the `order` of a schema | A file that needs them |

## 4. Compiler and tools

- **The compiler in the background on Windows:** there it would keep the files of jez open, so that an update can't replace them. It needs a way to end it first.
- **Programs behind a wrapper on Windows:** jez kills only the program that it has started. `sh.exe` in the folder `bin` of Git and the shims of Scoop start the real one as another program, which then goes on. A job of its own for each program could end both.
- **Compiling only what changed:** development builds do it for the machine code of large programs, so `benchmarks/datasets.jez` takes 0.5 seconds after a change with the compiler in the background. Half of that is `clang` for the changed parts. Of the rest, `Counting` takes the most, with 70 ms. `jez.PhaseBench` measures each step.
- **More for debuggers:** the extensions for editors could start one with a click, and gdb could show values of texts, collections and enums as lldb does. The live tests in `DebugSuite` only run where lldb may start programs, so not on a Mac without the mode for developers.
- **More for repeatable tests:** a network between simulated tasks that loses and delays messages, random values of quantities and of types with rules of their own, and a list of the switches between tasks when a test fails.
- **x86-64:** compare the levels of optimization, LLVM 23, and newer instructions. All of this was only measured on ARM.
- **A playground on the website:** it needs no REPL, only a way to run programs without `clang`. A trial with Scala.js took the compiler up to Core into the browser's language: about 750 KB compressed with the library, 0.14 seconds for the first program in Node and usually less than 0.03 for the next ones, and the same Core as on the JVM for the samples of the documentation. What is missing is an interpreter for Core, other versions of the C functions (the samples refer to about 320), and the page. A REPL could use the same interpreter.
- **Counting references in programs with threads:** such programs are up to 16% slower in loops with many small objects, and 0% to 5% in most others. The check for shared data takes only a small part of that, so a proof that data stays with one worker isn't worth its risk. Most of the rest is finding the memory of the worker. A register of its own for that, as Go has, would make `benchmarks/trees.jez` 8% faster but hardly any other.

## 5. Library

- **A shared description of records and enums** for all formats, and a supported interface for packages with C from others.
- **One form of a query** for both checking and running it.
- **Spreading connections over the processor cores:** a connection of `jez.http` stays with the worker that took it first. In `benchmarks/web` with 512 connections, one worker did most of the work in some runs, which is likely why the slowest answers take several times as long as most. Moving work that wakes up, or giving new connections to the worker with the fewest, could help. Measure it with routes that calculate more, too.
- **Unicode:** normal forms, and steps through what a reader sees as one character.

## 6. Windows

jez for Windows works, with an installer, Scoop, threads, the network and packages. `clang` with MinGW-w64 compiles, because the one of Visual Studio lacks most functions that the runtime uses. The branch `windows` runs the tests too, for trying something. On a Mac, llvm-mingw and `-Dos.name=Windows` make programs for Windows.

- **ARM.** Its rules for calls and its `jez_switch` are separate work.
- **The console.** What somebody types comes from `ReadConsoleW`. No test covers that, so it needs a look by hand.
- **IntelliJ and Zed.** Only the extension for VS Code has been tried on Windows.
- **`kafka`.** It compiles, and says when librdkafka is missing. Nothing has tested it with the library and a broker.
- **https.** OpenSSL 3 is usually missing, so jez takes the one of Git for Windows too. SChannel would need no installation, but is a second implementation of `tls.c`. Decide this with what users say.
- **Many connections.** All sockets of a worker are watched through one handle of the driver. [wepoll](https://github.com/piscisaureus/wepoll) uses one for 32 sockets each. Measure whether that is faster with thousands of them.
- **An open file.** `MoveFileExW` can't replace a file that another program has open, which works on Linux. `FILE_RENAME_FLAG_POSIX_SEMANTICS` could do it.
- **A signature.** Without one, Windows warns about the installer, and **Run anyway** starts it. A certificate belongs to a person or a company, and costs money each year.
- **`winget`.** Each new version needs a pull request at [winget-pkgs](https://github.com/microsoft/winget-pkgs).
