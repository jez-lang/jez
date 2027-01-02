---
title: Tests
description: Functions that check the others, and jez test.
---

A test is a function with `@test`. `check` tells what has to be true:

```jez
fn doubled(x: Int): Int = x * 2

@test
fn doublesNumbers(): Unit = {
  check(doubled(4) == 8)
  check(doubled(0) == 0)
}
```

`jez test` runs all tests of a [project](/docs/start/projects/), and `jez test numbers.jez` those in one file:

```text title="jez test"
ok      doublesNumbers

1 passed, 0 failed
```

Its result is `Unit`, or a `Result[Unit, ...]` so that it can use [`?`](/docs/language/errors/).

## Given, when, then

Longer tests can have sections:

```jez
record Order(id: Int, total: Double) {
  fn discounted: Double = if (total > 100.0) total * 0.9 else total
}

@test("large orders get a discount")
fn discountForLargeOrders(): Unit = {
  given("an order over the limit") {
    vl order = Order(1, 250.0)
  }
  when {
    vl price = order.discounted
  }
  then {
    price == 225.0
    price < order.total
  }
}
```

```text title="jez test"
ok      discountForLargeOrders: large orders get a discount

1 passed, 0 failed
```

| Section | What it is for |
| --- | --- |
| `given` | What the test starts from |
| `when` | What happens |
| `then` | What has to be true. Each line that is a `Bool` is a check of its own. |

All sections are optional. Each can have a text, and can come several times. What `given` and `when` define can be used in all later sections. In front of a `Bool` that isn't a line of its own, for example in a loop, `check` works in `then` too.

`given`, `when`, `then` and `check` need no import. They only have this meaning in a function with `@test`, and a definition of the program with the same name counts first.

## When a check fails

`jez test` shows the code, and the values of both sides if it is a comparison:

```jez
fn average(xs: Vector[Double]): Double = xs.sum / 2.0

@test
fn averages(): Unit = {
  given("three numbers") {
    vl xs = Vector(1.0, 2.0, 6.0)
  }
  then {
    average(xs) == 3.0
    average(xs) < xs.max
  }
}
```

```text title="jez test"
FAILED  averages
  numbers.jez:9:5: average(xs) == 3.0
    given three numbers
    left:  4.5
    right: 3.0

0 passed, 1 failed
```

For a comparison with [several values](/docs/language/comparisons/#comparing-with-several-values), it also shows the first one of a collection that is wrong for `all` or `none`.

The test goes on after that, so one run shows all checks that fail. A test has also failed if it ends with an `Err`, stops the program or takes longer than a minute. What a test prints is only shown if it failed.

## Random inputs

A test with parameters gets random values for them. It runs 100 times, each time with others, or as often as it can in ten seconds:

```jez
fn withoutRepeats(xs: Vector[Int]): Vector[Int] = xs.toSet.toVector

@test
fn keepsTheSize(xs: Vector[Int]): Unit = check(withoutRepeats(xs).size == xs.size)
```

```text title="jez test"
FAILED  keepsTheSize
  with xs = Vector(0, 0)
  numbers.jez:4:48: withoutRepeats(xs).size == xs.size
    left:  1
    right: 2
  the same again with '--seed 8'

0 passed, 1 failed
```

The first values that fail are often long and confusing. So jez looks for simpler ones that fail at the same place, and shows these. `jez test --seed 8` tries the same values again, and `jez test --runs 5000` tries more of them.

There are random values of numbers, strings, optionals, tuples, collections, dates and times, and of your own records and enums. The numbers include the largest and smallest ones, but no `NaN` and no infinite ones. If values have to follow rules, or for classes and traits, take a [`Random`](/docs/library/random/) and make them from that. They get simpler too:

```jez
import jez.random.Random

@test
fn staysInTheRange(random: Random): Unit = {
  vl low = random.int(1 to 100)
  vl x = random.int(low to 200)
  check(x >= low && x <= 200)
}
```

```text title="jez test"
ok      staysInTheRange (100 runs)

1 passed, 0 failed
```

All runs of a test are in one process. If one only fails because of what another one left behind, `jez test` says so.

## Tests with time and tasks

`@simulated` is for tests of work with a [`Future`](/docs/library/concurrency/), which otherwise can pass today and fail tomorrow:

```jez
class Account(mt balance: Int)

fn withdraw(account: Shared[Account], amount: Int): Unit = {
  vl before = account.use(a => a.balance)
  account.use(a => a.balance = before - amount)
}

@test @simulated
fn withdrawsTwice(): Unit = {
  vl account = Shared(Account(100))
  vl both = Vector(10, 10).map(amount => Future { withdraw(account, amount) })
  both.foreach(one => one.await())
  check(account.use(a => a.balance) == 80)
}
```

```text title="jez test"
FAILED  withdrawsTwice
  numbers.jez:13:9: account.use(a => a.balance) == 80
    left:  90
    right: 80
  the same again with '--seed 3'

0 passed, 1 failed
```

- **Order:** only one task runs at a time. Another one can go on where a task waits, starts a `Future`, or uses a `Shared` or a `Channel`. Each of the 100 runs has another random order, and the same seed always gives the same ones.
- **Time:** the clock starts at the beginning of the year 2000 and stands still while something runs. When all tasks wait, it jumps to the next time that one of them waits for. So `sleep(1.hours)` takes no time, and is still exactly an hour for `Instant.now()`, `Stopwatch` and `within`. A loop that looks at the clock until some time has passed never ends, unless it calls `sleep`.

```jez
import jez.time.*

@test @simulated
fn givesUpAfterAMinute(): Unit = {
  vl watch = Stopwatch()
  check(within(1.minutes) { sleep(5.minutes); Ok(1) }.isErr)
  check(watch.elapsed == 1.minutes)
}
```

```text title="jez test"
ok      givesUpAfterAMinute (100 runs)

1 passed, 0 failed
```

A simulated test can have parameters too. Files work as always. The network and other programs stay real, so tests with them can differ each time.

## Where tests are

They can stand next to the code, or in the folder `test` of a project. A file in `test/orders` belongs to the [package](/docs/language/files-and-packages/) `orders`, so it can test what is `private` there.

## Parts that a test replaces

With [services](/docs/language/services/#tests), a test passes its own part to `inject`, such as a mailer that sends nothing. All others are those of the program.

## Which tests run

| Command | Which ones |
| --- | --- |
| `jez test` | All tests of the project |
| `jez test discount` | Those with `discount` in their package, name or text |
| `jez test test/orders/OrderTest.jez` | Those in this file |

`--runs` and `--seed` are for tests with parameters or `@simulated`.

Each test runs in a process of its own, and several run at the same time. If they need the same file or port, `jez test --sequential` runs one after the other. The current folder of a test is that of the project.
