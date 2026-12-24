# Plan: concurrency

`Future`, `Shared`, `Channel`, parallel collections, and a `Dataset` that uses all cores. All stages are built.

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

The compiler sees the whole program. **One that uses no `Future`, `parallel` or `Dataset` keeps today's code and pays nothing.**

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

## What stage 4 showed

| Finding | What follows |
| --- | --- |
| The library keeps the values, and C keeps their number, the lock and who waits. Waiting and taking a value are two steps, so nothing holds the lock while it can be cancelled. | Cancelling at any place frees everything, tested as in stage 2 |
| A receiver that is cancelled just after a value has woken it would leave that value lying while others wait. | It wakes the next one, or takes the value first. |
| One number counts everything that doesn't wait for others: `Future`s, `main`, and what sleeps or waits for the system. At 0, nothing can ever go on. | `main` stops the program and says where it waits. It is changed together with the number of `Future`s, so this costs nothing measurable. |
| A value takes about 0.12 µs from one `Future` to another. If both have to wait for each one, it takes about 5 µs there and back on two cores, and 0.2 µs on one. | Larger channels are faster |

Decided on the way:

- A channel has room for at least one value. Go's channels without room would add a second way of waiting for little use.
- `send` into a closed channel stops the program, as a mistake. Closing twice is fine.
- `for` with `yield` gives a `Vector`.
- Only the case that all wait is found. If some wait forever while others work, or two `Shared`s lock each other out, nothing reports it.
- There is no way yet to wait for several channels at once, or for a value with a time limit.

## What stage 5 showed

On 14 workers, with `map`:

| Finding | What follows |
| --- | --- |
| Large work is up to 10 times as fast. Work of 0.1 ms in total is as fast as before, and of 0.3 ms about 3 times as fast. | The caller starts alone, and only calls other threads if it isn't done after 0.03 ms. So small collections cost nothing measurable, and the function doesn't have to be estimated. |
| `x => x + 1` on a million elements takes 0.7 instead of 0.2 ms, because putting the parts together costs more than the work. | The documentation says so. |
| Texts are only twice as fast, for the same reason. | Building the parts in their final place could help, but cancelling must then handle the gaps. |
| If all workers are busy, the caller does all parts by itself. | It waits for the parts and not for the helpers, so it never waits for a free core. |

Decided on the way:

- `parallel` is no type of its own. It stands before each operation, and the result is a usual collection of the same kind.
- The elements and what the function uses from outside can't be changeable. The results can, because each has only one owner.
- `sum` adds decimal numbers on one core, so that the result stays the same.
- In a development build, a sum of whole numbers can get too big in a part where it wouldn't in the usual order, or the other way round.

## What stage 6 showed

Milliseconds for 2 million rows, with 1, 4 and 14 workers:

| Step | 1 | 4 | 14 |
| --- | --- | --- | --- |
| Making texts with `map` | 48 | 15 | 6 |
| `sorted` | 42 | 14 | 10 |
| `join` with 101 rows | 29 | 10 | 4 |
| `agg` with 1,009 groups | 13 | 5.5 | 4.4 |
| `agg` with 2 million groups | 37 | 11 | 9 |
| `agg` with a text as the key | 25 | 18 | 18 |
| `toVector` | 8.8 | 5.7 | 5.2 |
| `filter` on numbers | 0.9 | 0.5 | 0.9 |

The benchmark `datasets` takes 60% less time. Datasets of 1,000 and 5,000 rows are as fast as before, within 8%.

| Finding | What follows |
| --- | --- |
| Threads that count references to the same few objects wait for each other. This made some steps slower than with one thread. | The columns of a dataset are one object now, not one array for each. A function that only reads a part of its argument, such as `_.name`, is replaced by that part (`Inlining.scala`). In a join with few rows on the right, each block of rows gets its own copies of their texts. |
| On macOS, `snprintf` and `strtod` use a lock for all threads, so making texts of decimal numbers was slower with more threads. | Numbers with up to 15 digits don't need them any more. This is also 7 times as fast with one thread. |
| Adding up the groups of each thread at the end would change the last digits of decimal sums. | Each group belongs to one thread, which sees its rows in the usual order. So the result is exactly the same. |
| A text as the key gains little, because its memory lies apart from the columns. | Storing each different text of a column once could help |

Decided on the way:

- It needs no `parallel`. The compiler finds out for each step whether anybody could notice that several threads do it: whether it prints, waits, uses random numbers, the time or files, or uses something changeable. Such a step and the rest of its chain stay on one thread.
- The caller starts alone, and only calls other threads after 0.03 ms, and if the rest seems to take 0.1 ms or more.
- A program with a `Dataset` is always prepared for several threads. This costs up to 19% in code that has nothing to do with the `Dataset`, as for a `Future`.
- `take`, `groupBy(...).toMap`, the calculation of windows, and reading CSV files stay on one thread.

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
| 4 (done) | `Channel` | Nothing is lost or doubled with several senders and receivers. If every `Future` waits for another one, the program stops with a message. |
| 5 (done) | `xs.parallel` | The same results as without it, and faster from a size that is measured |
| 6 (done) | `Dataset` on all cores | The same rows in the same order as today, small ones not slower |

## Every pull request

- `sbt test` passes, with the check that all data is freed. The benchmarks without threads don't change.
- `ThreadSuite` runs programs in eight threads at once, also with clang's ThreadSanitizer, which finds data that two threads use without a lock.
- All tests run twice on the own computer: as they are, and with `JEZ_THREADS=several`. CI does the same on x86-64, but only when someone starts it.
- Random programs run many times with random pauses, and are compared with the same work on one thread.
- A documentation section with tested samples, and an updated `start/status.md`.
