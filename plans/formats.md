# Plan: JSON, YAML, HOCON, Avro and files larger than memory

Packages of the standard library: `jez.json`, `jez.yaml`, `jez.hocon` and `jez.avro`. `Dataset` reads and writes them where it makes sense, also in chunks. `jez.http` comes after this plan and should find everything that it needs here. Stages 0 to 2 are done: a prototype, what the language needs first, and `jez.json` for reading and writing.

## Decisions

Decided on 2026-12-24:

- **Nested JSON:** dots and brackets, `json.user.address.city` and `json.orders[0]["unit-price"]`. Changes take a path in the same form, `json.set(_.user.address.city, "Warsaw")`, and give a new `Json`.
- **Exceptions for fields:** annotations, `@name("e-mail")`, one place for all formats. Only the library defines them.
- **Large files:** `inChunks = true` gives a `ChunkedDataset`. The compiler rejects what needs all rows. Whatever reads the rows gives a `Result`.
- **Scope:** everything, also writing HOCON, YAML that keeps comments and layout, and Avro's messages, registry and remote calls.

Defaults chosen here, easy to change before the stage that they belong to:

| Question | Default |
| --- | --- |
| Which types convert | Numbers, `Boolean`, `Char`, `String`, optionals, tuples, records, enums, collections, the types of `jez.time`, `Json`. Classes, functions, `Future`, `Shared` and `Channel` are an error of the compiler that names the field on the way. |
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
json.user.address.city.as[String]?       // Err: user.address.city is missing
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

- Several chunks are in memory at a time, one or two for each core. One thread reads and finds where rows end, the others take the chunks apart and do the steps.
- **The results are the same as in memory,** also the last digit of a decimal sum. Groups already belong to one thread that sees the rows in order, so this carries over.
- Groups stay in memory. With as many groups as rows, they don't fit either. The documentation says so, and `countDistinct` is the common case. `approxCountDistinct` from [later.md](later.md) is the answer to it.
- An error stops the work, and the `Err` has the file and the line. `ignoreInvalidRows` works as before. A file from `write...` gets its final name only at the end, so half a file never looks finished.
- `inChunks` has to be written as `true` or `false`, because the type depends on it.
- A path can have `*` in it, as in `"logs/*.jsonl"`, for one dataset of several files.

JSONL has the same arguments as far as they fit, for both kinds: `Dataset.readJsonl[Event]("events.jsonl")`, also `Dataset.readJsonl[Json]` for rows without a record. Fields of `jez.time` and enums without fields then work in CSV too.

## What HTTP needs from this

| Need | Answer here |
| --- | --- |
| A body is bytes, not text | `Bytes`, and `Json.read[User](bytes)` that also checks the encoding |
| Fast answers | `toJsonBytes` writes straight into the buffer of the answer |
| Wrong requests | `JsonError(path, line, column, kind)`, so a `400` can say what is wrong. `Json.readAll` gives all errors, not only the first. |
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

- **YAML 1.2:** `Yaml.read[Config](text)`, `value.toYaml`, anchors, several documents. `no` and `on` are text, not `Boolean`. Limits stop anchors that grow without end. `YamlDocument` changes a file and keeps its comments and layout, with the same paths as `Json`.
- **HOCON:** `Hocon.load[Settings]("app.conf")` with includes, `${a.b}`, `${?ENV}`, `+=`, lengths such as `10s`, and sizes such as `5MB`. Includes from URLs wait for HTTP. `HoconDocument` keeps comments, as in YAML.
- **Avro:** schemas from records, `Dataset.readAvro` and `writeAvro`, also in chunks. Files written with an older schema are read by the rules of the specification. The codecs `null`, `deflate`, `snappy` and `zstandard` (reading) come first, `bzip2` and `xz` only if a file needs them. Single messages with a fingerprint, too. The registry and remote calls need HTTP, so they come after it.

## Stages

Each stage is usable on its own and ends with all tests in both modes, documentation, and a commit.

