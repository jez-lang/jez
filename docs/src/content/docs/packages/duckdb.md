---
title: DuckDB
description: Analysis with SQL inside the program, over files and tables.
---

DuckDB is a database for analysis that runs inside a program, and can read CSV and Parquet files directly. `jez add duckdb` adds the package. The [library of DuckDB](https://duckdb.org/docs/installation/) has to be installed, and `JEZ_DUCKDB_LIB` can say where it is.

```jez title="Needs the library of DuckDB"
import duckdb.DuckDB

record Sale(city: String, price: Double)
record Total(city: String, total: Double)

fn main(): Result[Unit, Error] = {
  Dataset(Sale("Oslo", 4.5), Sale("Rome", 9.0), Sale("Oslo", 3.5)).writeCsv("sales.csv")?
  using(DuckDB.open()?) { db =>
    vl totals = db.query[Total]("""
      select city, sum(price) as total from 'sales.csv'
      where price > cast(? as double) group by city order by city""", Vector("4"))?
    print(totals)
    Ok(())
  }
}
```

| | |
| --- | --- |
| `DuckDB.open(path)` | Opens a database file. Without a path, it is only in memory |
| `db.query[T](sql, values)` | All rows as records. The names of the columns have to be those of the fields |
| `db.execute(sql, values)` | A command without rows |
| `db.close()` | Closes it |

- **Values** belong in the `?`, never into the text. They arrive as texts, so convert them with `cast` where a number is needed.
- **The query is a plain text** here, unlike in [`jez.sql`](/docs/library/sql/), so the compiler can't check that nothing from outside is in it.
- **One task at a time** can use a connection.
- For steps in jez itself, a [`Dataset`](/docs/library/datasets/) needs no database.

The API has everything about [`duckdb`](/docs/api/duckdb/).
