---
title: Concurrency
description: Running work at the same time, with futures, scopes and parallel collections.
---

| To … | Use |
| --- | --- |
| run something at the same time | [`Future`](#futures) |
| do several things that only count together | [`Scope`](#work-that-belongs-together), or `Future.all` for a collection |
| do the same for each element of a large collection | [`xs.parallel`](#parallel-collections) |
| end work after some time | [`within`](/docs/library/cancelling/#limits-for-a-piece-of-work) |
| close something, whatever happens | [`using`](/docs/library/cancelling/#cleaning-up) |
| change the same data in several places | [`Shared`](/docs/library/sharing/#sharing-changeable-data) |
| hand over values | [`Channel`](/docs/library/sharing/#channels), or a [stream](/docs/library/streams/) |

## Futures

`Future` runs work at the same time as the rest of the program, on all processor cores. `await()` waits for its result.

```jez
import jez.time.*

fn price(shop: String): Int = {
  sleep(200ms) // As long as the answer of a shop may take
  shop.size * 10
}

fn main(): Unit = {
  vl watch = Stopwatch()
  vl a = Future { price("Tea & Co") }
  vl b = Future { price("Pots") }
  print("the lower price is ${List(a.await(), b.await()).min}")
  print("both took less than 400ms: ${watch.elapsed < 400ms}")
}
```

```text title="Output"
the lower price is 40
both took less than 400ms: true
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

After a `Future` has waited, it goes on with the same core as before. If another one calculates there for more than about a millisecond, a free core takes it over. On Windows and on Macs with an Intel processor, it only goes on after the other one.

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

## Work that belongs together

With `a.await()? + b.await()?`, an error in `b` only shows once `a` has ended. A `Scope` ends all of its work with the first error:

```jez
import jez.time.*

record NotFound(name: String) extends Error { fn message: String = "there is no $name" }

fn load(name: String, time: Duration): Result[String, Error] = {
  sleep(time)
  if (name == "Bob") Err(NotFound(name)) else Ok("page of $name")
}

fn both(one: String, two: String): Result[String, Error] = Scope.run(scope => {
  vl a = scope.start { load(one, 1.minutes) }
  vl b = scope.start { load(two, 10.milliseconds) }
  Ok("${a.await()}, ${b.await()}")
})

fn main(): Unit = {
  vl watch = Stopwatch()
  print(both("Ann", "Bob").mapErr(_.message))
  print(watch.elapsed < 10.seconds)
}
```

```text title="Output"
Err(there is no Bob)
true
```

- `start` takes work that gives a `Result`, and gives back a `Task`. Its `await()` gives the value without the `Ok`, because with an `Err`, the scope ends there.
- The first `Err` of a task or of the function itself cancels everything else in the scope, and is the result of `run`.
- `run` waits for all tasks, also for those that nobody awaits, and for their [cleaning up](/docs/library/cancelling/#cleaning-up). So nothing goes on after it.
- A task can start more tasks in the same scope, or have a scope of its own.
- Put `within(5.seconds) { … }` around a scope to limit all of it.

For a collection, `Future.all` is shorter. It takes `Future`s that give a `Result`, and gives all values in the same order, or the first error:

```jez
fn half(n: Int): Result[Int, String] = if (n % 2 == 0) Ok(n / 2) else Err("$n is odd")

fn main(): Unit = {
  print(Future.all(Vector(2, 4, 6).map(n => Future { half(n) })))
  print(Future.all(Vector(2, 5, 6).map(n => Future { half(n) })))
}
```

```text title="Output"
Ok(Vector(1, 2, 3))
Err(5 is odd)
```

## Parallel collections

`parallel` spreads an operation on a collection over all cores. The result is the same as without it, in the same order:

```jez
fn steps(start: Int): Int = {
  mt n = start.toLong
  mt count = 0
  while (n != 1L) {
    n = if (n % 2L == 0L) n / 2L else 3L * n + 1L
    count += 1
  }
  count
}

fn main(): Unit = {
  vl counts = (1 to 100000).parallel.map(n => steps(n))
  print(counts.max)
}
```

```text title="Output"
350
```

It stands before each operation that should be spread. These are `map`, `filter`, `flatMap`, `reduce`, `sum`, `count` and `foreach`.

- It pays if the whole operation takes more than about 0.1 milliseconds, such as for 10,000 elements that take 10 nanoseconds each. Shorter ones run on one core as usual. For a function as simple as `x => x + 1`, leave it out, because the memory is the limit there.
- The function can't use changeable data from outside, as in a `Future`. The elements can't be changeable either.
- `foreach` has no certain order.
- For `reduce`, it must not matter which neighbors come together first, as for `+` on whole numbers. `sum` adds decimal numbers on one core, because another order would give a slightly different result.

For work that mostly waits, start one `Future` for each element instead. Only as many functions as there are cores run at the same time here.

## All functions

The API has everything about [`Future`](/docs/api/jez/future/), [`Shared`](/docs/api/jez/shared/) and [`Channel`](/docs/api/jez/channel/).
