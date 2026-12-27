# Code of others in jez

These files keep their own licenses, which are in the files or next to them. All of them allow use in open and closed programs, if the notice stays. A program that you distribute needs the notices of the parts that it contains.

| Code | Files | License | In which programs |
| --- | --- | --- | --- |
| [CORE-MATH](https://core-math.gitlabpages.inria.fr/), by Alexei Sibidanov, Paul Zimmermann, CERN, Inria and others | `src/main/resources/jez/core-math` | MIT, in [LICENSE](src/main/resources/jez/core-math/LICENSE) and in each file | Those that call its functions, such as `sin` or `pow` |
| [rapidhash](https://github.com/Nicoshev/rapidhash), by Nicolas De Carli, based on wyhash by Wang Yi | [`src/main/resources/jez/rapidhash.c`](src/main/resources/jez/rapidhash.c) | MIT, in the file | Those that hash text or bytes, for example in a `Map` |
| Coefficients from FreeBSD's msun, by Sun Microsystems | [`src/main/resources/jez/vector.c`](src/main/resources/jez/vector.c) | A short permission, in the file | Those that use `jez.math.vector` |

[SQLite](https://www.sqlite.org) in `packages/sqlite/src/sqlite` is in the public domain. Only programs that use the package `sqlite` have it.

The time zones in `src/main/resources/jez/time/zones.bin` come from the [IANA time zone database](https://www.iana.org/time-zones), which is in the public domain.

The Kafka package includes the [librdkafka 2.6.1 public header](packages/kafka/src/rdkafka/rdkafka.h) under the two-clause BSD license in that file. Programs using Kafka load the separately installed librdkafka shared library.

The DuckDB package includes the [DuckDB 1.4.3 C header](packages/duckdb/src/duckdb.h) under the [MIT license](packages/duckdb/LICENSE-duckdb). DuckDB, libcurl and the compression libraries are loaded from the system. The Arrow and Parquet codecs are built separately from Rust crates, including Apache Arrow and Parquet under Apache-2.0. Their [Arrow](packages/arrow/native/Cargo.lock) and [Parquet](packages/parquet/native/Cargo.lock) lockfiles identify the transitive dependencies. Include the relevant notices when distributing those shared libraries.
