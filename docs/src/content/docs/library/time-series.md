---
title: Time series
description: Rows with a time, such as prices, measurements and log lines, in a Dataset.
---

Prices, measurements and log lines are rows with a time. They are [Datasets](/docs/library/datasets/) like any other, with a few steps for the time. The types of times are in [`jez.time`](/docs/library/time/).

## Groups by interval

`floor` gives the start of the interval in which a time is. A calculated column of `groupBy` gets a name with `as`, which `agg` and the steps behind it know:

```jez
import jez.time.*

record Reading(sensor: String, at: Instant, value: Int)

fn reading(sensor: String, time: String, value: Int): Reading =
  Reading(sensor, Instant.parse("2026-05-01T$time:00Z").getOrElse(Instant.epoch), value)

fn main(): Unit = {
  vl readings = Dataset(reading("a", "10:02", 4), reading("a", "10:11", 6), reading("a", "10:20", 5), reading("b", "10:05", 9))
  vl quarters = readings.groupBy(sensor, at.floor(15.minutes) as start).agg(sensor, start, avg(value) as mean)
  for (row : quarters.sorted(sensor, start)) print("${row[0]} ${row[1]} ${row[2]}")
}
```

```text title="Output"
a 2026-05-01T10:00:00Z 5.0
a 2026-05-01T10:15:00Z 5.0
b 2026-05-01T10:00:00Z 9.0
```

The name has to be a new one. It can't be the name of a field.

## The closest earlier row

`joinLatest` gives each row on the left the closest row of another dataset, such as the price that was known at the time of a trade:

```jez
import jez.time.*

record Trade(symbol: String, at: Time, count: Int)
record Quote(symbol: String, at: Time, price: Int)

fn main(): Unit = {
  vl trades = Dataset(Trade("A", Time(10, 0), 5), Trade("A", Time(10, 30), 2), Trade("B", Time(10, 30), 1))
  vl quotes = Dataset(Quote("A", Time(9, 59), 100), Quote("A", Time(10, 15), 103), Quote("B", Time(11, 0), 50))
  vl joined = trades.joinLatest(quotes, (t, q) => t.symbol == q.symbol && t.at >= q.at)
  for (pair : joined) print("${pair[0].symbol} ${pair[0].at} ${pair[1].map(_.price)}")
}
```

```text title="Output"
A 10:00 Some(100)
A 10:30 Some(103)
B 10:30 None
```

The result has each row on the left once, in the same order. The right side of a pair is `None` if no row fits.

The condition has any number of `==` and exactly one of `>=`, `>`, `<=` and `<` between a value of each side. `>=` and `>` find the closest earlier row, `<=` and `<` the closest later one. If several rows on the right have the same time, the last one of them counts. Neither side has to be sorted.

The left side can be a [`ChunkedDataset`](/docs/library/dataset-files/). To leave out partners that are too old, use `filter` or `map` behind it.

## Gaps

`fillGaps(time, step, keys)` adds a row for each interval that has none. For each group of keys, it gives a row for each step from its first time to its last one: the time, the keys, and the row that is there or `None`.

```jez
import jez.time.*

record Visit(page: String, hour: Time, count: Int)

fn main(): Unit = {
  vl visits = Dataset(Visit("home", Time(8, 0), 3), Visit("home", Time(11, 0), 7))
  vl start = DateTime(Date(2026, 5, 1), Time(0, 0))
  vl hours = visits.map((page, DateTime(start.date, hour) as at, count))
  for (row : hours.fillGaps(at, 1.hours, page)) print("${row[0].time} ${row[1]} ${row[2].map(x => x[2])}")
}
```

```text title="Output"
08:00 home Some(3)
09:00 home None
10:00 home None
11:00 home Some(7)
```

The time is an `Instant`, a `DateTime` or a `Date`, and the step a `Duration`, such as `15.minutes`. For a `Date`, the step is whole days, such as `1.days`. The times have to be those that `floor(step)` gives. If they aren't, the program stops: use `groupBy` with `floor` first. Days have to be a whole number of steps after the first one of their group. Groups come in the order of their first row, and the times in a group go up.

## The last value that is there

`lastKnown` takes an optional value in a [window](/docs/library/datasets/#windows) with `orderBy`. It gives the value of the row, or of the closest row before it that has one:

```jez
fn main(): Unit = {
  vl prices = Dataset((1, Some(10)), (2, None), (3, None), (4, Some(12)))
  print(prices.map((_[0], lastKnown(_[1]).over(Window.orderBy(_[0])))))
}
```

```text title="Output"
Dataset((1, Some(10)), (2, Some(10)), (3, Some(10)), (4, Some(12)))
```

Behind `fillGaps`, this fills the gaps with the value before them.

## Moving windows

`within(length)` limits a window to the time before each row. The window of a row has the rows of its group whose time is later than its own time minus the length, up to the row and those with the same time.

```jez
import jez.time.*

record Reading(at: Time, value: Int)

fn main(): Unit = {
  vl readings = Dataset(Reading(Time(10, 0), 4), Reading(Time(10, 40), 6), Reading(Time(11, 0), 2), Reading(Time(13, 0), 8))
  vl lastHour = Window.orderBy(at).within(1.hours)
  print(readings.map((sum(value).over(lastHour), max(value).over(lastHour))))
}
```

```text title="Output"
Dataset((4, 4), (10, 6), (8, 6), (8, 8))
```

The window needs one column in `orderBy` that holds a time, going up: an `Instant`, a `DateTime`, a `Date` or a `Time`. The length is a `Duration`, and for a `Date` whole days. These work with it: `sum`, `avg`, `count`, `min`, `max`, `first`, `last` and `countDistinct`. A long window takes no longer than a short one.

A moving `sum` or `avg` of decimal numbers such as `Double` can differ in the last digits from the sum of the same rows one after another, because it adds them in another order.
