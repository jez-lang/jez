# Plan: JSON, YAML, HOCON, Avro and files larger than memory

> **Avro is a package of its own since 2026-12-26.** Where this plan says `jez.avro`, a program now needs `jez add avro` and `import avro.*`. [packages.md](packages.md) says why. The sources are in `packages/avro`.

Packages of the standard library: `jez.json`, `jez.yaml`, `jez.hocon` and `jez.avro`. `Dataset` reads and writes them where it makes sense, also in chunks. `jez.http` comes after this plan and should find everything that it needs here. Stages 0 to 8 are done: a prototype, what the language needs first, `jez.json`, CSV on all cores, JSONL, files larger than memory, the expert methods for JSON, `jez.yaml`, and `jez.hocon`. `Decimal` is done too.

## Decisions

Decided on 2026-12-24:

- **Nested JSON:** dots and brackets, `json.user.address.city` and `json.orders[0]["unit-price"]`. Changes take a path in the same form, `json.set(_.user.address.city, "Warsaw")`, and give a new `Json`.
- **Exceptions for fields:** annotations, `@name("e-mail")`, one place for all formats. Only the library defines them.
- **Large files:** `inChunks = true` gives a `ChunkedDataset`. The compiler rejects what needs all rows. Whatever reads the rows gives a `Result`.
- **Scope:** everything, also writing HOCON, YAML that keeps comments and layout, and Avro's messages, registry and remote calls.

Defaults chosen here, easy to change before the stage that they belong to:

| Question | Default |
| --- | --- |
| Which types convert | Numbers, `Bool`, `Char`, `String`, optionals, tuples, records, enums, collections, the types of `jez.time`, `Json`. Classes, functions, `Future`, `Shared` and `Channel` are an error of the compiler that names the field on the way. |
| `None` | The field is left out. `nulls = true` writes `null`. |
| Missing or `null` against an optional field | `None`. With `String++`, missing is `None` and `null` is `Some(None)`, which `PATCH` requests need. |
| Missing field with a default value | The default value |
| Unknown field | Ignored. `strict = true` makes it an error. |
| Enum without fields | Its name, `"Red"` |
| Enum with fields | An object with the name in `type`, `{"type": "Circle", "r": 1.0}`. `@tag("kind")` changes that name. |
| Tuple | A list |
| Map | An object, if the key is a `String`, a whole number, a `Char`, an enum without fields or a type of `jez.time`. Other keys are an error of the compiler. |
| Dates and lengths | ISO 8601, as `print` writes them |
| `NaN` and infinite numbers | Can't be written in JSON, so `toJson` stops the program and names the field |
| Whole numbers | Written exactly. A number that doesn't fit `Int` is an error, never rounded. |
| The same key twice in an object | An error, because two programs could understand the request differently. `lastWins = true` allows it. |
| Order of keys | Kept |

## How it looks

```
import jez.json.*

@names(snakeCase)
record User(id: Int, fullName: String, email: String+, joined: Date, roles: Vector[String] = Vector())

vl text = user.toJson                    // a String, and toJson(pretty = true)
vl user = Json.read[User](text)?         // straight from the text, without a Json in between
vl json = Json.parse(text)?              // a Json, for data without a record
vl same = json.as[User]?
vl made = user.toJsonValue               // a Json
vl own  = Json("id" -> 1, "tags" -> List("a", "b"))
```

`toJson` works on every type in the table above, so also on `Map`, `List` and `Dataset`.

### Reaching in

```
json.user.address.city.as[String]?       // Err: user.address.city: this is missing
json.user.age.as[Int+]?                  // None if it is missing or null
json.orders.each.price.as[Double]?       // a Vector
json.find("price")                       // at any depth
json["size"]                             // a key that is also the name of a method
json match { case Json.Text(s) => ..., case Json.List(items) => ... }
```

