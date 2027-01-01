---
title: Annotations
description: All annotations, where they can stand and what they do.
---

An annotation starts with `@` and stands before what it is about. The compiler knows all of them, so they need no import, and a program can't define its own.

## Names and forms in files

| Annotation | Before | Meaning |
| --- | --- | --- |
| `@name("e-mail")` | A field, a case, a parameter of a route | Its [name in files](/jez/language/names-in-files/), tables and requests |
| `@names(snakeCase)` | A record, an enum | A rule for all names in it. Also `kebabCase`, `camelCase` and `upperCase` |
| `@alias("mail")` | A field, a case | One more name to accept when reading |
| `@skip` | A field with a default value | Leaves it out of files |
| `@tag("kind")` | An enum | The [key that tells the cases apart](/jez/library/json/#writing), instead of `type` |
| `@decimal(10, 2)` | A field with a `Decimal` | Its digits in [Avro](/jez/library/avro/#types), in all and behind the point |
| `@unit("km/h")` | A field with a quantity or a `Duration` | Its [unit in files](/jez/library/units/#files), which then only have the number |
| `@text` | A field with a `Decimal` | Makes it a [text in files](/jez/library/decimal/#in-files), such as `"0.10"` |
| `@table("users")` | A record | Its [table](/jez/library/sql/#queries-without-sql) in a database |

## Servers

| Annotation | Before | Meaning |
| --- | --- | --- |
| `@path("/users")` | A class that extends `Controller` | What the paths of [all its routes](/jez/library/http/#controllers) start with |
| `@get`, `@post`, `@put`, `@patch`, `@delete` | A method of a controller | Answers these requests. `@get("/{id}")` adds to the path |
| `@header("X-Reason")`, `@cookie("session")` | A parameter of a route | [Takes its value](/jez/library/http/#parameters) from there |

## Parts of a program

| Annotation | Before | Meaning |
| --- | --- | --- |
| `@service` | A class, an object, a function | [`inject`](/jez/language/services/) creates it, and passes it to those who need it |
| `@test`, `@test("large orders")` | A function | A [test](/jez/start/tests/) |
| `@simulated` | A function with `@test` | Tries [many orders of its tasks](/jez/start/tests/#tests-with-time-and-tasks), with a clock that jumps |
| `@open`, `@close` | A method | What [`using`](/jez/library/cancelling/#cleaning-up) calls before and after its block |
| `@noAllocation`, `@noWaiting` | A function | The compiler checks that it [never asks for memory, or never waits](/jez/language/memory/#functions-that-never-ask-for-memory) |
| `@inverse(toCelsius)` | A function | The one that undoes it, for [`under`](/jez/language/more-functions/#there-and-back) |

## Several at once

They can stand in one line or in several, in any order:

```jez
import jez.json.*
import jez.time.*
import jez.units.*

@names(kebabCase)
record Parcel(
  trackingCode: String,
  @name("mass") @unit("g") weight: Mass,
  @alias("eta") arrivesOn: Date+,
  @skip note: String = ""
)

fn main(): Unit = {
  vl parcel = Parcel("PL-7", 1.2kg, Some(Date(2026, 12, 31)), "leave at the door")
  print(parcel.toJson)
  print(Json.read[Parcel]("{\"tracking-code\": \"PL-8\", \"mass\": 300, \"eta\": \"2027-01-02\"}"))
}
```

```text title="Output"
{"tracking-code":"PL-7","mass":1200.0,"arrives-on":"2026-12-31"}
Ok(Parcel(PL-8, 0.3 kg, Some(2027-01-02), ))
```

One in a place where it means nothing is an error:

```jez
@skip
record Parcel(code: String)

fn main(): Unit = ()
```

```text title="Compiler error"
test.jez:1:1: '@skip' can't stand before a record, only before a field
@skip
^
```
