# Plan: the base of the language

What is worth taking from the research roadmap for the compiler, the memory layout and the basic types. Also the new name `Bool`, and smaller types of numbers. Stages 1 to 3 are built, the rest isn't.

All numbers are from an M4 Pro on 2026-12-25, for release builds, unless it says otherwise. The best of 5 or 7 runs counts.

## What to do, in this order

| Stage | What | Why | Size |
| --- | --- | --- | --- |
| 1 | Keep the compiled runtime | Each build compiles the same 15,000 lines of C again, which takes 1.9 s. "Hello" takes 2.6 s now, and would take about 0.7 s. | Small |
| 2 | `Boolean` becomes `Bool` | Shorter, and every later program makes it more expensive | Small |
| 3 | Smaller layouts | Saves memory in every program, without new types | Medium |
| 4 | Unsigned and small types | Exact types for bytes, colors, ports, sizes and formats of files | Medium |
| 5 | Faster sorting | 3 to 4 times for numbers, and more for texts | Medium |
| 6 | Chains of `map` and `filter` as one loop | A chain is 17 times slower than the loop that it stands for | Large |
| 7 | Use the memory of a value again in place | Inserting into trees gets 1.1 to 2 times as fast | Medium |

Stages 1 and 2 don't depend on anything. Stage 3 should come before 4, so that small types are stored tightly from the start.

## Stage 1: Keep the compiled runtime

Built on 2026-12-25, in `ObjectCache.scala` and `Clang.scala`. The C code of jez is compiled once and kept in the user's cache folder. That includes the runtime, CORE-MATH and the time zones.

- **Names** are hashes of the C code, the options, the versions of clang and the system, and the variables that change what clang does.
- **Safe for builds at the same time:** a file is written under another name and then renamed. A checksum finds damaged files. If the folder can't be used, jez compiles as before.
- **Size:** a file that nothing used for a month is removed. All test suites that ran need 12 MB.
- **Programs stay the same,** byte for byte.

| What | Before | After |
| --- | --- | --- |
| A small program, `jez build` | 3.1 s | 0.77 s |
| `CollectionSuite` | 168 s | 27 s |
| `SequenceSuite` | 105 s | 12 s |
| `GraphSuite` | 121 s | 18 s |
| `TimeSuite` | 172 s | 21 s |
| `ThreadSuite` | 77 s | 22 s |

Next step if it isn't enough: development builds with less optimization. For a program with Avro and JSON, clang takes 1.8 s with `-O2` for the program's own part and 0.2 s with `-O0`. Its code would run much slower, so this needs a measurement first.

## Stage 2: Bool

Built on 2026-12-25. `Boolean` is now called `Bool`, in the compiler, library, tests and docs.

- **The old name:** an error that says "there is no type 'Boolean', but 'Bool' for true and false". There is no second name for the same type.
- **`jez.random`:** `boolean()` is now `bool()`, because its methods have the names of the types that they give.
- **Files stay the same**, except for one thing: the name of a generic type in an Avro schema, such as `Box_Boolean`, is now `Box_Bool`. The names in the formats themselves, such as `boolean` in JSON Schema and Avro, belong to those formats.

## Stage 3: Smaller layouts

Built on 2026-12-25, in `Layouts` in `Emitter.scala`. Bytes for each element of an array, which `LayoutSuite` checks, also against LLVM:

| Element | Before | Now | How |
| --- | --- | --- | --- |
| `String+`, and each optional object or array, also `String++` | 16 | 8 | An address that never occurs stands for `None` |
| Enum without fields | 4 | 1 | The number of the case takes a byte, or two for more than 256 cases |
| Optional enum without fields | 8 | 1 | A number that no case has stands for `None` |
| `Bool+` | 8 | 2 | The number of the case takes a byte |
| Record of an enum and a `Byte` | 8 | 2 | The same |
| Record of `Bool`, `Long`, `Bool`, `Long` | 32 | 24 | Large fields first, only in memory |

- **More general than planned:** any data with one case that has fields can do without a number, if one of the fields has unused values. An example is an enum with `Empty` and `Full(name: String, size: Int)`.
- **No extra work for counting:** it already skipped odd addresses, which stand for cases without fields. `None` is one of these now.
- **The number of the case takes 4 bytes if they would be a gap otherwise,** as in `Int+`. One byte made the benchmark `results` 5% slower, and this doesn't.
- `Int+` stays at 8 bytes, because every value of an `Int` is in use.
- C code never looks into such data, so nothing changed there.

