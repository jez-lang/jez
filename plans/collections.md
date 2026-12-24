# Plan: sorted maps, jez.collections and jez.graph

Of the 78 proposals, 21 are in this plan, 23 are in [later.md](later.md), and 34 are dropped. The [last section](#what-happened-to-each-proposal) says why for each one. All stages are built.

## Decisions

Decided on 2026-12-23:

- `SortedMap` and `SortedSet` are built in, like `Map`. The proposals assume that they exist, but jez doesn't have them, and the ranges need them.
- Each type comes in one version, whichever fits it: data can't be changed, working tools are `Mt`.
- Graphs belong to this plan, in their own package `jez.graph`.
- All useful types are covered, in stages.

Defaults chosen here, easy to change before the stage that they belong to:

| Question | Default |
| --- | --- |
| Creating | `Counter[String]()` is empty, `Counter.from(xs)` takes any collection. `SortedMap("a" -> 1)` works like `Map`. |
| Something is missing | As in `Map`: `[]` stops the program, `get` gives an optional. `Counter` and `MultiMap` have an empty answer (0, `Vector()`), so their `[]` never stops. |
| Wrong use, such as a capacity of 0 | Stops the program with a message that names the caller's line |
| An expected failure, such as a cycle | A `Result` |
| `map` on a new type | Gives a `Vector`, as for `MtPriorityQueue` |
| `filter` and `partition` | Keep the kind for types that can't be changed, and give a `Vector` for `Mt` types |
| Order | Promised for the sorted and ordered types, `MtDeque`, the ranges and `Graph`. Not for the others. |
| Half-open ranges | `Span(start, end)` contains `start` but not `end`. `start == end` is empty. A collection stops if it gets a span with `start > end`. |

## What prototypes showed

They ran in a scratch copy, on an M-series Mac, as release builds. The times include starting the program.

| Finding | What follows |
| --- | --- |
| A record around a `Map` still changes it in place: 40,000 calls of `add` take 2.3 ms. | Types that can't be changed can be thin records. No separate builders are needed. |
| `groups.updated(key, groups[key].append(x))` copies the group each time: 17 ms for 10,000 values in one group, 243 ms for 40,000. | `MultiMap` must take the group out of the table, change it, and put it back. |
| 1,000 updates of a 100,000-entry `Map`, each while the old version is kept, take about 70 ms, because each one copies the whole map. | Documentation should say so. Keeping many versions of a large `Map` is slow. |
| The same 1,000 updates on a B-tree take less than 1 ms. A node is changed in place if nothing else uses it, and copied otherwise. | `SortedMap` is a B-tree. It is also the type to use for keeping many versions. |
| A package's own collection passes the type checker, but `for` crashes the compiler. A two-line change fixed `for`, `print`, `sum`, `filter` and `map` in the prototypes. | Fixed in stage 0 |
| A companion function in a package crashes the compiler if it calls something that can stop. `Typer.library` leaves companions out of `everything`; adding them fixed it. | Fixed in stage 0 |

## Stage 0: let packages define collections (done)

What the next stages can rely on:

- **`for`, `print`, `map` and the rest** work for any type in a package that extends `_Collection` and has its own `_toArray` or `_fresh`.
- **`map` and `yield`** give a `Vector`. A type that should stay itself after `filter` or `partition` defines its own, like `Tally` in the tests.
- **`_Unordered`, `_Keyed[K]` and `_Changeable`** in `library.jez` say what a type is. They replace the fixed lists in the compiler. An `_Unordered` type needs its own `==` and `_hash`.
- **Hidden insides:** programs can't pass or name a constructor parameter that starts with `_`. It needs a default, or programs can't create the type directly.
- **Stopping the program** works in companions, in class bodies and in function values of the library, and names the program's line.
- **Several files for a package:** each has a line in `packages.txt`. Two files of one package can't define the same name, not even a private one.

`src/test/resources/jez/test` has an example of each kind of collection, and `PackageSuite` tests them.

**Compile time is solved.** The compiler reads a package only when a program imports it, and checks the code of a library function only when a program uses it. The test "all code of the library is valid" checks everything. Times to compile and run, in seconds:

| Program | Before | Now |
| --- | --- | --- |
| One line | 0.85 | 0.72 |
| One line, with 2,750 unused lines in a package | 0.92 | 0.73 |
| One line, with 2,750 unused lines in `library.jez` | 0.92 | 0.76 |
| With a `Map` and a sorted `Vector` | 0.99 | 0.91 |
| With `Counter` | 1.03 | 1.00 |

So a new package costs nothing, and `library.jez` can grow with `SortedMap`. Most of what is left for the library is reading and parsing `library.jez`.

## Stage 1: everyday types (done)

| Type | Methods besides those of every collection | Points to test |
| --- | --- | --- |
| `Counter[T]` (C01, C02) | `[]`, `add(x, times = 1)`, `+`, `-`, `total`, `mostCommon(n)`, `union`, `intersect` | Adding -2 to 1 gives -1. A count of 0 disappears. For counts 2 and 3: sum 5, union 3, intersection 2. Equal counts have no promised order. |
| `MultiMap[K, V]` (C03) | `[]`, `add`, `removed(key)`, `removedPair(key, value)`, `contains(key)`, `keys`, `toMap` | The same pair twice is kept twice. Removing the last value removes the key. `size` counts pairs. 40,000 values in one group take about 4 times as long as 10,000. |
| `BiMap[K, V]` (C04) | `[]`, `get`, `keyOf(value)`, `updated`, `removed`, `inverse` | `updated` stops if another key has the value. Inverting twice gives the same map. `inverse` copies nothing. |
| `MtDeque[T]` (C08, C09) | `add`, `addFirst`, `removeHead`, `removeLast`, both with `Option`, `[]`, `[]=`, `clear` | Two arrays, one for each end, because an array can't have invalid places as a ring would need. `MtDeque[Int](limit = 2)` keeps the last two: 1, 2, 3 leaves 2, 3. |

`Set` and `MtSet` now have `intersect`, `diff` and `isSubsetOf`. The sorted sets, ranges and `BitSet` should use the same names.

`Counter` is the pattern for the types of later stages:

| Part | File |
| --- | --- |
| The type | `src/main/resources/jez/collections/Counter.jez`, with a line in `packages.txt` |
| Tests | `CounterSuite.scala`. Its random test makes a program in Scala, works out the same steps with a Scala map, and checks that every old version stays as it was. |
| Documentation | A section in `library/more-collections.md`, and a line in `start/status.md` |
| Benchmark | `counters.jez` and `Counters.java`: 3.5 ms a round, and 7.3 ms in Java |

Lessons for later types:

- A method that changes its own table in place must read all other fields first. A later use keeps the old version alive, so that the whole table is copied each time. `MultiMap` was 60 times slower because of this.
- Have a benchmark or a test that would be far too slow if something is copied. The results are right either way.

## Stage 2: SortedMap and SortedSet (done)

In `library.jez`, without an import, on a B-tree (`_Tree`).

- **Keys:** whatever `sorted` accepts. The marker trait `_Sorted[K]` makes the compiler check that. A sorted type in a package, such as `IntervalMap`, can extend it too.
- **By order:** `from`, `until`, `between`, `atOrBefore`, `atOrAfter`. `between(start, end)` wasn't planned. It avoids copying everything behind `start` first.
- **By position (X10):** `rank(key)` and `entryAt(index)`, or `elementAt(index)` for a set. There are no slices, because `[]` takes a key.
- **`map` and the like** give a `Vector`. `filter`, `partition`, `take`, `drop`, `takeWhile` and `dropWhile` keep the type.
- **Converting:** `toSortedMap` and `toSortedSet` on every collection.

| Measured, as release builds with the start of the program | Time |
| --- | --- |
| 4,000,000 operations on 200,000 numbers, with 31, 63 or 127 keys in a node | 348, 329, 295 ms |
| The same with `Map` | 49 ms |
| 1,000 updates of 100,000 entries, each while the old version is kept | 5, 6, 6 ms |
| The same with `Map` | 143 ms |
| One round of `sorted.jez`, and in Java with `TreeMap` | 19.9 and 21.1 ms |

So a node has up to 63 keys. `SortedSuite` compares with Scala's `TreeMap`. The shape of the trees (order, sizes, height, enough keys in each node) was checked once in a scratch copy, for 337 sizes and 200,000 random changes.

## Stage 3: order, queues and caches (done)

| Type | Methods | Points to test |
| --- | --- | --- |
| `OrderedMap[K, V]`, `OrderedSet[T]` (C14) | As `Map` and `Set`, in the order of adding | Changing a value keeps its place. Removing and adding again moves it to the end. `Map`'s table fills a gap with its last entry, so this needs its own removal. |
| `MtKeyedQueue[K, P]` (C22) | `queue[key] = priority`, `get`, `remove`, `head`, `removeHead`, `removeHeadOption`, `reverse = true` | Changing B from 50 to 1 puts it before A at 10. A removed key never comes back. Equal priorities have no promised order. |
| `MtLruCache[K, V]` (P08) | `MtLruCache(capacity)`, `get`, `[]=`, `getOrAdd(key, make)`, `remove` | Capacity 2: add A and B, read A, add C, and B is gone. No time limits until jez has `Time`. |
| `MtDisjointSet[T]` (C13) | `union`, `connected`, `representative`, `groups` | Joining twice changes nothing. An unknown element is alone in its group. |

Decisions and measurements:

- `MtDisjointSet` has `representative` instead of `find`, which would hide the `find` of all collections.
- Types with `_Keyed` have no slices, because an index would stand for a key.
- The order counts when two ordered maps or sets are compared. Two `MtKeyedQueue`s are only equal if they are the same queue.
- jez and Java, per round: ordered maps 3.2 and 2.6 ms, keyed queues 2.4 and 4.0, caches 3.6 and 3.3, disjoint sets 4.2 and 3.4.
- A class whose arrays never leave it doesn't need `_isOnly` checks before changing them. Without them, a round of the caches takes 3.6 instead of 12.1 ms. The keyed queues and disjoint sets gained only 6 and 12 %.

## Stage 4: ranges (done)

| Type | Methods | Points to test |
| --- | --- | --- |
| `RangeSet[T]` (R01) | `append(span)`, `removed(span)`, `contains(x)`, `spanAt(x)`, `covers`, `overlaps`, `+`, `intersect`, `diff`, `gaps(within)` | [1,4) and [3,6) give [1,6). Removing [2,5) leaves [1,2) and [5,6). Touching spans join. |
| `RangeMap[T, V]` (R02) | `[]`, `get(x)`, `updated(span, value)`, `removed(span)` | B on [3,7) inside A on [0,10): A at 2 and 7, B at 3, nothing at 10. Equal neighbors stay separate. |
| `IntervalIndex[K, T]` (R03) | `updated(key, span)`, `removed(key)`, `containing(x)`, `overlapping(span)` | Two keys with the same span are both found. Touching spans don't overlap. |

Decisions and measurements:

- `RangeSet` and `RangeMap` use the B-tree of `SortedMap` directly, with the start of each span as the key.
- `IntervalIndex` needs the largest end in each tree node, which the B-tree doesn't hold. It has a small binary tree of its own (a treap), whose nodes never change. So each change makes new nodes for a path through the tree.
- `Span` is a record. Records can't check their fields, and as a class whose constructor stops, it would have made all methods of collections need the place of their caller. So the collections check each span that they get.
- Patterns can take apart a record of a package if none of its fields starts with `_`.
- jez and Java, per round: range sets 15.7 and 24.7 ms, range maps 26.7 and 42.6, interval indexes 9.5 and 7.9 (Java with the same tree, written for the benchmark).

## Stage 5: BitSet and PrefixMap (done)

| Type | Methods | Points to test |
| --- | --- | --- |
| `BitSet` (C10) | As `Set[Int]`, for whole numbers from 0 | Compare with `Set[Int]` around multiples of 64. A negative number stops. Must beat `Set[Int]` clearly, or it is dropped. |
| `PrefixMap[V]` (D07) | As `SortedMap[String, V]`, `startingWith(prefix)`, `longestPrefixOf(text)` | With `a` and `ab`, `abc` finds `ab`. Test the empty prefix. |

Decisions and measurements:

- `BitSet` stays: it is about 4 times as fast as `Set[Int]` for adding and removing 50,000 numbers below 65,536, and about 20 times if the sets are also combined.
- The methods that combine two `BitSet`s only take a `BitSet`. Going through any other collection would lose the speed.
- `PrefixMap` is a thin layer over `SortedMap`. `longestPrefixOf` looks up the last key up to the text, and shortens the text to what both have in common until that key is a prefix.
- jez and Java, per round: bit sets 1.6 and 1.7 ms, prefix maps 13.8 and 9.9 (Java with a `TreeMap`). That is no reason for a trie.

## Stage 6: jez.graph (done)

It needs `MtKeyedQueue` and `MtDisjointSet`.

1. **Graph (G01):** `Graph.directed(edges)`, `Graph.undirected(edges)`, `addVertex`, `addEdge`, `vertices`, `edges`, `neighbors`, `predecessors`, `degree`, `reversed`, `subgraph(vertices)`. Vertices keep the order in which they first appear, so results are always the same. A repeated edge counts once, and an edge from a vertex to itself is allowed. An unknown vertex stops the program.
2. **Going through it (G02) and components (G04):** `breadthFirst`, `depthFirst`, `reachableFrom`, `shortestPath` (an optional), `components`, `stronglyConnected`. Nothing may recurse once per vertex, or a long chain overflows the stack.
3. **Dependencies (G03):** `topologicalSort` and `layers` give a `Result` whose error is a `Cycle` with the vertices on the way around. An undirected graph stops the program.
4. **Costs (G05):** `cheapestPath(from, to, cost)` and `spanningForest(cost)`. `cost` is a function of the two vertices, so there is no second graph type. A negative cost stops the program.

```jez
vl steps = Graph.directed(List("crypto" -> "auth", "auth" -> "app", "database" -> "app"))
print(steps.layers)   // Ok(Vector(Vector(crypto, database), Vector(auth), Vector(app)))
```

Decisions and measurements:

- A `Graph` is a collection of its vertices. `filter` and `partition` give graphs.
- `components` ignores the direction of the edges. For an undirected graph, `stronglyConnected` is the same.
- `degree` counts the ends of edges, so an edge from a vertex to itself counts twice.
- `cheapestPath` gives a `Path` with its vertices and cost. `spanningForest` allows negative costs, because they do no harm there.
- jez and Java, per round: 6.4 and 17.3 ms for building a graph with 20,000 vertices and searching it in four ways (Java with a graph written for the benchmark).

## Who does what

"Sol agents" is taken to mean GPT-6.2-Sol through the Codex CLI, which answers on this Mac. Sol tasks send the repository's code to OpenAI.

| Work | Who |
| --- | --- |
| Stage 0, `Counter` as the pattern, `SortedMap`, `MultiMap`'s table access, `Graph` itself, `IntervalIndex` | Claude |
| The signatures and doc comments of every type, before Sol starts on it | Claude |
| `BiMap`, `MtDeque`, `OrderedMap`, `MtLruCache`, `MtDisjointSet`, `MtKeyedQueue`, `RangeMap`, `PrefixMap`, `BitSet` | Sol |
| Random tests against Scala's collections, Java versions of the benchmarks, documentation pages | Sol |
| Review of each Sol branch, and running all tests | Claude |

One Sol task is one type, in its own worktree and branch, with its own file. Two tasks never share a file. The command:

```bash
codex exec -m gpt-6.2-sol -s workspace-write -C <worktree> "$(cat <brief>)"
```

A brief has the signatures, the row from this plan, `Counter`'s files as the example, and what must not be touched: the compiler, `library.jez` and other types. Whether `sbt` works inside Codex's sandbox is not tested. If it doesn't, Claude runs the tests.

In the end, Claude also did `RangeMap`, `PrefixMap` and `BitSet`, because they were small or shared code with other types.

## Every pull request

- `sbt test` passes. That includes both kinds of build and the check that all data is freed.
- Random operations with a fixed seed, made in Scala and compared with a Scala collection. jez had no random numbers then.
- For types that can't be changed, old versions stay the same after updates.
- A documentation section with tested samples, and an updated `start/status.md`.
- For a type that promises speed, a benchmark in jez and Java.

## What happened to each proposal

**In this plan (21):** C01, C02, C03, C04, C08, C09, C10, C13, C14, C22, D07, G01, G02, G03, G04, G05, P08, R01, R02, R03, X10.

**In the later plan (23):** C17, D01, D02, D03, D04, D05, D06, G06, I01, I03, P01, P04, P05, P06, P07, P09, S01, S03, S04, S05, S07, S08, X03.

**Dropped (34):**

| Proposal | Why |
| --- | --- |
| C05 ChainMap | `defaults + overrides` on two maps does it |
| C06 DefaultMap | `ages.get(key).getOrElse(0)` does it, and evaluates the default only if needed |
| C07 NonEmptyList | `headOption` and the other optionals cover it. The type would spread into every signature. |
| C11 EnumMap, C12 EnumSet | Enum cases already work as keys of `Map` and `Set`. What is missing is a list of all cases, which is in the later plan. |
| C15 SortedMultiMap | `SortedMap[K, Vector[V]]` |
| C16 SparseArray | `Map[Int, T]` with `getOrElse` |
| C18 InternPool, C21 Registry | `BiMap[Int, T]` |
| C19 WeakMap | `weak` fields solve the main case, and jez has no garbage collector to hook into |
| C20 Table | `Map[(Row, Column), T]`, or a `Dataset` |
| D08 InvertedIndex | `MultiMap[String, Id]` |
| D09 BK-Tree, D10 SuffixArray | Too special for a standard library |
| G07 Zipper | Rarely used, and hard to explain |
| I02 Shared capabilities | All collections already share one trait inside the library |
| P02 Optional, Traversal, Prism, Iso | Heavy theory for little code saved. `match`, `map` and `copy` do it. |
| P03 Transients and builders | jez already changes data in place when nothing else uses it |
| S02 CuckooFilter | A `BloomFilter` is enough |
| S06 T-Digest | One quantile sketch is enough. KLL (S05) has a proven error bound. |
| S09 RoaringBitmap | `BitSet` first |
| S10 SlidingWindow | `Dataset` windows, or `MtDeque` with a limit |
| S11 Sketch protocol | A `merge` method on each sketch is enough |
| X01 CRDT, X13 EntityComponentSystem | Frameworks, not standard library |
| X02 Observable collections | Hidden side effects, against how jez works |
| X04 Persistent event log | An application or a database |
| X05 VersionedMap, X06 TemporalMap | A `SortedMap` from revision or date to value |
| X07 Merkle tree | Needs cryptographic hashes, which jez doesn't have |
| X08 SegmentTree, X09 FenwickTree | Mostly for programming contests |
| X11 FingerTree | `SortedMap` and `MtDeque` cover the common uses |
| X12 DecisionTable | `match` with conditions |
