# Apache Arrow for jez

```sh
jez add arrow
```

```jez
import arrow.Arrow

record City(id: Long, name: String)
record Name(name: String)

fn main(): Result[Unit, Error] = {
  vl path = "cities.arrow"
  Arrow.write(path, Vector(City(1L, "Łódź"), City(2L, "Oslo")))?
  print(Arrow.read[Name](path, Vector("name"), limit = 1)?)
  Ok(())
}
```

The package needs a codec in Rust. Clone [its repository](https://github.com/jez-lang/arrow) and build it there with `cargo build --locked --release --manifest-path native/Cargo.toml`. Set `JEZ_ARROW_LIB` to the absolute path of `native/target/release/libjez_arrow.so` on Linux or `native/target/release/libjez_arrow.dylib` on macOS. Ship the shared library alongside the program.

The writer infers a schema from a nonempty vector of JSON-compatible records and replaces the file only once all of it is written. The bridge materializes JSON and record batches. It does not preserve exact physical numeric widths or expose zero-copy buffers. Select columns by top-level field name and apply a row limit for smaller results. Calls run synchronously. This package reads and writes Arrow IPC files. IPC streams are outside this version.

Run `jez test` here. The package uses [MPL 2.0](LICENSE).