**Measured:** arrays with 10 million enums, optional strings and mixed records take 372 MB together instead of 642 MB. Of 31 benchmarks, none is more than 3% slower.

## Stage 4: Unsigned and small types

jez has `Byte` and `Short` with a sign, and `Int`, `Long`, `Float`, `Double`. Rust also has unsigned ones, 128 bits, and sizes that depend on the machine.

**When they help:** in large arrays, records, columns of a `Dataset`, and formats of files. More values fit in the cache, and the processor works on more of them at once. A single variable isn't faster as a `Byte` than as an `Int`.

Decided on 2026-12-25: `Byte` has no sign, the signed one is `SByte`, and the others are called `UShort` and `UInt`.

| Type | Values | Plan |
| --- | --- | --- |
| `Byte` | 0 to 255 | **Yes, this is what `Byte` means from now on** |
| `SByte` | -128 to 127 | Yes, under this name. Needed for quantized models and some formats. |
| `UShort` | 0 to 65,535 | Yes: ports, sensors, audio, tables of indexes |
| `UInt` | 0 to 4,294,967,295 | Yes: checksums, IDs, colors, sizes in files |
| `ULong` | up to 2^64 - 1 | Later. It needs arithmetic of its own, and `Long` is nearly always enough. |
| `Half`, a decimal with 16 bits | about 3 digits | Later, with functions for vectors, when a program has embeddings |
| 128 bits | | No. `Decimal` covers large exact numbers. |
| Size of the machine | | No. jez only runs on systems with 64 bits. |

**`Byte` without a sign.** Go and C# do it like this, and Rust's `u8` is the usual type for bytes. Today, the first byte of an Avro message, `0xC3`, compares as -61. With 0 to 255, `toUnsigned` and `lowByte` are no longer needed. It changes a decision from stage 1 of the formats, and gets harder with every program.

**Rules**

- They only store numbers, like `Byte` and `Short` now. `Byte`, `SByte`, `Short` and `UShort` calculate as `Int`, and `UInt` as `Long`. So nothing wraps around unseen, and there are no surprises with `a - b` below zero.
- Conversions are `toByte`, `toSByte`, `toUShort` and `toUInt`. One that doesn't fit stops a development build and cuts bits in a release build, as now.
- Written numbers fit without a conversion: `vl port: UShort = 8080`. One that is out of range is an error.
- For arithmetic that wraps on purpose, as in hashes, `Int` and `Long` with `>>>` stay the way.

**Work**

- `Types.scala`: one table with bits, sign and the type for calculations, instead of `isSmall` and the lists of types. About 20 places name `Byte` and `Short` today.
- `Emitter.scala`: widening without a sign. The internal tree needs to know the sign only for `Convert`.
- Comparing, printing, hashes, sorting, `match`, ranges of written numbers.
- JSON, YAML, HOCON, CSV, JSON Schema (limits) and Avro (`UInt` as `long`, the others as `int`).
- Go through each use of `Byte` in the library and C for code that relies on the sign.

**Done when** the types work in all these places in both modes, and a loop over an array of `Byte` is as fast as in C.

## Stage 5: Faster sorting

| | jez | Possible, tried in C++ |
| --- | --- | --- |
| 5 million `Int` | 75 ms | 21 ms, sorting by digits |
| 1 million `String` | 170 to 190 ms | 18 to 45 ms, with the first 8 bytes next to each reference |

- **Numbers:** sort by digits (radix sort) from a few thousand elements on, for whole numbers and decimals without an order of their own. It is stable and needs a second array, which the merge sort needs too. The limit has to be measured.
- **Texts:** compare the first 8 bytes as a number, and the whole text only if they are equal. If all texts start the same, leave out the common start.
- `sortBy` with a number or a text as its key gains too, and so does `sorted` of a `Dataset`.
- F5 (ICDE 2026) is about twice as fast as other sorts by digits, but its gains come from instructions of Intel and AMD, and the paper promises no stable order. Two of its ideas are useful here: skip the digits that all keys share, and notice early what is already sorted.
- DuckDB does the same for texts and rows: it turns a key into bytes whose order is that of the key, and compares them as whole numbers.
- Other orders keep the merge sort, which is as fast as `std::stable_sort`.

## Stage 6: Chains as one loop

`xs.filter(…).map(…).map(…).sum` takes 7.3 ms for 5 million numbers, and the loop for the same result 0.43 ms. The chain writes three collections that nobody needs, and the processor can't work on several elements at once.

