---
title: Concurrency
description: Running work at the same time and sharing data safely.
---

:::caution[Planned]
This page describes decided parts of jez that don't run yet.
:::

## Futures

`Future` runs work in the background, on one thread per CPU core. `await()` waits for its result.

```jez title="Doesn't run yet"
fn slowSum(xs: Vector[Int]): Int = xs.sum

fn main(): Unit = {
  vl a = Future { slowSum(Vector(1, 2, 3)) }
  print(a.await())
}
```

## Sharing data

Data that can't be changed can be shared freely. Changeable data can be shared only inside `Shared`, which lets in one thread at a time. The compiler rejects anything else.

```jez title="Doesn't run yet"
vl counts = Shared(MtMap[String, Int]())
counts.use { m => m["jez"] = 1 }
```
