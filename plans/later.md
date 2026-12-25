# Later: libraries that aren't collections

What is left of the 23 proposals that make sense for jez but don't belong in [the collections plan](collections.md). Nothing here is decided or scheduled. The order is a recommendation.

## 1. Language features that replace a library

These need compiler work, not a package. `Color.values`, the useful half of C11 and C12, is built, and so is `user.copy(address.city = "Warsaw")`, instead of P01 Lens.

| Feature | Instead of | Why |
| --- | --- | --- |
| `xs.toCounter`, `xs.toMultiMap` | I01 Conversions | Extensions are built, also for packages of the library, so this only needs the methods. Until then, `Counter.from(xs)` does it. |

## 2. jez.sketches

Built on 2026-12-25, in `sketches.jez`. `SketchSuite` tests it.

| Type | Method | Measured |
| --- | --- | --- |
| `HyperLogLog` | Ertl's improved estimate, exact up to 512 values | 0.6 to 0.8% off on average, 2 ns for each value |
| `Quantiles` | KLL, with a precision of 200 | 0.4% off, at most 1.4%, also when joined from 10 parts, 13 ns |
| `HeavyHitters` | Misra and Gries, with room for twice as many counts | 18 ns |
| `BloomFilter` | Two hashes make all others | 0.98% wrong answers for 1%, 6 ns |
| `Sample` | Algorithm R | 1 to 2 ns |

- **The hash** has 64 bits and is the same in each run and on every system: `_longHash` in `Lowering.scala`. Objects of a class have none, because a new object can get the address of an old one.
- **Chance in `Quantiles`** comes from the order of the values. With the same coins for each sketch, joined parts of the same size all rounded the same way, and the error grew by 60%.
- **`CountMinSketch`** isn't there, because `HeavyHitters` answers its question better.
- **Not yet:** saving sketches in files.

## 3. Time series (D02)

- `jez.time` is built, so this can start. The columns of a `Dataset` would have to hold its types.
- `lag`, `lead` and windows in `Dataset` already cover shifts, differences and running sums.
- What is left fits better as steps of `Dataset` than as a new type: a join with the closest earlier row, groups by time interval, and filling gaps.

## 4. Editing and versions

| Proposal | Note |
| --- | --- |
| P07 History, with undo and redo | Small. With a `SortedMap` inside, old versions are cheap; with a large `Map`, each kept version costs a full copy. |
| P05 Diff and Patch | Start with maps. Wait for a program that needs it. |
| P06 Three-way merge | Only after P05 |
| P09 Rope, as `jez.text.Rope` | For editors. Can reuse the B-tree idea from `SortedMap`. |

## 5. Numbers and space

| Proposal | Note |
| --- | --- |
| D03 NDArray, as `jez.math.tensor` | A large project. `jez.math.vector` is the base. Decide first whether jez should compete here. |
| D04 SparseMatrix | Only after D03 |
| D05 SpatialIndex | Points first, with a k-d tree |
| D06 VectorIndex | Exact search is a loop over `dot`. Only an approximate index would need a library. |

## 6. Waiting for a real use

| Proposal | What would bring it back |
| --- | --- |
| C17 SlotMap | A game or simulation in which objects refer to each other in circles, where `weak` fields get in the way |
| D01 MultiIndex | A program that keeps three or more maps over the same records in step |
| G06 Tree | Building a tree from rows with parent IDs. An enum or a record that contains itself already covers the rest. |
| X03 Incremental computation graph | A user interface library for jez |
