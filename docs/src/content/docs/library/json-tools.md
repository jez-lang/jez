---
title: JSON schemas and patches
description: Schemas, the fields of a type for formats of your own, JSON Pointer and JSONPath, patches, and large texts piece by piece.
---

These tools work on the [`Json`](/docs/library/json-values/) of any form, and follow the standards that other programs use too.

## Schemas

A schema says what a JSON has to look like. `JsonSchema` checks a `Json` against one that is written in [JSON Schema](https://json-schema.org), draft 2020-12, and `validate` gives everything that doesn't fit:

```jez
import jez.json.*

fn main(): Result[Unit, JsonError] = {
  vl schema = JsonSchema.parse("""{
    "type": "object",
    "properties": {
      "name": {"type": "string", "minLength": 2},
      "tags": {"type": "array", "items": {"enum": ["new", "sale"]}}
    },
    "required": ["name", "price"]
  }""")?
  vl json = Json("name" -> "T", "tags" -> List("new", "old"))
  for (error : schema.validate(json)) print(error.message)
  print(schema.isValid(Json("name" -> "Tea", "price" -> 4.5)))
  Ok(())
}
```

```text title="Output"
price: this is missing
name: 1 character is too few, at least 2 are needed
tags[1]: expected "new" or "sale", found "old"
true
```

`isValid` only answers yes or no, and is faster. Make a schema once and use it as often as you like, also in several Futures.

`Json.schemaOf` makes the schema of a type, for example for the description of a service:

```jez
import jez.json.*

enum Size { case Small, Large }
record Item(name: String, size: Size, note: String+, count: Byte = 1)

fn main(): Unit = print(Json.schemaOf[Item])
```

```text title="Output"
{"$schema":"https://json-schema.org/draft/2020-12/schema","type":"object","properties":{"name":{"type":"string"},"size":{"$ref":"#/$defs/Size"},"note":{"type":["string","null"]},"count":{"type":"integer","minimum":0,"maximum":255}},"required":["name","size"],"$defs":{"Size":{"enum":["Small","Large"]}}}
```

- `format` is only checked with `JsonSchema.parse(text, formats = true)`. That covers `date`, `time`, `date-time`, `duration`, `email`, `hostname`, `ipv4`, `ipv6`, `uri`, `iri`, both `-reference` forms, `uri-template`, `uuid`, `json-pointer`, `relative-json-pointer` and `regex`. `idn-hostname` is never checked, nor is what is encoded in a name with `xn--`.
- Nothing is loaded from the network. Other schemas that `$ref` names are given by their address: `JsonSchema.parse(text, schemas = Map("https://example.com/item" -> item))`.
- Patterns take time in proportion to the text, whatever they look like. In return, they can't look ahead or back, and have no references to groups.
- Other drafts give an error.

## Formats of your own

`TypeShape.of` tells what a type looks like in files: its fields and cases with their names there, and the types inside. So a program can write a format that jez doesn't know, or make definitions for other languages, such as these for TypeScript:

```jez
import jez.json.*

enum Size { case Small, Large }
record Item(name: String, size: Size, @name("seen_by") seenBy: Vector[String], count: Int = 1)

fn typeScript(shape: TypeShape): String = shape match {
  case Bool            => "boolean"
  case Whole(_, _)     => "number"
  case List(of)        => "Array<${typeScript(of)}>"
  case Names(_, cases) => cases.map(one => "'${one.name}'").join(" | ")
  case _               => "string"
}

fn main(): Unit = TypeShape.of[Item] match {
  case Record(name, fields) => {
    print("interface $name {")
    for (field : fields) print("  ${field.name}${if (field.isRequired) "" else "?"}: ${typeScript(field.shape)}")
    print("}")
  }
  case _ => ()
}
```

```text title="Output"
interface Item {
  name: string
  size: 'Small' | 'Large'
  seen_by: Array<string>
  count?: number
}
```

The values come from `item.toJsonValue`, which has the same names, and `json.as[Item]()` makes an item from what was read. The shape says what a `Json` can't: which texts are `Bytes` in Base64 or a `Date`, how large numbers get, and which fields can be missing. A type that contains itself has `Within` with its name at that place. Shapes can be written as JSON too.

## Places as text

`at` takes a [JSON Pointer](https://www.rfc-editor.org/rfc/rfc6901), and `query` a [JSONPath](https://www.rfc-editor.org/rfc/rfc9535). They are for places that only come while the program runs, for example from a setting. In a program, [dots and brackets](/docs/library/json-values/#reaching-in) are simpler.

```jez
import jez.json.*

fn main(): Result[Unit, JsonError] = {
  vl json = Json.parse("""{"items": [{"name": "Tea", "price": 4.5}, {"name": "Pot", "price": 30}]}""")?
  print(json.at("/items/1/name"))
  print(json.at("/items/7/name").as[String+])
  print(json.query("\$.items[?@.price > 10].name"))
  print(json.query("\$..price"))
  print(json.query("\$.items[").mapErr(_.message))
  vl names = JsonQuery.parse("\$.items[*].name")?
  for ((place, name) : names.placesIn(json)) print("$place: $name")
  Ok(())
}
```

```text title="Output"
"Pot"
Ok(None)
Ok(Vector("Pot"))
Ok(Vector(4.5, 30))
Err(expected a name in quotes, an index, ':', '*' or '?', found the end (line 1, column 9))
$['items'][0]['name']: "Tea"
$['items'][1]['name']: "Pot"
```

`JsonQuery.parse` reads a query once for many values. `valuesIn` gives the values, `placesIn` also where each one is.

## Comparing and patching

`a.diff(b)` gives the changes from one value to another as a [JSON Patch](https://www.rfc-editor.org/rfc/rfc6902), and `patch` applies one. If one of the changes doesn't work, none of them happens:

```jez
import jez.json.*

fn main(): Result[Unit, JsonError] = {
  vl old = Json("name" -> "Tea", "price" -> 4.5, "tags" -> List("new", "hot"))
  vl changes = old.diff(Json("name" -> "Tea", "price" -> 5, "tags" -> List("hot")))
  print(changes)
  print(old.patch(changes)?)
  print(old.patch(Json.parse("""[{"op": "remove", "path": "/size"}]""")?).mapErr(_.message))
  Ok(())
}
```

```text title="Output"
[{"op":"replace","path":"/price","value":5},{"op":"remove","path":"/tags/0"}]
{"name":"Tea","price":5,"tags":["hot"]}
Err([0]: '/size' is missing)
```

`merge` is the simpler [JSON Merge Patch](https://www.rfc-editor.org/rfc/rfc7386). New keys come last, so the result of a patch can have its keys in another order.

`canonical` writes a value in the only form that [RFC 8785](https://www.rfc-editor.org/rfc/rfc8785) allows, with sorted keys and without spaces. Two values that mean the same give the same text, which can be signed or hashed. Its numbers are those of JavaScript, so a whole number above 2<sup>53</sup> loses digits.

## Piece by piece

`JsonReader` goes through a text or a file without keeping all of it. `each` gives the values at a path to a function, one after another:

```jez
import jez.json.*

record Order(id: Int, price: Double)

fn main(): Result[Unit, Error] = {
  vl writer = JsonWriter.file("orders.json")?
  writer.beginObject()
  writer.field("shop", "Tea & Co")
  writer.key("orders")
  writer.beginList()
  for (i : 1 to 3) writer.value(Order(i, i.toDouble * 1.5))
  writer.end()
  writer.end()
  writer.close()?

  JsonReader.file("orders.json")?.each[Order](_.orders.each, order => print(order))?
  Ok(())
}
```

```text title="Output"
Order(1, 1.5)
Order(2, 3.0)
Order(3, 4.5)
```

`JsonWriter` is the other direction. The file only gets its name with `close`, which also returns the first error, so nobody sees half a file. `JsonWriter.inMemory()` keeps the text for `writer.text`, and `JsonWriter.to` gives it to a function in pieces. `JsonReader.from` takes a function that returns the next `Bytes`, and empty ones at the end.

For full control, `next` gives one part after another. `read` takes a whole value instead, and `skip` leaves one out:

```jez
import jez.json.*

fn main(): Result[Unit, JsonError] = {
  vl reader = JsonReader.of("""{"skipped": [1, 2], "point": [3, 4], "last": true}""")
  reader.next()?
  while (reader.hasNext) reader.next()? match {
    case Some(JsonPart.Key("point")) => print(reader.read[Vector[Int]]()?)
    case Some(JsonPart.Key(name)) => {
      print("without $name")
      reader.skip()?
    }
    case _ => ()
  }
  Ok(())
}
```

```text title="Output"
without skipped
Vector(3, 4)
without last
```

`skip` only looks at brackets and quotes, so a mistake in what it leaves out stays unnoticed.
