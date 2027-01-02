---
title: JSON
description: Turning values into JSON and back.
---

`jez.json` turns records, enums, collections and other values into JSON, and reads them back.

```jez
import jez.json.*
import jez.time.*

enum Role { case Admin, Guest }

record User(id: Int, name: String, email: String+, joined: Date, roles: Vector[Role] = Vector())

fn main(): Unit = {
  vl ann = User(1, "Ann", None, Date(2026, 3, 5), Vector(Role.Admin))
  vl text = ann.toJson
  print(text)
  print(Json.read[User](text))
  print(Json.read[User]("{\"id\": 2, \"name\": \"Bob\", \"joined\": \"2026-01-01\"}"))
  print(Json.read[User]("{\"id\": 3, \"name\": 7}").mapErr(_.message))
}
```

```text title="Output"
{"id":1,"name":"Ann","joined":"2026-03-05","roles":["Admin"]}
Ok(User(1, Ann, None, 2026-03-05, Vector(Admin)))
Ok(User(2, Bob, None, 2026-01-01, Vector()))
Err(name: expected a text, found 7 (line 1, column 19))
```

The compiler makes the code for each type, so a record needs nothing special. Reading goes straight from the text into the record.

## Writing

`toJson` works on every type in the table below. `toJson(pretty = true)` uses several lines, with two spaces for each level. A field that is `None` is left out, and `toJson(nulls = true)` writes it as `null`.

```jez
import jez.json.*

record Item(name: String, price: Double, note: String+)

fn main(): Unit = {
  vl items = Vector(Item("Tea", 4.5, None))
  print(items.toJson(pretty = true))
  print(items.toJson(nulls = true))
  print(Map("a" -> 1, "b" -> 2).toJson)
}
```

```text title="Output"
[
  {
    "name": "Tea",
    "price": 4.5
  }
]
[{"name":"Tea","price":4.5,"note":null}]
{"a":1,"b":2}
```

