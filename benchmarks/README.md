# Benchmarks

The same 32 programs in jez, Rust, Go and Java. For a server, see [web](web/README.md).

```sh
python3 benchmarks/run.py                # all programs, about 6 minutes
python3 benchmarks/run.py trees sorting  # only these
python3 benchmarks/run.py --quick        # each once, to see that all works
```

It needs sbt, clang, `javac`, `java`, and `rustc` and `go` for those two. Close other programs first. `--kernels` compares a chain of steps with C, and `--builds` times the compiler. `levels.py` compares levels of optimization and processors, also on x86-64 with the workflow "Levels" on GitHub.

## How it measures

Each program runs 40 rounds and times each on its own, without printing. The second half of the rounds counts, when the JVM is warm. Each version runs five times, in turns with the others, and a number is the median. All versions have to print the same results.

jez builds with `--release`, Rust with `opt-level=3` as Cargo does, and Go and Java with their defaults. Numbers have the same size in all languages.

## Results

Milliseconds for a round, so less is better. Apple M4 Pro, macOS 27.3, Rust 1.101.0, Go 1.27.5, Java 25.0.5 (Temurin), on 2027-01-01. Load average before the run: 2.0.

| | jez | Rust | Go | Java |
|---|---:|---:|---:|---:|
| trees | 4.91 | 16.12 | 8.83 | 5.44 |
| chain | 7.71 | 36.81 | 18.65 | 10.64 |
| pipelines | 0.52 | 0.47 | 0.78 | 6.17 |
| balanced | 7.22 | 30.48 | 16.32 | 8.07 |
| planets | 17.87 | 18.61 | 39.70 | 25.85 |
| steps | 7.50 | 7.49 | 10.79 | 11.73 |
| shapes | 10.16 | 5.93 | 5.93 | 13.25 |
| functions | 4.22 | 14.09 | 9.47 | 4.90 |
| sieve | 11.33 | 10.66 | 10.66 | 11.85 |
| matrix | 2.03 | 2.03 | 4.45 | 4.22 |
| words | 0.49 | 0.51 | 0.50 | 0.47 |
| numbers | 0.68 | 1.17 | 1.92 | 3.90 |
| tables | 5.61 | 6.42 | 7.08 | 6.44 |
| sorting | 1.26 | 2.70 | 9.71 | 10.38 |
| queues | 5.14 | 4.97 | 23.70 | 17.94 |
| results | 1.22 | 1.23 | 1.30 | 1.33 |
| datasets | 4.15 | 8.91 | 29.12 | 13.84 |
| sorted | 9.73 | 10.83 | 15.57 | 20.64 |
| counters | 2.67 | 5.66 | 4.94 | 7.39 |
| multimaps | 2.56 | 2.63 | 5.37 | 2.93 |
| bimaps | 2.87 | 3.76 | 5.64 | 3.46 |
| deques | 1.36 | 1.57 | 3.08 | 2.82 |
| orderedmaps | 2.48 | 2.48 | 4.00 | 2.63 |
| keyedqueues | 2.08 | 1.68 | 4.51 | 3.73 |
| lrucaches | 2.12 | 4.99 | 6.72 | 3.00 |
| disjointsets | 2.56 | 4.34 | 6.07 | 2.78 |
| rangesets | 11.03 | 13.35 | 15.24 | 25.24 |
| rangemaps | 19.55 | 23.61 | 26.70 | 43.38 |
| intervals | 5.85 | 5.87 | 6.18 | 7.91 |
| bitsets | 1.43 | 1.33 | 2.14 | 1.53 |
| prefixes | 8.11 | 6.88 | 8.85 | 10.09 |
| graphs | 5.93 | 6.69 | 11.85 | 16.70 |
| **geometric mean, jez = 1** | 1.00 | 1.35 | 1.88 | 1.79 |

The last row is the geometric mean of the times, compared with jez.

- **jez is the fastest in 23 of 32 programs** (in `matrix` and `orderedmaps` together with Rust), Rust in 8 (in `shapes` and `sieve` together with Go) and Java in 1. Differences of a few percent mean little.
- **Rust is ahead of jez** most clearly in `shapes` (1.7 times as fast), `keyedqueues` and `prefixes` (1.2 each), `pipelines` and `bitsets` (1.1 each).
- **Java is ahead of jez** only in `words`, by 4%. That is a tie: Java's times there differ by 23% between runs, and when this program ran two more times, each was ahead once.
- **Programs with many small objects** decide much of Rust's mean: `trees`, `chain`, `balanced` and `functions` take it about 3 to 4 times as long as jez. A large part of that is the memory allocator of macOS, which Rust uses by default. jez has one of its own. Another allocator for Rust, or an arena, would change these numbers, and Linux may too.

## What to keep in mind

- **The standard library only.** The programs use what comes with each language, as one would first write them there. So Go has loops where the others have `map` and `filter`, its priority queue is `container/heap`, and the hash maps of Rust have their safe but slower default hash.
- **Some collections are written by hand,** because a standard library doesn't have them: in Go a sorted map, a deque and a linked map, in Rust a linked map, and in both a bit set, an interval tree and a graph. Java's are partly by hand, too. These programs compare that code as much as the languages.
- **The versions in Rust and Go are new,** and got less work than those in jez. Someone who knows Rust, Go or Java better may find faster ones.
- **One computer and one thread of work.** Collectors of Go and Java also use other cores, which the column "processor" of `run.py` shows.
