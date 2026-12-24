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

`await` can have a time limit. It then gives `None` if the time is up, and the `Future` goes on:

```jez
import jez.time.*

fn main(): Unit = {
  vl slow = Future { sleep(1.minutes); 1 }
  vl quick = Future { 2 }
  print(slow.await(10.milliseconds))
  print(quick.await(10.seconds))
}
```

```text title="Output"
None
Some(2)
```

Each one that waits takes about 16 KB of memory. On macOS, 100,000 can wait at once. On Linux, it is about 32,000, or more if the system is new.

A `Future` stays on the core that started it. If another one there calculates for a long time without waiting, it only goes on after that.

## Cancelling

`cancel()` ends the work of a `Future` as soon as it waits: at `await`, `sleep` or `input`. Everything that it holds is freed. Work that calculates for a long time without waiting can call `Future.check()`, which ends it there:

```jez
import jez.time.*

fn main(): Unit = {
  vl search = Future {
    mt n = 0L
    while (true) { n += 1L; Future.check() }
    n
  }
  print(search.await(10.milliseconds))
  search.cancel()
}
```

```text title="Output"
None
```

You rarely need to call it, because a `Future` that nothing refers to any more is cancelled by itself. One with a name lives until the end of its block. So work that belongs to a cancelled `Future` or a finished function never goes on in the background:

```jez
import jez.time.*

fn first(): Int = {
  vl helper = Future { sleep(1.minutes); print("too late") }
  1
}

fn main(): Unit = {
  print(first())
}
```

```text title="Output"
1
```

To keep one running, return it or store it somewhere. The end of `main` cancels all that are left.

A cancelled `Future` has no result, so `await()` on one stops the program:

```jez
import jez.time.*

fn main(): Unit = {
  vl job = Future { sleep(1.minutes); 1 }
  job.cancel()
  print(job.await())
}
```

```text title="The program stops"
test.jez:6:9: this Future was cancelled, so it has no result
```

Cancelling doesn't undo anything, such as what the work has already written to a file. If it waits in the middle of sorting, in the function that says what to sort by, it ends after the sorting.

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

A `Shared` holds changeable data that several `Future`s work with. `use` lets in one of them at a time, and the others wait:

```jez
vl counts = Shared(MtMap[String, Int]())
vl texts = Vector("a b a", "b c", "a c c")
vl all = texts.map(text => Future {
  for (word : text.split(" "))
    counts.use { m => m[word] = m.get(word).getOrElse(0) + 1 }
})
for (work : all) work.await()
print(counts.use { m => m.toMap }["a"])
```

```text title="Output"
3
```

`use` gives back the result of its function. That can't be changeable data, because it would then be used without the lock. So copy it, as with `toMap` above:

```jez
vl counts = Shared(MtMap[String, Int]())
vl all = counts.use { m => m }
print(all.size)
```

```text title="Compiler error"
test.jez:3:10: a 'use' of a Shared can't give back MtMap[String, Int], because the content of MtMap[String, Int] can change
vl all = counts.use { m => m }
         ^
```

The function can't use changeable data from outside either. The same goes for the start value, so create it inside the brackets, as in `Shared(MtMap[String, Int]())`. For more than one line, there is `Shared { ... }`.

Do only what needs the data inside `use`, and calculate the rest before. These rules help:

- Waiting inside `use`, such as with `await`, `sleep` or `input`, is an error of the compiler, because all others would have to wait too.
- What belongs together goes into one `use`. Between two of them, others can change the data.
- A `use` of the same `Shared` inside its own `use` stops the program with a message.

:::caution
Two `Future`s can lock each other out forever if both have a `use` inside a `use`, one of them `a` and then `b`, and the other `b` and then `a`. Always take them in the same order, or put the data into one `Shared`.
:::
