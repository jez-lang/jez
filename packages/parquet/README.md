# Apache Parquet for jez

```sh
jez add parquet
```

```jez
import parquet.Parquet

record City(id: Long, name: String)
record Name(name: String)

fn main(): Result[Unit, Error] = {
  vl path = "cities.parquet"
  Parquet.write(path, Vector(City(1L, "Łódź"), City(2L, "Oslo")))?
  print(Parquet.read[Name](path, Vector("name"), limit = 1)?)
  Ok(())
}
```

The package needs a codec in Rust. Clone [its repository](https://github.com/jez-lang/parquet) and build it there with `cargo build --locked --release --manifest-path native/Cargo.toml`. Set `JEZ_PARQUET_LIB` to the absolute path of `native/target/release/libjez_parquet.so` on Linux or `native/target/release/libjez_parquet.dylib` on macOS. Ship the shared library alongside the program.

The writer infers a schema from a nonempty vector of JSON-compatible records and replaces the file only once all of it is written. The bridge materializes JSON and record batches. It does not preserve exact physical numeric widths or expose zero-copy buffers. Select columns by top-level field name and apply a row limit for smaller results. Calls run synchronously. The writer uses Zstandard compression. The reader passes column projection and row limits to the Parquet engine.

Run `jez test` here. The package uses [MPL 2.0](LICENSE).
