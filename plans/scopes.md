# Plan: task scopes, time limits and cleanup

Work that belongs together ends together, a time limit covers everything inside it, and cleanup also runs if the work is cancelled.

## What is missing

Tried on 2026-12-26 with small programs:

| Today | Result |
| --- | --- |
| Two `Future`s, one gives an `Err` after 0.1 s, the other takes 1 s | `slow.await()? + quick.await()?` notices the error after 1 s |
| `await(20.milliseconds)` | Gives `None`, and the work goes on until its name ends |
| A function that calls `close()` after the work | `close()` doesn't run if the work is cancelled. Only things with code in C behind them, such as sockets and temporary files, clean up. |

## Decisions

Decided on 2026-12-26:

- **`Scope.run`** with `scope.start`, and `Future.all` as the short form for a collection.
- **`within(2.seconds) { … }`** is a limit around work. Nobody passes a deadline on.
- **`using(resource, close) { … }`** is a function. There is no `defer`.
- **Cleanup may wait,** for up to 5 seconds in total if the work is cancelled.

```jez
import jez.time.*

fn loadPage(id: Int): Result[Page, Error] = within(2.seconds) {
  Scope.run(scope => {
    vl user = scope.start { loadUser(id) }
    vl posts = scope.start { loadPosts(id) }
    Ok(Page(user.await(), posts.await()))
  })
}

fn copy(): Result[Unit, Error] =
  using(open("a")?, a => a.close()) { a =>
    using(open("b")?, b => b.close()) { b => b.write(a.read()?) }
  }
```

Chosen here, easy to change before their stage:

| Question | Answer |
| --- | --- |
| What `start` takes | Work that gives a `Result[T, Error]`. It gives back a `Task[T]`, whose `await()` gives the `T`. |
| The first `Err` | First in time. It cancels the function of the scope and all other tasks, and is the result of `run`. |
| The end of the function | With `Ok`, `run` waits for tasks that still run, and their `Err` counts too. With `Err`, it cancels them. |
| When `run` returns | Only after all of its tasks have ended, with their cleanup |
| A scope inside a task | Is cancelled with the task |
| A scope or task that is used after `run` | `start` stops the program. `await` gives the value if there is one, and otherwise stops the program or cancels the `Future` that calls it. |
| `Future.all(futures)` | Gives a `Result[Vector[T], E]` in the order of the collection. The first `Err` cancels the others. |
| The error of `within` | `TimeoutError`, an `Error` with the message "took longer than PT2S" |
| Nested limits | The shorter one counts. The error comes from the `within` whose time is up, so an outer one isn't mistaken for an inner one. |
| How much time is left | `Deadline.left` gives a `Duration+`. Tasks and `Future`s that start inside know it too. |
| Work that calculates without waiting | Ends at its next wait or `Future.check()`, as with `cancel()` |
| The timeouts of connections, clients and databases | Stay. What is shorter counts. |
| Changeable data from outside | Allowed in `within`, `using` and the function of a scope, because whoever calls them waits. Not in `start`, as in a `Future`. |
| A mistake that stops the program | Runs no cleanup. Temporary files and processes still end, as today. |
| Imports | `Scope` and `using` need none. `within`, `Deadline` and `TimeoutError` are in `jez.time`, like `sleep`. |

**An exception to "everything started inside is cancelled":** `within` cancels its own work, and with it all scopes, tasks and `Future`s that only this work refers to. A `Future` that is stored elsewhere goes on. Otherwise, a limit around one request would end the `Future` that reads for a shared connection of `Client` or a database, and break it for all others.

## How it works

- **A block behind a call** was already its last argument: `f(a) { … }` means `f(a, { … })`. Since stage 1 it is for the last parameter that needs a value, so it can follow names and defaults. `within` and `using` need no new syntax.
- **Borders:** today, cancelled work returns through all of its functions to the start of its `Future`. A new built-in function catches that earlier and gives `None`. `jez.core.Cancelling` already turns each function that can wait into one that gives a result or "cancelled", so a border only looks at that.
- **Each `within` is a `Limit`** in the list of its `Fiber`. `end_of` finds the nearest time at which something ends the work, and every wait ends there. Work stays on its own stack, so a `within` costs no `Future`, and it works in `main`. The first one starts the threads, as a `Future` does.
- **Cleanup has 5 seconds for each limit.** A `using` only gets more time from limits that began outside of its cleanup, so a `within` in the cleanup counts at once.
- **`using`** is a border that runs `close` and then goes on being cancelled. During `close`, the marks don't count until the 5 seconds are over. They count once for each `Future`, so nested cleanups share them.
- **The end of `main`** first cancels only the work with a `using`, and waits for its cleanup. All other `Future`s go on until then, because the cleanup can need them, such as the one that reads for a database.
- **A result that is there counts:** if something cancels the work while `close` runs after a block that has ended, `using` still gives its result, and the work ends at its next wait.
- **`Scope`** is written in jez on top: a `Shared` list of tasks, and a border without an end time. A task that fails stores its error, ends the border from its own thread, and cancels the other tasks.
- **Who waits for a failed task** ends too: the function of the scope and its tasks are cancelled already, cleanup in them ends at once, and another `Future` is cancelled. Only `main` and other code outside of the scope stop the program.

## Risks

- **Between opening and `using`:** if the work is cancelled just when `open` has got its answer, `close` doesn't run, because there is no resource yet. Memory, sockets and files are freed anyway. For a lock on a server, take it inside `using` and let `close` accept that it isn't there.
- **Functions of the library that hold off cancelling,** such as sorting, also hold off a limit until they are done.
- **A `using` around sorting whose function waits:** at the end of `main`, such work can't be left, so its `close` doesn't run, and the program ends 5 seconds later.
- **The end of the program** can take up to 5 seconds longer if cleanup waits.
- **Errors that aren't an `Error`,** such as a `String`, need `mapErr` inside `within` and a scope.
- **An `mt` variable from outside** can't be changed in these blocks, as in all functions today.

## Stages

| Stage | What | Done when |
| --- | --- | --- |
| 1, done | A block behind a call can follow named arguments and defaults. The rest was there already. | No program changes its meaning: only calls that were errors are new |
| 2, done | Borders in the compiler and in `futures.c`, `using` | A test cancels a program at each place where it can wait: each `close` runs exactly once, and nothing leaks |
| 3, done | `within`, `Deadline`, `TimeoutError` | Limits end waits for time, channels, network, processes and databases, also nested and in `main` |
| 4, done | `Scope`, `Task`, `Future.all` | The first error ends the rest at once, no races, nothing runs on after `run` |
| 5, done | Use them in the library where they replace code of its own, such as in `jez.process`, and write the guide | The suites for what changed pass on both systems. On Linux, that is still to do. |

**What it costs** (Mac, `--release`): programs without any of this are nearly as fast as before. A value that goes through a channel without anyone waiting takes about 33 ns instead of 30. Two `Future`s that wait for each other take 9.6 µs for each round, and one `Future` 12.2 µs, both within 1% of the version before stage 1. An empty `Scope.run` takes 0.17 µs, and one with two tasks 19.5 µs, against 19.3 µs for two plain `Future`s.

**What the library uses now:** the time limit of `jez.process` is a `within`, and temporary files and folders are closed by `using`. Before that, a `within` around one left it there until the end of the program. Connections, clients and databases keep their own timeouts, because those are for each step and not for the whole work.

Not part of this: `Future.first`, a limit on how many tasks run at once (`mapParallel` of streams has one), and retries.