- The compiler joins steps if only the next one uses the result of the last one, and the functions only calculate. Then nobody can see the other order.
- If a function can stop the program, for example with an index, another element may be the first to stop it. That is allowed, because nothing else happens in between.
- Start with `map`, `filter` and `flatMap`, and with `sum`, `size`, `foreach`, `toVector` and `fold` at the end.
- `xs.lazy` is decided, but not built. If this stage works, few programs need it: only for endless sequences and for stopping early. So try this first.

This is the largest stage. Begin with a prototype for `map`, `filter` and `sum`, and go on only if it reaches half the speed of the loop.

## Stage 7: Use memory again in place

When `insert(tree, key)` takes a node apart and makes a new one of the same size, and nobody else refers to the old one, the new one can take its place. The compiler then neither frees nor creates memory, and only writes the fields that change.

| A million inserts into a tree, in C++ written like the code that jez makes | Now | In place |
| --- | --- | --- |
| Memory that was never used | 96 to 125 ms | 55 ms |
| Memory that an earlier tree left behind | 341 to 383 ms | 234 to 310 ms |

- jez itself takes 101 to 128 ms and 335 to 406 ms for the same, so the model is close.
- The method is "drop-guided reuse" (Lorenzen and Leijen, ICFP 2022). It works after the counting is in the program, so it can follow `Counting.insert`. It needs at most a constant amount of extra memory for each call, which earlier methods didn't guarantee.
- It only helps if a value has one owner. The first paper (Perceus) saw more than a factor of 2 for a red-black tree, and little where much is shared.
- Rebuilding a whole tree gains little: 6 ms on top of 22 ms for creating it.
- Development builds that check memory must still see each value.

**Also found:** the second tree takes 3 times as long as the first one, in jez and in the model, because the free memory is scattered. Handing it out in the order of its addresses could help, and needs a trial.

## The rest of the roadmap

| Topic | Verdict | Reason |
| --- | --- | --- |
| Inferred ownership, borrowing | Built | `Counting.scala` finds out which arguments a function only reads. Values that are used once are never counted. |
| Leaving out checks of indexes | Built | `Loops.scala` checks once in front of a loop |
| Hash tables | Built | 16 entries at a time, 5 million lookups in 17 ms. The new bounds for open addressing (2501.02305) hold without deleting, and the paper has no measurements. |
| Structured concurrency, cancelling, no data races | Built | See [concurrency](concurrency.md) |
| Decimals to text and back, JSON without a tree in between | Built | Schubfach, Eisel and Lemire, code made for each type |
| Regions | No | Spegion is a theory with proofs, without measurements. Dynamic Region Ownership finds races in Python while the program runs, which the compiler of jez already rules out. Regions would add rules to the language, and free lists for each thread already make small objects cheap. |
| Finding circles of objects | Try | `weak` is easy to forget. A development build could name the types that keep each other alive when the program ends. A collector isn't needed for that. The one in Partial Tracing (PLDI 2026) runs next to the program without stopping it, but it is a library for C++ and Rust, and works on a thread of its own. |
| Choosing the layout of arrays (AoS, SoA) | No | `Dataset` stores columns. Reading one of 9 fields took only 1.5 times as long as an array with just this field, measured one after another. |
| Link-time optimization | No | Tried, no difference beyond 5% |
| Instructions of newer processors | Try on x86 | No difference on ARM. On x86, clang only uses SSE2 without an option, but a program for newer processors doesn't run on old ones. |
| Another backend, equality saturation, learned heuristics | No | LLVM does well, and most of the time in a build is C, see stage 1. Mind the Abstraction Gap reports 3.45% on average, for programs of machine learning. |
| Effects and handlers | No | `Result`, `?` and `Future` cover errors and waiting. Effects would change every signature. |
| Range types, dependent types, linear types | No | More to write and harder messages, for checks that mostly go away already |
| Rules for pointers in unsafe code | No | Tree Borrows is for Rust's `unsafe`. jez has nothing like it. |
| Stable SIMD types | Later | `jez.math.vector` covers the common cases. Stage 6 lets the compiler do more on its own. |
| Compiling only what changed | Later | After stage 1, measure where the time goes |
| Fast input and output, io_uring, kqueue | With HTTP | Belongs to that plan |
| Sketches, tensors, spatial indexes | See [later](later.md) | Libraries, not the base |

**About the papers.** Read on 2026-12-25 from copies that the authors or publishers offer: Spegion, open addressing, Dynamic Region Ownership, Partial Tracing, Tree Borrows, F5, Perceus and Frame Limited Reuse, each for its results and limits and not every proof. Of Mind the Abstraction Gap, only the summary. No open copy of Adaptive Sorting for Large Keys (BTW 2025) was found.
