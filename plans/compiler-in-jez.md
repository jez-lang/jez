# A compiler for jez, written in jez

A plan for later. Nothing here has started. The Scala compiler stays the one that users get until the last stage, and it checks each part of the new one until then.

## Why, and what it costs

| Gain | Detail |
| --- | --- |
| No Java | One program of a few MB instead of jars and Java. `clang` is still needed. |
| A faster start | `jez check` of one line takes 0.31 s without the compiler in the background, and 150 MB. Nearly all of that is Java starting and reading the library. |
| A real test for jez | The largest program in jez so far. What gets in its way also gets in the way of others. |
| One language to know | Whoever knows jez can work on its compiler. |

The price is about 32,000 lines to write again, and every new feature is built twice while both exist. So the stages are short, each one is useful by itself, and it can stop after any of them.

## What there is to move

| Part | Lines | What it does |
| --- | --- | --- |
| `syntax` | 3,200 | Lexer, parser, formatter, messages with their place |
| `typed` | 12,700 | Types, inference, traits, JSON, SQL, Datasets, annotations |
| `lower` | 4,000 | From typed trees to the small language in `core` |
| `core` | 3,900 | Counting references, views, memory used again, loops, and the checker of all that |
| `llvm` | 2,900 | LLVM text, calls of `clang`, the cache |
| The top folder | 2,700 | Commands, projects, packages, tests, debugger, the compiler in the background |
| `lsp`, `repl`, `doc` | 2,600 | Editors, `jez repl`, pages of the API |
| `web` | 950 | JavaScript for the playground |

The library (jez) and the runtime (C) stay as they are. So do the 30,500 lines of tests: most of them only look at what programs print, so they can run with either compiler.

## Nothing is missing for the start

The [review of 2027-01-02](review-2027-01-02.md) went through the 14 features that this plan wanted first. None of them has to come before the lexer and the parser, and **jez needs no new syntax for the compiler**. A small program with the same shapes as a compiler runs today: a file, its characters, a class that moves through them, and a tree. Measured with a release build on an Apple M4 Pro:

| | Time |
| --- | --- |
| 9.6 million characters of a text into an `MtVector[Char]`, and from that a `Vector` | 20 ms |
| Building and reading a tree with 2 million nodes, each case with its place as a field | 10 ms |
| The same with `record Expr(span: Span, kind: Kind)` around an enum | 10 ms |

### Useful for all programs

These are worth having without the compiler. They come when there is time for them, and no stage waits for them.

| # | Feature | Why | Until then |
| --- | --- | --- | --- |
| F2 | `printError(x)`, and an exit status that the program chooses | Each tool for the command line needs both | `main` returns an `Err`, which goes to the error output and ends with 1. Needed before the commands in stage 5. |
| F4 | `collectFirst`, `indexWhere`, `lastIndexWhere`, `distinctBy`, `span`, `splitAt`, `unzip`, `scanLeft` and `sliding` for collections | Common in other languages. They are only library code. | Loops |
| F3 | `text.toVector` | Shorter than a loop, but not faster | `for (c : text) chars.add(c)` |
| F6 | SHA-256 for any bytes, such as `bytes.sha256` in `jez.binary` | Checksums of files, and signatures of requests | The cache in stage 5 needs it. `sql/rows.c` has one for texts, which changes the ends of lines first, so it isn't the same. |

### Only in a later stage

| # | Feature | When |
| --- | --- | --- |
| F1 | Files inside a program | For a release as one file. Until then the library and the runtime are a folder next to the program, with a list of its files and its version. |
| F7 | Permissions of files | Stage 5, for programs from the cache. `clang` makes its own programs executable, so the cache can begin with objects only. |
| F8 | Files that two programs lock, and sockets without a port | Only if stage 5 shows that a compiler in the background is still needed. Builds at the same time already work by moving finished files into place. |
| F9 | A terminal that gives single keys | Stage 7, for `jez repl` |

### Dropped

