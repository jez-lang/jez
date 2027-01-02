---
title: Coming from Scala
description: What is written differently in jez, what is missing on purpose, and what is new.
---

Much of jez reads like Scala 3 with braces. These are the differences that matter in the first days.

## Written differently

| Scala | jez | |
| --- | --- | --- |
| `val x = 1`, `var x = 1` | `vl x = 1`, `mt x = 1` | [Basics](/docs/language/basics/) |
| `def f(x: Int): Int = x` | `fn f(x: Int): Int = x` | The result type is only left out if it is `Unit` |
| `def f(): Unit = { … }` | `fn f() { … }` | [Only before a block](/docs/language/functions/#defining-a-function) |
| `people.map(_.name)` | `people.map(name)` | [For fields](/docs/language/functions/#fields-without-a-parameter), and `_.name` works too |
| `case class Point(x: Int)` | `record Point(x: Int)` | [Records](/docs/language/records/) |
| `Boolean` | `Bool` | |
| `Option[String]` | `String+` | [Missing values](/docs/language/errors/#missing-values) |
| `Either[Error, Int]` | `Result[Int, Error]`, with `Ok` and `Err` | The value comes first |
| `s"Hi $name"` | `"Hi $name"` | Every string can have values in it |
| `println(x)`, `print(x)` | `print(x)`, `printil(x)` | |
| `for x <- xs do …` | `for (x : xs) …` | [Loops](/docs/language/loops/) |
| `xs(0)`, `map("a")` | `xs[0]`, `map["a"]` | Also `xs[-1]` and `xs[1:3]` |
| `Array[Int](1, 2)`, `List[Int]` | The same | Type parameters are in square brackets too |
| `p.copy(address = p.address.copy(city = "X"))` | `p.copy(address.city = "X")` | |
| `xs.sortBy(_.age)`, `xs.mkString(", ")`, `xs.reverse` | `xs.sorted(_.age)`, `xs.join(", ")`, `xs.reversed` | |
| `ListBuffer`, `ArrayBuffer`, `mutable.Map` | `MtList`, `MtVector`, `MtMap` | What can change starts with `Mt` |
| `class A[+T]`, `class A[-T]` | `class A[out T]`, `class A[in T]` | [Generics](/docs/language/generics/#in-and-out) |
| `import a.b.{c as d}`, `import a.*` | `import a.b.c as d`, `import a.*` | |
| `x.pipe(f)`, `x.tap(f)` from `scala.util.chaining` | The same, without an import | [One step after another](/docs/language/more-functions/#one-step-after-another) |
| `extension (s: String) def shout: String = …` | `extension (s: String) { fn shout: String = … }` | [Extensions](/docs/language/extensions/) |

## Missing on purpose

| Not in jez | Instead |
| --- | --- |
| `null` | `T+` |
| Exceptions, `try` and `throw` | [`Result` and `?`](/docs/language/errors/#results). A mistake in the program, such as a wrong index, ends it |
| `implicit`, `given` and `using` parameters | [Traits as requirements](/docs/language/generics/#requirements), and [`inject`](/docs/language/services/) for the parts of a program |
| Classes that extend classes | [Traits](/docs/language/traits/), also with finished methods |
| `return`, `break` and `continue` | The last expression, [`for (x : xs while …)`](/docs/language/loops/#ending-a-loop-early), `find`, or a function of its own |
| Lambdas that change a variable outside | `foldLeft`, a loop, or [a `Shared`](/docs/library/sharing/) |
| Several lists of parameters | [`add(5, _)`](/docs/language/functions/#leaving-out-arguments) |
| A garbage collector | [Counted references](/docs/language/memory/). Objects that refer to each other in a circle need `weak` |
| Macros | The compiler makes JSON, SQL, routes and services by itself |

## New

| | |
| --- | --- |
| `0 < x < 10`, `x between 1 and 5`, `x in xs`, `x > any(limits)` | [Comparisons](/docs/language/comparisons/) |
| `Set(x % 3 for x : xs)` | [Comprehensions](/docs/language/loops/#comprehensions) |
| `for (x : xs) { … } else { … }` | `else` runs [if there was no round](/docs/language/loops/#when-there-was-no-round) |
| `load(path)?` | [Passes an error on](/docs/language/errors/#results) |
| `200m / 10s`, `start + 2 weeks` | [Units](/docs/library/units/) and [time](/docs/library/time/) |
| `text under Json.parse { json => … }` | [There and back](/docs/language/more-functions/#there-and-back) |
| `people.filter(age > 21)` | Columns by their names in a [Dataset](/docs/library/datasets/), and in [queries](/docs/library/sql/#queries-without-sql) for a database |
| `using(door) { … }` | [Closes something](/docs/library/cancelling/#cleaning-up), whatever happens |
| `trades.joinLatest(quotes, …)` | [Time series](/docs/library/time-series/) in a Dataset |
| `fn keepsTheSize(xs: Vector[Int])` after `@test` | Tests with [random inputs](/docs/start/tests/#random-inputs) |
| `@noAllocation`, `@noWaiting` | The compiler [checks these promises](/docs/language/memory/#functions-that-never-ask-for-memory) |
| `xs.lazy`, `xs.parallel` | One element after the other, or all [processor cores](/docs/library/concurrency/#parallel-collections) |

## The same program

This is how it looks together:

```jez
record Song(title: String, artist: String, seconds: Int)

trait Player {
  fn play(song: Song): Result[Unit, String]
}

class Speaker(longest: Int) extends Player {
  private mt played = 0

  fn play(song: Song): Result[Unit, String] =
    if (song.seconds > longest) Err("${song.title} is too long")
    else {
      played += 1
      print("$played. ${song.title} by ${song.artist}")
      Ok(())
    }
}

fn playAll(songs: List[Song], player: Player): Result[Int, String] = {
  for (song : songs) player.play(song)?
  Ok(songs.map(_.seconds).sum)
}

fn main(): Unit = {
  vl songs = List(Song("Blue", "Ann", 180), Song("Rain", "Bob", 240))
  print(playAll(songs, Speaker(longest = 300)))
  print(playAll(songs, Speaker(longest = 200)))
}
```

```text title="Output"
1. Blue by Ann
2. Rain by Bob
Ok(420)
1. Blue by Ann
Err(Rain is too long)
```

## What to watch out for

- **Whole numbers that get too big** stop a [development build](/docs/reference/commands/#development-and-release-builds), and wrap around only in a release build.
- **`Byte` has no sign.** It goes from 0 to 255, and [`SByte`](/docs/language/numbers/#small-numbers) is the one from -128 to 127.
- **`Map` and `Set` have no order.** Use `SortedMap`, or [`OrderedMap`](/docs/library/more-collections/#ordered-maps-and-sets) for the order in which something was added.
- **A `Result` or a `Future` that nothing uses** is an [error of the compiler](/docs/language/errors/#results-that-nobody-looks-at).
- **`"a" + 1` is an error.** Write `"a$n"`.
