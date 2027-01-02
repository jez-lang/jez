---
title: Time limits and cleaning up
description: Cancelling work, limits with within, and closing things with using.
---

Work that nobody needs any more should end, and what it has opened has to be closed. `cancel()` ends the work of a `Future` as soon as it waits: at `await`, `sleep`, `input`, or `send` and `receive` of a [channel](/docs/library/sharing/#channels). Everything that it holds is freed. Work that calculates for a long time without waiting can call `Future.check()`, which ends it there:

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

## Limits for a piece of work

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

- It covers everything that waits inside, also in functions that know nothing of it: `sleep`, `await`, channels, the network, [processes](/docs/library/processes/) and databases. Their own limits still count if they are shorter.
- Of several `within` inside each other, the one whose time is up first ends its block.
- `Future`s that only the block uses are cancelled with it. One that is stored elsewhere goes on.
- `Deadline.left` tells how much time is left, such as to skip work that wouldn't be done in time. It is `None` without a limit.
- Reading and writing a file always finishes, and a calculation goes on until it waits or calls `Future.check()`.

`await(limit)` is different: it only stops waiting, and the `Future` goes on.

## Cleaning up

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

Files, connections and other things of the library close when nothing refers to them any more. `using` closes them earlier. It works with `Connection`, `Listener`, `HttpConnection`, `WebSocket`, `Server`, `Database`, `AsyncLog`, `OtlpSender`, `JsonWriter`, `Channel`, `Topic` and `Process`, which `using` asks to end.

## What cancelling doesn't do

Cancelling doesn't undo anything, such as what the work has already written to a file. If it waits in the middle of sorting, in the function that says what to sort by, it ends after the sorting.