| Stage | What | Done when |
| --- | --- | --- |
| 0 (done) | A prototype of reading and writing JSON, straight into records. Compare with simdjson, Jackson and Node on files like the usual ones (twitter, canada, citm). | Numbers decide between C and jez for the scanner, and how `Json` is stored |
| 1 (done) | `Byte`, `Bytes`, annotations, `copy` with paths | They work in all places of the language, and wrong uses have clear messages |
| 2 (done) | `jez.json`: parse, write, the new way to read and print decimals for the whole language, records, enums, `jez.time`, errors with paths | JSONTestSuite passes, and random values survive the way there and back |
| 3 | Dots, brackets, and changes to `Json` | Every row of the tables above has a test, and changing in place doesn't copy |
| 4 | Reader for chunks, below `File` and CSV. CSV on all cores, with the types of `jez.time`. `writeCsv`. | Same results as before, not slower for small files |
| 5 | JSONL, `ChunkedDataset`, `top` | A file of 20 GB runs in 1 GB of memory, and gives the same as in memory for smaller ones |
| 6 | Expert methods: schemas, Pointer, JSONPath, patches, `JsonReader`, `JsonWriter` | The official test suites of JSON Schema and JSONPath pass |
| 7 | `jez.yaml` | The YAML test suite passes, apart from what the documentation names |
| 8 | `jez.hocon` | The examples of the specification pass, compared with Lightbend's library |
| 9 | `jez.avro` with data files | Files go back and forth with the Java library, also with changed schemas |
| after HTTP | Avro's registry and remote calls, HOCON's includes from URLs | |

HTTP only needs stages 1 to 3, and gains from 6. It could start after stage 3 if it is more urgent than the rest.

## Built in stage 1

- `Bytes` is only another name for `Vector[Byte]`. It needs no import. `toText`, `toHex`, `toBase64`, `Bytes.fromHex` and `Bytes.fromBase64` belong to it, and `File` has `readBytes` and `writeBytes`.
- `Byte` and `Short` are signed, and calculations with them give an `Int`. `toUnsigned` and `lowByte` go between 0 to 255 and a `Byte`.
- A path in `copy` goes only through records, not through optional fields.
- `@name`, `@names`, `@alias` and `@skip` already work for the columns of `Dataset.readCsv`. `@tag` and the names of enum cases are read and checked, and stored as `DataType.tag` and `DataCase.naming` for stage 2.
- `@names` before an enum also renames the fields of its cases.

## Built in stage 2

- The scanner is `json.c`. `JsonCode.scala` makes a function that writes and one that reads for each record, enum and tuple, like those for `print`. The parts for simple types and collections are in `json/convert.jez`. YAML and the others can use the same description of a type.
- What a type parameter requires (`_Written`, `_Readable`) is checked by looking at the type, so the message names the field that has no form in JSON. Inside a generic function, the check happens for each type that it is called with.
- Reading makes an optional for each field, so no field ever has a value that isn't valid. One text has all names of a record. The code of a name is its place and its length, which makes the usual case, the next field, one comparison of 8 bytes at a time.
- `as` and `toJsonValue` go through a text. That is simple and right, but twice the work. Stage 3 should look at whether a direct way is worth it.
- `Json` prints as JSON. `toJson` and `as[User]` work without parentheses, by a rule in `Bodies.scala` for these library functions.
- The linker now leaves out the C functions that a program doesn't use. A small program went from 163 KB to 53 KB.
- JSONTestSuite (version 1ef36fa, 318 files): all 188 invalid files are refused, and 93 of the 95 valid ones are read. The other two have a key twice, which is an error on purpose, and `lastWins = true` reads them. Of the 35 files where a reader may choose, numbers beyond a `Double` are kept, and broken UTF-8, half surrogates, a byte order mark and 500 levels are refused.
- Not built: `Dataset` as a target of reading (stage 5), `Json.Missing` and `Json("id" -> 1)` (stage 3), `Json.read` from `Bytes`, `toJsonBytes`, and `Json.readAll` with all errors (before HTTP).
- Decimals are printed with Schubfach and read with Eisel and Lemire's way in the whole language. The texts are the same as before. Numbers with 16 or 17 digits print about 70 times as fast. A `Float` in a CSV file was rounded twice, which is fixed.

MB per second for the three files of stage 0, on the same computer:

| | tweets | map | catalog |
| --- | --- | --- | --- |
| Into records | 1023 | 640 | 2440 |
| Records to text | 1504 | 508 | 1511 |
| Into a `Json` | 938 | 476 | 1493 |

The prototype read tweets at 1635. It didn't check each value for a failure, and had no optionals on the way.

## Open

- **Exact decimals.** jez has no `Decimal`, so an amount such as `0.10` becomes a `Double`. Avro has a type for exact decimals, and many APIs send money as numbers. `Json` keeps the digits of a number that a `Double` can't hold, so nothing is lost before `as[Double]`. Recommended: a `Decimal` before stage 9, or earlier if a program needs it.
- **Dots on `Json` are a special case** in the compiler. Programs can't make types of their own that work like this, and the plan is to keep it so.
- **Groups larger than memory** would need temporary files. Left out until a program needs it.
