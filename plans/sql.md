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
| 1 (done) | The protocol: connecting, SCRAM-SHA-256 with and without channel binding, MD5, TLS, errors, cancelling |
| 2 (done) | Queries with `Sql`, prepared statements, rows into records in the binary format |
| 3 (done) | Transactions with savepoints, the pool, results as a `Stream` |
| 4 (done) | Speed: several queries on the way at once, measured against pgjdbc, pgx and tokio-postgres |
| 5 (done) | `COPY`, also from a `Dataset`, and `LISTEN`/`NOTIFY` as a `Stream` |
| 6 (done) | The query builder |
| 7 (done) | Migrations, `jez sql migrate`, `jez sql check` |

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

## How it turned out

### Stages 1 to 4

- An answer goes from the network to the one who asked in the buffer where it arrived, and the code for the record reads it there.
- If a connection has nothing to do, whoever asks writes the query itself. On a busy one, queries wait for a moment and go out together.
- Nothing in jez runs when a `Future` is cancelled. So the reader of a connection looks every 0.2 seconds whether somebody still refers to the question or the transaction that is open. If not, it cancels the query on the server and undoes the transaction.
- Server certificates always have to be right. `sslmode=prefer` and `allow` are refused, because they would go on without TLS if somebody on the way asks for it.
- `ULong`, `Half`, `Char` and `Zoned` have no type in databases. The compiler says what to use instead.
- Arrays in queries are sent as text, which works for arrays of all types. Dates, times and `Decimal`s in queries too.
- A query is prepared again if a table has changed, outside of a transaction. A connection keeps 500 queries.
- Not there: Unix sockets, `.pgpass`, Kerberos, and passwords that need the normalization of SASLprep.

Measured on a Mac with an M processor and PostgreSQL 17 in Docker, in milliseconds. Each row becomes a record with 5 fields. The server's own work is part of all numbers.

| | jez | tokio-postgres 0.7 | pgx 5 | pgjdbc 42.7.8 |
| --- | --- | --- | --- | --- |
| 5000 queries for a row, one after another | 1200 | 1280 | 1110 | 1140 |
| 96,000 queries, 10 connections, 64 at once (pgjdbc: 10) | 1110 | 960 | 3860 | 3610 |
| 1,000,000 rows | 220 | 220 | 240 | 240 |

### Stage 5

- `copyInto` takes collections and `Dataset`s, `copyStreamInto` streams. Outside of a transaction, each runs in one of its own.
- There is no `COPY` out of a table. `db.all[T](…)` reads the binary format as fast, and `.toDataset` makes a `Dataset` of it.
- Rows of `COPY` go out as text, so that the server turns values into the type of the column.
- If whoever copies is cancelled, the connection ends. The protocol has no other way to stop in the middle of a row without waiting.

### Stage 6

- Code in the steps is checked as for a `Dataset`, and then translated. A query knows a piece of SQL for each column of its rows, so steps can be added to it in other functions too.
- If SQL can't add a step to a query, as `where` after `take`, the query so far becomes a table in the next one.
- `update` and `delete` only work on `Table`, which is what `from` and `where` give, so a query with a join or a limit has no such methods.
- `sum` of whole numbers and `count()` give a `Long`, unlike in a `Dataset`. Sums of `Float` are `Double`.
- `agg` without `groupBy` gives no row if there are none, as in a `Dataset`. `count()` on the query gives 0.
- `insertAll` uses `COPY`. `into[T].insertAll` needs the rows back, so it sends up to 1000 at once.
- Fields inside of JSON columns need a query as a text.

### Stage 7

- `jez sql` compiles a small program that uses the driver of the library, so the compiler needs none of its own.
- The address comes from `DATABASE_URL`, or from `sql.database` in `project.jp`.
- `jez sql check` prepares each query on the server, which doesn't run it. For the query builder, it checks that the table of each record has its columns. Queries of several parts are only counted.
- Migrations only go forward. A new file with a lower number than one that has run is an error, because the order would differ between databases.
