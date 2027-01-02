---
title: Units
description: Numbers with units, such as 200m and 20m/s, which the compiler checks.
---

With `jez.units`, a written number can have a unit. The compiler knows what each value measures, so a length and a mass can't be mixed up:

```jez
import jez.time.*
import jez.units.*

fn time(way: Length, speed: Speed): Duration = way / speed

fn main(): Unit = {
  vl speed = 200m / 10s
  print(speed)
  print(speed.to(km/h))
  print(60km/h * 90min)
  print(5kg * 10m/s2)
  print(time(100km, 50km/h))
}
```

```text title="Output"
20.0 m/s
72.0 km/h
90000.0 m
50.0 N
PT2H
```

```jez
import jez.time.*
import jez.units.*

fn main(): Unit = print(200m + 10s)
```

```text title="Compiler error"
test.jez:4:25: '+' needs the same kind of unit on both sides, but has Length and Duration
fn main(): Unit = print(200m + 10s)
                        ^
```

`+`, `-` and comparisons need the same kind of unit, which can be written differently, as in `1km + 200m`. `*` and `/` make a new one. If no unit is left, as in `6m / 2m`, the result is a plain number. A program that runs has only the numbers, so units cost no time.

## Writing units

A short unit stands directly behind its number, and goes on with `/` and `*` without spaces: `9.81m/s2`. The digit is a power. With spaces, `200m / s` divides by a variable `s`. Whole names can have a space in front of them: `10 meters`, `3 kilometers`, `5 kilograms`, `2 liters`.

Units have names of their own, so a program can still have variables such as `m`. For a number in a variable, multiply: `n * 1m`.

