---
title: Time, random numbers and math
description: Waiting, measuring time, random numbers and mathematical functions.
---

## Math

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
| `sqrt`, `cbrt`, `pow`, `hypot` | `Double` and `Float` |
| `exp`, `exp2`, `exp10`, `log`, `log2`, `log10` | `Double` and `Float` |
| `expm1`, `log1p`: `exp(x) - 1` and `log(1 + x)`, also precise for an `x` close to 0 | `Double` and `Float` |
| `sin`, `cos`, `tan`, `asin`, `acos`, `atan`, `atan2(y, x)`, `toRadians`, `toDegrees` | `Double` and `Float` |
| `sinpi`, `cospi`, `tanpi` | `Double` and `Float` |
| `sinh`, `cosh`, `tanh`, `asinh`, `acosh`, `atanh` | `Double` and `Float` |
| `floor`, `ceil`, `trunc`, `round` | `Double` and `Float` |
| `lerp(start, end, part)` | `Double` and `Float` |
| `erf`, `erfc`, `gamma`, `logGamma` | `Double` and `Float` |

The result has the type of the arguments, so `sqrt` of a `Float` is a `Float`. Only `round` always gives a `Long`. A whole number that isn't written out needs `.toDouble` first: `sqrt(n.toDouble)`.

### Rounding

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

### Angles in half turns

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

### When there is no result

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

`abs`, `gcd` and `lcm` can give a whole number that is too big. That works as in [other calculations](/jez/language/basics/): development builds stop, and release builds go on with a wrong number.

### Precision

Almost all functions give the `Double` that is closest to the exact result, so they give the same on every system. They come from [CORE-MATH](https://core-math.gitlabpages.inria.fr/). `log`, `log10`, `pow` and `tan` come from the system's C library, because the exact versions take more than three times as long. Their last digit can differ between systems.

## Time

:::caution[Planned]
Time and random numbers are decided, but don't run yet.
:::

Subtracting one `Time.now()` from another gives a `Duration`.

```jez title="Doesn't run yet"
vl start = Time.now()
sleep(5.seconds)
print(Time.now() - start)
```

## Random numbers

`Random.int` works right away. `Random(42)` always gives the same numbers in the same order, which helps in tests.

```jez title="Doesn't run yet"
vl dice = Random.int(1 to 6)
vl repeatable = Random(42)
```
