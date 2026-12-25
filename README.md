# jez

A programming language. Work in progress.

## Status

The compiler, written in Scala 3, turns a small part of jez into native executables: numbers, `Decimal`, `Bool`, characters, strings, arrays, ranges, `List`, `Vector`, `Map`, `Set` and their `Mt` versions, `Dataset`, tuples, optional values, `Result`, `?`, functions, function values, records, enums, classes, traits, `match`, generics, blocks, `vl` and `mt`, `if`, `while`, `for`, `print` and `printch`, values outside functions, imports from other files, `File`, `jez.json`, `jez.yaml`, `jez.hocon`, `jez.avro`, `jez.math`, `jez.collections` and `jez.graph`. The parser reads the whole decided syntax, and everything that can't run yet is reported as "can't be compiled yet".

A source file goes through these steps, joined together in `src/main/scala/jez/Compiler.scala`:

- `Loader.scala`: finds the other files that the program uses
- `jez/syntax`: the lexer and the parser, which build the syntax tree
- `jez/typed`: looks up names, checks types and finds missing cases
- `jez/lower`: turns jez's rules, such as those for overflow, into machine operations, and makes a copy of generic code for each type
- `jez/core`: the internal program tree, a check that it is well formed, loops without needless index checks, functions that `?` can end, and reference counting
- `jez/llvm`: LLVM text output and the call to `clang`

`src/main/resources/jez` holds the library. `library.jez` has the collections and their methods, written in jez itself. Packages that programs import have files of their own, such as `io.jez` for `jez.io`, and `packages.txt` lists them. A package can have several files. `core-math` has functions such as `sin` from [CORE-MATH](https://core-math.gitlabpages.inria.fr/), and `vector.c` those that go through a whole array with SIMD instructions. A program gets only those that it uses, and on x86-64 some of them twice, for processors with and without FMA. Both give the same results. The compiler reads only the packages that a program imports, and it checks and compiles only the functions that the program uses. Each function gets a copy for each lambda that it is called with, so `xs.map(_ + 1)` is as fast as a loop. The other C files are linked into every program. They print and read numbers, take JSON apart, hand out memory, work with text and stop the program on an error.

Records and enum values are stored in place if they are small. Large ones, and types that contain themselves, live on the heap. An optional reference takes no more memory than a reference, and the fields of a record are ordered by size in memory, so that there are no gaps. The program counts the references to them and frees them as soon as nothing uses them. Objects of a class, arrays and strings always live there. Objects that refer to each other in a circle are only freed if one of the fields on the way around is `weak`.

A variable keeps its object until the end of its block if a `weak` field could refer to it. Other data is freed after its last use, which no program can notice.

The compiler sees the whole program, so it knows every type behind a trait and every function behind a function type. A call through either one is a choice between direct calls, not a call to an address that is looked up.

`src/main/scala/jez/llvm/Threads.scala` prepares programs for several threads, and `src/main/resources/jez/futures.c` runs their `Future`s. Only programs that use a `Future`, `parallel` or a `Dataset` get this, or all of them with `JEZ_THREADS=several`. `JEZ_WORKERS=2` lets a program use two threads instead of one for each core. Each thread then hands out memory from its own lists. Data that several threads can use has a reference count below 0, and only that is counted with atomic operations. The tests should pass with and without it.

Values outside functions are worked out before `main` starts. The compiler finds out which ones each value can read, also through function values and traits, and puts those first. The program holds them until it ends.

To count less, functions only borrow what they just read, and data that nothing else refers to is taken apart without counting. Small objects come from jez's own lists of free memory, which are reused but not given back to the system before the program ends.

A `Vector` keeps its elements next to each other. `append` and `updated` change it in place if nothing else uses the old version, and copy it otherwise. Maps and sets work the same way. They keep their entries next to each other too, and a table of hashes tells where each one is. That table compares a part of the hash for 16 entries at once. Strings are hashed with [rapidhash](https://github.com/Nicoshev/rapidhash).

A `Dataset` stores each field of its records in an array of its own. The steps of a chain are joined into loops that take 1,024 rows at a time and read only the columns they use.

An index outside an array always stops the program, in release builds too. Loops over a range test their indexes once, before they start, where the compiler can see that this is enough.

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
jez tree fib.jez              # print the syntax tree
```

Without installing it, `sbt "run run fib.jez"` does the same as `jez run fib.jez`.

Without `--release`, a whole number that gets too big stops the program. With it, the number wraps around.

## Documentation

The documentation is at https://jez-lang.github.io/jez/. The pages in `docs` describe the whole decided language and mark what doesn't run yet. [docs/README.md](docs/README.md) explains how to build the site and how its samples are tested.

## Speed

`benchmarks` has the same programs in jez and Java. `python3 benchmarks/run.py` compares them. Java is timed after it has warmed up, and jez from the start of the program. `python3 benchmarks/math/run.py` compares ways to calculate the functions of `jez.math`, and `benchmarks/math/results.csv` has the numbers behind the current choice.

## License

Copyright 2026 Milosz Szymczak and the contributors to jez.

This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy of the MPL was not distributed with this file, You can obtain one at https://mozilla.org/MPL/2.0/. This applies to all files in this repository, except the [code of others](THIRD-PARTY.md).

In short: anyone may use and change jez, also in companies. Whoever distributes jez with changed files has to share the source code of those files under the same license. Programs written in jez belong to their authors, who choose their license, as the [runtime exception](RUNTIME-EXCEPTION.md) says.

The license doesn't cover the name. Please give a changed version that you distribute another name than jez. [CONTRIBUTING.md](CONTRIBUTING.md) explains how to take part.
