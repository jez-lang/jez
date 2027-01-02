# Later

What is still open from finished plans and reviews, whose results are in the [changelog](../CHANGELOG.md). Nothing here is decided or scheduled. The names such as P07 are those of the first proposals for the library.

## 1. Editing and versions

| Proposal | Note |
| --- | --- |
| P05 Diff and Patch | Start with maps. Wait for a program that needs it. |
| P06 Three-way merge | Only after P05 |

## 2. Numbers and space

| Proposal | Note |
| --- | --- |
| D04 SparseMatrix | `jez.math.tensor` is there now |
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

- **A compiler written in jez:** [the plan](compiler-in-jez.md), with what jez needs before that.
- **From the [review of 2027-01-02](review-2027-01-02.md),** each as an experiment that only stays if it measurably helps:
  - `Counting` takes two thirds of the time of all steps in `core`, and as much of their memory. First count what it does with one wide and one recursive program (P1).
  - `vl a = xs.map(…)` with one `a[i]` and one `a.sum` makes the vector, although reading it twice from `xs` takes less than half the time (P2).
  - `parallel` with cheap work on few cores: a better guess of the remaining time, and fewer than eight workers. Four were as fast as eight in `benchmarks/datasets.jez` (P3).
  - Up to 64 unused stacks for each worker stay. Measure the memory after many connections at once (P3).
- **The structure of the compiler (A1 to A3):** smaller parts of `Bodies` and `Lowering`, one description of all steps, a table of the methods that `Lowering` knows by name that a test compares with the library, and a life time for everything that the compiler in the background keeps. Stage 0 of the compiler in jez needs the second one.
- **The compiler in the background on Windows:** there it would keep the files of jez open, so that an update can't replace them. It needs a way to end it first.
- **Programs behind a wrapper on Windows:** jez kills only the program that it has started. `sh.exe` in the folder `bin` of Git and the shims of Scoop start the real one as another program, which then goes on. A job of its own for each program could end both.
- **Compiling only what changed:** development builds do it for the machine code of large programs, so `benchmarks/datasets.jez` takes 0.35 seconds after a change with the compiler in the background. 0.1 of them are `clang` for the changed part, 0.04 the linker, 0.07 the start of the command, and the rest the compiler. All of its steps still go through the whole program, and could keep the results for functions that are the same. `jez.PhaseBench` measures each step.
- **More for debuggers:** gdb could show values of texts, collections and enums as lldb does. The live tests in `DebugSuite` only run where lldb may start programs, so not on a Mac without the mode for developers.
- **More for repeatable tests:** a network between simulated tasks that loses and delays messages, random values of quantities and of types with rules of their own, and a list of the switches between tasks when a test fails.
- **x86-64:** compare the levels of optimization, LLVM 23, and newer instructions. All of this was only measured on ARM. `benchmarks/levels.py` does it, and the workflow "Levels" runs that on GitHub.
- **Counting references in programs with threads:** such programs are up to 9% slower in loops with many small objects, and 0% to 5% in most others. Other kinds of atomic access, and calls that save the registers, brought nothing. Most of the rest is finding the memory of the worker. A register of its own for that, as Go has, would make `benchmarks/trees.jez` 8% faster but hardly any other.

## 5. Library

- **A supported interface for packages with C from others.** `packages/interface-2.txt` lists what those of jez use, and may still change.
- **One form of a query** for both checking and running it.
- **Moving work that wakes up to another core:** new connections of `jez.http` go to the worker with the fewest, but a `Future` that has waited goes on where it was. With many requests, connections also change their worker between two answers if one has clearly more of them than another. But that only counts connections, not how much work each of them brings.

## 6. Windows

jez for Windows works, with an installer, Scoop, threads, the network and packages. `clang` with MinGW-w64 compiles, because the one of Visual Studio lacks most functions that the runtime uses. The branch `windows` runs the tests too, for trying something. On a Mac, llvm-mingw and `-Dos.name=Windows` make programs for Windows.

- **ARM.** Its rules for calls and its `jez_switch` are separate work.
- **The console.** `tools/windows-repl.c` types into `jez repl` in a console of Windows. `input` in a program has no such test, so it needs a look by hand.
- **IntelliJ and Zed.** Only the extension for VS Code has been tried on Windows.
- **`kafka`.** It compiles, and says when librdkafka is missing. Nothing has tested it with the library and a broker.
- **https.** OpenSSL 3 is usually missing, so jez takes the one of Git for Windows too. SChannel would need no installation, but is a second implementation of `tls.c`. Decide this with what users say.
- **Many connections.** All sockets of a worker are watched through one handle of the driver. [wepoll](https://github.com/piscisaureus/wepoll) uses one for 32 sockets each. Measure whether that is faster with thousands of them.
- **An open file.** `MoveFileExW` can't replace a file that another program has open, which works on Linux. `FILE_RENAME_FLAG_POSIX_SEMANTICS` could do it.
- **A signature.** Without one, Windows warns about the installer, and **Run anyway** starts it. A certificate belongs to a person or a company, and costs money each year.
- **`winget`.** Each new version needs a pull request at [winget-pkgs](https://github.com/microsoft/winget-pkgs).
