---
title: Redis
description: Reading, writing and counting in Redis, with several commands at once.
---

The package `redis` speaks with Redis directly, so nothing has to be installed for it: `jez add redis`.

This keeps the result of slow work for ten minutes, and counts how often a page is seen:

```jez title="Needs Redis"
import jez.json.*
import redis.*

record Weather(city: String, celsius: Double)

fn ask(city: String): Weather = Weather(city, 21.5) // Imagine something slow here.

fn weather(db: Redis, city: String): Result[Weather, Error] = {
  vl key = "weather:$city"
  db.get(key)? match {
    case Some(bytes) => Ok(Json.readBytes[Weather](bytes)?)
    case None => {
      vl found = ask(city)
      db.command(Vector("SET".toBytes, key.toBytes, found.toJsonBytes, "EX".toBytes, "600".toBytes))?
      Ok(found)
    }
  }
}

fn main(): Result[Unit, Error] = using(Redis.open()?) { db =>
  print(weather(db, "Gdynia")?)
  db.command(Vector("INCR".toBytes, "views".toBytes))? match {
    case Reply.Number(n) => print("seen $n times")
    case other           => print("unexpected: $other")
  }
  Ok(())
}
```

`Redis.open(host = "127.0.0.1", port = 6379, tls = false, timeout = 30.seconds)` opens a connection.

| | |
| --- | --- |
| `db.get(key)` | The value as `Bytes`, or `None` if there is none |
| `db.set(key, bytes)` | Stores a value |
| `db.command(parts)` | Any command. Its parts are `Bytes`, so keys and values can have any content |
| `db.pipeline(commands)` | Sends several commands at once, and gives their answers in the same order. That saves the way there and back for each |
| `db.close()` | Ends the connection |

An answer is a `Reply`: `Simple(text)`, `Number(value)`, `Bulk(bytes)`, `Items(values)`, `Missing`, or `Failure(reason)`. `command` turns a `Failure` into an `Err`. In a `pipeline`, it stands at its place, because the other commands have still run.

## Good to know

- **To sign in,** send `AUTH` with the name and the password as the first command, over a connection with `tls = true`.
- **One connection is for one task at a time.** Open several for several `Future`s.
- **After an error of the network,** a time limit or a `cancel()`, the connection is closed. If that happens while writing, look whether the command has worked before you send it again.
- **Not in it yet:** subscribing to channels, clusters, and the protocol RESP3.

The API has everything about [`redis`](/docs/api/redis/).
