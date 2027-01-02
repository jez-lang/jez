---
title: A tour of jez
description: Most of the language in ten minutes, with links to the details.
---

Each part of this page is a program of its own. [Your first program](/docs/start/first-program/) tells how to run them, and **Run** below a program does it here, if it needs no files or network.

## Values and functions

`vl` names a value, and `mt` a variable that can change. A function says what it takes and what it gives. Its last expression is the result.

```jez
fn greeting(name: String, times: Int = 1): String = {
  vl word = if (times > 2) "Hello again" else "Hello"
  "$word, $name!"
}

fn main(): Unit = {
  mt visits = 1
  print(greeting("Ann"))
  visits += 2
  print(greeting("Ann", times = visits))
}
```

```text title="Output"
Hello, Ann!
Hello again, Ann!
```

More: [Basics](/docs/language/basics/), [numbers](/docs/language/numbers/), [functions](/docs/language/functions/)

## Data

A record holds data that doesn't change. An enum has a fixed set of cases, and `match` has to cover all of them.

```jez
record Address(city: String, street: String)
record Customer(name: String, address: Address)

enum Payment {
  case Cash
  case Card(number: String)
  case Invoice(days: Int)
}

fn describe(payment: Payment): String = payment match {
  case Cash                 => "in cash"
  case Card(number)         => "with the card ending in ${number[-4:]}"
  case Invoice(d) if d > 30 => "later than usual"
  case Invoice(d)           => "within $d days"
}

fn main(): Unit = {
  vl ann = Customer("Ann", Address("Gdynia", "Morska 1"))
  print(ann.copy(address.city = "Sopot"))
  for (one : List(Payment.Cash, Payment.Card("5500123456781234"), Payment.Invoice(14))) print(describe(one))
}
```

```text title="Output"
Customer(Ann, Address(Sopot, Morska 1))
in cash
with the card ending in 1234
within 14 days
```

More: [Records](/docs/language/records/), [enums and match](/docs/language/enums/), [classes](/docs/language/classes/), [traits](/docs/language/traits/)

## Collections

`List`, `Vector`, `Map` and `Set` never change. Steps on them give new ones, and a chain of steps becomes a single loop.

```jez
record Visit(page: String, seconds: Int)

fn main(): Unit = {
  vl visits = Vector(Visit("/tea", 40), Visit("/pots", 5), Visit("/tea", 90), Visit("/about", 12))

  print(visits.filter(_.seconds > 10).map(_.page).distinct)
  print(visits.sorted(_.seconds, reverse = true)[0])
  print(Map(page -> all.map(_.seconds).sum for page, all : visits.groupBy(_.page) if all.size > 1))

  for (place, visit : visits.top3.enumerate(start = 1)) print("$place. ${visit.page}")
}

extension (visits: Vector[Visit]) {
  fn top3: Vector[Visit] = visits.sorted(_.seconds, reverse = true)[:3]
}
```

```text title="Output"
Vector(/tea, /about)
Visit(/tea, 90)
Map(/tea -> 130)
1. /tea
2. /tea
3. /about
```

Where a function with one parameter is needed, its fields can stand alone, as in `filter(seconds > 10)`. A `for` can end early with `while`, and its `else` runs if there was no round. `pipe` and `tap` give a single value steps too.

```jez
record Visit(page: String, seconds: Int)

fn minutes(seconds: Int): Int = seconds / 60

fn main(): Unit = {
  vl visits = Vector(Visit("/tea", 40), Visit("/pots", 5), Visit("/tea", 90), Visit("/about", 12))
  print(visits.filter(seconds > 10).map(page))

  for (visit : visits while visit.seconds > 10) print("read ${visit.page}")
  for (visit : visits if visit.seconds > 100) print("long: ${visit.page}")
  else print("no long visits")

  vl total = visits.map(seconds).sum.tap(s => print("$s seconds")).pipe(minutes)
  print("$total minutes")
}
```

```text title="Output"
Vector(/tea, /tea, /about)
read /tea
no long visits
147 seconds
2 minutes
```

