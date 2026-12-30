---
title: Large results and messages
description: Rows as a stream, many rows at once with COPY, and messages between programs.
---

## Large results

`db.stream` asks for 1000 rows at once, or for as many as `rows` says. It gets the next ones while the program works on the last ones. The stream has a connection for itself until it ends.

```jez
import jez.sql.*
import postgres.Postgres

fn main(): Result[Unit, Error] = {
  vl db = Postgres.open("postgres://me:secret@localhost/shop")?
  print(db.stream[Int]("select generate_series(1, 100000)").filter(n => n % 7 == 0).foldLeft(0, (count, n) => count + 1))
  Ok(())
}
```

```text title="Output"
Ok(14285)
```

## Many rows at once

`db.copyInto` adds many rows with PostgreSQL's `COPY`. That is much faster than an `insert` for each. All of the rows count, or none:

```jez
import jez.sql.*
import postgres.Postgres

record Reading(sensor: Int, celsius: Double)

fn main(): Result[Unit, Error] = {
  vl db = Postgres.open("postgres://me:secret@localhost/shop")?
  db.runScript("drop table if exists readings; create table readings (sensor int, celsius float8, note text)")?
  vl readings = (1 to 10000).toVector.map(i => Reading(i % 10, i.toDouble / 100.0))
  print(db.copyInto("readings", readings)?)
  print(db.one[Double]("select max(celsius) from readings")?)
  Ok(())
}
```

```text title="Output"
10000
100.0
```

The fields of a record say which columns get a value. A tuple needs one for each column of the table, in order. The rows can also be a `Dataset`, and `db.copyStreamInto(table, stream)` takes them from a stream as they arrive.

## Messages

`db.notify` tells something to all who listen to a channel, also in other programs. `db.listen` gives what they hear as a stream. In a transaction, messages go out when it counts.

```jez
import jez.sql.*
import postgres.Postgres
import jez.stream.*

fn main(): Result[Unit, Error] = {
  vl db = Postgres.open("postgres://me:secret@localhost/shop")?
  vl orders = db.listen("orders")?
  db.notify("orders", "17")?
  db.notify("orders", "18")?
  orders.take(2).foreach(notice => print("order ${notice.text}"))
}
```

```text title="Output"
order 17
order 18
```

The stream has a connection for itself. If that breaks, the stream ends with an error, because messages from then on are lost.
