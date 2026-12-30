---
title: Spans
description: Ranges of time or numbers, which are taken or free, and what holds in them.
---

Bookings, opening hours, prices for a season and reserved addresses are all spans: they have a start and an end. `jez.collections` has a type for each question about them:

| Question | Type |
| --- | --- |
| Which spans are taken, and which are free? | [`RangeSet`](#sets-of-spans) |
| Which value holds at this point? | [`RangeMap`](#values-for-spans) |
| Which entries are there at this point, if they can overlap? | [`IntervalIndex`](#spans-that-overlap) |

## Spans

A `Span` is everything from a start up to an end. The start belongs to it, and the end doesn't. So `Span(1, 4)` has 1, 2 and 3, and it touches `Span(4, 6)` without overlapping it. The ends can have any type with an order: numbers, strings, tuples or your own types with `Ordered`.

```jez
import jez.collections.Span

fn main(): Unit = {
  vl morning = Span(9, 12)
  print(morning.contains(9))
  print(morning.contains(12))
  print(morning.overlaps(Span(11, 14)))
  print(morning.overlaps(Span(12, 14)))
  vl Span(start, end) = morning
  print(end - start)
}
```

```text title="Output"
true
false
true
false
3
```

A span whose start and end are the same is empty. The collections below stop the program if a span ends before it starts:

```jez
import jez.collections.{Span, RangeSet}

fn main(): Unit = {
  vl booked = RangeSet[Int]()
  print(booked.append(Span(12, 9)))
}
```

```text title="The program stops"
test.jez:5:9: the end of a span can't come before its start
```

## Sets of spans

A `RangeSet` holds everything in some spans. Spans that overlap or touch become one, and removing something can cut a span in two:

```jez
import jez.collections.{Span, RangeSet}

fn main(): Unit = {
  vl booked = RangeSet.from(List(Span(9, 11), Span(10, 12), Span(14, 16)))
  print(booked)
  print(booked.contains(11))
  print(booked.gaps(Span(8, 18)))
  print(booked.overlaps(Span(12, 14)))
  print(booked.removed(Span(10, 11)))
}
```

```text title="Output"
RangeSet(Span(9, 12), Span(14, 16))
true
RangeSet(Span(8, 9), Span(12, 14), Span(16, 18))
false
RangeSet(Span(9, 10), Span(11, 12), Span(14, 16))
```

`for`, `size` and `map` go through the spans, in order. Finding, adding and removing take logarithmic time for each span that they touch.

| Method | Result |
| --- | --- |
| `contains(x)` | Whether something is in one of the spans |
| `spanAt(x)` | The span that something is in, as an optional |
| `covers(span)` | Whether all of a span is in the set |
| `overlaps(span)` | Whether any part of a span is in the set |
| `append(span)`, `removed(span)` | With or without everything in a span |
| `gaps(span)` | The parts of a span that are not in the set |
| `set + spans` | Everything in either one |
| `intersect(spans)`, `diff(spans)` | What is in both, or only in this set |
| `isSubsetOf(spans)` | Whether the other one has everything in this set |
| `headOption`, `last` | The first and the last span |

## Values for spans

A `RangeMap` has a value for each span. A new value replaces what was in its span:

```jez
import jez.collections.{Span, RangeMap}

fn main(): Unit = {
  vl prices = RangeMap[Int, String]().updated(Span(0, 24), "normal").updated(Span(1, 5), "low")
  print(prices[3])
  print(prices[5])
  print(prices.get(24))
  print(prices)
}
```

```text title="Output"
low
normal
None
RangeMap(Span(0, 1) -> normal, Span(1, 5) -> low, Span(5, 24) -> normal)
```

Two spans that touch stay separate, even if their values are equal.

| Method | Result |
| --- | --- |
| `map[x]`, `get(x)` | The value at some point. `[]` stops the program if there is none, and `get` gives an optional. |
| `contains(x)` | Whether there is a value |
| `spanAt(x)` | The span around a point that has the value, as an optional |
| `updated(span, value)`, `append(pair)` | With a value for everything in a span |
| `removed(span)` | Without the values in a span |
| `map + pairs` | With several spans and their values |
| `keys` | Where there are values, as a `RangeSet` |
| `values` | The values as a `Vector`, in the order of the spans |
| `headOption`, `last` | The first and the last span, with their values |

## Spans that overlap

An `IntervalIndex` has a span for each key. Unlike in the types above, the spans can overlap, and each one stays as it is:

```jez
import jez.collections.{Span, IntervalIndex}

fn main(): Unit = {
  vl meetings = IntervalIndex.from(List("review" -> Span(9, 11), "lunch" -> Span(12, 13), "call" -> Span(10, 12)))
  print(meetings.containing(10))
  print(meetings.overlapping(Span(11, 13)))
  print(meetings.updated("lunch", Span(13, 14)).overlapping(Span(12, 13)))
}
```

```text title="Output"
Vector((review, Span(9, 11)), (call, Span(10, 12)))
Vector((call, Span(10, 12)), (lunch, Span(12, 13)))
Vector()
```

The results are in the order of the starts. Of equal starts, the one that was added first comes first. An index finds a few spans among many without looking at all of them.

| Method | Result |
| --- | --- |
| `containing(x)` | The keys and spans at some point |
| `overlapping(span)` | The keys and spans that have something in common with a span |
| `index[key]`, `get(key)` | The span of a key. `[]` stops the program if the key isn't there, and `get` gives an optional. |
| `contains(key)` | Whether the key is there |
| `updated(key, span)`, `append(pair)` | With a key added or its span changed |
| `removed(key)` | Without the key |
| `index + pairs` | With several keys and their spans |
| `keys` | The keys as a `Set` |
