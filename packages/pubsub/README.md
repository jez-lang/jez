# Google Cloud Pub/Sub for Jez

Publish batches, pull messages and acknowledge deliveries over the [Pub/Sub REST API](https://cloud.google.com/pubsub/docs/reference/rest). Add `pubsub { folder = "../jez/packages/pubsub" }` under `dependencies` in `project.jp`, adjusting the path to your checkout.

This example expects an emulator with an existing topic `events` and subscription `jobs` in project `demo`.

```jez
import pubsub.{Message, PubSub}

fn main(): Result[Unit, Error] = {
  vl client = PubSub("demo", endpoint = "http://127.0.0.1:8085")
  vl messages = Vector(Message("hello".toBytes, Map("source" -> "example")))
  print(client.publish("events", messages)?)
  vl batch = client.pull("jobs", 10)?
  for (delivery : batch) print(delivery.message.data.toText?)
  client.acknowledge("jobs", batch.map(_.ackId))
}
```

For Google Cloud, use `PubSub(project, () => accessToken())` with your own function returning a current OAuth access token. The client calls it per request and supplies the Bearer prefix. The default endpoint is `https://pubsub.googleapis.com`. Credentials and refresh logic belong to the caller. Leave the token empty for a local emulator.

Use individual IDs without the project path. Binary data uses Base64 in JSON. A publish batch takes 1–1,000 messages and returns their IDs. Pull can return an empty vector. Acknowledge only processed deliveries. To extend a lease, call `client.modifyAckDeadline("jobs", ids, 60)`. Zero requests redelivery. The client has a 60-second default request timeout. It implements unary pull without automatic lease management, retries, or streaming pull.

Run `jez test` here. Tests use a local HTTP server and require no cloud credentials. [MPL 2.0](LICENSE).