- A step that finds nothing gives `Json.Missing`, which knows its path. So a chain never stops the program, and the error at the end names the first place that was missing.
- Methods win over keys. That is why `Json` has few of them, and they are fixed from the first version on: a method added later could change what a program does.
- The compiler sees a whole chain at once. It becomes one search, not one object for each step.

### Changing

| Call | What it does |
| --- | --- |
| `set(path, value)` | Puts a value there, and makes the objects on the way if they are missing |
| `update(path, f)` | Changes what is there. `f` takes the type that its parameter says. Nothing happens if it is missing. |
| `remove(path)` | Takes out a key or an element |
| `insert(path, value)` | Puts an element into a list, before the one that is there |
| `append(path, value)` | Adds to the end of a list |
| `merge(other)` | JSON Merge Patch (RFC 7386), for `PATCH` requests |

- `each`, `where(f)` and `[a..b]` in a path stand for several places.
- `Json` can't be changed. If nothing else uses the old value, a change happens in place, as for `Vector`. `vl` and `mt` work as everywhere: `json.user.age = 5` needs an `mt json`, and is short for `json = json.set(...)`.
- `user.copy(address.city = "Warsaw")` comes with this, the first point of [later.md](later.md). It is the same for records, and the compiler checks it.

### Expert methods

| For | Methods |
| --- | --- |
| Paths as text | JSON Pointer (RFC 6901): `json.at("/orders/0/price")`. JSONPath (RFC 9535): `json.query("$.orders[?@.price > 5]")` |
| Differences | `a.diff(b)` gives a JSON Patch (RFC 6902), and `json.patch(p)` applies one |
| Schemas | `JsonSchema.parse(text)` for draft 2020-12, `schema.validate(json)` gives all errors with their paths, `Json.schemaOf[User]` makes one from a record |
| Large texts | `JsonReader` goes through a text or a file piece by piece, `JsonWriter` writes without building a value first |
| Same bytes each time | `json.canonical` (RFC 8785), for signatures and hashes |
| Limits | `Json.parse(text, limits = JsonLimits(depth = 128, bytes = 1000000))` |

### Annotations

| Annotation | Where | Meaning |
| --- | --- | --- |
| `@name("e-mail")` | Field, enum case | Its name in all formats, and as a column of CSV |
| `@names(snakeCase)` | Record, enum | A rule for all names: `snakeCase`, `kebabCase`, `camelCase` or `upperCase` |
| `@alias("mail")` | Field, enum case | Another name that is accepted when reading. Avro has the same. |
| `@skip` | Field with a default value | Never written or read, such as a password |
| `@tag("kind")` | Enum | The key that tells the cases apart |

The compiler reports two fields with the same name in a format, and an annotation in the wrong place.

## Large files

### How CSV is read today

`Dataset.readCsv` doesn't use `File` from `jez.io`. Both call the same C function, which reads the whole file into memory. After that, `File` makes a `String` of it, and `readCsv` goes through the bytes and fills the columns. It frees the bytes at the end, so for a while both are in memory.

Going through `File.read()` would be worse: a `String` holds at most 2 GB, the text would be copied once more, and its encoding checked twice. What makes sense is one layer below both, a reader that gives chunks of bytes. `File`, CSV, JSONL, Avro and later HTTP then share it, with the same messages for errors. `readCsv` takes a path or a `File`.

What has to change in `csv.c`:

- Its state belongs to the thread, for one file at a time. Reading in chunks waits for the disk, and then a `Future` can go on in another thread, or a second file can be open. So the state moves into an object for each file.
- Ordinary reading gets better too: chunks need less memory, and all cores can take them apart.

### ChunkedDataset

```
vl sales = Dataset.readCsv[Sale]("sales.csv", inChunks = true)?

vl totals = sales.filter(price > 2).groupBy(shop).agg(shop, sum(price))?   // a Dataset
sales.map((shop, price * 2 as double)).writeJsonl("out.jsonl")?
```

