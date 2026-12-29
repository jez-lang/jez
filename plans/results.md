# Plan: a Result that nobody looks at is an error

A line such as `File("log.txt").write("done")` can fail, and then the program goes on as if nothing had happened. The compiler should reject it, as it already does for a `Future` that nobody waits for.

Nothing of this is built yet.

## The rule

A value of the type `Result` that nothing uses is an error, in a program's own files and tests.

| Written | Today | Then |
| --- | --- | --- |
| `file.write("a")` as a line | Goes on | Error |
| `xs.foreach(x => file.write(x))`, and any other lambda that gives a `Unit` | Goes on | Error |
| `for (x : xs) file.write(x)`, `repeat`, `while`, a branch of an `if` or `match` whose value isn't used | Goes on | Error |
| `fn main(): Unit = work()`, where `work` gives a `Result` | Ends with status 0 after an `Err` | Error |
| `file.write("a")?` | Passes the error on | The same |
| `vl _ = file.write("a")` | Goes on | The same. This is how to ignore one on purpose. |
| A line that gives an optional | Goes on | The same. A missing value isn't a failure. |

> `write` can fail, and nothing looks at its Result. Put '?' behind it to pass the error on, or 'vl _ =' in front to ignore it

It is an error and not a warning, because jez has no warnings, and because hardly anybody else has programs yet that it could break.

## What it would hit

Counted on 2026-12-29 with a compiler that only noted each place:

| Where | Places |
| --- | --- |
| Library and packages, in their own code | 30 at most, nearly all `Connection.write` and ends of transactions |
| The 322 samples and pages of the documentation | About 20 |
| 14 of the test suites: files, processes, streams, web, sockets, SQL, network, scopes, logs and others | About 100. `ServerSuite`, `HttpSuite`, `SocketSuite` and `LoggingSuite` have the most. |

Not counted: tests that need Docker, the other test suites, the tests in the folders of the packages, `benchmarks`, and programs of others.

One group is no mistake: **log lines**. `log.info("started")` gives a `Result`, and the documentation says that most programs don't look at it. With the rule alone, each line of a log would need `vl _ =`.

## Decisions to make

1. **Logs.** Recommended: `debug`, `info`, `warn` and `error` give `Unit`. The first line that can't be written is reported once on the error output, so a full disk doesn't stay unseen. `log(level, …)` still gives the `Result`, and `AsyncLog.close()` the first error. The alternative is an annotation for functions whose result may be ignored, but then every library can switch the rule off for its users.
2. **Counters.** `Metrics.increment` only fails for a wrong name or a negative amount, which are mistakes in the program. Recommended: it gives `Unit`, and such a mistake stops the program, as an index that doesn't exist does. `tryIncrement` gives the `Result`, for names that come from outside.
3. **Packages of others.** Recommended: the rule holds for the project's own files, not for its dependencies. Otherwise a published version that worked would stop to compile with a new compiler, and only its author could change that.

## Stages

| Stage | What | Checked by |
| --- | --- | --- |
| 1 | The rule in `Bodies.notForgotten`. Two places don't ask it yet: branches of which only one gives `Unit`, and lines in the body of a class. Dependencies are left out. | New cases in `ResultSuite`: each row of the table above, also inside generic functions and in tests |
| 2 | Logs and counters as decided | `LoggingSuite`, and the tests of `jez.telemetry`. A sink that fails gives one message and no more. |
| 3 | The library, the packages, benchmarks, samples and tests. Each place gets `?` if the error matters, and `vl _ =` with a reason if it doesn't. Real mistakes that show up are fixed, not silenced. | The suites of what changed, `jez check` and `jez test` in each package |
| 4 | The editor offers both fixes: `?`, only where the function can return the error, and `vl _ =` | The suite of the language server |
| 5 | The section "Results that nobody looks at" in `errors.md`, the pages about logs and telemetry, the changelog, and version 0.4.0 | `DocsSuite` |

Stages 1 to 3 have to land together, because the library and the samples don't compile in between.

## Found on the way

**A crash of the compiler ends with status 0.** `Main` starts with `status = 0` and only sets it when the command returns, so after an unexpected exception a script or CI takes the build for a success. It should start with 1. This is one line, and doesn't depend on the rest.

## Not part of this

- `xs.map(x => file.write(x))` as a line loses a whole `Vector` of results. The rule would have to look into types, and a line with an unused `map` is a mistake of its own.
- Other unused values, such as `1 + 1`.
