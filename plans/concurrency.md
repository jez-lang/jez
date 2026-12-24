# Plan: concurrency

`Future`, `Shared`, `Channel`, parallel collections, and a `Dataset` that uses all cores. Stages 0 to 3 are built.

## Decisions

Decided on 2026-12-24:

- **Lifetime:** a `Future` can be returned, stored and passed on. When nothing refers to it any more, it is cancelled. Starting one and ignoring it is an error of the compiler.
- **Mistakes:** if code in a `Future` stops, such as for an index that doesn't exist, the whole program stops, as everywhere in jez. Expected errors are a `Future[Result[T, E]]`.
- **Threads:** a `Future` is a lightweight thread with a stack of its own. One thread of the system per core runs them all, so many can wait at once.
- **First version:** `Future`, `Shared`, time limits and cancelling, `Channel`, parallel collections, and `Dataset` on all cores.

Already decided before: data that can't be changed is shared freely. Changeable data is only shared inside `Shared`, and the compiler rejects anything else.

Defaults chosen here, easy to change before the stage that they belong to:

| Question | Default |
| --- | --- |
| Import | None. `Future`, `Shared` and `Channel` are always there, like the collections. |
| A `Future` with a name that is never awaited | It lives until the end of the block of its variable, and is cancelled there. Otherwise, it would end at its last use, which nobody can see. |
| `await()` | Gives the result, also several times and to several `Future`s. The result can't be changeable data. |
| `await(5.seconds)` | Gives a `T+`. `None` means that the time was up; the `Future` goes on. |
| `cancel()` | Ends the work at its next `await`, `sleep`, `send`, `receive` or `Future.check()`. A calculation without any of these runs to its end. |
| `await()` on a cancelled `Future` | Stops the program |
| The end of `main` | Cancels what is left, and waits for it to end |
| `print` in several `Future`s | Lines never mix |
| `Shared` | `use { data => ... }` lets in one `Future` at a time. The compiler rejects waiting inside `use`, and a result that is changeable. A `use` inside a `use` can lock forever if two `Future`s nest them in different orders; the documentation says so. |
| `Channel[T](size)` | `send` waits while it is full, and `receive` gives a `T+` that is `None` after `close()`. `for (x : channel)` goes on until then. |
| `xs.parallel` | Has `map`, `filter`, `flatMap`, `reduce`, `sum`, `count` and `foreach`. Results keep the order. For `reduce`, the function has to be associative. |

## What prototypes showed

On an M4 Pro, as release builds. The programs are those in `benchmarks`, and none of them uses threads. So this is what one thread pays for being ready for others.

| Finding | What follows |
| --- | --- |
| Counting every reference with an atomic operation costs up to 11%, on one thread. When several threads count the same object, it has to be atomic anyway. | Not for all data |
| A count below 0 marks shared data, and only that is counted atomically. This costs 0 to 4%. | Used. Lean and Koka do the same. |
| The system's variables for each thread cost up to 89% on macOS, because each access is a call. | Not used on macOS |
| Reading them directly through a register of the processor costs up to 33% in programs that do almost nothing but create small objects (`trees`), 17% in `functions`, and 0 to 7% in the other eight. | Used on macOS. Not measured on Linux, where the usual way needs no call. |
| Changing from one stack to another takes about 17 ns, and 200 ns if the other one isn't in the cache. | Fast enough to change at every wait |
| A waiting `Future` needs one page for its stack: 16.5 KB on macOS. So 100,000 of them need 1.6 GB. | Go needs less, because it moves stacks. jez can't do that, so this is the limit. The documentation says so. |
| 100,000 stacks with room for 8 MB each can be reserved on macOS. | Recursion can go as deep in a `Future` as in `main`. |

The compiler sees the whole program. **One that doesn't use a `Future` keeps today's code and pays nothing.**

Open risks:

- Linux allows 65,530 areas of memory for each process by default. A stack with a protected page below it needs two, so without a trick the limit is about 32,000 waiting `Future`s.
- The change of stacks is written for ARM and needs a version for x86-64. CI runs on x86-64, so it tests that one.

## What stage 0 showed

| Finding | What follows |
| --- | --- |
| Programs without threads are as fast as before, within 1%. With them, one thread needs 19% more time in `trees`, 9% in `functions`, and at most 7% in the other eight. | Better than the prototype |
| Two fields of the thread's data next to each other made `functions` 82% slower. The processor waits when it reads both at once, just after one of them was written. | They have gaps between them. Benchmarks belong to every stage. |
| An object can be freed by another thread than the one that created it. If that always goes the same way, memory would grow without end. | Such objects go to lists that all threads can take them from |
| `Random.int` and the like use one generator, which would be a race | Changeable values of the library exist once for each thread. |
| Treating all data as shared finds mistakes, but copies a collection for every change. Test programs then took 25 GB. | Only small tests do this. Builds that check memory stop at 4 GB. |

Left for later: two threads could follow a weak reference while the object is being freed. A `Future` rejects data with weak references, or that some refer to. `Shared` allows them, because only the thread with the lock follows them, and nothing outside can refer to such data.

## What stage 1 showed

| Finding | What follows |
| --- | --- |
| `slowSum` in 140 `Future`s is 9.5 times as fast on 14 cores as on one, and 3.7 times on 4. Four of the 14 are slow ones. | The goal of 8 is met |
| Starting a `Future` and waiting for it takes about 0.17 µs on one worker (`fib(27)` with 318,000 of them). | Small work is fine, but not free. Stage 5 has to measure from which size `xs.parallel` pays. |
| On Linux with the old limit of 65,530 areas of memory, 30,000 can wait and 40,000 stop the program with a message. New distributions allow 1,048,576. | The documentation says so. |
| The tests pass on ARM Linux, also with ThreadSanitizer. On x86-64, they ran in an emulator, where ThreadSanitizer doesn't work. | CI is the first to look for races on x86-64. |
| 100,000 that sleep 2 seconds end after 2.6 seconds, and need 2.1 GB. | As expected |
| The CSV reader still had global state, which stage 0 missed. | Each thread has its own now. |
| A `Future` that waits goes on where it started. A long calculation there delays it, also if other cores are free. | The documentation says so. |

