# DuckDB for jez

```sh
jez add duckdb
```

```jez
import duckdb.DuckDB

record Total(city: String, n: Long)

fn main(): Result[Unit, Error] = {
  vl db = DuckDB.open()?
  vl rows = db.query[Total]("select ? as city, count(*) as n from range(100)", Vector("Oslo"))
  db.close()?
  print(rows?)
  Ok(())
}
```

Install the DuckDB shared library. Set `JEZ_DUCKDB_LIB` to its absolute path or make libduckdb available to the system loader. The public C header comes from [DuckDB 1.4.3](https://github.com/duckdb/duckdb/tree/v1.4.3) under the [MIT license](LICENSE-duckdb).

Pass a database path for persistence. Execute statements with `db.execute`. Use trusted SQL with `?` placeholders for values. Parameters are bound as strings, so cast them in SQL when needed. Queries must be valid as a subquery. Alias columns to match the output record. Results materialize through DuckDB JSON conversion. Use one operation at a time per connection. Calls are synchronous. Close the handle on both success and failure.

Version 0.2.0 needs jez 0.5 or newer. `using(db) { db => … }` closes it at the end.

Run `jez test` here. The package uses [MPL 2.0](LICENSE).
