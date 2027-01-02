---
title: Logs
description: Messages about what a program does, as lines of JSON.
---

A `Logger` from `jez.logging` writes a line of JSON for each message:

```jez
import jez.logging.*

fn main(): Unit = {
  vl log = Logger.file("shop.log").withField("service", "orders")
  log.info("received", "order" -> "42")
  log.debug("nobody sees this")
}
```

After that, `shop.log` has this line:

```json
{"time":"2026-12-27T08:05:02.220131Z","level":"Info","message":"received","fields":{"service":"orders","order":"42"}}
```

The levels are `Debug`, `Info`, `Warn` and `Error`. Without anything else, a logger writes messages from `Info` on. `Logger(least = Level.Debug)` writes all of them.

`withField` gives a logger that adds a field to each line, for example the number of a request. The old one stays the same.

## Where the lines go

`Logger.file(path)` adds them to a file, and `Logger()` prints them. A `sink` of your own gets each line without its end:

```jez
import jez.json.*
import jez.logging.*

fn show(line: String): Result[Unit, Error] = {
  vl event = Json.read[LogEvent](line)?
  print("${event.level}: ${event.message} ${event.fields}")
  Ok(())
}

fn main(): Unit = Logger(sink = line => show(line)).warn("slow", "ms" -> "1200")
```

```text title="Output"
Warn: slow Map(ms -> 1200)
```

## When a line can't be written

`debug`, `info`, `warn` and `error` give nothing back, and the program goes on if the sink fails, for example because the disk is full. The first time, the program says so on the error output. After that it stays quiet, even if more lines are lost.

`log` takes the level as its first value and gives a `Result`, for a line that must not get lost:

```jez
import jez.logging.*

fn main(): Result[Unit, Error] = {
  vl log = Logger.file("payments.log")
  log.log(Level.Info, "paid", "order" -> "42")?
  Ok(())
}
```

## Without waiting for the disk

`AsyncLog` writes the lines on another thread. Several `Future`s can use its `logger` at the same time:

```jez
import jez.logging.*

fn main(): Result[Unit, Error] = {
  vl output = AsyncLog(Logger.file("orders.log"))
  vl log = output.logger
  for (order : 1 to 3) log.info("received", "order" -> "$order")
  output.close()
}
```

Up to 1024 lines wait for the disk, or as many as `capacity` says. If there are more, the logger waits too, so no line gets lost. `close()` waits until all lines are written, and gives the first error of that. Without it, the last lines can be missing when the program ends.

The API has everything about [`jez.logging`](/docs/api/jez.logging/).
