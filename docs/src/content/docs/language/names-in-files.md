---
title: Names in files
description: Annotations that say what fields and cases are called in JSON, CSV and other files.
---

A field often has another name in a file than in the program. Annotations say so. Only jez defines them, and they stand before a record, an enum, a field or a case. ([Controllers](/docs/library/http/#controllers) have others, for classes and functions.) The program itself uses the names that you wrote.

```jez
import jez.json.*

@names(snakeCase)
record User(
  id: Int,
  fullName: String,
  @name("e-mail") @alias("mail") email: String+,
  @skip password: String = ""
)

fn main(): Unit = {
  print(User(1, "Ann Lee", Some("ann@example.com"), "secret").toJson)
  print(Json.read[User]("{\"id\": 2, \"full_name\": \"Bob\", \"mail\": \"bob@example.com\"}"))
}
```

```text title="Output"
{"id":1,"full_name":"Ann Lee","e-mail":"ann@example.com"}
Ok(User(2, Bob, Some(bob@example.com), ))
```

A CSV file has the same names: its columns are `id`, `full_name` and `e-mail` or `mail`.

| Annotation | Before | Meaning |
| --- | --- | --- |
| `@name("e-mail")` | A field or a case | Its name in files. Before a parameter of a [route](/docs/library/http/#parameters), its name in the request |
| `@names(snakeCase)` | A record or an enum | A rule for all names in it that have no `@name`, also for the fields of cases. `fullName` becomes `full_name` with `snakeCase`, `full-name` with `kebabCase`, `fullName` with `camelCase` and `FULL_NAME` with `upperCase`. |
| `@alias("mail")` | A field or a case | One more name to accept when reading. There can be several. |
| `@skip` | A field with a default value | Leaves the field out. After reading, it has its default value. |
| `@tag("kind")` | An enum | The key that tells the cases apart, instead of `type` |
| `@table("users")` | A record | Its table in a [database](/docs/library/sql/) |
| `@decimal(10, 2)` | A field with a `Decimal` | How many digits it has in [Avro](/docs/library/avro/#types), in all and behind the point |
| `@unit("km/h")` | A field with a [quantity](/docs/library/units/#files) or a `Duration` | Files only have the number, in this unit. |
| `@text` | A field with a `Decimal` | Files have a text such as `"0.10"`, and not a number. In CSV files it makes no difference. |

Other annotations are for [routes](/docs/library/http/#controllers), [services](/docs/language/services/) and [tests](/docs/start/tests/).

[Avro](/docs/library/avro/) uses all of the ones above, [JSON](/docs/library/json/) all but `@decimal`, and [`Dataset.readCsv`](/docs/library/dataset-files/#csv-files) those of fields and records.

Two fields can't have the same name:

```jez
record User(@name("mail") email: String, mail: String)

fn main(): Unit = ()
```

```text title="Compiler error"
test.jez:1:42: the fields 'email' and 'mail' both have the name 'mail'
record User(@name("mail") email: String, mail: String)
                                         ^
```