| What | Units |
| --- | --- |
| Length | `m`, `km`, `dm`, `cm`, `mm`, `um`, `nm` |
| Volume | `l`, `dl`, `cl`, `ml`, and `m3` or `cm3` |
| Mass | `g`, `kg`, `mg`, `ug`, `ng`, `t` |
| Time | those of [`jez.time`](/docs/library/time/#units-behind-a-number), but `d` only stands alone |
| Mechanics | `N`, `J`, `W`, `Wh`, `Pa`, `hPa`, `bar`, `mbar`, `Hz` |
| Electricity | `A`, `C`, `V`, `ohm`, `F` |
| Data | `B`, `kB`, `MB`, `GB`, `TB`, `KiB`, `MiB`, `GiB`, `TiB`, and the same with `bit` |
| Others | `K`, `mol`, `cd` |
| Angles | `deg` and `rad`, which give a plain number for functions such as `sin` |

Prefixes such as `kN`, `MW` or `mA` work where they are usual. Micro can also be `µ`, and ohm `Ω`. There is no °C, because 20 °C and 20 °C aren't 40 °C.

A length of time stays a `Duration`. It counts as time in `*` and `/`, and `1 / 10s` is a frequency.

## Types

A type is written with any unit for it, so `Quantity[km/h]` and `Quantity[m/s]` are the same. These have names:

`Length`, `Area`, `Volume`, `Mass`, `Density`, `Speed`, `Acceleration`, `Force`, `Energy`, `Power`, `Pressure`, `Frequency`, `Temperature`, `Amount`, `Luminosity`, `Current`, `Charge`, `Voltage`, `Resistance`, `Capacitance`, `DataSize`, `DataRate`

A quantity holds a `Double`, which rounds as always. `Quantity[m, Decimal]` is exact, and `Quantity[m, Int]` only has whole numbers. Written quantities adapt to them:

```jez
import jez.units.*

fn main(): Unit = {
  print(0.1m + 0.2m)
  vl exact: Quantity[m, Decimal] = 0.1m
  print(exact + 0.2m)
  vl whole: Quantity[m, Int] = 1km
  print(whole / 3)
  print(whole.toDouble / 3)
}
```

```text title="Output"
0.30000000000000004 m
0.3 m
333 m
333.3333333333333 m
```

Different types of numbers don't mix. `toDouble` and `toDecimal` convert them. A written quantity that the type can't hold, such as `5mm` in whole meters, is an error.

## Other units

A quantity doesn't remember the unit that it was written in. It prints in the basic one, such as meters, kilograms or `m/s`.

- `speed.to(km/h)` gives the number with that unit, for printing.
- `speed.in(km/h)` gives only the number. It is a `Decimal` for an exact quantity, and a `Double` for the others.
- `speed.value` is the number in the basic unit.

Both also work with a `Duration`: `90min.in(h)` is `1.5`.

Quantities can be sorted, added up with `sum`, and used as the keys of a map.

## Your own units

`unit` in front of a name defines another one, outside of functions. Its size is a written number with a unit, and can be multiplied and divided:

```jez
import jez.units.*

unit mile = 1609.344m
unit miles = 1 mile
unit mph = 1mile/h

fn main(): Unit = {
  print(5 miles)
  print(100km/h.to(mph))
  vl way: Quantity[mile] = 3km + 1 mile
  print(way.in(miles))
}
```

```text title="Output"
8046.72 m
62.1371192237334 mph
2.864113576712002
```

It works everywhere that the others do, also with powers, as in `3mile2`. A space can stand in front of it if nothing else follows that belongs to the number, so write `(5 miles).to(km)`. A name can't be one of the units above or end with a digit. Other files import a unit like a function, and `private` keeps it in its package.

## Functions for all units

`sqrt(9m2)` is `3.0 m`, and `cbrt` works in the same way, with `import jez.math.*`. A function can take any unit:

```jez
import jez.units.*

fn half[U](x: Quantity[U]): Quantity[U] = x / 2

fn main(): Unit = {
  print(half(3m))
  print(half(20kg))
  print(List(3m, 50cm).sum)
}
```

```text title="Output"
1.5 m
10.0 kg
3.5 m
```

The type of a result can calculate with these units:

```jez
import jez.math.*
import jez.units.*

fn product[U, V](a: Quantity[U], b: Quantity[V]): Quantity[U*V] = a * b
fn ratio[U, V](a: Quantity[U], b: Quantity[V]): Quantity[U/V] = a / b
fn distance[U](a: Quantity[U], b: Quantity[U]): Quantity[U] = sqrt(a * a + b * b)
fn side[U](area: Quantity[U2]): Quantity[U] = sqrt(area)

fn main(): Unit = {
  print(product(2m, 3N))
  print(ratio(6m, 2m))
  print(distance(3m, 4m))
  print(side(16m2))
}
```

```text title="Output"
6.0 J
3.0
5.0 m
4.0 m
```

As with `*` and `/`, a result without a unit is a plain number, and one that only measures time is a `Duration`. A `Duration` itself is no `Quantity`, so it can't be an argument of such a function.

## Files

In [JSON](/docs/library/json/), CSV, [YAML](/docs/library/yaml/), [HOCON](/docs/library/hocon/) and [Avro](/docs/library/avro/), a quantity is a text with its basic unit. Reading takes every unit from the list above that fits, with or without a space:

```jez
import jez.json.*
import jez.time.*
import jez.units.*

record Trip(way: Length, @unit("km/h") speed: Speed, @unit("ms") pause: Duration)

fn main(): Unit = {
  print(Trip(5km, 20m/s, 1.5s).toJson())
  print(Json.read[Length]("\"1.2 km\""))
  print(Json.read[Length]("\"5 kg\"").mapErr(_.message))
}
```

```text title="Output"
{"way":"5000.0 m","speed":72.0,"pause":1500.0}
Ok(1200.0 m)
Err(this is not a Length: 5 kg (line 1, column 1))
```

A number without a unit is an error, because nothing says what it means. If a file has such numbers, `@unit("km/h")` before the field gives their unit. The field can be a quantity, a `Duration` or an optional one of these, and the compiler checks that the unit fits. Only here, files can also use [your own units](#your-own-units), as in `@unit("mile")`.

An exact quantity is rounded to the 38 digits of a `Decimal` where its unit needs more, just like a division: `"1 km/h"` becomes 0.27777777777777777777777777777777777778 m/s. A number that is too large is an error, and so is one that isn't whole for a `Quantity[m, Int]`.

A [database](/docs/library/sql/) has no units, so a column can't be a quantity. Store a number instead, such as `way.in(m)`.
