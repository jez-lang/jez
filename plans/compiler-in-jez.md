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

## Missing in jez

Each row was tried with a small program on 2027-01-01. "Uses" counts places in the Scala compiler.

### Needed before stage 1

| # | Feature | Today | Proposal |
| --- | --- | --- | --- |
| F1 | Files inside a program | Not possible. The compiler needs its library and the runtime in C. | `@embed("folder") vl files: Map[String, Bytes]`, read while compiling |
| F2 | Messages on the error output, and an exit status | `print` only writes to the output. `main` ends with 0, or with 1 for an `Err`. | `printError(x)`, and `main` may return `Int` |
| F3 | The characters of a text as an array | A `String` has no `toArray` or `toVector`, and `s[i]` counts from the start if the text isn't plain ASCII | `text.toArray` and `text.toVector`. The library has `_charactersOf` already. |
| F4 | More methods of collections | Missing: `collect` (119 uses), `foldRight` (30), `indexWhere` (20), `lastIndexWhere` (11), `collectFirst` (14), `distinctBy` (12), `groupMap` (12), `span`, `splitAt`, `unzip`, `scanLeft`, `sliding`. A lambda for `flatMap` can't return a `T+`. | Add them, and let `flatMap` take a `T+`. In `for`, a pattern that doesn't always fit should leave out the rest, as in `for (E.N(v) : xs)`. Today it is an error. |
| F5 | Shared fields of an enum without repeating them | `enum Expr(span: Span)` makes each case say `case Number(value: Long, at: Span) extends Expr(at)`. The trees of the compiler have well over 100 cases. | A case without `extends` gets the shared fields as its last ones |

### Needed later

| # | Feature | For | Today |
| --- | --- | --- | --- |
| F6 | SHA-256 | The cache, stage 5 | Only inside TLS, with OpenSSL. Needs code of its own, such as `bytes.sha256` in `jez.binary`. |
| F7 | Permissions of files | Programs from the cache, stage 5 | `File.info()` reads them, and nothing changes them |
| F8 | Files that two programs lock, and sockets without a port | The compiler in the background, stage 6 | `jez.net` only has TCP. Maybe not needed, see the questions. |
| F9 | A terminal that gives single keys | `jez repl`, stage 7 | `input` reads whole lines |

### Helpful, but there are ways around them

| # | Feature | Without it |
| --- | --- | --- |
| F10 | Functions inside functions that change an outer `mt` | An object with a field, or an `MtVector`. This is what gets in the way most: the compiler has 278 `var`s, many of them used like this. It is safe for functions that never leave the one around them. |
| F11 | `lazy vl` in classes (66 uses) | A function and a field of the type `T+` |
| F12 | A message when the stack is full | A program that calls itself 1,000,000 times ends with a bare status 139. 100,000 times work. |
| F13 | `?` inside the lambda of `map` | A loop. Scala's `throw` (about 80 uses) becomes `Result`, or a mistake in the list of problems. |
| F14 | Texts with holes in patterns, as in `case "_llvm_$name"` (4 uses) | `startsWith` and `drop` |

**Already fine:** patterns inside patterns with `@`, `|` and `if`; methods on enums that take functions; objects as keys by their identity; functions that call each other; traits as types; processes, files and folders; regular expressions (`jez.regex`).

**Fast enough:** an enum tree with 2 million nodes is rebuilt 20 times in 0.15 s, 41 MB of text are put together in 0.08 s, and a `Map` with 20,000 names gets one more in 55 µs. A program of 30,600 lines, made to look like a compiler, builds in 12 s, in 2.6 s after a small change, and in 28 s with `--release`.

## Decisions

| Question | Decision | Reason |
| --- | --- | --- |
| Design | The same steps and the same trees as in Scala | Only then can both be compared after each step |
| Definitions that refer to each other | Numbers into tables, such as `DataId`, instead of references | A type knows its methods and they know the type. With counted references, that would never be freed. In Scala, 176 places compare by identity, which become comparisons of numbers. |
| Syntax trees and `core` | Enums that never change | Changes in place come for free where nothing else uses the old tree |
| Mistakes in the source | A list of problems, and a type `Unknown` that causes no more | As today |
| Mistakes in the compiler | The program stops with the place | jez has no exceptions. The editor server runs each request in a process, or keeps the last good answer. |
| LLVM | Text for `clang`, as today | A library of LLVM would be much larger than the compiler |
| How it is built | With the last release, as Go and Rust do | No compiled files in Git. Another system starts from LLVM text that is made elsewhere. |
| Where it lives | `compiler/` in this repository, as a jez project | The tests and the library are here |

