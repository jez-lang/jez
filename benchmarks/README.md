# Benchmarks

The same 32 programs in jez, Rust, Go and Java. For a server, see [web](web/README.md).

```sh
python3 benchmarks/run.py                # all programs, about 6 minutes
python3 benchmarks/run.py trees sorting  # only these
python3 benchmarks/run.py --quick        # each once, to see that all works
```

It needs sbt, clang, `javac`, `java`, and `rustc` and `go` for those two. Close other programs first. `--kernels` compares a chain of steps with C, and `--builds` times the compiler.

## How it measures

Each program runs 40 rounds and times each on its own, without printing. The second half of the rounds counts, when the JVM is warm. Each version runs five times, in turns with the others, and a number is the median. All versions have to print the same results.

jez builds with `--release`, Rust with `opt-level=3` as Cargo does, and Go and Java with their defaults. Numbers have the same size in all languages.

## Results

Milliseconds for a round, so less is better. Apple M4 Pro, macOS 27.3, Rust 1.101.0, Go 1.27.5, Java 25.0.5 (Temurin), on 2027-01-01. Load average before the run: 2.3.

| | jez | Rust | Go | Java |
|---|---:|---:|---:|---:|
| trees | 5.82 | 17.82 | 9.58 | 5.92 |
| chain | 10.42 | 41.01 | 20.23 | 11.62 |
| pipelines | 0.56 | 0.51 | 0.86 | 6.44 |
| balanced | 8.21 | 33.88 | 17.69 | 8.92 |
| planets | 20.07 | 20.89 | 44.51 | 28.10 |
| steps | 8.47 | 8.42 | 12.09 | 13.15 |
| shapes | 11.33 | 7.03 | 6.48 | 13.45 |
| functions | 5.60 | 15.71 | 10.20 | 5.22 |
| sieve | 12.80 | 11.93 | 11.91 | 13.19 |
| matrix | 2.08 | 2.09 | 4.86 | 4.40 |
| words | 0.50 | 0.54 | 0.52 | 0.65 |
| numbers | 0.75 | 1.31 | 1.97 | 4.03 |
| tables | 5.92 | 6.81 | 7.64 | 6.76 |
| sorting | 1.32 | 2.91 | 10.57 | 10.69 |
| queues | 5.40 | 5.45 | 25.19 | 19.16 |
| results | 1.31 | 1.32 | 1.37 | 1.39 |
| datasets | 4.38 | 9.29 | 31.82 | 14.31 |
| sorted | 10.75 | 11.98 | 17.18 | 22.50 |
| counters | 2.96 | 5.91 | 5.16 | 7.58 |
| multimaps | 3.00 | 2.72 | 5.88 | 3.11 |
| bimaps | 3.66 | 3.98 | 5.90 | 3.52 |
| deques | 3.02 | 1.69 | 3.34 | 2.91 |
| orderedmaps | 2.85 | 2.58 | 4.23 | 2.72 |
| keyedqueues | 2.38 | 1.79 | 4.87 | 3.85 |
| lrucaches | 3.14 | 5.18 | 7.09 | 3.03 |
| disjointsets | 3.24 | 4.54 | 6.53 | 2.87 |
| rangesets | 11.85 | 14.71 | 17.11 | 27.56 |
| rangemaps | 21.11 | 25.78 | 29.68 | 46.74 |
| intervals | 6.21 | 6.43 | 6.66 | 8.45 |
| bitsets | 1.53 | 1.48 | 2.30 | 1.61 |
| prefixes | 8.91 | 7.27 | 9.47 | 10.49 |
| graphs | 6.18 | 6.98 | 12.65 | 18.47 |
| **geometric mean, jez = 1** | 1.00 | 1.27 | 1.76 | 1.66 |

The last row is the geometric mean of the times, compared with jez.

- **jez is the fastest in 18 of 32 programs,** Rust in 8, Java in 4 and Go in 2. Differences of a few percent mean little.
- **Rust is ahead of jez** most clearly in `deques` (1.8 times as fast), `shapes` (1.6), `keyedqueues` (1.3) and `prefixes` (1.2).
- **Java is ahead of jez** in `functions`, `bimaps`, `deques`, `orderedmaps`, `lrucaches` and `disjointsets`, by up to 13%.
- **Programs with many small objects** decide much of Rust's mean: `trees`, `chain`, `balanced` and `functions` take it about 3 to 4 times as long as jez. A large part of that is the memory allocator of macOS, which Rust uses by default. jez has one of its own. Another allocator for Rust, or an arena, would change these numbers, and Linux may too.

## What to keep in mind

- **The standard library only.** The programs use what comes with each language, as one would first write them there. So Go has loops where the others have `map` and `filter`, its priority queue is `container/heap`, and the hash maps of Rust have their safe but slower default hash.
- **Some collections are written by hand,** because a standard library doesn't have them: in Go a sorted map, a deque and a linked map, in Rust a linked map, and in both a bit set, an interval tree and a graph. Java's are partly by hand, too. These programs compare that code as much as the languages.
- **The versions in Rust and Go are new,** and got less work than those in jez. Someone who knows Rust, Go or Java better may find faster ones.
- **One computer and one thread of work.** Collectors of Go and Java also use other cores, which the column "processor" of `run.py` shows.