| Works in chunks | Rejected, and what the message suggests |
| --- | --- |
| `filter`, `where`, `map`, `take`, `foreach` | `sorted`: `top(n, price)`, or `collect()` |
| `groupBy(...).agg(...)`, `size`, and `agg` without groups | Windows: `groupBy`, or `collect()` |
| `join` and `leftJoin` with an ordinary `Dataset` on the right | A `ChunkedDataset` on the right: change the sides, or `collect()` |
| `top(n, columns)`, new, also for `Dataset` | `groupBy(...).toMap`: `agg` |
| `writeCsv`, `writeJsonl`, `writeAvro` | `head`, `print`, `toVector`: `take(n)` or `collect()` first |
| `collect()`, which gives an ordinary `Dataset` | |

- One chunk of 16 MB is in memory at a time, and the bytes of the next one. All cores take it apart, and then do the steps.
- **The results are the same as in memory,** also the last digit of a decimal sum. Groups already belong to one thread that sees the rows in order, so this carries over.
- Groups stay in memory. With as many groups as rows, they don't fit either. The documentation says so, and `countDistinct` is the common case. `approxCountDistinct` is the answer to it.
- An error stops the work, and the `Err` has the file and the line. `ignoreInvalidRows` works as before. A file from `write...` gets its final name only at the end, so half a file never looks finished.
- `inChunks` has to be written as `true` or `false`, because the type depends on it.
- A path can have `*` in it, as in `"logs/*.jsonl"`, for one dataset of several files.

JSONL has the same arguments as far as they fit, for both kinds: `Dataset.readJsonl[Event]("events.jsonl")`, also `Dataset.readJsonl[Json]` for rows without a record. Fields of `jez.time` and enums without fields then work in CSV too.

## What HTTP needs from this

| Need | Answer here |
| --- | --- |
| A body is bytes, not text | `Bytes`, and `Json.readBytes[User](bytes)` that also checks the encoding |
| Fast answers | `toJsonBytes` writes straight into the buffer of the answer |
| Wrong requests | `JsonError(path, line, column, kind)`, so a `400` can say what is wrong. `Json.validate` gives all errors, not only the first. |
| Hostile requests | Limits for depth and size, keys twice are an error, and no work that grows faster than the text |
| `PATCH` | `merge`, `patch`, and `String++` to tell missing from `null` |
| Endless answers | `JsonReader` and JSONL over any source of chunks, not only files |
| OpenAPI | `Json.schemaOf[User]` |
| Secrets | `@skip` |
| Compressed bodies | Deflate from the Avro stage, also used for gzip |

## What stage 0 showed

The prototype reads and writes with C functions, one for each part of the text, such as the next key. The code that a compiler would make for the records calls them, and was written by a script. Everything written was the same when read again.

MB per second, on an M4 Pro with one thread. The files were generated in the shape of the usual ones: tweets (texts), a map (decimals with about 15 digits) and a catalog (whole numbers, much space between).

| | tweets | map | catalog |
| --- | --- | --- | --- |
| **jez, into records** | 1635 | 876 | 2881 |
| simdjson, into C++ structs | 1629 | 580 | 4009 |
| Jackson, into records | 886 | 143 | 1238 |
| **jez, into a `Json`** | 1027 | 536 | 1659 |
| simdjson, into its tape | 3652 | 1658 | 5317 |
| Node, `JSON.parse` | 1005 | 635 | 1473 |
| Jackson, into a tree | 846 | 141 | 1005 |
| **jez, records to text** | 1797 | 655 | 1641 |
| Node, `JSON.stringify` | 1659 | 918 | 690 |
| Jackson, records to text | 1350 | 312 | 985 |

serde wasn't compared, because Rust isn't installed here.

