---
title: Records
description: Data that can't be changed, with methods, operators and copies.
---

A record holds data. Its fields can't be changed and can be read from everywhere. Records are compared by their content.

```jez
record Point(x: Double, y: Double)

fn main(): Unit = {
  vl p = Point(1, 2)
  vl q = p.copy(x = 3)
  print(q)
  print(q.x)
  print(p == Point(1, 2))
}
```

```text title="Output"
Point(3.0, 2.0)
3.0
true
```

`copy` also reaches into records inside the record. Write the path to the field:

```jez
record Address(city: String, street: String)
record User(name: String, address: Address)

fn main(): Unit = {
  vl ann = User("Ann", Address("Gdynia", "Morska 1"))
  print(ann.copy(address.city = "Warsaw", name = "Anna"))
}
```

```text title="Output"
User(Anna, Address(Warsaw, Morska 1))
```

Every step of a path has to be a record, so it can't go through an optional field or a collection.

There is no `new`. A record that holds an array is still a record, but the content of that array can change.

The compiler can store small records in place, without giving them their own memory. See [Memory](/docs/language/memory/).

## Methods and operators

A record can have methods. It can also define arithmetic, comparison and indexing operators, but no new symbols. `-` without parameters is the minus sign in front of a value.

```jez
record Vec(x: Int, y: Int) {
  fn +(other: Vec): Vec = Vec(x + other.x, y + other.y)
  fn -(): Vec = Vec(-x, -y)
  fn [](i: Int): Int = if (i == 0) x else y
  fn isZero: Bool = x == 0 && y == 0
}

fn main(): Unit = {
  vl v = Vec(1, 2) + Vec(3, 4)
  print(v)
  print(-v)
  print(v[1])
  print(v.isZero)
}
```

```text title="Output"
Vec(4, 6)
Vec(-4, -6)
6
false
```

A method without parentheses, such as `isZero`, is also called without them. `!=` follows from `==`.

## Values in the body

A `vl` in the body is worked out once, when the record is created. It can use the fields and the values above it.

```jez
record Rect(width: Double, height: Double) {
  vl area = width * height
}

fn main(): Unit = {
  vl rect = Rect(3, 4)
  print(rect.area)
  print(rect.copy(width = 10).area)
  print(rect)
}
```

```text title="Output"
12.0
40.0
Rect(3.0, 4.0)
```

Such a value follows from the fields, so `==`, `print`, `copy` and files leave it out. It takes memory in every record. If it is cheap to work out or seldom needed, use a method instead: `fn area: Double = width * height`.

## Companions

An unnamed `object` inside a type holds functions that belong to the type and not to one value of it. A type can have one of them. It works in records, classes, traits and enums.

```jez
record Point(x: Double, y: Double) {
  object {
    fn origin(): Point = Point(0, 0)
  }
}

fn main(): Unit = print(Point.origin())
```

```text title="Output"
Point(0.0, 0.0)
```
