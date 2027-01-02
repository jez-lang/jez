---
title: Math
description: Roots, powers, angles, rounding, and functions for whole arrays.
---

`jez.math` has the usual functions and the constants `pi` and `e`:

```jez
import jez.math.*

fn main(): Unit = {
  print(sqrt(2))
  print(max(3, 5))
  print(gcd(12, 18))
  print(clamp(12, 0, 10))
}
```

```text title="Output"
1.4142135623730951
5
6
10
```

| Functions | Work with |
| --- | --- |
| `abs`, `sign`, `min`, `max`, `clamp` | Any number |
| `gcd`, `lcm` | `Int` and `Long` |
| `wrappingAdd`, `checkedAdd`, `saturatingAdd` and others for [results that are too big](#results-that-are-too-big) | `Int` and `Long` |
| `sqrt`, `cbrt`, `pow`, `hypot` | `Double` and `Float` |
| `exp`, `exp2`, `exp10`, `log`, `log2`, `log10` | `Double` and `Float` |
| `expm1`, `log1p`: `exp(x) - 1` and `log(1 + x)`, also precise for an `x` close to 0 | `Double` and `Float` |
| `sin`, `cos`, `tan`, `asin`, `acos`, `atan`, `atan2(y, x)`, `toRadians`, `toDegrees` | `Double` and `Float` |
| `sinpi`, `cospi`, `tanpi` | `Double` and `Float` |
| `sinh`, `cosh`, `tanh`, `asinh`, `acosh`, `atanh` | `Double` and `Float` |
| `floor`, `ceil`, `trunc`, `round` | `Double` and `Float` |
| `lerp(start, end, part)` | `Double` and `Float` |
| `erf`, `erfc`, `gamma`, `logGamma` | `Double` and `Float` |

The result has the type of the arguments, so `sqrt` of a `Float` is a `Float`. Only `round` always gives a `Long`. A whole number that isn't written out needs `.toDouble` first: `sqrt(n.toDouble)`. `sqrt` and `cbrt` also take [quantities](/docs/library/units/#functions-for-all-units), such as `9m2`.

## Rounding

`round` takes a half away from zero. `floor` goes down, `ceil` goes up, and `trunc` drops the fraction.

```jez
import jez.math.*

fn main(): Unit = {
  print("${round(2.5)} ${round(-2.5)}")
  print("${floor(-1.5)} ${ceil(-1.5)} ${trunc(-1.5)}")
}
```

```text title="Output"
3 -3
-2.0 -1.0 -1.0
```

A number that is too big for a `Long` becomes the closest `Long`.

## Angles in half turns

`sin(pi)` isn't quite 0, because a `Double` can't hold the exact pi. `sinpi`, `cospi` and `tanpi` take the angle in half turns instead, so 1 is 180 degrees:

```jez
import jez.math.*

fn main(): Unit = {
  print(sin(pi))
  print(sinpi(1))
}
```

```text title="Output"
1.2246467991473532E-16
0.0
```

## When there is no result

The program stops if a function has no result for a number:

```jez
import jez.math.*

fn main(): Unit = {
  vl area = -4.0
  print(sqrt(area))
}
```

```text title="The program stops"
test.jez:5:9: 'sqrt' has no result for -4.0
```

If an argument is already `NaN` (not a number), so is the result, also for `min` and `max`. Only `round` stops then, because a `Long` can't be `NaN`. `log(0)` is `-Infinity`.

`abs`, `gcd` and `lcm` can give a whole number that is too big. That works as in [other calculations](/docs/language/basics/): development builds stop, and release builds go on with a wrong number.

## Results that are too big

`+`, `-` and `*` stop a development build if the result doesn't fit into its type, and wrap around in a release build. These functions do the same in both. Each has a version with `Add`, `Subtract` and `Multiply`:

```jez
import jez.math.*

fn main(): Unit = {
  vl largest = 2147483647
  print(wrappingAdd(largest, 1))
  print(checkedAdd(largest, 1))
  print(checkedMultiply(6, 7))
  print(saturatingAdd(largest, 1))
}
```

```text title="Output"
-2147483648
None
Some(42)
2147483647
```

`wrapping…` keeps the lowest bits, `checked…` gives `None`, and `saturating…` the largest or smallest number of the type.

## Precision

Almost all functions give the number that is closest to the exact result, for `Double` and `Float`, so they give the same on every system. They come from [CORE-MATH](https://core-math.gitlabpages.inria.fr/).

Only `tan` of a `Double` comes from the system's C library, because the exact one takes about twice as long. Its last digit can differ between systems. `jez.math.precise` has all the functions that aren't simple instructions, from `cbrt` to `logGamma`, and there `tan` is exact too:

```jez
import jez.math.*
import jez.math.precise.tan

fn main(): Unit = print(tan(1) + sqrt(4))
```

```text title="Output"
3.5574077246549023
```

`import jez.math.precise.*` gives them all, for a program that must print the same everywhere.

## Math on whole arrays

`jez.math.vector` works on several numbers of an array at once, with the SIMD instructions of the processor. That is about 3 to 4 times as fast as calling a function for each number.

```jez
import jez.math.vector.*

fn main(): Unit = print(exp(Array(0.0, 1.0, 2.0)))
```

```text title="Output"
Array(1.0, 2.7182818284590455, 7.38905609893065)
```

| Functions | Result |
| --- | --- |
| `sqrt`, `exp`, `log`, `sin`, `cos`, `tanh` | A new array |
| `sum(xs)`, `dot(xs, ys)` | One number |
| `toHalves(xs)`, `toFloats(xs)` | An `Array[Half]` from an `Array[Float]`, and back |
| `sumHalves(xs)`, `dotHalves(xs, ys)` | A `Float` from arrays of `Half` |

They take an `Array` of `Double` or `Float`. The names are the same as in `jez.math`, so give them others if you need both:

```jez
import jez.math.sqrt
import jez.math.vector.{dot, sqrt as roots}

fn main(): Unit = {
  vl xs = Array(1.0, 4.0, 9.0)
  print(roots(xs))
  print(sqrt(dot(xs, xs)))
}
```

```text title="Output"
Array(1.0, 2.0, 3.0)
9.899494936611665
```

The price is a little precision: a `Double` can be one step of its last digit away from the closest result, and two steps for `tanh`. `sqrt` is exact. `sum` and `dot` round differently than adding from the first number to the last. The results are still the same on every system. The program stops if a number has no result, as in `jez.math`.

For matrices and numbers with more axes, see [Tensors](/docs/library/tensors/).

## Statistics

`jez.math.statistics` has functions for all collections of numbers:

```jez
import jez.math.statistics.*

fn main(): Unit = {
  vl ages = List(21, 34, 35, 42, 68)
  print("${mean(ages)} ${median(ages)} ${quantile(ages, 0.25)}")
  print(variance(ages))
  print(correlation(ages, List(1, 2, 2, 3, 5)) > 0.9)
  print(histogram(ages, 2))
}
```

```text title="Output"
40.0 35.0 34.0
242.0
true
Histogram(Vector(21.0, 44.5, 68.0), Vector(4, 1))
```

There are also `quantiles`, `weightedMean`, `deviation` and `covariance`. `variance`, `deviation` and `covariance` take `sample = true` for a sample of something larger.

All of them calculate with `Double`, so whole numbers above 2<sup>53</sup> are rounded first. If all numbers are the same, or so close together that there is no room for the parts, `histogram` takes a wider range.

## Complex numbers and waves

`jez.math.complex` has `Complex` with `+`, `-`, `*`, `/`, `abs`, `phase`, `conjugate`, `exp`, `log`, `sqrt` and `pow`. A `Double` works on the other side of an operator. `fft` splits numbers into waves, for every count of numbers, and `inverseFft` puts them together again. `realFft` is for real numbers.

```jez
import jez.math.complex.*

fn main(): Unit = {
  vl z = Complex(1, 2)
  print("${z * z} ${1 / z} ${Complex(-4).sqrt}")
  print(realFft(List(1.0, 2.0, 3.0, 2.0)).map(_.abs))
  print(frequencies(4, step = 0.5))
}
```

```text title="Output"
-3.0+4.0i 0.2-0.4i 0.0+2.0i
Vector(8.0, 2.0, 0.0)
Vector(0.0, 0.5, -1.0, -0.5)
```

## Polynomials

`Polynomial(1, 2, 3)` in `jez.math.polynomial` is `1 + 2x + 3x^2`. It has `+`, `-`, `*`, `divided`, `at(x)`, `derivative`, `integral()` and `roots`, which are complex numbers. `Polynomial.fit` finds the one that is closest to points:

```jez
import jez.math.polynomial.*
import jez.math.round

fn main(): Unit = {
  vl p = Polynomial(-4, 0, 1)
  print("$p is ${p.at(3)} for 3, and its derivative is ${p.derivative}")
  print(p.roots.map(_.real))
  vl line = Polynomial.fit(List(-1.0, 0.0, 1.0), List(1.0, 3.0, 5.0), 1)
  print(round(line.at(10)))
}
```

```text title="Output"
-4.0 + 1.0x^2 is 5.0 for 3, and its derivative is 2.0x
Vector(2.0, -2.0)
23
```

## All functions

The API has everything about [`jez.math`](/docs/api/jez.math/), [`jez.math.vector`](/docs/api/jez.math.vector/) and [`jez.math.precise`](/docs/api/jez.math.precise/).
