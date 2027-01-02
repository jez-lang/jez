---
title: Arrow and Parquet
description: Files that store tables by column, for exchanging them with Python, Spark and others.
---

pandas, Spark, DuckDB and many others read Parquet and Arrow. Parquet files are small and good for keeping. Arrow files are quick to open.

| | Add it | Library |
| --- | --- | --- |
| Parquet | `jez add parquet` | `JEZ_PARQUET_LIB` names it |
| Arrow | `jez add arrow` | `JEZ_ARROW_LIB` names it |

Both need a library that you build with [Rust](https://rustup.rs/). Clone [its repository](https://github.com/jez-lang/parquet) and run this there:

```sh
cargo build --locked --release --manifest-path native/Cargo.toml
export JEZ_PARQUET_LIB="$PWD/native/target/release/libjez_parquet.so"
```

On macOS, its name ends in `.dylib`. For Arrow, it is `libjez_arrow` in [the other repository](https://github.com/jez-lang/arrow). A program that you give to others needs the library too.

```jez title="Needs the library for Parquet"
import parquet.Parquet

record City(id: Long, name: String, people: Long)
record Name(name: String)

fn main(): Result[Unit, Error] = {
  Parquet.write("cities.parquet", Vector(City(1, "Łódź", 645000), City(2, "Oslo", 717000)))?
  print(Parquet.read[City]("cities.parquet")?.toDataset.filter(people > 700000))
  print(Parquet.read[Name]("cities.parquet", columns = Vector("name"), limit = 1)?)
  Ok(())
}
```

`Arrow.write` and `Arrow.read` work in the same way.

- **`columns`** reads only these, and **`limit`** only so many rows. Parquet then doesn't load the rest.
- **The columns** follow from the records, as in [JSON](/docs/library/json/). There has to be at least one row. A small type such as `Short` can have a larger one in the file.
- **All rows are in memory.** For files that are larger, use [CSV, JSON](/docs/library/dataset-files/#files-that-dont-fit-in-memory) or [Avro](/docs/library/avro/).
- **Not in it yet:** streams of Arrow.

The API has everything about [`arrow`](/docs/api/arrow/) and [`parquet`](/docs/api/parquet/).
