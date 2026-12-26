# Apache Kafka for Jez

A native package for direct broker connections using [librdkafka](https://github.com/confluentinc/librdkafka). Add `kafka { folder = "../jez/packages/kafka" }` under `dependencies` in `project.jp`, adjusting the path to your checkout.

Install librdkafka 2.x on the machine running the executable. Linux looks for `librdkafka.so.1` and macOS for `librdkafka.dylib`. Set `JEZ_LIBRDKAFKA` to an absolute library path if needed. For example, after `brew install librdkafka`, run `export JEZ_LIBRDKAFKA="$(brew --prefix librdkafka)/lib/librdkafka.dylib"`.

```jez
import kafka.Kafka

fn main(): Result[Unit, Error] = {
  vl producer = Kafka.producer("127.0.0.1:9092")?
  vl sent = producer.send("events", "hello".toBytes, "order-7".toBytes)
  producer.close()?
  sent
}
```

- `Kafka.consumer(brokers, group, topic, earliest = true)` subscribes to one literal topic. The default starts at the latest offset when no group offset exists. Opening initializes the client. Broker errors can surface later.
- `consumer.poll(1000)?` waits up to 1,000 ms and returns an optional message with partition, offset, key, data and tombstone flag. Commit with `consumer.commit()?` after processing and before polling again. On processing failure, close without committing for redelivery. Handle duplicate deliveries.
- Keep one owner per client and call `close()` on success and failure, for example with `using(producer, p => { vl _ = p.close() }) { p => … }`. Each call waits for its result, while other `Future`s go on. `cancel()` and `within` end the waiting: a message whose `send` was cancelled can still arrive, and one that a cancelled `poll` has already taken comes with the next `poll`. Producer idempotence is enabled. Each send waits for delivery with a 30-second message timeout. An empty producer key means no key. This version targets individual sends and one outstanding delivery per consumer.
- Connections default to plaintext. Both constructors accept `options = Map("security.protocol" -> "SSL", "ssl.ca.location" -> caPath)`. Also supported are `ssl.certificate.location`, `ssl.key.location`, `ssl.key.password`, `sasl.mechanism`, `sasl.username`, `sasl.password`, `client.id` and `broker.address.family`. Use `SASL_SSL` for SASL over TLS.

Run `jez test` here. With an isolated Kafka broker on 127.0.0.1:9092 and topic auto-creation enabled, run `cd integration && jez run --release` to exercise delivery, commit and resume. This uses the topic `events` and group `test-workers`.

The wrapper uses [MPL 2.0](LICENSE). The [public header](src/rdkafka/rdkafka.h) is from [librdkafka 2.6.1](https://github.com/confluentinc/librdkafka/blob/v2.6.1/src/rdkafka.h) and retains its BSD license. The shared library is installed separately.