More: [Collections](/docs/library/collections/), [working with them](/docs/library/collection-methods/), [loops](/docs/language/loops/), [one step after another](/docs/language/more-functions/#one-step-after-another), [extensions](/docs/language/extensions/)

## Errors

What can fail gives a `Result`. `?` takes the value out, or ends the function with the error. `String+` is a `String` that can be missing.

```jez
record Config(port: Int, host: String+)

fn read(settings: Map[String, String]): Result[Config, String] = {
  vl text = settings.get("port").toResult("there is no port")?
  vl port = text.toInt.toResult("the port '$text' is no number")?
  if (port between 1 and 65535) Ok(Config(port, settings.get("host"))) else Err("there is no port $port")
}

fn main(): Unit = {
  print(read(Map("port" -> "8080", "host" -> "example.com")))
  print(read(Map("port" -> "80")).map(_.host.getOrElse("localhost")))
  print(read(Map("port" -> "http")))
  print(read(Map("port" -> "70000")))
}
```

```text title="Output"
Ok(Config(8080, Some(example.com)))
Ok(localhost)
Err(the port 'http' is no number)
Err(there is no port 70000)
```

More: [Errors and missing values](/docs/language/errors/)

## Numbers that mean something

Money is exact, and lengths of time and other quantities have their units. The compiler finds a sum that makes no sense.

```jez
import jez.time.*
import jez.units.*

fn main(): Unit = {
  vl price: Decimal = Decimal("0.10")
  print(price * 3 == Decimal("0.30"))

  vl speed = 42.195km / 2.5h
  print(speed.to(km/h))
  print(10km / speed < 1h)

  vl start = DateTime(Date(2026, 12, 31), Time(23, 30))
  print(start + 45min)
}
```

```text title="Output"
true
16.878 km/h
true
2027-01-01T00:15
```

More: [Exact numbers](/docs/library/decimal/), [time](/docs/library/time/), [units](/docs/library/units/)

## Files and formats

Records become JSON, CSV and other formats without more code. Reading checks everything, and says what is wrong and where.

```jez
import jez.io.*
import jez.json.*

record Tea(name: String, @name("price_eur") price: Decimal, tags: Vector[String] = Vector())

fn main(): Result[Unit, Error] = {
  File("teas.json").write(Vector(Tea("Mint", Decimal("4.20")), Tea("Oolong", Decimal("9.80"), Vector("new"))).toJson)?
  vl teas = Json.load[Vector[Tea]]("teas.json")?
  print(teas.filter(_.price < 5))
  print(Json.read[Tea]("{\"name\": \"Mint\", \"price_eur\": \"cheap\"}").mapErr(_.message))

  vl table = teas.toDataset
  print(table.agg(count(), max(price)))
  Ok(())
}
```

```text title="Output"
Vector(Tea(Mint, 4.20, Vector()))
Err(price_eur: expected a number, found "cheap" (line 1, column 31))
Dataset((2, 9.80))
```

More: [Files](/docs/library/files/), [JSON](/docs/library/json/), [datasets](/docs/library/datasets/)

## At the same time

A `Future` runs next to the rest of the program. A `Scope` holds several together: the first error ends all of them.

```jez
import jez.time.*

record NoPage(name: String) extends Error { fn message: String = "'$name' is no page" }

fn load(page: String): Result[Int, Error] = {
  sleep(10ms)
  if (page.startsWith("/")) Ok(page.size * 100) else Err(NoPage(page))
}

fn total(first: String, second: String): Result[Int, Error] = Scope.run(scope => {
  vl a = scope.start { load(first) }
  vl b = scope.start { load(second) }
  Ok(a.await() + b.await())
})

fn main(): Unit = {
  print(total("/tea", "/pots"))
  print(total("/tea", "pots").mapErr(_.message))
}
```

```text title="Output"
Ok(900)
Err('pots' is no page)
```

More: [Concurrency](/docs/library/concurrency/), [time limits](/docs/library/cancelling/), [sharing data](/docs/library/sharing/)

## A web server

The parameters of a route come from the path, the query and the body. The compiler writes the code that reads and checks them.

```jez
import jez.http.*

record Tea(name: String, price: Decimal)

@path("/teas")
class Teas(all: Vector[Tea]) extends Controller {
  @get
  fn search(below: Decimal = 100): Vector[Tea] = all.filter(_.price < below)

  @get("/{name}")
  fn find(name: String): Tea+ = all.find(_.name == name)
}

fn main(): Unit = {
  vl server = Server(port = 8080)
  server.add(Teas(Vector(Tea("mint", Decimal("4.20")), Tea("oolong", Decimal("9.80")))))
  for (path : List("/teas?below=5", "/teas/oolong", "/teas/soup")) {
    vl answer = server.answer(Request("GET", path))
    print("${answer.status} ${answer.text.getOrElse("")}")
  }
}
```

```text title="Output"
200 [{"name":"mint","price":4.20}]
200 {"name":"oolong","price":9.80}
404 {"title":"Not Found","status":404,"detail":"there is nothing at this address"}
```

This one answers three requests by itself, to show what happens. A real one ends with `server.run()`.

More: [HTTP servers](/docs/library/http/), [clients](/docs/library/http-client/), [services](/docs/language/services/), [SQL](/docs/library/sql/)

## Tests

A function with `@test` is a test, and `jez test` runs all of them. If a check fails, it shows both sides.

```jez
fn initials(name: String): String = name.split(" ").filter(_.nonEmpty).map(_.take(1).toUpperCase).join("")

@test
fn shortensNames(): Unit = {
  check(initials("ada lovelace") == "AL")
  check(initials("  plato ") == "P")
  check(initials("") == "")
}
```

```text title="jez test"
ok      shortensNames

1 passed, 0 failed
```

A test with parameters, such as `fn keepsTheSize(xs: Vector[Int])`, runs 100 times with [random inputs](/docs/start/tests/#random-inputs). `jez debug` starts a program in a [debugger](/docs/reference/commands/#debugging).

More: [Tests](/docs/start/tests/), [projects](/docs/start/projects/)
