# Units: `200m / 10s` is `20m/s`

The questions are answered, see the end. The stages are built one after the other.

## Today

- `200m` is an error in every program, and so is `1 day`, so both are free for this. No `m` is taken: the only endings of numbers are `L` for `Long`, `f` for `Float` and `d` for `Double`, each also in the other case.
- `jez.time` has `10.seconds` and `1.days`. `DateTime.now() + 1.days` works. `6.hours / 2.hours` and `1.days + 2.hours` don't.

## What it looks like

```jez
import jez.units.*

vl speed = 200m / 10s                  // Speed, 20.0 m/s
vl way = 60km/h * 90min                // Length, 90.0 km
print(speed.to(km/h))                  // 72.0 km/h
print(speed.in(km/h))                  // 72.0, a Double
vl force = 5kg * 9.81m/s2              // Force, 49.05 N
200m + 10s                             // error: a Length and a Duration can't be added

DateTime.now() + 1 day                 // the same time tomorrow
DateTime.now() + 1 day + 2 hours

fn time(way: Length, speed: Speed): Duration = way / speed
unit mile = 1609.344m                  // one of the program itself
```

## How units are written

- Directly behind a number, without a space, is always a unit: `200m`, `2.5kg`, `60km/h`, `9.81m/s2`. After `/` or `*` without spaces, a unit goes on with it. `200m/10s` and `200m / s` divide, the second one by a variable `s`.
- With a space, only words are units: `1 day`, `2 hours`, `10 meters`. Behind a written number they are always the unit, so `1 day - 2 hours` works.
- Units have names of their own. A variable `m` or `s` stays what it is, and `200m` still means meters.
- `m` is a meter and `min` a minute. Powers are digits: `m2`, `s2`.

**Endings that have to go:** `d` means a day, `l` a liter and `F` a farad. `2d` becomes `2.0`, which is a `Double` anyway. `L` and `f` stay.

## Types

The compiler checks the dimension, and the running program knows nothing of it. A quantity is only its number in the basic unit, so it costs no more than that number.

- `Quantity[m/s]` is the type, short for `Quantity[m/s, Double]`, and `Speed`, `Length`, `Mass`, `Area`, `Force`, `Energy`, `Power` and others are names for the usual ones. `Quantity[km/h]` is the same type as `Quantity[m/s]`.
- `+`, `-` and comparisons need the same dimension. `*` and `/` make a new one, and `6m / 2m` is a `Double`.
- `sqrt(9m2)` is `3m`. Other functions such as `sin` and `log` need a number.
- Functions can work for any dimension: `fn half[U](x: Quantity[U]): Quantity[U] = x / 2`.

**Time stays exact.** `10s`, `90min` and `2h` are a `Duration` of `jez.time`, with whole nanoseconds. It counts as time in `*` and `/`, so `200m / 10s` works and `sleep(10s)` too. `1 day`, `2 weeks`, `1 month` and `1 year` are a `Period`, since a day can have 23 hours. `1 day + 2 hours` stays an error, but one after the other can be added to a date.

**`Double` rounds:** `0.1m + 0.2m` isn't exactly `0.3m`, as without units.

## What there is

- Basic: m, g, s, A, K, mol, cd, with the usual prefixes such as `km`, `mm`, `mg`, `ms`, `µs`
- From them: Hz, N, Pa, J, W, V, Ω (`ohm`), F, C, l, `kWh`, `bar`, `h`, `min`
- Data: `B`, `kB`, `MB`, `GB`, `KiB`, `MiB`, `GiB` and `bit`
- Angles: `rad` and `deg`. `sin(90deg)` is 1.
- Not here: temperatures in °C, because 20 °C + 20 °C isn't 40 °C, and currencies, whose rates change

## Stages

1. *(built)* Endings, `Duration` and `Period`: `10s`, `1 day`, and `6h / 2h`. Useful alone.
2. *(built)* `Quantity` with its types, the units above, `to`, `in` and printing
3. *(built)* `unit` for own ones, functions for any dimension, and `sqrt`
4. *(built)* Files (JSON, CSV), the editors and docs. A quantity is a text with its unit, and `@unit("km/h")` before a field makes it a number.

## Answers

1. The compiler checks the units.
2. Quantities can be `Double`, `Int` and `Decimal`. `Length` is `Quantity[m, Double]`, and `Quantity[m, Decimal]` is exact. A number with a unit is a `Double` unless the place it stands in wants another type, so that `10m / 4s` isn't cut to `2m/s`. The three don't mix without a conversion, as with plain numbers. What an `Int` can't hold, such as `5mm` in whole meters, is an error.
3. A quantity prints its basic unit, and another one with `to(km)`.
4. Time needs `jez.time.*`, everything else `jez.units.*`.
5. There is no `now()` on its own. It stays with its types, as in `DateTime.now() + 1 day`.
6. `1.days` and `10.seconds` stay.
