# jez.sql

Decided on 2026-12-26. Comes after [projects](projects.md), because its commands need them.

## Decisions

| Question | Decision |
| --- | --- |
| Values in queries | Where a query is expected, `$id` in the text becomes a separate parameter, never text. An ordinary `String` isn't accepted. `Sql.raw` is the way out. |
| Query builder | Everyday queries: filters, order, limits, picking columns, inner and left joins, groups with sums and counts, insert, update and delete |
| Checks | Against the record when a query first runs, and with `jez sql check` for all queries of a project. Compiling never needs a database. |
| Names | `createdAt` is `created_at`, `OrderItem` is `order_item`. `@name` and `@table` give others. Plurals aren't guessed. |
| Also there | `COPY`, `LISTEN`/`NOTIFY`, migrations |
| Other databases | Shared parts in `jez.sql`, PostgreSQL in `jez.sql.postgres` |

```jez
vl user = db.first[User]("select * from users where id = $id")?

vl adults = db.from[User].where(_.age >= 18).orderBy(_.name).take(10).all()?
```

## Stages

| Stage | What |
| --- | --- |
| 1 | The protocol: connecting, SCRAM-SHA-256 with and without channel binding, MD5, TLS, errors, cancelling |
| 2 | Queries with `Sql`, prepared statements, rows into records in the binary format |
| 3 | Transactions with savepoints, the pool, results as a `Stream` |
| 4 | Speed: several queries on the way at once, measured against pgjdbc, pgx and tokio-postgres |
| 5 | `COPY`, also from and to a `Dataset`, and `LISTEN`/`NOTIFY` as a `Stream` |
| 6 | The query builder |
| 7 | Migrations, `jez sql migrate`, `jez sql check` |

## What makes it fast

- **Binary format** in both directions, so that numbers, times and `Bytes` aren't turned into text.
- **The compiler writes the reader for each record**, as it does for JSON. Rows go from the network buffer into the record without values in between.
- **Each connection keeps its prepared statements**, found by the text of the query, which is a constant of the program.
- **Several queries in one round trip.** `Future`s that share a connection don't wait for each other's answers. A transaction has its connection for itself.
- **Large results in parts**, so a `Stream` of rows needs little memory. The reader sets the pace.

## Rules worked out from the decisions

- Types: all numbers, `Decimal`, `String`, `Bool`, `Bytes`, the types of `jez.time`, UUID, `Json` and records for `jsonb`, arrays as `List`, enums. `T+` for columns that can be `null`. A `null` for a type without `+` is an error that names the column.
- `Json` and records in `jsonb` go through the JSON code that exists.
- A `List` in a query becomes an array: `where id = any($ids)`.
- A transaction ends with a commit for `Ok` and is undone for `Err` or when its `Future` is cancelled. Cancelling also tells the server to stop the query.
- Nothing is sent again by itself after an error, except when a connection from the pool turned out to be closed before anything was sent.
- Migrations are files such as `001_users.sql`. Each runs in a transaction, a lock stops two programs from doing it at once, and a changed file that was already applied is an error.
- Tests run against PostgreSQL 14, 17 and 18 in Docker. Without Docker, they are skipped with a message, so that `sbt test` works everywhere. CI has a server as a service.
