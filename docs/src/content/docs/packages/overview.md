---
title: Packages by jez
description: What can be added to a project, from databases to compression.
---

What depends on another system, or on a library that not every program needs, doesn't come with the compiler. `jez add` puts it into a [project](/jez/start/projects/):

```sh
jez add redis
```

| Package | What for | Needs on the computer |
| --- | --- | --- |
| [`postgres`](/jez/library/sql/) | PostgreSQL, from version 14 on | |
| [`sqlite`](/jez/library/sqlite-mysql/) | SQLite, as a part of the program | |
| [`mysql`](/jez/library/sqlite-mysql/#mysql-and-mariadb) | MySQL and MariaDB | |
| [`duckdb`](/jez/packages/duckdb/) | Analysis with SQL, inside the program | The library of DuckDB |
| [`redis`](/jez/packages/redis/) | Redis | |
| [`kafka`](/jez/packages/messages/#kafka) | Apache Kafka | librdkafka |
| [`pubsub`](/jez/packages/messages/#google-cloud-pubsub) | Google Cloud Pub/Sub | |
| [`grpc`](/jez/packages/grpc/) | Calls between programs, for servers and clients | libcurl with HTTP/2 |
| [`protobuf`](/jez/packages/grpc/#protocol-buffers) | Protocol Buffers | |
| [`s3`](/jez/packages/s3/) | Files in S3 and similar stores | libcurl |
| [`avro`](/jez/library/avro/) | Avro files and messages | |
| [`arrow`](/jez/packages/column-files/), [`parquet`](/jez/packages/column-files/) | Files stored by column | A library that you build with Rust |
| [`compression`](/jez/packages/compression/) | Zstandard, Gzip, Brotli, Snappy and LZ4 | The libraries of these formats |

A few things are the same for all of them:

- **What can fail** gives a [`Result`](/jez/language/errors/), with an error that has a `message`.
- **Connections are closed** with `close()`, or by [`using`](/jez/library/cancelling/#cleaning-up), which does it whatever happens.
- **Waiting blocks nobody.** Calls over the network wait like everything else in a [`Future`](/jez/library/concurrency/), so others go on.
- **They are young.** Most have the version 0.1, and each page says what isn't in it yet.

[Packages of others](/jez/start/packages/) explains versions, the lock file, and how to publish a package of your own.
