---
title: The jez language
description: What jez is, what a program looks like, and where to find what in these pages.
---

jez is a programming language with syntax close to Scala's, compiled to native code. It supports both object-oriented and functional styles. Its goal is speed close to C++ and Rust, and always faster than Scala, Java and Kotlin.

This program reads orders, sorts out the wrong ones, and adds up the rest:

```jez
enum Size { case Small, Large }

record Order(tea: String, size: Size, count: Int) {
  fn price: Decimal = count.toDecimal * (if (size == Large) Decimal("6.50") else Decimal("4.20"))
}

fn parse(line: String): Result[Order, String] = line.split(" ") match {
  case Vector(tea, size, count) => {
    vl number = count.toInt.toResult("'$count' is no number")?
    Ok(Order(tea, if (size == "large") Large else Small, number))
  }
  case _ => Err("'$line' has a part too many or too few")
}

fn main(): Unit = {
  vl orders = MtVector[Order]()
  for (line : List("mint small 2", "rooibos large 1", "mint large some", "mint large 3")) parse(line) match {
    case Ok(order)    => orders.add(order)
    case Err(problem) => print("skipped: $problem")
  }
  for (tea, all : orders.groupBy(_.tea).toSortedMap) print("$tea: ${all.map(_.price).sum}")
}
```

```text title="Output"
skipped: 'some' is no number
mint: 27.90
rooibos: 6.50
```

- **Nothing is missing by surprise.** There is no `null` and there are no exceptions. A value that can be missing has the type `Order+`, and what can fail gives a `Result`.
- **No garbage collector.** Data is freed as soon as nothing uses it, and you write nothing for that.
- **No data races.** The compiler rejects programs in which two threads could change the same data.
- **Much is included:** JSON, HTTP servers and clients, SQL, dates, units, tables larger than the memory, time series, logs and metrics, tests, a formatter, a debugger and support for editors.

## Where to find what

| You want to … | Go to |
| --- | --- |
| try jez without installing it | [Playground](/docs/playground/) |
| install jez and run something | [Your first program](/docs/start/first-program/) |
| try something line by line | [REPL in the browser](/docs/browser-repl/), or [`jez repl`](/docs/start/repl/) |
| see the language in ten minutes | [A tour of jez](/docs/start/tour/) |
| know what differs from Scala | [Coming from Scala](/docs/start/from-scala/) |
| learn the language step by step | [Basics](/docs/language/basics/), and the pages after it |
| build something with several files, packages and tests | [Projects](/docs/start/projects/) |
| write a web server | [HTTP servers](/docs/library/http/), and the [web shop](/docs/language/services/#a-web-shop) |
| work with tables and files | [Datasets](/docs/library/datasets/), [time series](/docs/library/time-series/) and [JSON](/docs/library/json/) |
| run work at the same time | [Concurrency](/docs/library/concurrency/) and [sharing data](/docs/library/sharing/) |
| watch a running program | [Logs](/docs/library/logging/), and [traces and metrics](/docs/library/telemetry/) |
| find a mistake or a slow loop | [Tests](/docs/start/tests/), the [debugger](/docs/reference/commands/#debugging) and [reports on loops](/docs/reference/commands/#why-is-this-loop-slow) |
| connect to Kafka, Redis, S3 and others | [Packages](/docs/packages/overview/) |
| look up a sign, a word, an annotation or a command | [Signs and words](/docs/reference/syntax/), [annotations](/docs/reference/annotations/) and [commands](/docs/reference/commands/) |
| look up a function | [The API](/docs/api/jez/) |

## How to read these pages

jez is still being built. Everything on these pages works today: every change to jez compiles and runs the samples, and compares what they print with the output shown. Only samples that need another system, such as Kafka, are compiled and not run. [What works today](/docs/start/status/) lists all parts, and the few that are decided but still missing. The pages can be ahead of the version that you have installed: [Changes](https://github.com/jez-lang/jez/blob/main/CHANGELOG.md) lists under "Next" what only the next one has.

**Run** below a sample runs it in your browser, and **Edit in the playground** opens it in an editor. Tests, and samples that need files, a network, a database or a package, have no button.

Short samples leave out `main`. Put their code inside `fn main(): Unit = { ... }` to try them on your computer. In the playground, they have it already.
