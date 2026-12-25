---
title: What works today
description: Which parts of jez the compiler handles, and which are decided but not built yet.
---

For most of the syntax that isn't built yet, the compiler says that it "can't be compiled yet". Parts of the standard library that are missing are reported as not defined.

| Part | Works today | Decided, doesn't run yet |
| --- | --- | --- |
| [Basics](/jez/language/basics/) | Numbers, also [small ones](/jez/language/basics/#small-numbers) such as `Byte` and `UInt`, `Bool`, `vl`, `mt`, values outside functions, blocks, `if`, tuples | `vl (a, b) = ...` outside functions |
| [Functions](/jez/language/functions/) | Defaults, named arguments, lambdas, partly applied functions, functions inside functions, `xs: Int*`, `body: => T`, `main` with arguments or a `Result` | Types inside functions |
| [Records and enums](/jez/language/records-and-enums/) | `copy`, also with paths, annotations for names in files, `==`, methods, companions, `match`, `Color.values` | `vl` in a record body |
| [Classes and traits](/jez/language/classes-and-traits/) | Fields, methods, `override`, `super`, extensions | Adding a trait to a type of the library, standalone objects, `==` in a trait |
| [Generics](/jez/language/generics/) | Type parameters, requirements, `Ordered`, `in` and `out`, type aliases | Using a `Box[Circle]` as a `Box[Shape]` |
| [Loops](/jez/language/loops/) | `for`, `while`, ranges, `yield` | |
| [Errors and missing values](/jez/language/errors/) | `User+`, `Result`, `?`, their methods, `Error` | |
| [Files and packages](/jez/language/files-and-packages/) | Imports and packages | Importing from a type, or a package itself |
| [Memory](/jez/language/memory/) | Reference counting, changes in place, `weak` fields with a class | `weak` fields with a trait |
| [Arrays](/jez/library/arrays/) | All of it | |
| [Exact numbers](/jez/library/decimal/) | `Decimal` with 38 digits, `Rounding`, in JSON, YAML, HOCON, CSV and Datasets | |
| [Strings and characters](/jez/library/strings/) | Joining, comparing, slices, methods, `Bytes`, `input` | |
| [Collections](/jez/library/collections/) | `List`, `Vector`, `Map`, `Set`, their `Mt` versions, `SortedMap`, `SortedSet`, methods, slices, chains of steps as one loop, `xs.lazy` | |
| [More collections](/jez/library/more-collections/) | `Counter`, `MultiMap`, `BiMap`, `OrderedMap`, `OrderedSet`, `MtDeque`, `MtKeyedQueue`, `MtLruCache`, `MtDisjointSet`, `Span`, `RangeSet`, `RangeMap`, `IntervalIndex`, `BitSet`, `PrefixMap` | |
| [Graphs](/jez/library/graphs/) | `jez.graph` | |
| [Datasets](/jez/library/datasets/) | Filters, groups, joins, sorting, windows, CSV and JSON files, also larger than memory, work on all processor cores | |
| [Sketches](/jez/library/sketches/) | `HyperLogLog`, `Quantiles`, `HeavyHitters`, `BloomFilter`, `Sample`, estimates in a `Dataset` | |
| [Files](/jez/library/files/) | `File` with `read`, `write`, `readBytes`, `writeBytes` and `close` | |
| [JSON](/jez/library/json/) | `toJson`, `Json.read`, `Json.parse`, all mistakes at once, bytes, reaching in with dots, changes, schemas, JSON Pointer, JSONPath, patches, reading and writing piece by piece | |
| [YAML](/jez/library/yaml/) | `Yaml.read`, `Yaml.parse`, several documents, `toYaml`, `YamlDocument`, which keeps comments and layout | |
| [HOCON](/jez/library/hocon/) | `Hocon.load`, `Hocon.read`, `Hocon.parse`, includes, references, `toHocon`, `HoconDocument`, which keeps comments and layout | |
| [Avro](/jez/library/avro/) | Schemas from types, `Dataset.readAvro`, `writeAvro`, changed schemas, `toAvro`, messages with a fingerprint | The schema registry and remote calls, which need HTTP |
| [Concurrency](/jez/library/concurrency/) | `Future`, `await`, time limits, cancelling, `sleep`, `Shared`, `Channel`, `xs.parallel` | |
| [Streams](/jez/library/streams/) | `jez.stream`: `Stream` with steps, several things at once, errors, time limits, and `Topic` for many readers | |
| [Network](/jez/library/network/) | `jez.net`: connections over TCP, listeners, time limits, TLS | |
| [HTTP](/jez/library/http/) | `jez.http`: `Server` with functions for paths and controllers with annotations, `Client`, JSON, limits, HTTP/1.1 and HTTP/2, https, steps, files, forms, cookies, gzip, bodies as streams, server-sent events, WebSockets, a clean end, OpenAPI | |
| [Dates and time](/jez/library/time/) | `jez.time` | |
| [Random numbers and math](/jez/library/random-math/) | `jez.math`, `jez.math.precise`, `jez.math.vector`, `jez.random` | |