| Finding | Decision |
| --- | --- |
| Letting clang inline the C functions into the program gained nothing. | The scanner is in C, as for CSV. jez code would not be faster, and has no way to look at single bytes yet. |
| Reading straight into records is 1.6 to 1.8 times as fast as making a `Json`. The next key is nearly always the next field, so one comparison finds it. | `Json.read[User]` never makes a `Json` in between. |
| Only simdjson's tape is much faster than the tree. It can't be changed in place, and its values are found by going through it. | `Json` is an ordinary enum with one reference in each case, 16 bytes. An object is a list of pairs. That took 7 to 13% less memory than two lists for names and values, and wasn't slower. |
| A program that makes a `Json` of the map takes 29 MB, and one that only reads its 2.2 MB of text takes 8. A list has room for 8 values as soon as it has one, and here most have 2. | The reader collects the elements first and then makes a list of the right size. |
| Using the text of a key again when it comes back saves up to 12% of the time. | Done for `Json`, up to 32 bytes |
| Printing a decimal with 16 or 17 digits takes 2,400 ns today, because it tries out `snprintf`. Schubfach's way takes 32 ns and gives the same text for 200,000 numbers. Reading with Eisel and Lemire's way takes 20 ns instead of 30, and has no lock. Both agreed with the C library on 3 million numbers. | Stage 2 uses both for `print`, texts, `toDouble`, CSV and JSON. They share a table of 11 KB. `Float` needs its own variant. |
| Checking that bytes are UTF-8 runs at 3 to 4 GB per second today, and at 13 to 35 if 16 plain bytes are skipped at once. | Bytes are checked before they are read, not in the same pass. This also makes `File` faster. |

Not looked at yet: finding a key in a large object, which needs a table of hashes from some size on, and x86-64, where the scanner needs its own instructions for 16 bytes at once.

## The other formats

All of them use the same description of a record, so `toYaml`, `toHocon` and `as[T]` work like in JSON.

- **YAML 1.2:** `Yaml.read[Config](text)`, `value.toYaml`, anchors, several documents. `no` and `on` are text, not `Bool`. Limits stop anchors that grow without end. `YamlDocument` changes a file and keeps its comments and layout, with the same paths as `Json`.
- **HOCON:** `Hocon.load[Settings]("app.conf")` with includes, `${a.b}`, `${?ENV}`, `+=`, lengths such as `10s`, and sizes such as `5MB`. Includes from URLs wait for HTTP. `HoconDocument` keeps comments, as in YAML.
- **Avro:** schemas from records, `Dataset.readAvro` and `writeAvro`, also in chunks. Files written with an older schema are read by the rules of the specification. The codecs `null`, `deflate`, `snappy` and `zstandard` (reading) come first, `bzip2` and `xz` only if a file needs them. Single messages with a fingerprint, too. The registry and remote calls need HTTP, so they come after it.

## Stages

Each stage is usable on its own and ends with all tests in both modes, documentation, and a commit.

| Stage | What | Done when |
| --- | --- | --- |
| 0 (done) | A prototype of reading and writing JSON, straight into records. Compare with simdjson, Jackson and Node on files like the usual ones (twitter, canada, citm). | Numbers decide between C and jez for the scanner, and how `Json` is stored |
| 1 (done) | `Byte`, `Bytes`, annotations, `copy` with paths | They work in all places of the language, and wrong uses have clear messages |
| 2 (done) | `jez.json`: parse, write, the new way to read and print decimals for the whole language, records, enums, `jez.time`, errors with paths | JSONTestSuite passes, and random values survive the way there and back |
| 3 (done) | Dots, brackets, and changes to `Json` | Every row of the tables above has a test, and changing in place doesn't copy |
| 4 (done) | Reader for chunks, below `File` and CSV. CSV on all cores, with the types of `jez.time`. `writeCsv`. | Same results as before, not slower for small files |
| 5 (done) | JSONL, `ChunkedDataset`, `top` | A file of 20 GB runs in 1 GB of memory, and gives the same as in memory for smaller ones |
| 6 (done) | Expert methods: schemas, Pointer, JSONPath, patches, `JsonReader`, `JsonWriter` | The official test suites of JSON Schema and JSONPath pass |
| 7 (done) | `jez.yaml` | The YAML test suite passes, apart from what the documentation names |
| 8 (done) | `jez.hocon` | The examples of the specification pass, compared with Lightbend's library |
| 9 (done) | `jez.avro` with data files | Files go back and forth with the Java library, also with changed schemas |
| after HTTP | Avro's registry and remote calls, HOCON's includes from URLs | |