Left for later stages:

- Reading a CSV file blocks its worker. Only `File` and `input` use extra threads.
- For a function value, the check looks at all functions of the same type in the program. So it can reject one that is fine, if another one of its type uses changeable data.
- A recursion without end in a `Future` stops the program without a message, as in `main`.

## What stage 2 showed

| Finding | What follows |
| --- | --- |
| A function that can wait gives back its result or that it was cancelled, and its callers then return as with `?`. `jez.core.Cancelling` does this before references are counted, so the counting frees everything without rules of its own. | Channels and other new ways to wait only need a mark on their function in C. |
| Some functions of the library take elements out of an array while they call the program's code, such as sorting. Returning there would free such an element twice. | They hold off the cancelling until they are done. This only concerns functions whose callback can wait. |
| A test cancels one program at each of the 150 places where its work can end. | Nothing leaks. Later stages add their ways to wait to this program. |
| Starting a `Future` and waiting for it takes about 0.2 µs, 15% more than before. `slowSum` is as fast as before. | Accepted |

Decided on the way:

- `input` can be cancelled. The line that it was waiting for goes to the next `input`. Reading and writing files always finishes.
- `await(limit)` needs `jez.time`, where lengths of time come from.
- A collection of `Future`s that nothing uses is dropped and cancels them, without an error of the compiler. Only a single unused `Future` is an error.
- On x86-64, this ran on macOS, because Java gets stuck in the emulator for Linux. CI runs it on Linux.
- Inside `Future.check()`, other `Future`s of the same core don't get a turn.

## What stage 3 showed

| Finding | What follows |
| --- | --- |
| The check for a `Future` also works for `Shared`: neither the start value nor `use` can take changeable data from outside, and `use` can't give any back. | Data in a `Shared` can only be reached with the lock, so its references are counted without atomic operations. |
| A `use` takes about 4 ns if no other `Future` wants the data, and 15 to 45 ns if up to 14 threads do nothing else. | Fine for small steps too |
| One thread can add data that another one removes. Then all free memory gathers in the lists of the second one. | Every 4,096 uses, a thread gives long lists back to all. After 20 million objects, a program still needs 2 MB. |
| Programs without threads are as fast as before, within 1%. | As planned |

Decided on the way:

- The lock is one of the system. A `Future` that waits for it blocks its thread, which is short because nothing can wait inside `use`.
- A `use` of the same `Shared` inside its own `use` stops the program with a message. Two that are taken in different orders can still lock forever; the documentation says so.
- Reading and writing files is allowed inside `use`, and then runs on the same thread.

## How it works

- **Memory:** before data goes to another thread, the compiler's code marks it and everything that it refers to as shared. This looks at each object once, because what is marked already ends the search. `== 1`, the test for changing data in place, is false for shared data, so it is copied before a change.
- **Free memory:** each thread of the system has its own lists. An object that another thread frees goes to the lists of that thread.
- **Threads:** a `Future` can start on any of them, and then stays there. So code can keep the address of its thread's memory, and libraries in C work as usual. A thread without work takes waiting starts from others.
- **Waiting:** `sleep` and time limits use one list of times for each thread. `input` and files block, so they run on extra threads.
- **Cancelling:** the memory of the cancelled work has to be freed, and jez has no exceptions. The compiler knows which functions can wait. After such a call, they check whether they are cancelled and return at once, like a hidden `?`.
- **What the compiler checks:** a `Future` can't use changeable data from outside, neither directly nor through a function that reads a value outside of functions. That covers `Mt` types, `Array`, objects of a class with an `mt`, and what holds one of them. For a function value or a trait, it looks at everything that can be behind it.

## Stages

Each one is a pull request of its own.

| Stage | Content | Done when |
| --- | --- | --- |
| 0 (done) | Memory for several threads: marks, lists for each thread, and no global state in the C files (texts that are being put together, `input`, files, zones, random numbers) | All tests also pass with a switch that turns this on for every program. Without it, the benchmarks don't change. |
| 1 (done) | `Future`, `await()`, stacks for ARM and x86-64, threads, `sleep`, the checks of the compiler | 100,000 sleeping `Future`s on macOS, nested ones never lock, and `slowSum` on all cores is at least 8 times as fast as on one of 14 |
| 2 (done) | Cancelling and time limits | Nothing leaks, wherever the work is cancelled |
| 3 (done) | `Shared` | Many `Future`s that count to a million together get the exact result |
| 4 | `Channel` | Nothing is lost or doubled with several senders and receivers. If every `Future` waits for another one, the program stops with a message. |
| 5 | `xs.parallel` | The same results as without it, and faster from a size that is measured |
| 6 | `Dataset` on all cores | The same rows in the same order as today, small ones not slower |

## Every pull request

- `sbt test` passes, with the check that all data is freed. The benchmarks without threads don't change.
- `ThreadSuite` runs programs in eight threads at once, also with clang's ThreadSanitizer, which finds data that two threads use without a lock.
- CI runs all tests twice: as they are, and with `JEZ_THREADS=several`.
- Random programs run many times with random pauses, and are compared with the same work on one thread.
- A documentation section with tested samples, and an updated `start/status.md`.
