---
title: More about functions
description: Arguments that run later, calls without a dot, under, and types inside functions.
---

Most programs get by with what [Functions](/jez/language/functions/) describes. This page has what makes some code shorter, and helps to write functions that feel like a part of the language.

## Arguments that may not be needed

An argument for a parameter with `=>` is evaluated only when the function uses it, and again each time:

```jez
fn unless(condition: Bool, body: => Unit): Unit = if (condition) () else body

fn main(): Unit = {
  unless(true, print("never"))
  unless(false) {
    print("printed")
  }
}
```

```text title="Output"
printed
```

Such an argument is like a lambda, so it can't assign to variables outside it.

## Calls without a dot

Only a method marked `infix` can be called without a dot.

```jez
record Team(size: Int) {
  infix fn plus(more: Int): Team = Team(size + more)
}

fn main(): Unit = print(Team(3) plus 2)
```

```text title="Output"
Team(5)
```

## There and back

Some changes are easier in another form of a value: a text of JSON as a `Json`, a number as its logarithm, a list from its end. `value under function { … }` applies the function, then the block, and then goes back with the inverse of the function:

```jez
import jez.json.*
import jez.math.*

fn main(): Result[Unit, JsonError] = {
  print("{\"tea\": 1}" under Json.parse { json => json.tea = 2 }?)
  print(List(1, 2, 3, 4) under reversed { all => all.drop(1) })
  print(100.0 under log10 { x => x + 1 })
  Ok(())
}
```

```text title="Output"
{"tea":2}
List(1, 2, 3)
1000.0
```

- The block gives the changed value. A block that only assigns to its parameter can leave that out, as the first one does.
- After `under` comes a function with one value, or a method of the value, by its name alone. More arguments follow in parentheses, as in `user under toJson(pretty = true) { … }`.
- If the function, the block or the inverse gives a `Result`, `under` gives one too. `?` directly behind the block passes its error on.
- To go on with the result, put parentheses around all of it: `(names under reversed { … }).size`.

`@inverse` says which function undoes another one. It stands before one of the two, and holds for both:

```jez
@inverse(toCelsius)
fn toFahrenheit(c: Double): Double = c * 1.8 + 32
fn toCelsius(f: Double): Double = (f - 32) / 1.8

@inverse(unscaled)
fn scaled(x: Double, by: Double): Double = x * by
fn unscaled(x: Double, by: Double): Double = x / by

fn main(): Unit = {
  print(20 under toFahrenheit { f => f + 9 })
  print(68.0 under toCelsius { c => c + 5 })
  print(1.0 under scaled(4) { x => x + 2 })
  print(20 under (_ * 2, _ / 2) { x => x + 1 })
}
```

```text title="Output"
25.0
77.0
1.5
20
```

- It also works for methods. The name can be that of a method of the result, such as `@inverse(toFlat)` before `fn toPolar: Polar`, or that of a function in a type, such as `@inverse(Point.parse)`.
- An argument for a parameter that both functions have, such as `by`, goes to both.
- For functions without `@inverse`, both stand in parentheses, as in the last line.
- The compiler checks that the types fit. Whether the functions undo each other is up to you, and a test can show it. With `Double`, the last digits can change on the way.

In the library, these have an inverse: `Json.parse`, `Json.read` and `toJson`, also with bytes, `toHex` and `toBase64` of `Bytes`, `reversed`, `exp` and `log`, `exp2` and `log2`, `exp10` and `log10`, `expm1` and `log1p`, `toRadians` and `toDegrees`.

## Types in functions

A record, an enum, a class, a trait or a type alias that only one function needs can stand inside it:

```jez
fn longest(words: List[String]): String = {
  record Found(word: String, length: Int)

  words.map(w => Found(w, w.size)).sorted(_.length).last.word
}

fn main(): Unit = print(longest(List("tea", "coffee", "milk")))
```

```text title="Output"
coffee
```

Such a type can't use the values and type parameters of the function. Give it a field for what it needs.
