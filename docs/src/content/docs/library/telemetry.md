---
title: Traces and metrics
description: How long the parts of a request take, also across several programs, and counters, gauges and histograms for Prometheus and OpenTelemetry.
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

## Metrics

`Metrics` has numbers about the program, which several `Future`s can change at once. `prometheus` gives all of them as a text for Prometheus, for an address such as `/metrics`. The simplest one is a counter, which only goes up:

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

There are three kinds of metrics:

| | |
| --- | --- |
| `metrics.counter(name, help, labels…)` | A number that only goes up: `increment(values…)` and `add(amount, values…)` |
| `metrics.gauge(name, help, labels…)` | A number that goes up and down: `set(number, values…)` and `add(number, values…)` |
| `metrics.histogram(name, help, labels…)` | How often values fall into which range: `observe(value, values…)` and `time(work, values…)` |

The help says what the metric is, and can be left out. Labels split a metric into several series, one for each combination of their values. The values come in the order of the names:

```jez
import jez.telemetry.*

fn main(): Unit = {
  vl metrics = Metrics()
  vl requests = metrics.counter("http_requests_total", "Requests by method and status", "method", "status")
  requests.increment("GET", "200")
  requests.add(5L, "GET", "200")
  requests.increment("POST", "201")

  vl open = metrics.gauge("connections", "Open connections")
  open.set(3.0)
  open.add(-1.0)
  print(metrics.prometheus.trim)
}
```

```text title="Output"
# HELP http_requests_total Requests by method and status
# TYPE http_requests_total counter
http_requests_total{method="GET",status="200"} 6
http_requests_total{method="POST",status="201"} 1
# HELP connections Open connections
# TYPE connections gauge
connections 2.0
```

A label value can be any text, which is escaped as needed.

:::caution
Each new combination of label values takes memory for good, and the monitoring system has to keep a series for it. So ids, paths with ids and other texts without a small set of values don't belong into labels.
:::

Asking again for a name with the same kind and labels gives the same metric. Another kind or other labels stop the program, and so does a wrong number of label values. `increment` on `Metrics` is a counter without labels, which shares the same names.

## Histograms

A histogram counts values in buckets, each of which has the values up to its bound. From them, Prometheus estimates quantiles, such as the time that 99% of the requests stay below. `time` runs a block, counts the seconds that it takes, and gives its result:

```jez
import jez.telemetry.*

fn main(): Unit = {
  vl metrics = Metrics()
  vl sizes = metrics.histogramWithBuckets("order_items", "Items of an order", Vector(1.0, 5.0, 10.0))
  for (size : Vector(1.0, 3.0, 5.0, 12.0)) sizes.observe(size)
  print(metrics.prometheus.trim)

  vl took = metrics.histogram("request_seconds", "How long requests take", "route")
  print(took.time({
    // The work of a request.
    "found"
  }, "/users"))
}
```

```text title="Output"
# HELP order_items Items of an order
# TYPE order_items histogram
order_items_bucket{le="1.0"} 1
order_items_bucket{le="5.0"} 3
order_items_bucket{le="10.0"} 3
order_items_bucket{le="+Inf"} 4
order_items_sum 21.0
order_items_count 4
found
```

`histogram` has the buckets that are usual for Prometheus, for durations in seconds: 0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5 and 10. `histogramWithBuckets` takes your own, which have to increase and be finite. A bucket `+Inf` for all larger values is always there. The label `le` is the bound of a bucket, so a histogram can't have a label with this name.

The name of a metric has letters, digits, `_` and `:`, and doesn't start with a digit. A label name has no `:`, and doesn't start with `__`. A histogram also needs the names with `_bucket`, `_sum` and `_count` at the end. A wrong name or a negative amount for a counter stops the program. If the name of a counter comes from outside, use `tryIncrement`, which gives a `Result` instead.

## An address for Prometheus

This server measures its requests, and answers `/metrics` with the content type of the text format. The program is its own client, to show the result:

