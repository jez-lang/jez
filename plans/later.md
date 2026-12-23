# Later: libraries that aren't collections

The 23 proposals that make sense for jez but don't belong in [the collections plan](collections.md). Nothing here is decided or scheduled. The order is a recommendation.

## 1. Language features that replace a library

These need compiler work, not a package.

| Feature | Instead of | Why |
| --- | --- | --- |
| `user.copy(address.city = "Warsaw")` | P01 Lens | A lens works in jez today as a record with two functions, but someone has to write one for each field. A path in `copy` needs nothing written. |
| `Color.values` for enums without parameters | C11, C12 | The useful half of `EnumMap` and `EnumSet` |
| `xs.lazy` | P04 Lazy views | Already decided for jez, and not built yet |
| `xs.toCounter`, `xs.toMultiMap` | I01 Conversions | Extensions are built, also for packages of the library, so this only needs the methods. Until then, `Counter.from(xs)` does it. |

## 2. jez.sketches

Estimates in little memory, for data that is too large to keep. The best next library, because `Dataset` makes it useful at once.

| Type | Question that it answers |
| --- | --- |
| `HyperLogLog` (S03) | How many different values? |
| `Quantiles`, a KLL sketch (S05) | What is the 99th percentile? |
| `HeavyHitters` (S08), with `CountMinSketch` (S04) inside if it helps | Which values are most frequent? |
| `BloomFilter` (S01) | Has this value been seen? |
| `Sample` (S07) | A fair sample of a stream |

- **Then in `Dataset` (I03):** `approxCountDistinct`, `approxQuantile` and `approxTop` in `agg`. The name says that the result is an estimate.
- **Needs first:** a 64-bit hash that is the same on every system, because the library's `_hash` gives an `Int`. `Sample` and KLL need the random numbers that are decided but not built.
- **Test:** errors against exact results, over several seeds, and merged parts against the whole.

## 3. Time series (D02)

- **Needs first:** `Time` and `Duration`, which are decided but not built.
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