HTTP only needs stages 1 to 3, and gains from 6. It could start after stage 3 if it is more urgent than the rest.

## Built in stage 1

- `Bytes` is only another name for `Vector[Byte]`. It needs no import. `toText`, `toHex`, `toBase64`, `Bytes.fromHex` and `Bytes.fromBase64` belong to it, and `File` has `readBytes` and `writeBytes`.
- `Byte` and `Short` only store numbers, and calculations with them give an `Int`. `Byte` was signed at first and goes from 0 to 255 since stage 4 of [foundations](foundations.md).
- A path in `copy` goes only through records, not through optional fields.
- `@name`, `@names`, `@alias` and `@skip` already work for the columns of `Dataset.readCsv`. `@tag` and the names of enum cases are read and checked, and stored as `DataType.tag` and `DataCase.naming` for stage 2.
- `@names` before an enum also renames the fields of its cases.

## Built in stage 2

- The scanner is `json.c`. `JsonCode.scala` makes a function that writes and one that reads for each record, enum and tuple, like those for `print`. The parts for simple types and collections are in `json/convert.jez`. YAML and the others can use the same description of a type.
- What a type parameter requires (`_Written`, `_Readable`) is checked by looking at the type, so the message names the field that has no form in JSON. Inside a generic function, the check happens for each type that it is called with.
- Reading makes an optional for each field, so no field ever has a value that isn't valid. One text has all names of a record. The code of a name is its place and its length, which makes the usual case, the next field, one comparison of 8 bytes at a time.
- `as` and `toJsonValue` go through a text, except for `Json`, `String`, `Bool`, whole numbers and `Double`. That is simple and right, but twice the work for records.
- `Json` prints as JSON. `toJson` and `as[User]` work without parentheses, by a rule in `Bodies.scala` for these library functions.
- The linker now leaves out the C functions that a program doesn't use. A small program went from 163 KB to 53 KB.
- JSONTestSuite (version 1ef36fa, 318 files): all 188 invalid files are refused, and 93 of the 95 valid ones are read. The other two have a key twice, which is an error on purpose, and `lastWins = true` reads them. Of the 35 files where a reader may choose, numbers beyond a `Double` are kept, and broken UTF-8, half surrogates, a byte order mark and 500 levels are refused.
- Built later, before HTTP: `Json.readBytes`, `Json.parseBytes`, `toJsonBytes`, and `Json.validate`, which gives all errors. It has another name than `Yaml.readAll`, because that reads all documents.
- Not built: `Dataset` as a target of reading (stage 5).
- Decimals are printed with Schubfach and read with Eisel and Lemire's way in the whole language. The texts are the same as before. Numbers with 16 or 17 digits print about 70 times as fast. A `Float` in a CSV file was rounded twice, which is fixed.

MB per second for the three files of stage 0, on the same computer:

| | tweets | map | catalog |
| --- | --- | --- | --- |
| Into records | 1023 | 640 | 2440 |
| Records to text | 1504 | 508 | 1511 |
| Into a `Json` | 938 | 476 | 1493 |

The prototype read tweets at 1635. It didn't check each value for a failure, and had no optionals on the way.

## Built in stage 3

- `JsonSteps.scala` makes the code for a chain, and `json/paths.jez` does the work. A chain that finds something makes no path. Only a missing place walks a second time, to say where it was.
- A path is a function such as `_.user.tags[i]`, so its parts can't be mixed up with the names of variables. It can also be kept: `vl path: JsonPath = _.user.age`.
- `each`, `where` and slices give `JsonPlaces`, which has `as`, `toVector`, `each` and `where`. Slices are written `[1:3]`, as everywhere in jez.
- Each list and object on the way is taken out of its place and put back, so nothing needs a copy. A change takes about 40 ns, also in a list with a million elements.
- A change that can't be, such as a key in a number, stops the program, like an index that is too large. Only `update` and `remove` accept that a place is missing.
- `update` with a function for another type than the one that is there stops the program too. A function that takes a `Json` can look first.