| # | Feature | What to write instead |
| --- | --- | --- |
| F4 | A `flatMap` that takes a `T+`, and patterns in `for` that leave out what doesn't fit | A loop with `match`. An error for such a pattern is safer, because nothing disappears without a word. |
| F5 | Shared fields of an enum without repeating them | `record Expr(span: Span, kind: Kind)`. It costs no time, as measured above, and each place has one `span`. |
| F10 | Functions inside functions that change an outer `mt` | A class for what changes, such as `Reader`, `Scope` or `Builder`, and a new object for each run. That also shows what a step changes. |
| F11 | `lazy vl` in classes | For definitions that need each other, an enum with the states not started, running, done and failed. Only that finds a circle, which a `lazy vl` wouldn't. |
| F12 | A message when the stack is full | A limit for nested code, with a normal message, and loops instead of calls where there is no limit. See the decisions. |
| F13 | `?` inside the lambda of `map` | A loop with `?` |
| F14 | Texts with holes in patterns | `startsWith` and `drop`, in 4 places |

If one of them gets in the way again and again in `compiler/`, the places there are the reason to look at it once more, and not the count in the Scala code.

**Already fine:** patterns inside patterns with `@`, `|` and `if`; methods on enums that take functions; objects as keys by their identity; functions that call each other; traits as types; processes, files and folders; regular expressions (`jez.regex`).

**Fast enough:** an enum tree with 2 million nodes is rebuilt 20 times in 0.15 s, 41 MB of text are put together in 0.08 s, and a `Map` with 20,000 names gets one more in 55 µs. A program of 30,600 lines, made to look like a compiler, builds in 12 s, in 2.6 s after a small change, and in 28 s with `--release`.

## Decisions

| Question | Decision | Reason |
| --- | --- | --- |
| Places in the source | Offsets count UTF-16 units, as in Scala, with one between two files. `end` is exclusive, and lines and columns start at 1. One function converts them. | `a😀ż` has 3 characters in jez, 4 units in Scala and 7 bytes in the file. Without one rule, no message after an emoji is the same. |
| Nested code | At most 1,000 levels, with a message. What can be longer, such as `a + b + …`, lists and graphs of types, uses loops. Scala gets the same limit in stage 0. | Scala asks for a stack of 512 MB, and a full stack ends a program in jez without a message |
| Design | The same steps and the same trees as in Scala | Only then can both be compared after each step |
| Definitions that refer to each other | Numbers into tables, such as `DataId`, instead of references | A type knows its methods and they know the type. With counted references, that would never be freed. In Scala, 176 places compare by identity, which become comparisons of numbers. |
| Syntax trees and `core` | Enums and records that never change. Compare this with nodes in one array before stage 2, also how long it takes to free a deep tree. | Changes in place come for free where nothing else uses the old tree |
| Mistakes in the source | A list of problems, and a type `Unknown` that causes no more | As today |
| Mistakes in the compiler | The program stops with the place | jez has no exceptions. The editor server runs each request in a process, or keeps the last good answer. |
| LLVM | Text for `clang`, as today | A library of LLVM would be much larger than the compiler |
| How it is built | With the last release, as Go and Rust do | No compiled files in Git. Another system starts from LLVM text that is made elsewhere. |
| Where it lives | `compiler/` in this repository, as a jez project | The tests and the library are here |

## Stages

Each stage ends with its check. All files means every `.jez` file in Git (162 on 2027-01-02) and the samples in the docs and tests. A script makes the list, and says for each one whether it is a program, a part of a project or of the library, or has a mistake on purpose.

