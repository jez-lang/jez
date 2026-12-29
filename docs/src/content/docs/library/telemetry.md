---
title: Traces and counters
description: How long the parts of a request take, also across several programs.
---

`jez.telemetry` measures how long work takes. A span is a piece of work, and the spans of one request are a trace:

```jez
import jez.telemetry.*

fn main(): Result[Unit, Error] = {
  vl request = Span.start("checkout")
  vl query = request.child("find the order")
  vl found = query.finish("db.system" -> "postgresql")
  vl done = request.finish()
  print(found.span.trace == done.span.trace)
  print(done.end >= found.end)
  Ok(())
}
```

```text title="Output"
true
true
```

`fail("no such order")` ends work that has failed.

## Send them

`Otlp` sends spans to a collector that speaks OpenTelemetry, by default to the one on this computer:

```jez
import jez.telemetry.*

fn main(): Unit = {
  vl collector = Otlp("shop", "http://127.0.0.1:4318")
  vl span = Span.start("checkout")
  // The program also works if no collector is there.
  vl _ = collector.send(Vector(span.finish()))
}
```

Each `send` is one request, so give it many spans at once. Keep the `Otlp` for the next ones, because it keeps its connection too. Nothing is sent again after an error.

## Several programs

The header `traceparent` tells the next program which trace a request belongs to. Its spans then appear below yours:

```jez
import jez.http.*
import jez.telemetry.*

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 0)
  server.get("/stock") { request =>
    vl span = Span.start("stock", request.headers.get("traceparent").getOrElse(""))
    Response.ofText(span.trace)
  }
  vl address = server.open()?
  vl running = Future { server.run() }

  vl order = Span.start("order")
  vl answer = Client("http://$address").get("/stock", headers = Headers("traceparent" -> order.traceparent))?
  print(answer.text? == order.trace)
  server.stop()
  running.await()
}
```

```text title="Output"
true
```

Without the header, or with a wrong one, `Span.start` begins a new trace. If the other program has decided not to record a trace, `isSampled` is false, and `send` leaves its spans out.

## Counters

`Metrics` counts, also from several `Future`s at once. `prometheus` gives all counters as a text for Prometheus, for an address such as `/metrics`:

```jez
import jez.telemetry.*

fn main(): Unit = {
  vl metrics = Metrics()
  metrics.increment("orders_total")
  metrics.increment("orders_total", 2L)
  print(metrics.prometheus.trim)
}
```

```text title="Output"
# TYPE orders_total counter
orders_total 3
```

The name of a counter has letters, digits, `_` and `:`, and doesn't start with a digit. Another name or a negative amount stops the program. If the name comes from outside, use `tryIncrement`, which gives a `Result` instead.

The API has everything about [`jez.telemetry`](/jez/api/jez.telemetry/).
