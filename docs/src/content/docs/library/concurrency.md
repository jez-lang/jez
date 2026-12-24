---
title: Concurrency
description: Running work at the same time and sharing data safely.
---

## Futures

`Future` runs work at the same time as the rest of the program, on all processor cores. `await()` waits for its result.

```jez
fn slowSum(xs: Vector[Int]): Int = xs.sum

fn main(): Unit = {
  vl a = Future { slowSum(Vector(1, 2, 3)) }
  vl b = Future { slowSum(Vector(4, 5)) }
  print(a.await() + b.await())
}
```

```text title="Output"
15
```

A `Future` is a value like any other. A function can return it, a collection can hold it, and `await()` gives the same result each time. Starting one without using it is an error, because nothing could wait for it:

```jez
Future { print("lost") }
print("end")
```

```text title="Compiler error"
test.jez:2:1: nothing uses this Future. Give it a name, or wait for it with 'await()'
Future { print("lost") }
^
```

The program ends when all its `Future`s have ended.

## Waiting

A `Future` that waits needs no processor core, so there can be far more of them than cores. All of these sleep at the same time:

```jez
import jez.time.*

fn main(): Unit = {
  vl all = (1 to 1000).map(i => Future { sleep(100.milliseconds); i })
  print(all.map(f => f.await()).sum)
}
```

```text title="Output"
500500
```

Each one that waits takes about 16 KB of memory. On macOS, 100,000 can wait at once. On Linux, it is about 32,000, or more if the system is new.

A `Future` stays on the core that started it. If another one there calculates for a long time without waiting, it only goes on after that.

## Mistakes

A mistake in a `Future`, such as an index that doesn't exist, stops the whole program. For an expected error, the work gives back a `Result`:

```jez
fn half(n: Int): Result[Int, String] = if (n % 2 == 0) Ok(n / 2) else Err("$n is odd")

fn main(): Unit = {
  vl a = Future { half(8) }
  vl b = Future { half(7) }
  print(a.await())
  print(b.await())
}
```

```text title="Output"
Ok(4)
Err(7 is odd)
```

## Data in a Future

Data that can't be changed can be shared freely. The compiler rejects a `Future` that uses changeable data from outside, because something else could change it at the same time:

```jez
vl counts = MtMap("a" -> 1)
vl size = Future { counts.size }
print(size.await())
```

```text title="Compiler error"
test.jez:3:11: a Future can't use 'counts', because the content of MtMap[String, Int] can change
vl size = Future { counts.size }
          ^
```

This goes for arrays, `Mt` collections, objects with an `mt` field, and everything that holds one of them. It also goes for the result, and for objects with `weak` fields or that `weak` fields refer to. For a function or a trait, the compiler looks at everything in the program that can be behind it.

Inside the `Future`, changeable data is fine:

```jez
vl counts = Future {
  vl found = MtMap[String, Int]()
  for (word : "a b a".split(" ")) found[word] = found.get(word).getOrElse(0) + 1
  found.toMap
}
print(counts.await()["a"])
```

```text title="Output"
2
```

An `mt` variable keeps the value that it has when the `Future` starts.

Lines from several `Future`s never mix, but their order can differ each time.

## Sharing changeable data

:::caution[Planned]
This part is decided but doesn't run yet.
:::

Changeable data can be shared only inside `Shared`, which lets in one `Future` at a time.

```jez title="Doesn't run yet"
vl counts = Shared(MtMap[String, Int]())
counts.use { m => m["jez"] = 1 }
```