| Stage | What | Check |
| --- | --- | --- |
| 0 | What both compilers are compared with, see below. No changes of the language. | The output for all files is the same in two runs, and in another folder |
| 1 | Lexer, parser, messages, formatter | Same tokens, trees and messages for all files, and the same result as `jez format`. Also for files with a character left out at random places, for deeply nested ones, and for emoji, tabs and lines of Windows. The lexer runs in a browser too, with its size and time measured. |
| 2 | `core`: the tree, its checker, all passes. It reads the output of `lower`. | Same `core` after each pass, with each pass left out once, in both kinds of build, and with wrong trees that the checker has to find |
| 3 | LLVM text | Same text. Programs print the same. **After this, half of the risk is gone:** the new part can already compile what Scala has checked. |
| 4a | Types, definitions, names, imports, inference | Same typed trees for the library alone |
| 4b | Bodies: calls, operators, patterns, traits, lambdas | Same typed trees and messages for the language part of the docs |
| 4c | What only some programs need: JSON, SQL, Datasets, units, services, routes, tensors, each by itself | Same for the docs of each |
| 4d | `lower` | Same `core` for all files |
| 5 | Loading files, packages, projects, `clang`, the cache, and the commands `run`, `build`, `check`, `test`, `format` | All tests with the new compiler. **It compiles itself:** the second and the third build have the same LLVM text, also from an empty cache and in another folder. |
| 6 | Debugger, API pages, editors, the compiler in the background if it is still needed | The tests for each, and a week of work with it in VS Code |
| 7 | `jez repl` and the playground | `web/test.mjs` with all samples |
| 8 | A release with both, where `JEZ_COMPILER=scala` takes the old one. One release later, the Scala code goes. | No open problem that only the new one has |

### Stage 0

- **`jez dump tokens|tree|typed|lowered|core|llvm file.jez`** in the Scala compiler. `lowered` is what stage 2 reads, before any pass, and `core` can show the tree after each pass. It is a format for programs, with a version: the files, the options, a number for each definition, exact numbers, who owns what, and the C code that it needs. What is read and written again has to be the same, and the checker has to accept it.
- **Tests that any compiler can run.** Most suites call `Compiler` in Scala. Their programs become files with the options, the input, and what has to come out: output, errors and status apart, and the whole message with its line and not only the first line. Both a compiler in the same process and a command can then run them. Tests of single passes stay in Scala.
- **Expected results are written down,** and not only compared between the two. Otherwise a bug that both have would pass.

Stages 2 and 3 come before the types because they are small, have a clear input, and hold the code that is hardest to get right. Stages 1 and 2 don't depend on each other.

## Rules while both exist

- A new feature of the language goes into Scala first, and into jez once that part is there. The dumps in CI show what is missing.
- No part gets a better design on the way. Ideas go to [later.md](later.md).
- A difference between both is a bug in one of them, and gets a test before it is fixed.
- `compiler/` only uses what the last release can compile, and has a short guide for whoever works on it from the first day.
- After each stage, measure time and memory with the program of 30,600 lines and with `benchmarks/datasets.jez`.

## Goals

| | Scala today | Goal |
| --- | --- | --- |
| `jez check` of one line, without one in the background | 0.31 s, 150 MB | 0.05 s, 50 MB |
| `jez check` of 30,600 lines, without one in the background | 2.6 s, 288 MB | 1 s, 200 MB |
| The same with one in the background | 1.1 s | Not needed |
| Size of the download without `clang` | Java and the jars | Under 15 MB |

The review measured 0.44 s and 159 MB for the first row on the same kind of computer, with a compiler of its own build. So measure the left column again right before comparing.

A faster compiler helps `jez check` most. In a build after a small change, `clang` and the linker already take about 70% of the time.

## Risks

| Risk | What to do |
| --- | --- |
| The types are 40% of the work, and nothing runs until they are done | Stages 1 to 3 are useful before that. 4a to 4d each have their own check. |
| Checking the library takes most of a short run | Keep the checked library as data next to the program. Its format must not be that of the dump, which changes with each pass. |
| A bug of the compiler hides itself, because it compiles itself | CI also builds it with the last release and compares |
| The playground needs the compiler in the browser | jez has no target for that besides the JavaScript of the playground. The Scala version stays for it until the compiler, translated to that JavaScript, is fast enough. The lexer shows early whether that can work. This may be the last thing that needs Scala. |
| Windows | The same tests there from stage 5 on, not at the end |

## Open questions

1. **Is the compiler in the background still needed?** If a cold start takes 0.05 s, F8 and about 330 lines go away. Measure after stage 5.
2. **When may the Scala code go?** Not before the editors, the debugger, the pages of the API, `jez repl` and the playground work without it, and every system has a way to build the first compiler.
