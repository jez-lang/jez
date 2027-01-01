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

Milliseconds for a round, so less is better. Apple M4 Pro, macOS 27.3, Rust 1.101.0, Go 1.27.5, Java 25.0.5 (Temurin), on 2027-01-01. Load average before the run: 2.7.

| | jez | Rust | Go | Java |
|---|---:|---:|---:|---:|
| trees | 5.05 | 16.65 | 9.02 | 5.64 |
| chain | 7.88 | 37.46 | 18.84 | 10.90 |
| pipelines | 0.51 | 0.47 | 0.82 | 6.20 |
| balanced | 7.37 | 31.55 | 16.31 | 8.39 |
| planets | 17.82 | 18.54 | 39.87 | 26.80 |
| steps | 7.48 | 7.47 | 10.75 | 12.03 |
| shapes | 10.09 | 6.22 | 6.16 | 13.42 |
| functions | 4.41 | 14.76 | 9.67 | 5.05 |
| sieve | 11.62 | 10.67 | 10.61 | 12.26 |
| matrix | 2.05 | 2.05 | 4.56 | 4.29 |
| words | 0.51 | 0.52 | 0.50 | 0.51 |
| numbers | 0.70 | 1.21 | 1.88 | 3.93 |
| tables | 5.72 | 6.61 | 7.28 | 6.59 |
| sorting | 1.28 | 2.78 | 10.03 | 10.42 |
| queues | 5.31 | 5.13 | 24.22 | 18.49 |
| results | 1.25 | 1.25 | 1.34 | 1.39 |
| datasets | 4.25 | 9.06 | 29.92 | 13.82 |
| sorted | 10.26 | 11.30 | 15.97 | 21.36 |
| counters | 2.71 | 5.79 | 4.97 | 7.47 |
| multimaps | 2.79 | 2.66 | 5.44 | 2.94 |
| bimaps | 2.99 | 3.85 | 5.76 | 3.50 |
| deques | 3.01 | 1.62 | 3.13 | 2.81 |
| orderedmaps | 2.55 | 2.52 | 4.07 | 2.63 |
| keyedqueues | 2.15 | 1.73 | 4.61 | 3.78 |
| lrucaches | 2.17 | 5.09 | 6.83 | 3.03 |
| disjointsets | 3.03 | 4.44 | 6.19 | 2.83 |
| rangesets | 11.37 | 13.84 | 15.62 | 26.10 |
| rangemaps | 20.34 | 24.39 | 27.39 | 44.51 |
| intervals | 5.97 | 6.07 | 6.30 | 8.12 |
| bitsets | 1.62 | 1.35 | 2.12 | 1.54 |
| prefixes | 8.74 | 7.05 | 9.03 | 10.24 |
| graphs | 6.03 | 6.81 | 11.92 | 16.92 |
| **geometric mean, jez = 1** | 1.00 | 1.31 | 1.80 | 1.73 |

The last row is the geometric mean of the times, compared with jez.

- **jez is the fastest in 19 of 32 programs** (in `matrix` and `results` together with Rust), Rust in 9, Go in 3 and Java in 1. Differences of a few percent mean little.
- **Rust is ahead of jez** most clearly in `deques` (1.9 times as fast), `shapes` (1.6), `keyedqueues`, `prefixes` and `bitsets` (1.2 each).
- **Java is ahead of jez** in `deques`, `disjointsets` and `bitsets`, by 5 to 7%.
- **Programs with many small objects** decide much of Rust's mean: `trees`, `chain`, `balanced` and `functions` take it about 3 to 4 times as long as jez. A large part of that is the memory allocator of macOS, which Rust uses by default. jez has one of its own. Another allocator for Rust, or an arena, would change these numbers, and Linux may too.

## What to keep in mind

- **The standard library only.** The programs use what comes with each language, as one would first write them there. So Go has loops where the others have `map` and `filter`, its priority queue is `container/heap`, and the hash maps of Rust have their safe but slower default hash.
- **Some collections are written by hand,** because a standard library doesn't have them: in Go a sorted map, a deque and a linked map, in Rust a linked map, and in both a bit set, an interval tree and a graph. Java's are partly by hand, too. These programs compare that code as much as the languages.
- **The versions in Rust and Go are new,** and got less work than those in jez. Someone who knows Rust, Go or Java better may find faster ones.
- **One computer and one thread of work.** Collectors of Go and Java also use other cores, which the column "processor" of `run.py` shows.
