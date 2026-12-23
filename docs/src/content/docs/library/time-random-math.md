---
title: Time, random numbers and math
description: Waiting, measuring time, random numbers and mathematical functions.
---

:::caution[Planned]
This page describes decided parts of jez that don't run yet.
:::

## Time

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

## Math

```jez title="Doesn't run yet"
import jez.math.*

fn main(): Unit = {
  print(sqrt(2))
  print(max(3, 5))
}
```