## Built in stage 4

- `io.c` reads parts of a file. Each call opens and closes it, so nothing has to be cleaned up if the work is cancelled. It notices if another file has taken its place. `File` still reads everything at once, now without growing its memory on the way.
- `readCsv` reads groups of 16 MB, and cuts each into slices of 128 KB between two rows. All cores take slices apart, and one of them reads the next group in the meantime. In chunks, the same groups are handed out one after another.
- Cutting looks at 64 bytes at a time and counts quotes. Only if a quote opens in the middle of a field, it falls back to a slower way. Both gave the same rows as reading without slices for 1.3 million random texts.
- Columns can also have the types of `jez.time` and enums without fields. The usual forms of dates and times have a short way in C, also for JSON.
- `writeCsv` works on all cores too, and replaces a file only once the new one is complete. It gives names to all columns, also after `map`, `agg` and `join`.
- What the library prints for a type such as `Date` no longer counts as output of its own, so steps with `"$date"` run on all cores as well.
- Pipes and files up to 256 KB are read at once. A pipe can have at most 2 GB.

A file with 4 million rows and 213 MB, in milliseconds, on an M4 Pro:

| | before | one thread | all cores |
| --- | --- | --- | --- |
| Read | 727 | 551 | 134 |
| Read, with a `Date` | | 555 | 118 |
| Read, with quotes (244 MB) | 749 | 709 | 194 |
| Write | | 480 | 108 |

A file with 50 rows takes 15 microseconds, as before.

## Built in stage 5

- A `ChunkedDataset` is a function that hands out one ordinary `Dataset` after another. `filter`, `map` and joins do their work on each of them with the code that was there, so the results can't differ.
- Groups of `agg` stay with one part from chunk to chunk, and each part sees its rows in order. The groups also remember the number of their first row, for the order of the result.
- `top(n, price)` starts with the lowest price, like `sorted(price).take(n)`. The highest ones are `top(n, desc(price))`.
- `agg` works without `groupBy` too, for both kinds. Without rows it gives no row, because `max` would have no value.
- What is known about names stays with a `Result`: after `agg(shop, sum(price) as total)?`, `total` is still a column.
- `writeJsonl` makes objects from tuples, with the names of the columns.
- Rows are given to other threads before these free them. Otherwise the memory stayed with one thread, and reading 5 GB needed 8 GB.
- A file that isn't complete is deleted if its `Future` is cancelled or the program stops with an error.
- Not built: chunks from a pipe. They come with sources that are no files, for HTTP.

On an M4 Pro, for 4 million rows in 213 MB. The last row is the same file 98 times, read with `*`:

| | in memory | in chunks |
| --- | --- | --- |
| Filter and groups with 5 results | 450 ms, 1065 MB | 370 ms, 195 MB |
| Join and groups | 250 ms, 1271 MB | 290 ms, 144 MB |
| CSV to JSONL | | 630 ms, 145 MB |
| Filter and groups, 21 GB | | 24 s, 236 MB |

## Built in stage 6