## Stages

Each stage ends with its check. All files means the 147 `.jez` files in Git, and the samples in the docs and tests.

| Stage | What | Check |
| --- | --- | --- |
| 0 | F1 to F5, each with tests and docs. `jez dump tokens\|tree\|typed\|core\|llvm file.jez` in the Scala compiler, which prints each step in one fixed form. | The dumps of all files are the same in two runs |
| 1 | Lexer, parser, messages, formatter | Same tokens, trees and messages for all files, and the same result as `jez format`. Also for files with a character left out at random places. |
| 2 | `core`: the tree, its checker, all passes. It reads the dump of `lower`. | Same `core` after each pass |
| 3 | LLVM text | Same text. Programs print the same. **After this, half of the risk is gone:** the new part can already compile what Scala has checked. |
| 4a | Types, definitions, names, imports, inference | Same typed trees for the library alone |
| 4b | Bodies: calls, operators, patterns, traits, lambdas | Same typed trees and messages for the language part of the docs |
| 4c | What only some programs need: JSON, SQL, Datasets, units, services, routes, tensors, each by itself | Same for the docs of each |
| 4d | `lower` | Same `core` for all files |
| 5 | Loading files, packages, projects, `clang`, the cache, and the commands `run`, `build`, `check`, `test`, `format` | All tests with the new compiler. **It compiles itself:** the second and the third build have the same LLVM text. |
| 6 | Debugger, API pages, editors, the compiler in the background if it is still needed | The tests for each, and a week of work with it in VS Code |
| 7 | `jez repl` and the playground | `web/test.mjs` with all samples |
| 8 | A release with both, where `JEZ_COMPILER=scala` takes the old one. One release later, the Scala code goes. | No open problem that only the new one has |

Stages 2 and 3 come before the types because they are small, have a clear input, and hold the code that is hardest to get right. Stages 1 and 2 don't depend on each other.

## Rules while both exist

- A new feature of the language goes into Scala first, and into jez once that part is there. The dumps in CI show what is missing.
- No part gets a better design on the way. Ideas go to [later.md](later.md).
- A difference between both is a bug in one of them, and gets a test before it is fixed.
- After each stage, measure time and memory with the program of 30,600 lines and with `benchmarks/datasets.jez`.

## Goals

| | Scala today | Goal |
| --- | --- | --- |
| `jez check` of one line, without one in the background | 0.31 s, 150 MB | 0.05 s, 50 MB |
| `jez check` of 30,600 lines, without one in the background | 2.6 s, 288 MB | 1 s, 200 MB |
| The same with one in the background | 1.1 s | Not needed |
| Size of the download without `clang` | Java and the jars | Under 15 MB |

## Risks

| Risk | What to do |
| --- | --- |
| The types are 40% of the work, and nothing runs until they are done | Stages 1 to 3 are useful before that. 4a to 4d each have their own check. |
| Checking the library takes most of a short run | Keep the checked library as data inside the program (F1). The format of the dump can be that. |
| A bug of the compiler hides itself, because it compiles itself | CI also builds it with the last release and compares |
| The playground needs the compiler in the browser | jez has no target for that besides the JavaScript of the playground. The Scala version stays for it until the compiler, translated to that JavaScript, is fast enough. This may be the last thing that needs Scala. |
| Windows | The same tests there from stage 5 on, not at the end |

## To decide before stage 0

1. **F5 and F10 change the language.** F5 saves the most writing, F10 the most detours. Both are recommended.
2. **Is the compiler in the background still needed?** If a cold start takes 0.05 s, F8 and about 330 lines go away. Measure after stage 5.
3. **Who reads it?** If others should work on it, `compiler/` needs a guide of its own after stage 3.
