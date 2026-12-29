---
title: Concurrency
description: Running work at the same time and sharing data safely.
---

| To … | Use |
| --- | --- |
| run something at the same time | [`Future`](#futures) |
| do several things that only count together | [`Scope`](#work-that-belongs-together), or `Future.all` for a collection |
| do the same for each element of a large collection | [`xs.parallel`](#parallel-collections) |
| end work after some time | [`within`](#limits-for-a-piece-of-work) |
| close something, whatever happens | [`using`](#cleaning-up) |
| change the same data in several places | [`Shared`](#sharing-changeable-data) |
| hand over values | [`Channel`](#channels), or a [stream](/jez/library/streams/) |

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

`cancel()` ends the work of a `Future` as soon as it waits: at `await`, `sleep`, `input`, or `send` and `receive` of a [channel](#channels). Everything that it holds is freed. Work that calculates for a long time without waiting can call `Future.check()`, which ends it there:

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

### Limits for a piece of work

`within` gives a block some time. If the time is up, the block ends at its next wait, and the result is a `TimeoutError`. The block gives a `Result` too:

```jez
import jez.time.*

fn load(name: String, time: Duration): Result[String, Error] = {
  sleep(time)
  Ok("page of $name")
}

fn both(limit: Duration): Result[String, Error] = within(limit) {
  vl ann = load("Ann", 20.milliseconds)?
  vl bob = load("Bob", 30.milliseconds)?
  Ok("$ann, $bob")
}

fn main(): Unit = {
  print(both(10.seconds))
  print(both(30.milliseconds).mapErr(_.message))
}
```

```text title="Output"
Ok(page of Ann, page of Bob)
Err(took longer than PT0.03S)
```

- It covers everything that waits inside, also in functions that know nothing of it: `sleep`, `await`, channels, the network, [processes](/jez/library/processes/) and databases. Their own limits still count if they are shorter.
- Of several `within` inside each other, the one whose time is up first ends its block.
- `Future`s that only the block uses are cancelled with it. One that is stored elsewhere goes on.
- `Deadline.left` tells how much time is left, such as to skip work that wouldn't be done in time. It is `None` without a limit.
- Reading and writing a file always finishes, and a calculation goes on until it waits or calls `Future.check()`.

`await(limit)` is different: it only stops waiting, and the `Future` goes on.

### Cleaning up

Code after the place where the work was cancelled doesn't run. `using` is for what has to happen anyway. It calls its second argument after the block, also if the work is cancelled there or a `?` leaves the function:

```jez
import jez.time.*

class Seat(vl number: Int) {
  print("take $number")
  fn giveBack(): Unit = print("give back $number")
}

fn main(): Unit = {
  vl visit = Future {
    using(Seat(4), seat => seat.giveBack()) { seat =>
      sleep(1.minutes)
      print("too late")
    }
  }
  sleep(20.milliseconds)
  visit.cancel()
  sleep(20.milliseconds)
  print(using(Seat(5), seat => seat.giveBack()) { seat => seat.number * 2 })
}
```

```text title="Output"
take 4
give back 4
take 5
give back 5
10
```

- The result is that of the block. Several `using` inside each other end from the inside to the outside.
- Cleaning up can wait too, such as for an answer from the network. In cancelled work, or when the time of [`within`](#limits-for-a-piece-of-work) is up, it has 5 seconds for all of its `using` together, and then ends at its next wait. The end of `main` waits for it.
- If the work is cancelled while it still opens something, there is nothing to close yet.
- A mistake that stops the program, such as an index that doesn't exist, cleans up nothing.

A class can say how its use ends. Then `using` needs no function for it:

```jez
class Door(vl name: String) {
  @open fn unlock(): Unit = print("unlock $name")
  @close fn lock(): Result[Unit, String] = {
    print("lock $name")
    if (name == "old") Err("the lock is broken") else Ok(())
  }
}

fn main(): Unit = {
  print(using(Door("new")) { door => door.name.size })
  print(using(Door("old")) { door => door.name.size })
}
```

```text title="Output"
unlock new
lock new
Ok(3)
unlock old
lock old
Err(the lock is broken)
```

- `using` calls the method with `@open` before the block, and the one with `@close` after it. Only `@close` is needed.
- The methods can have any name. They get no arguments, and give `Unit` or a `Result` with `Unit`. If one of them gives a `Result`, so does `using`.
- If `@open` gives an error, neither the block nor `@close` runs. If the block and `@close` both give an error, that of the block counts.
- A trait can have them too. Then `using` also works in functions for any type with that trait.

Files, connections and other things of the library close when nothing refers to them any more. `using` closes them earlier. It works with `Connection`, `Listener`, `HttpConnection`, `WebSocket`, `Server`, `Database`, `AsyncLog`, `JsonWriter`, `Channel`, `Topic` and `Process`, which `using` asks to end.

### What cancelling doesn't do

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
- `run` waits for all tasks, also for those that nobody awaits, and for their [cleaning up](#cleaning-up). So nothing goes on after it.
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

- Waiting inside `use`, such as with `await`, `sleep`, `input` or a channel, is an error of the compiler, because all others would have to wait too.
- What belongs together goes into one `use`. Between two of them, others can change the data.
- A `use` of the same `Shared` inside its own `use` stops the program with a message.

:::caution
Two `Future`s can lock each other out forever if both have a `use` inside a `use`, one of them `a` and then `b`, and the other `b` and then `a`. Always take them in the same order, or put the data into one `Shared`.
:::

## Channels

A `Channel` takes values from some `Future`s to others. `send` puts a value in, and each value goes to one receiver only, in the order in which they were sent:

```jez
vl numbers = Channel[Int](10)
vl sender = Future {
  for (n : 1 to 4) numbers.send(n * n)
  numbers.close()
}
for (n : numbers) print(n)
sender.await()
```

```text title="Output"
1
4
9
16
```

The number in brackets says how many values can wait in the channel. `send` waits while it is full, so a fast sender can't fill the memory.

| | |
| --- | --- |
| `c.send(x)` | Puts a value in. In a closed channel, this stops the program. |
| `c.receive()` | Waits for the next value. It is a `T+`, which is `None` once the channel is closed and empty. |
| `for (x : c)` | Receives until then. With `yield`, it gives a `Vector`. |
| `c.close()` | Says that no more values will come. Those that are in there can still be received. |

Several `Future`s can share work by receiving from the same channel:

```jez
vl texts = Channel[String](5)
vl sizes = Channel[Int](5)
vl workers = (1 to 3).map(i => Future {
  for (text : texts) sizes.send(text.size)
})
vl sender = Future {
  for (i : 1 to 100) texts.send("text $i")
  texts.close()
  for (worker : workers) worker.await()
  sizes.close()
}
mt sum = 0
for (size : sizes) sum += size
print(sum)
sender.await()
```

```text title="Output"
692
```

Whoever knows that nothing else will be sent closes the channel. With several senders, that is the one that waits for all of them, as above.

The values can't be changeable data, because the sender could still change them:

```jez
vl lists = Channel[MtVector[Int]](1)
lists.close()
```

```text title="Compiler error"
test.jez:2:12: a Channel can't take MtVector[Int], because the content of MtVector[Int] can change
vl lists = Channel[MtVector[Int]](1)
           ^
```

## Programs that are stuck

If `main` and every `Future` wait for each other, nothing can ever go on. The program then stops, and says where `main` waits:

```jez
vl numbers = Channel[Int](1)
numbers.send(1)
numbers.send(2)
```

```text title="The program stops"
test.jez:4:1: the program is stuck, because everything waits for something else
```

As long as one of them works, sleeps, or waits for `input` or a file, the program goes on.

## All functions

The API has everything about [`Future`](/jez/api/jez/future/), [`Shared`](/jez/api/jez/shared/) and [`Channel`](/jez/api/jez/channel/).
