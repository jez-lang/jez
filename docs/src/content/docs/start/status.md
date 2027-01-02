---
title: What works today
description: Which parts of jez the compiler handles, and which are decided but not built yet.
---

For most of the syntax that isn't built yet, the compiler says that it "can't be compiled yet". Parts of the standard library that are missing are reported as not defined.

| Part | Works today | Decided, doesn't run yet |
| --- | --- | --- |
| [Basics](/jez/language/basics/) | `vl`, `mt`, values outside functions, blocks, `if`, tuples, names in backticks | |
| [Numbers](/jez/language/numbers/) | `Int`, `Long`, `ULong`, `Float`, `Double`, and [small ones](/jez/language/numbers/#small-numbers) such as `Byte` and `Half` | |
| [Comparisons](/jez/language/comparisons/) | `0 < x < 10`, `between`, `in`, `any`, `all`, `none`, `atLeast`, `atMost`, `exactly` | |
| [Functions](/jez/language/functions/) | Defaults, named arguments, lambdas, fields without a parameter such as `people.map(name)`, partly applied functions, `fn f() { … }`, functions inside functions, `xs: Int*`, `main` with arguments or a `Result`, parameters that are taken apart | |
| [More about functions](/jez/language/more-functions/) | `body: => T`, `infix`, `pipe` and `tap`, `under` and `@inverse`, types inside functions | |
| [Records](/jez/language/records/) | `copy`, also with paths, values in the body, `==`, methods, operators, companions | |
| [Enums and match](/jez/language/enums/) | Shared fields, `Color.values`, `match`, also for collections and for texts with holes | |
| [Names in files](/jez/language/names-in-files/) | [Annotations](/jez/reference/annotations/) for names, rules, fields that are left out, units, and a `Decimal` as text | |
| [Classes](/jez/language/classes/) | Fields, methods, indexing, single objects | |
| [Traits](/jez/language/traits/) | Finished methods, `override`, `super` | |
| [Extensions](/jez/language/extensions/) | Methods and traits for types that exist already, also those of the library | |
| [Services](/jez/language/services/) | `@service` before classes, objects and functions, `inject`, lists of services, `Shared` ones | |
| [Generics](/jez/language/generics/) | Type parameters, requirements, `Ordered`, `in` and `out`, type aliases | |
| [Loops](/jez/language/loops/) | `for`, also over pairs with `enumerate` and `zip`, `repeat`, `while`, also as the end of a `for`, `else` for no round, ranges, `yield`, comprehensions such as `Set(x * 2 for x : xs)` | |
| [Errors and missing values](/jez/language/errors/) | `User+`, `Result`, `?`, loops over them, their methods, `Error` | |
| [Files and packages](/jez/language/files-and-packages/) | Imports of definitions, whole packages and what is in types | |
| [Projects](/jez/start/projects/) | `project.jp`, `jez new`, `run`, `build`, `check`, `test` and `doc`, `jez check --services`, `jez run --memory`, a compiler in the background, reports on loops with `jez build --report`, [debugging](/jez/reference/commands/#debugging) with `jez debug` | |
| [Packages of others](/jez/start/packages/) | From Git and folders, with a lock file, and from an index | The [index](https://github.com/jez-lang/index) includes `arrow`, `avro`, `compression`, `duckdb`, `grpc`, `kafka`, `mysql`, `parquet`, `postgres`, `protobuf`, `pubsub`, `redis`, `s3` and `sqlite` |
| [Tests](/jez/start/tests/) | `@test`, `check`, `given`, `when`, `then`, random inputs, `@simulated` for time and tasks | |
| [Playground](/jez/playground/) | Programs in the browser, with everything but files, network, processes, databases and packages | |
| [REPL](/jez/start/repl/) | `jez repl` runs entries one by one and keeps their values, and so does the [one in the browser](/jez/browser-repl/) | |
| [Editors](/jez/start/editors/) | `jez lsp` with extensions for VS Code, Zed and IntelliJ IDEA, `jez format` | The one for Zed isn't in its store yet |
| [Memory](/jez/language/memory/) | Reference counting, changes in place, `weak` fields, `@noAllocation` and `@noWaiting` | |
| [Arrays](/jez/library/arrays/) | All of it | |
| [Exact numbers](/jez/library/decimal/) | `Decimal` with 38 digits, `Rounding`, in JSON, YAML, HOCON, CSV and Datasets | |
| [Strings and characters](/jez/library/strings/) | Joining, comparing, slices, methods, `Bytes`, `input` | |
| [Regular expressions](/jez/library/regex/) | `jez.regex`: `find`, `findAll`, `replace`, `split`, groups | Looking ahead or back, and `\1` are left out on purpose |
| [Tensors](/jez/library/tensors/) | `jez.math.tensor`: numbers with several axes, linear algebra, `SparseMatrix`, FFT, `.npy` files | |
| [Long texts and Unicode](/jez/library/text/) | `jez.text`: `Rope`, normal forms, `graphemes` | |
| [Collections](/jez/library/collections/) | `List`, `Vector`, `Map`, `Set`, their `Mt` versions, `SortedMap`, `SortedSet`, methods, `x in xs`, slices, chains of steps as one loop, `xs.lazy` | |
| [More collections](/jez/library/more-collections/) | `Counter` and `toCounter`, `MultiMap` and `toMultiMap`, `BiMap`, `OrderedMap`, `OrderedSet`, `MtDeque`, `MtKeyedQueue`, `MtLruCache`, `MtDisjointSet`, `BitSet`, `PrefixMap`, `History` for undo and redo | |
| [Spans](/jez/library/spans/) | `Span`, `RangeSet`, `RangeMap`, `IntervalIndex` | |
| [Graphs](/jez/library/graphs/) | `jez.graph` | |
| [Nearest places and vectors](/jez/library/nearest/) | `jez.nearest` | |
| [Differences and merges](/jez/library/diff/) | `jez.diff` | |
| [Keys in a terminal](/jez/library/terminal/) | `jez.terminal` | Not tried on Windows yet |
| [Datasets](/jez/library/datasets/) | Filters, groups, joins, sorting, windows, work on all processor cores | |
| [Tables in files](/jez/library/dataset-files/) | CSV and JSON files, also larger than memory, several at once, or with unknown columns | |
| [Time series](/jez/library/time-series/) | Groups by interval, the closest earlier row, gaps, the last known value, moving windows by time | |
| [Sketches](/jez/library/sketches/) | `HyperLogLog`, `Quantiles`, `HeavyHitters`, `BloomFilter`, `Sample`, estimates in a `Dataset` | |
| [Files](/jez/library/files/) | `Path`, `File` and `Folder`, streams of large files, safe replacing, temporary files, permissions, locks, files inside the program | |
| [Processes](/jez/library/processes/) | `Command` with input, output, streams and time limits | |
| [JSON](/jez/library/json/) | `toJson`, `Json.read`, `Json.parse`, all mistakes at once, bytes, reaching in with dots, changes, schemas, `TypeShape`, JSON Pointer, JSONPath, patches, reading and writing piece by piece | |
| [YAML](/jez/library/yaml/) | `Yaml.read`, `Yaml.parse`, several documents, `toYaml`, `YamlDocument`, which keeps comments and layout | |
| [HOCON](/jez/library/hocon/) | `Hocon.load`, `Hocon.read`, `Hocon.parse`, includes, references, `toHocon`, `HoconDocument`, which keeps comments and layout | |
| [Avro](/jez/library/avro/) | The package `avro`: schemas from types, `Dataset.readAvro`, `writeAvro`, changed schemas, `toAvro`, messages with a fingerprint | The schema registry and remote calls |
| [Binary data](/jez/library/binary/) | `jez.binary`: `ByteWriter`, `ByteReader` | |
| [Concurrency](/jez/library/concurrency/) | `Future`, `await`, `Scope`, `xs.parallel` | |
| [Time limits and cleaning up](/jez/library/cancelling/) | `cancel`, `within`, `using`, `@open` and `@close` | |
| [Sharing data](/jez/library/sharing/) | `Shared`, `Channel`, objects with `weak` fields, and a compiler that rejects data races | |
| [Streams](/jez/library/streams/) | `jez.stream`: `Stream` with steps, several things at once, errors, time limits, and `Topic` for many readers | |
| [Network](/jez/library/network/) | `jez.net`: connections over TCP, listeners, time limits, TLS | |
| [HTTP](/jez/library/http/) | `jez.http`: `Server` with functions for paths and controllers with annotations, `Client`, JSON, limits, HTTP/1.1 and HTTP/2, https, steps, files, forms, cookies, gzip, bodies as streams, server-sent events, WebSockets, a clean end, OpenAPI | |
| [Logs](/jez/library/logging/) | `jez.logging`: levels, fields, lines of JSON, `AsyncLog` | |
| [Traces and metrics](/jez/library/telemetry/) | `jez.telemetry`: `Span`, `traceparent`, counters, gauges and histograms with labels, for Prometheus, and OTLP over HTTP | Exemplars and summaries |
| [SQL](/jez/library/sql/) | `jez.sql` and the packages `postgres`, `sqlite` and `mysql`: safe values in queries, queries from code on fields, rows as records, `COPY`, messages, transactions, results as streams, TLS, migrations, `jez sql check` | |
| [Dates and time](/jez/library/time/) | `jez.time` | |
| [Units](/jez/library/units/) | `jez.units`: `200m / 10s`, `speed.to(km/h)`, types such as `Speed`, `unit mile = 1609.344m`, `@unit("km/h")` for files | Quantities in databases |
| [Math](/jez/library/math/) | `jez.math`, `jez.math.precise`, `jez.math.vector` | |
| [Random numbers](/jez/library/random/) | `jez.random` | |
| [Packages by jez](/jez/packages/overview/) | `kafka`, `pubsub`, `redis`, `grpc`, `protobuf`, `s3`, `arrow`, `parquet`, `compression`, `duckdb`, besides those above | Each page says what isn't in it yet |
