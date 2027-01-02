---
title: Kafka and Pub/Sub
description: Sending messages to other programs with Apache Kafka or Google Cloud Pub/Sub.
---

With both, one program sends messages and others work on them later. For messages inside one program, there are [channels](/docs/library/sharing/#channels) and [topics](/docs/library/streams/#one-sender-many-readers), and PostgreSQL has [messages of its own](/docs/library/sql-streams/#messages).

## Kafka

`jez add kafka` adds the package. It uses librdkafka 2, which has to be installed, for example with `brew install librdkafka`. If it isn't found, name it in the variable `JEZ_LIBRDKAFKA`:

```sh
export JEZ_LIBRDKAFKA="$(brew --prefix librdkafka)/lib/librdkafka.dylib"
```

A producer sends, and a consumer reads for a group:

```jez title="Needs Kafka"
import jez.json.*
import kafka.*

record Order(id: Int, tea: String)

fn send(orders: Vector[Order]): Result[Unit, Error] = using(Kafka.producer("127.0.0.1:9092")?) { producer =>
  for (order : orders) producer.send("orders", order.toJsonBytes, key = "${order.id}".toBytes)?
  Ok(())
}

fn work(): Result[Unit, Error] = using(Kafka.consumer("127.0.0.1:9092", "kitchen", "orders", earliest = true)?) { consumer =>
  mt goesOn = true
  while (goesOn) consumer.poll(1000)? match {
    case Some(message) => {
      Json.readBytes[Order](message.data) match {
        case Ok(order)  => print("make ${order.tea}")
        case Err(error) => print("skipped a message: ${error.message}")
      }
      consumer.commit()?
    }
    case None => goesOn = false
  }
  Ok(())
}

fn main(): Result[Unit, Error] = {
  send(Vector(Order(1, "mint"), Order(2, "oolong")))?
  work()
}
```

- **`send`** gives `Ok` when Kafka has the message, or an error after 30 seconds. Messages with the same key stay in their order.
- **`poll(1000)`** waits up to a second for the next message. It has `data`, `key`, `partition`, `offset`, and `tombstone` for one that deletes its key.
- **`commit()`** says that the message is done. Without it, the message comes again after a new start. So the work has to be able to happen twice.
- **`earliest = true`** begins with the oldest message if the group is new. Otherwise, it begins with those that come from now on.
- **Settings** of librdkafka go into `options`, such as `Map("security.protocol" -> "SASL_SSL", "sasl.mechanism" -> "PLAIN", "sasl.username" -> name, "sasl.password" -> password)`. Without them, the connection has no encryption.
- **Not in it yet:** several messages in one call, and several topics for one consumer.

The API has everything about [`kafka`](/docs/api/kafka/).

## Google Cloud Pub/Sub

`jez add pubsub` adds the package, which needs nothing else. This sample expects the emulator with the topic `events` and the subscription `jobs`:

```jez title="Needs Pub/Sub"
import pubsub.*

fn main(): Result[Unit, Error] = {
  vl client = PubSub("demo", endpoint = "http://127.0.0.1:8085")
  print(client.publish("events", Vector(Message("hello".toBytes, Map("source" -> "docs"))))?)

  vl batch = client.pull("jobs", maxMessages = 10)?
  for (one : batch) print(one.message.data.toText?)
  client.acknowledge("jobs", batch.map(_.ackId))
}
```

- **For the real service,** leave out `endpoint` and pass a function that gives a current access token: `PubSub("my-project", () => accessToken())`. The client asks it before each request.
- **`publish`** takes up to 1,000 messages and gives back their ids.
- **`acknowledge`** says that messages are done. All others come again.
- **`modifyAckDeadline("jobs", ids, 60)`** asks for another minute, and 0 gives the messages back at once.
- **Not in it yet:** streams of messages, and asking for more time by itself. The package hasn't been tried with the real service yet, only with a server in its tests.

The API has everything about [`pubsub`](/docs/api/pubsub/).