- `json.at(pointer)`, `json.query(path)` and `JsonQuery`, `a.diff(b)`, `json.patch(changes)`, `json.canonical`, `JsonSchema`, `Json.schemaOf[T]`, `JsonReader` and `JsonWriter`. The sources are `json/queries.jez`, `patches.jez`, `values.jez`, `schemas.jez`, `formats.jez`, `patterns.jez`, `streams.jez` and `tools.c`, and `JsonSchemas.scala` for `schemaOf`.
- The official test suites, run by hand on macOS: all 753 cases of JSONPath, all 108 of JSON Patch, and all required ones of JSON Schema for draft 2020-12. Of the optional ones, these fail: names with `xn--` in `hostname`, `idn-hostname`, one `idn-email`, references to schemas of older drafts, and look-around and back-references in patterns.
- A schema becomes a flat list of nodes, so that it can refer to itself and can be shared between Futures. `dependencies` of older drafts works too, because many schemas still have it.
- Patterns are a small engine of their own that takes linear time. JSONPath uses it too, where `^` and `$` stand for themselves.
- `noneOf` in `schemas.jez` picks the form that a value was probably meant to have, so that a mistake in a case of an enum gives its own message, not only "fits none of the forms".
- Speed (M-series Mac): checking 8 MB of records takes 45 ms, or 64 ms with reasons. Reading a file of 82 MB piece by piece takes 0.25 s and 5 MB of memory, also with `skip`.
- Two values with the same keys in another order are not equal (decided in stage 3), so `a.patch(a.diff(b)) == b` only holds apart from the order of keys.

## Built in stage 7

- `Yaml.read`, `Yaml.parse`, `Yaml.readAll`, `Yaml.parseAll`, `value.toYaml()`, `YamlLimits` and `YamlDocument`. Errors are `JsonError`, values are `Json`. The sources are `yaml/yaml.jez`, `parser.c` (text to tree), `convert.c` (tree to JSON), `write.c` (JSON to YAML, and changes of a text) and `yaml.c`.
- The parser makes JSON in memory, which the code of `jez.json` for each type then reads. A list of positions leads from there back to the line and the column in the YAML. So annotations and new types work in YAML without more code, and a format such as HOCON can do the same.
- `NaN` and infinite numbers go through this JSON as `NaN` and `Infinity`. `toJson` still refuses them.
- The official test suite (yaml-test-suite, commit 6ad3d2c), run by hand on macOS on the parser: all 402 cases have the right events, or the mistake that they should have. Of the 279 with JSON, 276 are the same. The others differ in the order of keys, in line breaks in `!!binary`, and in `450.00`, which stays a decimal number here.
- 27,600 changes at all places of these texts, compared with the same change to the JSON: none was wrong. 719 would have changed another place because of an alias, which `YamlDocument` notices after each change and stops. 562 were refused, 462 because of an alias on the way and 100 for a key without a `:`.
- 6,000 random values through `toYaml` came back the same, and Ruby's reader for YAML 1.1 agreed on all but 4, which are peculiarities of that reader.
- Speed (M-series Mac): 16 MB of records are written in 0.17 s and read in 0.18 s.

## Built in stage 8

- `Hocon.load`, `Hocon.read`, `Hocon.parse`, `value.toHocon()`, `HoconLimits` and `HoconDocument`. Errors are `JsonError`, values are `Json`. The sources are `hocon/hocon.jez`, `parser.c` (text and includes to a tree), `resolver.c` (tree to JSON, with references), `write.c` (JSON to HOCON, and changes of a text) and `hocon.c`.
- As in YAML, the result is JSON in memory, with positions that lead back to the file, the line and the column.
- The reader in `json.c` has a flag `lenient` for HOCON only. It lets a number be a text and the other way around, and reads sizes. `Duration` and `Period` get their text through `_lengthText`. `Json.read` and YAML stay strict.
- A text can't include files or see the environment by default, only `Hocon.load` can. That is for texts from a request.
- References are resolved when they are needed, and each only once. A list of all values of a key makes `a = ${a} ...` and `+=` see only what is below.
- Compared by hand on macOS with Lightbend's library 1.4.5. 165 fixed cases, with those of the specification: one differs on purpose, and 4 only work here. 18,000 random texts with many references: 81 differ, from values that lead back to themselves and from text without quotes next to an object or a list, which the library ignores. 1,500 sets of files with includes: 20 differ. Of the 12 looked at, 11 lead back to themselves, and one has a `+=` on an empty object, which is a mistake here and in the simple cases of the library too.
- 30,000 changes of texts, compared with the same change to the JSON: one `remove` is counted as different, where an older list for the same key shows again. 5,000 random values through `toHocon` came back the same from both readers. 2.2 million damaged texts gave no memory errors.
- Speed (M-series Mac): a file of 8.5 MB with 100,000 references is read in 0.2 s.