| Type | In JSON |
| --- | --- |
| Numbers, `Bool` | A number, `true` or `false` |
| `String`, `Char` | A text |
| `Bytes` | A text in Base64 |
| [`Decimal`](/docs/library/decimal/) | A number with all of its digits: `0.10`, or a text for a field with `@text`: `"0.10"` |
| Types of `jez.time`, such as `Date` and `Duration` | A text, as `print` writes it: `"2026-03-05"`, `"PT1H30M"` |
| [Quantities](/docs/library/units/#files) | A text with the unit, `"20.0 m/s"`, or a number for a field with `@unit("km/h")` |
| `Int+` | The value, or `null` |
| A record | An object |
| An enum whose cases have no fields | The name of the case, `"Red"` |
| Any other enum | An object with the name of the case in `type`: `{"type":"Circle","r":1.0}` |
| A tuple | A list |
| `Array`, `Vector`, `List`, `Set` and other collections | A list |
| `Map`, `MtMap`, `SortedMap`, `OrderedMap` | An object. The keys can be a `String`, a `Char`, a whole number, an enum whose cases have no fields, a type of `jez.time` or a quantity. |
| `Json` | What it stands for |

A `Range`, a `Dataset`, a `Counter`, a `BiMap` and an `MtPriorityQueue` can be written, but not read. Read a `Vector` or a `Map` first. JSON has no `NaN` and no infinite numbers, so writing one stops the program.

Other types are an error of the compiler, which says where the problem is:

```jez
import jez.json.*

class Engine(power: Int)
record Car(name: String, engine: Engine)

fn main(): Unit = print(Car("Polonez", Engine(80)).toJson)
```

```text title="Compiler error"
test.jez:6:25: Car can't be turned into JSON, because the field 'engine' of Car is an Engine, which is a class. Use a record for data
fn main(): Unit = print(Car("Polonez", Engine(80)).toJson)
                        ^
```

[Annotations](/docs/language/names-in-files/) give fields and cases other names, leave fields out, and choose another key than `type`:

```jez
import jez.json.*

@tag("event")
enum Event {
  @name("user-added")
  case Added(@name("user-id") id: Int, @skip secret: String = "")
  case Removed(id: Int)
}

fn main(): Unit = {
  vl events = Vector(Event.Added(1, "x"), Event.Removed(2))
  print(events.toJson)
  print(Json.read[Vector[Event]](events.toJson))
}
```

```text title="Output"
[{"event":"user-added","user-id":1},{"event":"Removed","id":2}]
Ok(Vector(Added(1, ), Removed(2)))
```

## Reading

`Json.read[User](text)` gives a `Result` with the value or a `JsonError`. `Json.load[User](path)` does the same with a file.

- A missing field gets its default value, or `None` if it is optional. Any other missing field is an error.
- `null` is `None`. In a field with the type `String++`, `null` is `Some(None)` and a missing field is `None`.
- Unknown fields are ignored. `strict = true` makes them an error.
- The same key twice in an object is an error. With `lastWins = true`, the last value counts.
- Numbers are never rounded to a whole number or cut off. `300` is an error for a `Byte`, and `1.5` for an `Int`.

A `JsonError` has the first problem in `reason`, and where it is in `path`, `line` and `column`. `message` has all of them. Lines and columns count from 1, elements of a list from 0.

```jez
import jez.json.*

record Item(name: String, price: Double)
record Order(id: Int, items: Vector[Item])

fn main(): Unit = {
  vl text = "{\"id\": 1,\n\"items\": [{\"name\": \"Tea\", \"price\": \"4.5\"}]}"
  Json.read[Order](text) match {
    case Ok(order)  => print(order)
    case Err(error) => {
      print(error.message)
      print("${error.path}, line ${error.line}")
    }
  }
  print(Json.read[Order]("{\"id\": 1}").mapErr(_.message))
  print(Json.read[Item]("{\"name\":\"a\",\"price\":1,\"size\":2}", strict = true).mapErr(_.message))
}
```

```text title="Output"
items[0].price: expected a number, found "4.5" (line 2, column 36)
items[0].price, line 2
Err(the key 'items' is missing (line 1, column 9))
Err(size: the key 'size' isn't expected here (line 1, column 23))
```

### All mistakes at once

`Json.validate` reads like `Json.read`, but goes on after a mistake. It gives all of them, up to 100, for example to answer a wrong request. If the text is not JSON at all, it gives that one mistake.

```jez
import jez.json.*

record User(name: String, age: Int, email: String)

fn main(): Unit =
  Json.validate[User]("{\"name\": 5, \"age\": \"old\"}") match {
    case Ok(user)    => print(user)
    case Err(errors) => for (error : errors) print(error.message)
  }
```

```text title="Output"
name: expected a text, found 5 (line 1, column 10)
age: expected a whole number, found "old" (line 1, column 20)
the key 'email' is missing (line 1, column 25)
```

### Bytes

`Json.readBytes` and `Json.parseBytes` take `Bytes`, such as the body of a request, and check that they are text in UTF-8. `toJsonBytes` is the other direction. Both save the text in between.

```jez
import jez.json.*

fn main(): Unit = {
  vl bytes = Map("a" -> 1).toJsonBytes
  print(bytes)
  print(Json.readBytes[Map[String, Int]](bytes))
}
```

```text title="Output"
Vector(123, 34, 97, 34, 58, 49, 125)
Ok(Map(a -> 1))
```

A file with a value on each line becomes a `Dataset` with [`Dataset.readJsonl`](/docs/library/dataset-files/#json-files).

### Text from strangers

Reading never goes deeper than 128 levels of lists and objects. `JsonLimits` changes that, and can also limit the size of the text:

```jez
import jez.json.*

fn main(): Unit = {
  vl limits = JsonLimits(depth = 2, bytes = 20)
  print(Json.read[Vector[Int]]("[1,2,3,4,5,6,7,8,9,10]", limits = limits).mapErr(_.message))
  print(Json.parse("[[[]]]", limits = limits).mapErr(_.message))
}
```

```text title="Output"
Err(the text has 22 bytes, and 20 are allowed (line 1, column 1))
Err([0][0]: nested more than 2 deep (line 1, column 3))
```

## All functions

The API has everything about [`jez.json`](/docs/api/jez.json/).
