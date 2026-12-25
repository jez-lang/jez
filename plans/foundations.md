# Plan: the base of the language

What is worth taking from the research roadmap for the compiler, the memory layout and the basic types. Also the new name `Bool`, and smaller types of numbers. All seven stages are built.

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

Built on 2026-12-25. `Type.Whole` in `Types.scala` is the one table with bits and sign. The type for calculations follows from them.

| Type | Values | Calculates as |
| --- | --- | --- |
| `Byte` | 0 to 255, no longer -128 to 127 | `Int` |
| `SByte` | -128 to 127 | `Int` |
| `Short` | -32,768 to 32,767 | `Int` |
| `UShort` | 0 to 65,535 | `Int` |
| `UInt` | 0 to 4,294,967,295 | `Long` |

**When they help:** in large arrays, records, columns of a `Dataset`, and formats of files. More values fit in the cache, and the processor works on more of them at once. A single variable isn't faster as a `Byte` than as an `Int`.

- They only store numbers, so nothing wraps around unseen, and there are no surprises with `a - b` below zero.
- A conversion that doesn't fit stops a development build and cuts bits in a release build. The check compares both numbers as a `Long`.
- The internal tree knows the sign only in `Convert`. Before `<`, printing, hashes and sorting, a number without a sign is widened. LLVM removes that again where it can.
- Functions in C that read numbers get the bits, and a number below 0 stands for a type without a sign: -8 for `Byte`.
- JSON, YAML, HOCON, CSV and JSON Schema know the limits. In Avro, `UInt` is a `long` and the others are an `int`.
- `toUnsigned` and `lowByte` are gone. `(n & 255).toByte` keeps the lowest bits.
- For arithmetic that wraps on purpose, as in hashes, `Int` and `Long` with `>>>` stay the way.

**Measured** on 16 million elements, as the best of 30: adding up an array of `Byte` takes 0.17 ms, changing each element 0.35 ms, counting those above a limit 0.83 ms, and adding up an array of `UInt` 0.63 ms. The same loops in C take as long. Of the 31 benchmarks, 25 have practically the same machine code as before, and none of the other 6 got slower by more than 1%.

**Left out**

| Type | Why |
| --- | --- |
| `ULong`, up to 2^64 - 1 | Later. It needs arithmetic of its own, and `Long` is nearly always enough. |
| `Half`, a decimal with 16 bits | Later, with functions for vectors, when a program has embeddings |
| 128 bits | `Decimal` covers large exact numbers |
| Size of the machine | jez only runs on systems with 64 bits |

## Stage 5: Faster sorting

Built on 2026-12-25, in `library.jez`. `_sortBy` chooses between three ways: by digits, by the first 8 bytes of texts, or by comparing.

| | Before | Now |
| --- | --- | --- |
| 5 million `Int` | 66 ms | 16 ms |
| 1,000 `Int`, for each element | 18 ns | 3 ns |
| 1 million `String` | 290 ms | 19 ms |
| 1 million `String` with the same start | 524 ms | 28 ms |
| 1 million `String`, 64 different ones | 210 ms | 37 ms |
| 50 `String`, for each element | 35 ns | 20 ns |
| 500,000 records by a `String` | 80 ms | 15 ms |
| `Dataset` with 500,000 rows by a `String` | 22 ms | 7 ms |
| `Dataset` with 500,000 rows by an `Int` | 4.8 ms | 3.1 ms |

- **Numbers** were already sorted by digits, unlike this plan said. But an `Int` below 0 filled 32 more bits with its sign, and each 8 of these cost a round. Now only the distance to the lowest number counts, without the bits at the end that are always 0.
- **Counting the digits of the next round while moving elements** saves reading memory, but was slower.
- **Texts:** the first 8 bytes stand next to each position and are sorted as numbers. Where they are equal, the next 8 follow, or the whole texts are compared if there are fewer than 16. If all texts start the same, that part is left out.
- **`Dataset`:** each thread sorts its part like this, and merging compares the 8 bytes first. The compiler says whether there is only one key.
- **Other orders** keep the merge sort, such as pairs and `Ordered`. So does everything with few elements: texts below 8, and numbers below 12 for each round.
- **A little slower:** 5 million small numbers, 8.9 instead of 7.9 ms, and fewer than 8 texts, by about 6 ns for each list. A million numbers that are already sorted take 0.37 instead of 0.22 ms.
- Of the 31 benchmarks, `sorting` takes 39% less time, and the others stayed the same.

**Possible later:** sort pairs such as `(age, name)` by their first part like this, and compare the rest only where it is equal.

## Stage 6: Chains as one loop

Built on 2026-12-25, in `Chains.scala` and `Lowering.scala`. `ChainSuite` tests it.

| 5 million numbers, unless it says otherwise | Before | Now |
| --- | --- | --- |
| `xs.filter(…).map(…).map(…).sum` | 4.8 ms | 0.5 ms, like the loop |
| `(0 until n).map(…).filter(…).sum` | 10.3 ms | 0.4 ms |
| `xs.filter(…).size` | 3.0 ms | 0.2 ms |
| `xs.filter(…).map(…)` | 3.1 ms | 2.1 ms |
| `flatMap(…).map(…).sum`, 2 million numbers | 2.3 ms | 1.2 ms |
| `list.map(…).filter(…).size`, 1 million | 6.7 ms | 0.5 ms |
| A chain over 3 elements | 28 ns | 1.5 ns |