## Built before stage 9: Decimal

- Decided on 2026-12-25: 38 digits in 128 bits, `/` rounds to them with half to even, `Decimal("0.10")` instead of a new ending for numbers, and built in without an import.
- It is a record in `library.jez` of two `Long` and the number of digits behind the point. Small numbers are calculated there, others in `exact.c` with 256 bits in between. `ExactNumbers.scala` reads the texts that a program writes.
- The compiler turns a whole number next to a `Decimal` into one. A `Double` needs `toDecimal`, so nothing inexact gets in unseen.
- `1.0` and `1.00` are equal and have the same hash, but keep their digits. `Json.parse` doesn't keep zeros at the end, because its numbers are a `Double` where that is enough.
- Only the digits behind the point are ever rounded. If those before it don't fit, the program stops, also in a release build.
- Compared by hand on macOS with Java's `BigDecimal`: 193,415 random calculations, roundings and conversions, none different. 300 of the 6,585 that have no result were tried, and all stopped. 60,000 texts were read like a model in Python reads them.
- Speed (M-series Mac), for each number in a sum: 2 ns to add, 16 ns to multiply and round, 19 ns to multiply with 23 digits, 140 ns to divide without an end.

## Built in stage 9

- Decided on 2026-12-25: a `Decimal` needs `@decimal(precision, scale)`, `Instant` has microseconds, and files are compressed with deflate by default.
- `Dataset.readAvro`, `writeAvro`, `Avro`, `AvroSchema`, `AvroCodec`, `value.toAvro` and `value.toAvroMessage`. The sources are `avro/avro.jez`, `schema.c`, `read.c` (Avro to JSON, with the schemas of the writer and the reader), `write.c` (JSON to Avro), `codecs.c` (snappy and zstandard), `avro.c` (files), `deflate.c` (also for HTTP later) and `AvroSchemas.scala` (schemas from types).
- As in YAML, values go through JSON in memory, so everything that `jez.json` can do works here without more code.
- Schemas have `tag`, `case` and `tuple` as extra properties, which other programs ignore.
- `writeAvro` with `schema` takes a schema at run time. In a union that fits more than once, whole numbers rather go to `long`, others to `double` before `float`, and texts rather to an `enum` or a time, then to `string`, then to `bytes`.
- Compared by hand on macOS with Java's library 1.12.2. 8,000 random schemas with a value each: every value was read the same, and so were canonical forms and fingerprints. Of 24,000 values that were written again, 23,749 had the same bytes, 235 came back the same, and 16 got another type of number in a union.
- 7,915 of these values were read with a changed schema, too. 55 differ: 33 because Java refuses small lists by a rule about their size, 10 because `decimal` isn't read as a text here, 11 because bytes that are no UTF-8 don't become a text, and 1 because a time of day doesn't become a point in time.
- Files with 1,000,000 rows went both ways with each codec, zstandard only from Java. 24,000 damaged files and 20,160 damaged values and schemas gave no memory errors.
- Speed (M-series Mac): 1,000,000 rows of 9 fields (49 MB, or 161 MB as JSONL) are written in 0.28 s and read in 0.06 to 0.11 s.
- Not built: bzip2 and xz, and sorting by a schema's `order`.

## Open

- **Money as text.** Many APIs send `"amount": "0.10"`. A `Decimal` field refuses that, like all numbers in JSON. An annotation could allow it.
- **Dots on `Json` are a special case** in the compiler. Programs can't make types of their own that work like this, and the plan is to keep it so.
- **Groups larger than memory** would need temporary files. Left out until a program needs it.
