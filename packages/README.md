# Packages

Each folder here is a package of its own, with its own version and a repository in [jez-lang](https://github.com/jez-lang). `jez add kafka` adds one to a project.

| Package | What it does | What it needs on the computer |
| --- | --- | --- |
| [arrow](arrow/README.md) | Files of Apache Arrow | Its codec, built once with Rust |
| [avro](avro/README.md) | Files, values and messages of Apache Avro | |
| [compression](compression/README.md) | Zstandard, gzip, Brotli, Snappy and LZ4 | zlib with headers, and the library of each format |
| [duckdb](duckdb/README.md) | SQL for analysis inside a program | The library of DuckDB |
| [grpc](grpc/README.md) | Calls and answers of gRPC | libcurl with headers and HTTP/2 |
| [kafka](kafka/README.md) | Apache Kafka | librdkafka |
| [mysql](mysql/README.md) | MySQL and MariaDB | |
| [parquet](parquet/README.md) | Files of Apache Parquet | Its codec, built once with Rust |
| [postgres](postgres/README.md) | PostgreSQL | |
| [protobuf](protobuf/README.md) | Messages of Protocol Buffers | |
| [pubsub](pubsub/README.md) | Google Cloud Pub/Sub | |
| [redis](redis/README.md) | Redis | |
| [s3](s3/README.md) | Objects in S3 and similar services | libcurl with headers and AWS SigV4 |
| [sqlite](sqlite/README.md) | SQLite | |

## Changing them

Run `sbt install` in the main folder, and then `jez check` and `jez test` in the folder of the package. To try one in another project, name its folder in `project.jp`:

```text
dependencies {
  grpc { folder = "../jez/packages/grpc" }
}
```

`grpc` and `s3` both have a copy of `src/transfer.h`, so change them together. A test compares them.

[tools/package-tests](../tools/package-tests) uses seven of the packages in one program. `jez test` there needs their libraries, but no server and no account.

`tools/publish.sh grpc` shows what would go into the repository of a package, and `--push` publishes it with the tag of its version.