- **How:** a method such as `sum` gets a copy whose `this` is not a collection but the steps in front of it. Its `for (x : this)` goes through the start of the chain, and each element passes all steps.
- **Which methods:** all methods of `_Collection` that go through `this` exactly once and need it for nothing else. The compiler finds them itself. So `join`, `count`, `exists`, `take`, `groupBy`, `distinct` and `zip` work too, but not `sorted`.
- **When:** either everything in the chain only calculates, or the steps always give a result and read nothing that can change. The second case allows any function in `foreach`. A method that can stop early, such as `exists`, also needs steps that always give a result.
- **Development builds** join less, because there each `+` can stop the program.
- **The compiler decides at the end,** when it knows all functions. Until then it keeps both ways, and then it drops the functions that nothing uses. Building programs takes as long as before.
- **A little slower:** `people.filter(…).map(_.name).join(",")` with 500,000 records, 0.46 instead of 0.42 ms.
- **Added later the same day:** `take`, `drop`, `takeWhile`, `dropWhile` and `zipWithIndex` in the middle of a chain, loops as in `for (x : xs.map(…))`, and `reduce`, `min` and `max` at the end, which now go through the elements once. `filter(…).reduce(…)` over 5 million numbers takes 3.5 instead of 10.5 ms, and a `for` over `map` and `filter` 0.6 instead of 9 ms. 2,440 random chains gave the same results as their steps one by one. A division by a number other than 0 that stands in the program no longer counts as something that can stop it.
- **Not joined yet:** a chain in `for … yield`.
- The new benchmark `pipelines` takes 0.8 ms for each round, and Java's streams 6.2 ms. The other 31 stayed the same.
- **`xs.lazy`** was built the same day, as the type `Lazy[T]`, with `Lazy.iterate`, `repeat` and `unfold`. A chain that is written in one piece becomes the same loop as without `lazy`: 0.82 ms for `map`, `filter`, `map` and `sum` over 5 million numbers. If its parts are stored in values, each step is a call: 13 ms. 1,920 random lazy chains gave the same results as normal ones.

## Stage 7: Use memory again in place

Built on 2026-12-25, in `Reuse.scala`, `Parting.scala`, `Counting.scala` and `Inlining.scala`. `ReuseSuite` tests it, also with AddressSanitizer.

| | Before | Now |
| --- | --- | --- |
| 40,000 times `state.copy(items = state.items.append(x))` | 262 ms | 0.1 ms |
| 40,000 times `items = items.append(x)` in a class | 239 ms | 0.1 ms |
| 100 trees with 1,000 inserts each | 2.7 ms | 2.0 ms |
| A tree with 50,000 inserts | 5.8 ms | 4.7 ms |
| A tree with a million inserts, where an earlier tree left its memory | 307 ms | 242 ms |
| 100,000 inserts into it, while the old version stays | 88 ms | 66 ms |

- **Taking a node apart and making one of the same size** now keeps the memory, and writes only the fields that change. This is "drop-guided reuse" (Lorenzen and Leijen, ICFP 2022). The compiler decides it after the counting is in the program.
- **Memory also goes to a function** that makes the new node, such as `balance` or `node`, if that function isn't recursive.
- **The larger gain wasn't in this plan:** `copy` read the fields one by one while the old record still referred to them. So `append` copied the whole vector each time, and a loop took quadratic time. Now the fields move out of the old record first. The same goes for `State(state.items.append(x), …)`, nested fields as in `copy(address.tags = …)`, and fields of objects.
- **A field of an object** only moves out if nothing that runs in between can read or change that field in any object of the class.
- **Less than the model promised** for a million inserts: most of that time goes to waiting for memory. Rebuilding a whole tree stayed the same, as expected.
- Of the 32 benchmarks, `balanced` takes 11% less time, and the others stayed the same. Building a program takes about 5% longer.
- Development builds use memory again too, so the tests cover it.

**Free memory in blocks** was built the same day, in `runtime.c`. After a large tree was freed, the list of free memory went back and forth through all of it, and so did new data.

| After three trees with a million nodes were freed | Before | Now |
| --- | --- | --- |
| Making a list with a million elements | 29 ms | 7 ms |
| Going through it 5 times | 160 ms | 6 ms, as in new memory |
| Rebuilding a second tree | 79 ms | 28 ms |
| Trees and texts in several threads | 19 to 22 ms | 12 to 14 ms |

- **How:** after 32,768 objects that are freed at once, or 1 MB in a program with several threads, the free memory goes back to the 64 KB blocks where it is. A block is handed out as a whole, in the order of its addresses. mimalloc also has lists for each block, but always uses them.
- **Smaller amounts** still go the short way, where the last freed object is the next one to be used. The 32 benchmarks stayed the same.
- **Counting each freed object** was the first try, and made `chain` 68% slower. Now only `jez_free` counts, in a register.
- Inserting a million keys in random order gained only about 10%. That time goes to the tree itself.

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
