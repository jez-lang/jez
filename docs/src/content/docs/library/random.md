---
title: Random numbers
description: Dice, shuffled lists and samples, also the same ones each time.
---

`Random` is in the package `jez.random`. `Random.int` works right away, and gives other numbers each time the program runs. `Random(42)` always gives the same numbers in the same order, on every system, which helps in tests.

```jez
import jez.random.Random

fn main(): Unit = {
  vl dice = Random.int(1 to 6)
  print(dice >= 1 && dice <= 6)

  vl repeatable = Random(42)
  print(repeatable.int(1 to 6))
  print(repeatable.shuffled(List("a", "b", "c", "d")))
}
```

```text title="Output"
true
6
Vector(a, b, d, c)
```

Both have the same functions:

| Function | Result |
| --- | --- |
| `int(1 to 6)` | One number of a range |
| `long()` | Any `Long` |
| `double()`, `double(5, 10)` | A `Double` from 0 or the first number, and less than 1 or the second one |
| `bool()`, `bool(0.9)` | `true` with a chance of one half, or with the given one |
| `normal()`, `normal(100, 15)` | A normally distributed `Double`. Without arguments, the mean is 0 and the standard deviation is 1. |
| `pick(xs)` | One element of a collection |
| `exponential(mean)` | How long to wait for something that takes `mean` on average |
| `poisson(mean)` | How often something happens that happens `mean` times on average |
| `binomial(tries, chance)` | How many of several tries succeed |
| `gamma(shape, scale)` | How long to wait for `shape` things that take `scale` each |
| `pickBy(xs, weight)`, `picksBy(xs, 10, weight)` | One or several elements. One with twice the weight comes twice as often. |
| `shuffled(xs)` | A `Vector` with all elements in a random order |
| `sample(xs, 3)` | A `Vector` with some of the elements, each at most once |

The results are exactly even: no number of a range is more likely than another. The program stops if there is nothing to choose from, such as an empty range.

A `Random` that is passed to a function changes with each use, so two functions that share one get different numbers.

## The generator

The numbers come from ChaCha8, in the form that [Go uses too](https://c2sp.org/chacha8rand). It is a cipher, so nobody can work out the next numbers from earlier ones, and no statistical test is known to find a pattern. Generators such as xoshiro256++ are faster, but their next numbers can be worked out. The difference is about one nanosecond for each number.

A number from `Random(42)` is only as secret as its seed. For keys and passwords, use a library that is made for them.

## All functions

The API has everything about [`jez.random`](/docs/api/jez.random/).