```jez
import jez.http.*
import jez.telemetry.*

fn main(): Result[Unit, Error] = {
  vl metrics = Metrics()
  vl requests = metrics.counter("http_requests_total", "Requests by route and status", "route", "status")
  vl took = metrics.histogram("http_request_seconds", "How long requests take", "route")

  vl server = Server(port = 0)
  server.around((request, next) => {
    // Only known paths get their own series.
    vl route = if (request.path == "/stock") "/stock" else "other"
    vl response = took.time(next(request), route)
    requests.increment(route, "${response.status}")
    response
  })
  server.get("/stock") { () => "12" }
  server.get("/metrics") { () => Response(200, Headers("Content-Type" -> "text/plain; version=0.0.4; charset=utf-8"), metrics.prometheus.toBytes) }
  vl address = server.open()?
  vl running = Future { server.run() }

  vl api = Client("http://$address")
  api.get("/stock")?
  api.get("/stock")?
  vl answer = api.get("/metrics")?
  print(answer.headers.get("Content-Type"))
  print(answer.text?.split("\n").filter(line => line.startsWith("http_requests_total{") || line.startsWith("http_request_seconds_count")))
  server.stop()
  running.await()
}
```

```text title="Output"
Some(text/plain; version=0.0.4; charset=utf-8)
Vector(http_requests_total{route="/stock",status="200"} 2, http_request_seconds_count{route="/stock"} 2)
```

## Metrics for a collector

`Otlp` can also send the metrics to a collector, in one request:

```jez
import jez.telemetry.*

fn main(): Unit = {
  vl metrics = Metrics()
  metrics.counter("orders_total", "Orders").increment()
  vl collector = Otlp("shop", "http://127.0.0.1:4318")
  // The program also works if no collector is there.
  vl _ = collector.sendMetrics(metrics)
}
```

Each `sendMetrics` has all that has been counted since the metric was created, so a lost request only delays the numbers. It is an error if the collector doesn't take all of them.

## Send on a timer

`start` gives a sender, which sends spans and metrics by itself. `add` gives it a span and never waits for the network. Every 10 seconds, or as `every` says, it sends the waiting spans and all metrics, and it sends spans earlier once 512 of them wait. Here, a server of the program stands in for the collector:

```jez
import jez.http.*
import jez.telemetry.*
import jez.time.*

fn main(): Result[Unit, Error] = {
  vl server = Server(port = 0)
  server.post("/v1/traces") { () =>
    print("spans arrive")
    Response.ofText("{}")
  }
  server.post("/v1/metrics") { () =>
    print("metrics arrive")
    Response.ofText("{}")
  }
  vl address = server.open()?
  vl running = Future { server.run() }

  vl metrics = Metrics()
  vl orders = metrics.counter("orders_total", "Orders")
  vl collector = Otlp("shop", "http://$address")
  using(collector.start(metrics = Some(metrics), every = 5.seconds)) { sender =>
    for (n : 1 to 3) {
      vl span = Span.start("order")
      orders.increment()
      sender.add(span.finish())
    }
    print("orders are done")
  }
  server.stop()
  running.await()
}
```

```text title="Output"
orders are done
spans arrive
metrics arrive
```

`stop()` sends what is left once and ends the sender, and `using` calls it. Without it, the last spans can be missing when the program ends. `flush()` sends now, and gives a `Result`.

The sender never stops the program because the collector has a problem:

- If there is no connection, no answer in time, or the status 429, 502, 503 or 504, the spans wait for the next time. After other errors, they are dropped.
- Up to 10000 spans wait, or as many as `most` says. More are dropped. `dropped` counts all spans that were dropped.
- `failed` gets each error. Without it, the sender writes the first one on the error output.

A collector can get the same spans twice if its answer is lost. The limit of each request is the `timeout` of the `Otlp`, so `stop()` can take a few times as long if the collector doesn't answer.

The API has everything about [`jez.telemetry`](/docs/api/jez.telemetry/).
