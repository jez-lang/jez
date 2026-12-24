---
title: JSON
description: Turning values into JSON and back, and working with any JSON.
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
| Numbers, `Boolean` | A number, `true` or `false` |
| `String`, `Char` | A text |
| `Bytes` | A text in Base64 |
| Types of `jez.time`, such as `Date` and `Duration` | A text, as `print` writes it: `"2026-03-05"`, `"PT1H30M"` |
| `Int+` | The value, or `null` |
| A record | An object |
| An enum whose cases have no fields | The name of the case, `"Red"` |
| Any other enum | An object with the name of the case in `type`: `{"type":"Circle","r":1.0}` |
| A tuple | A list |
| `Array`, `Vector`, `List`, `Set` and other collections | A list |
| `Map`, `MtMap`, `SortedMap`, `OrderedMap` | An object. The keys can be a `String`, a `Char`, a whole number, an enum whose cases have no fields, or a type of `jez.time`. |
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

[Annotations](/jez/language/records-and-enums/#names-in-files) give fields and cases other names, leave fields out, and choose another key than `type`:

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

`Json.read[User](text)` gives a `Result` with the value or a `JsonError`.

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

## Any JSON

`Json.parse(text)` reads JSON without a type for it. The result is a `Json`, an enum:

| Case | What it holds |
| --- | --- |
| `Null` | `null` |
| `Bool(value)` | A `Boolean` |
| `Whole(value)` | A whole number that fits in a `Long` |
| `Decimal(value)` | A `Double` |
| `Number(digits)` | A number that neither of them can hold exactly, as a `String` |
| `Text(value)` | A `String` |
| `List(items)` | A `Vector[Json]` |
| `Object(fields)` | A `Vector[(String, Json)]`, in the order of the text |

```jez
import jez.json.*

fn main(): Unit = Json.parse("[\"red\", 3, true]") match {
  case Ok(Json.List(items)) => for (item : items) item match {
    case Json.Text(text) => print("Text $text")
    case Json.Whole(n)   => print("Whole $n")
    case other           => print("Something else: $other")
  }
  case Ok(other)  => print("Not a list: $other")
  case Err(error) => print(error.message)
}
```

```text title="Output"
Text red
Whole 3
Something else: true
```

`print` writes a `Json` as JSON. `5.0` and `5e0` are decimals, and so is `-0`.

`json.as[User]` turns a `Json` into another type, and `user.toJsonValue` goes the other way. A `Json` can also be a field of a record, for a part that has no fixed form:

```jez
import jez.json.*

record Message(kind: String, body: Json)
record Move(x: Int, y: Int)

fn main(): Unit = {
  Json.read[Message]("{\"kind\": \"move\", \"body\": {\"x\": 1, \"y\": 2}}") match {
    case Ok(message) => {
      print(message.body)
      print(message.body.as[Move])
      print(message.body.as[Vector[Int]].mapErr(_.message))
    }
    case Err(error) => print(error.message)
  }
  print(Move(3, 4).toJsonValue == Json.Object(Vector("x" -> Json.Whole(3), "y" -> Json.Whole(4))))
}
```

```text title="Output"
{"x":1,"y":2}
Ok(Move(1, 2))
Err(expected a list, found an object)
true
```
