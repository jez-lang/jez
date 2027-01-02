---
title: JSON of any form
description: Reading, searching and changing JSON without a type for it.
---

`Json.parse(text)` reads JSON without a type for it. The result is a `Json`, an enum:

| Case | What it holds |
| --- | --- |
| `Null` | `null` |
| `Bool(value)` | A `Bool` |
| `Whole(value)` | A whole number that fits in a `Long` |
| `Decimal(value)` | A `Double` |
| `Number(digits)` | A number that neither of them can hold exactly. `"$digits"` is its text, and `Json.number(text)` makes one or gives an error. |
| `Text(value)` | A `String` |
| `List(items)` | A `Vector[Json]` |
| `Object(fields)` | A `Vector[(String, Json)]`, in the order of the text |
| `Missing(path)` | Nothing. A key that isn't there gives this, as shown under [Reaching in](#reaching-in). |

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

`==` compares two values as they are written in this enum: `Whole(1)` and `Decimal(1.0)` differ, and so do objects with their keys in another order. [Patches](/docs/library/json-tools/#comparing-and-patching), `diff` and schemas compare what the values mean, so there both pairs are the same.

## Reaching in

Dots and brackets go to the values of keys and to elements:

```jez
import jez.json.*

fn main(): Result[Unit, JsonError] = {
  vl json = Json.parse("{\"user\": {\"name\": \"Ann\", \"unit-price\": 2}, \"tags\": [\"a\", \"b\"]}")?
  print(json.user.name)
  print(json.tags[1])
  print(json.user["unit-price"])
  print(json.user.name.as[String])
  print(json.user.address.city.as[String].mapErr(_.message))
  print(json.user.address.as[String+])
  Ok(())
}
```

```text title="Output"
"Ann"
"b"
2
Ok(Ann)
Err(user.address: this is missing)
Ok(None)
```

A place that isn't there gives `Json.Missing`, and so does every step after it. The program never stops because of that, and the error in the end names the first place that was missing. With an optional type, `as` gives `None` for it.

A key that is also the name of a method needs brackets: `json["set"]`. The methods are `as`, `each`, `where`, `find`, `set`, `update`, `remove`, `insert`, `append`, `merge`, `at`, `query`, `diff`, `patch`, `canonical`, `toJson`, `toJsonValue` and `toString`.

`each` stands for all elements of a list or all values of an object, `where` for those that a function wants, and `[1:3]` for a part of a list. `find` looks for a key at any depth.

```jez
import jez.json.*

record Item(name: String, price: Double)

fn main(): Unit = {
  vl order = Json("items" -> Vector(Item("Tea", 4.5), Item("Pot", 30)), "total" -> Json("price" -> 34.5))
  print(order.items.each.name.as[String])
  print(order.items.where((item: Item) => item.price > 10).name)
  print(order.items.where(_.name == Json.Text("Tea")).price)
  print(order.items[:1].name.toVector.size)
  print(order.items.each.price.as[Int].mapErr(_.message))
  print(order.find("price"))
}
```

```text title="Output"
Ok(Vector(Tea, Pot))
["Pot"]
[4.5]
1
Err(items[0].price: expected a whole number, found 4.5)
Vector(4.5, 30.0, 34.5)
```

Several places have the type `JsonPlaces`. `as` gives all of them in a `Vector`, or the first error. `toVector` gives those that are there.

## Making and changing

`Json("id" -> 1)` makes an object. The values can have different types.

A `Json` never changes. Its methods give a new one, and take the path to a place as `_.user.name`:

```jez
import jez.json.*

fn main(): Unit = {
  vl json = Json("user" -> Json("name" -> "Ann", "age" -> 30), "tags" -> List("a", "b"))
  print(json.set(_.user.address.city, "Gdynia").user)
  print(json.update(_.user.age, (age: Int) => age + 1).user)
  print(json.remove(_.user.age).user)
  print(json.insert(_.tags[0], "first").tags)
  print(json.append(_.tags, "last").tags)
  print(json.set(_.tags.each, "x").tags)
  print(json.merge(Json("user" -> Json("age" -> Json.Null), "new" -> true)))
}
```

```text title="Output"
{"name":"Ann","age":30,"address":{"city":"Gdynia"}}
{"name":"Ann","age":31}
{"name":"Ann"}
["first","a","b"]
["a","b","last"]
["x","x"]
{"user":{"name":"Ann"},"tags":["a","b"],"new":true}
```

| Method | What it does |
| --- | --- |
| `set(path, value)` | Puts a value there. Objects on the way that are missing are made. |
| `update(path, f)` | Changes what is there. `f` takes the type that its parameter says, or a `Json`. Nothing happens if the place is missing. |
| `remove(path)` | Takes out a key or an element. Nothing happens if it is missing. |
| `insert(path, value)` | Puts a value into a list, before the element with that index |
| `append(path, value)` | Adds a value to the end of a list, which is made if it is missing |
| `merge(other)` | Puts the keys of another object into this one, also in objects inside it. `null` takes a key out. This is JSON Merge Patch, for `PATCH` requests. |

With an `mt`, an assignment is a shorter way to write `set`:

```jez
import jez.json.*

fn main(): Unit = {
  mt json = Json("user" -> Json("name" -> "Ann"), "tags" -> List("a", "b"))
  json.user.age = 31
  json.tags[0] = "first"
  print(json)
}
```

```text title="Output"
{"user":{"name":"Ann","age":31},"tags":["first","b"]}
```

If nothing else uses the old value, all these change it in place, so a change in a large `Json` takes no longer than in a small one.

A change that makes no sense stops the program, like an index that is too large:

```jez
import jez.json.*

fn main(): Unit = print(Json("id" -> 1).set(_.id.name, "x"))
```

```text title="The program stops"
test.jez:3:25: 'id' is a number, so it has no key 'name'
```

## From a Json to a record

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
