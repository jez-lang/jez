---
title: What works today
description: Which parts of jez the compiler handles, and which are decided but not built yet.
---

For most of the syntax that isn't built yet, the compiler says that it "can't be compiled yet". Parts of the standard library that are missing are reported as not defined.

| Part | Works today | Decided, doesn't run yet |
| --- | --- | --- |
| [Basics](/docs/language/basics/) | `vl`, `mt`, values outside functions, blocks, `if`, tuples, names in backticks | |
| [Numbers](/docs/language/numbers/) | `Int`, `Long`, `ULong`, `Float`, `Double`, and [small ones](/docs/language/numbers/#small-numbers) such as `Byte` and `Half` | |
| [Comparisons](/docs/language/comparisons/) | `0 < x < 10`, `between`, `in`, `any`, `all`, `none`, `atLeast`, `atMost`, `exactly` | |
| [Functions](/docs/language/functions/) | Defaults, named arguments, lambdas, fields without a parameter such as `people.map(name)`, partly applied functions, `fn f() { … }`, functions inside functions, `xs: Int*`, `main` with arguments or a `Result`, parameters that are taken apart | |
| [More about functions](/docs/language/more-functions/) | `body: => T`, `infix`, `pipe` and `tap`, `under` and `@inverse`, types inside functions | |
| [Records](/docs/language/records/) | `copy`, also with paths, values in the body, `==`, methods, operators, companions | |
| [Enums and match](/docs/language/enums/) | Shared fields, `Color.values`, `match`, also for collections and for texts with holes | |
| [Names in files](/docs/language/names-in-files/) | [Annotations](/docs/reference/annotations/) for names, rules, fields that are left out, units, and a `Decimal` as text | |
| [Classes](/docs/language/classes/) | Fields, methods, indexing, single objects | |
| [Traits](/docs/language/traits/) | Finished methods, `override`, `super` | |
| [Extensions](/docs/language/extensions/) | Methods and traits for types that exist already, also those of the library | |
| [Services](/docs/language/services/) | `@service` before classes, objects and functions, `inject`, lists of services, `Shared` ones | |
| [Generics](/docs/language/generics/) | Type parameters, requirements, `Ordered`, `in` and `out`, type aliases | |
| [Loops](/docs/language/loops/) | `for`, also over pairs with `enumerate` and `zip`, `repeat`, `while`, also as the end of a `for`, `else` for no round, ranges, `yield`, comprehensions such as `Set(x * 2 for x : xs)` | |
| [Errors and missing values](/docs/language/errors/) | `User+`, `Result`, `?`, loops over them, their methods, `Error` | |
| [Files and packages](/docs/language/files-and-packages/) | Imports of definitions, whole packages and what is in types | |
| [Projects](/docs/start/projects/) | `project.jp`, `jez new`, `run`, `build`, `check`, `test` and `doc`, `jez check --services`, `jez run --memory`, a compiler in the background, reports on loops with `jez build --report`, [debugging](/docs/reference/commands/#debugging) with `jez debug` | |
| [Packages of others](/docs/start/packages/) | From Git and folders, with a lock file, and from an index, also with [functions in C](/docs/start/packages/#functions-in-c) | The [index](https://github.com/jez-lang/index) includes `arrow`, `avro`, `compression`, `duckdb`, `grpc`, `kafka`, `mysql`, `parquet`, `postgres`, `protobuf`, `pubsub`, `redis`, `s3` and `sqlite` |
| [Tests](/docs/start/tests/) | `@test`, `check`, `given`, `when`, `then`, random inputs, `@simulated` for time and tasks | |
| [Playground](/docs/playground/) | Programs in the browser, with everything but files, network, processes, databases and packages | |
| [REPL](/docs/start/repl/) | `jez repl` runs entries one by one and keeps their values, and so does the [one in the browser](/docs/browser-repl/) | |
| [Editors](/docs/start/editors/) | `jez lsp` with extensions for VS Code, Zed and IntelliJ IDEA, `jez format` | The one for Zed isn't in its store yet |
| [Memory](/docs/language/memory/) | Reference counting, changes in place, `weak` fields, `@noAllocation` and `@noWaiting` | |
| [Arrays](/docs/library/arrays/) | All of it | |
| [Exact numbers](/docs/library/decimal/) | `Decimal` with 38 digits, `Rounding`, in JSON, YAML, HOCON, CSV and Datasets | |
| [Strings and characters](/docs/library/strings/) | Joining, comparing, slices, methods, `Bytes`, `input` | |
| [Regular expressions](/docs/library/regex/) | `jez.regex`: `find`, `findAll`, `replace`, `split`, groups | Looking ahead or back, and `\1` are left out on purpose |
| [Tensors](/docs/library/tensors/) | `jez.math.tensor`: numbers with several axes, linear algebra, `SparseMatrix`, FFT, `.npy` files | |
| [Long texts and Unicode](/docs/library/text/) | `jez.text`: `Rope`, normal forms, `graphemes` | |
| [Collections](/docs/library/collections/) | `List`, `Vector`, `Map`, `Set`, their `Mt` versions, `SortedMap`, `SortedSet`, methods, `x in xs`, slices, chains of steps as one loop, `xs.lazy` | |
| [More collections](/docs/library/more-collections/) | `Counter` and `toCounter`, `MultiMap` and `toMultiMap`, `BiMap`, `OrderedMap`, `OrderedSet`, `MtDeque`, `MtKeyedQueue`, `MtLruCache`, `MtDisjointSet`, `BitSet`, `PrefixMap`, `History` for undo and redo | |
| [Spans](/docs/library/spans/) | `Span`, `RangeSet`, `RangeMap`, `IntervalIndex` | |
| [Graphs](/docs/library/graphs/) | `jez.graph` | |
| [Nearest places and vectors](/docs/library/nearest/) | `jez.nearest` | |
| [Differences and merges](/docs/library/diff/) | `jez.diff` | |
| [Keys in a terminal](/docs/library/terminal/) | `jez.terminal` | Not tried on Windows yet |
| [Datasets](/docs/library/datasets/) | Filters, groups, joins, sorting, windows, work on all processor cores | |
| [Tables in files](/docs/library/dataset-files/) | CSV and JSON files, also larger than memory, several at once, or with unknown columns | |
| [Time series](/docs/library/time-series/) | Groups by interval, the closest earlier row, gaps, the last known value, moving windows by time | |
| [Sketches](/docs/library/sketches/) | `HyperLogLog`, `Quantiles`, `HeavyHitters`, `BloomFilter`, `Sample`, estimates in a `Dataset` | |
| [Files](/docs/library/files/) | `Path`, `File` and `Folder`, streams of large files, safe replacing, temporary files, permissions, locks, files inside the program | |
| [Processes](/docs/library/processes/) | `Command` with input, output, streams and time limits | |
| [JSON](/docs/library/json/) | `toJson`, `Json.read`, `Json.parse`, all mistakes at once, bytes, reaching in with dots, changes, schemas, `TypeShape`, JSON Pointer, JSONPath, patches, reading and writing piece by piece | |
| [YAML](/docs/library/yaml/) | `Yaml.read`, `Yaml.parse`, several documents, `toYaml`, `YamlDocument`, which keeps comments and layout | |
| [HOCON](/docs/library/hocon/) | `Hocon.load`, `Hocon.read`, `Hocon.parse`, includes, references, `toHocon`, `HoconDocument`, which keeps comments and layout | |
| [Avro](/docs/library/avro/) | The package `avro`: schemas from types, `Dataset.readAvro`, `writeAvro`, changed schemas, `toAvro`, messages with a fingerprint | The schema registry and remote calls |
| [Binary data](/docs/library/binary/) | `jez.binary`: `ByteWriter`, `ByteReader` | |
| [Concurrency](/docs/library/concurrency/) | `Future`, `await`, `Scope`, `xs.parallel` | |
| [Time limits and cleaning up](/docs/library/cancelling/) | `cancel`, `within`, `using`, `@open` and `@close` | |
| [Sharing data](/docs/library/sharing/) | `Shared`, `Channel`, objects with `weak` fields, and a compiler that rejects data races | |
| [Streams](/docs/library/streams/) | `jez.stream`: `Stream` with steps, several things at once, errors, time limits, and `Topic` for many readers | |
| [Network](/docs/library/network/) | `jez.net`: connections over TCP, listeners, time limits, TLS | |
| [HTTP](/docs/library/http/) | `jez.http`: `Server` with functions for paths and controllers with annotations, `Client`, JSON, limits, HTTP/1.1 and HTTP/2, https, steps, files, forms, cookies, gzip, bodies as streams, server-sent events, WebSockets, a clean end, OpenAPI | |
| [Logs](/docs/library/logging/) | `jez.logging`: levels, fields, lines of JSON, `AsyncLog` | |
| [Traces and metrics](/docs/library/telemetry/) | `jez.telemetry`: `Span`, `traceparent`, counters, gauges and histograms with labels, for Prometheus, and OTLP over HTTP | Exemplars and summaries |
| [SQL](/docs/library/sql/) | `jez.sql` and the packages `postgres`, `sqlite` and `mysql`: safe values in queries, queries from code on fields, rows as records, `COPY`, messages, transactions, results as streams, TLS, migrations, `jez sql check` | |
| [Dates and time](/docs/library/time/) | `jez.time` | |
| [Units](/docs/library/units/) | `jez.units`: `200m / 10s`, `speed.to(km/h)`, types such as `Speed`, `unit mile = 1609.344m`, `@unit("km/h")` for files | Quantities in databases |
| [Math](/docs/library/math/) | `jez.math`, `jez.math.precise`, `jez.math.vector` | |
| [Random numbers](/docs/library/random/) | `jez.random` | |
| [Packages by jez](/docs/packages/overview/) | `kafka`, `pubsub`, `redis`, `grpc`, `protobuf`, `s3`, `arrow`, `parquet`, `compression`, `duckdb`, besides those above | Each page says what isn't in it yet |
