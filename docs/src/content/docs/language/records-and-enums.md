---
title: Records and enums
description: Data that can't be changed, and taking it apart with match.
---

## Records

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

There is no `new`. A record that holds an array is still a record, but the content of that array can change.

The compiler can store small records in place, without giving them their own memory. See [Memory](/jez/language/memory/).

### Methods and operators

A record can have methods. It can also define arithmetic, comparison and indexing operators, but no new symbols. `-` without parameters is the minus sign in front of a value.

```jez
record Vec(x: Int, y: Int) {
  fn +(other: Vec): Vec = Vec(x + other.x, y + other.y)
  fn -(): Vec = Vec(-x, -y)
  fn [](i: Int): Int = if (i == 0) x else y
  fn isZero: Boolean = x == 0 && y == 0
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

### Companions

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

## Enums

An enum is a type with a fixed set of cases. `match` tells them apart.

```jez
enum Shape {
  case Circle(r: Double)
  case Rect(w: Double, h: Double)
  case Empty
}

fn area(shape: Shape): Double = shape match {
  case Circle(r)  => 3.14 * r * r
  case Rect(w, h) => w * h
  case Empty      => 0
}

fn main(): Unit = {
  vl shape: Shape = Rect(3, 4)
  print(area(shape))
  print(area(Circle(1)))
  print(Shape.Empty)
}
```

```text title="Output"
12.0
3.14
Empty
```

Where the type is known, a case doesn't need the name of its enum. That is so in patterns, for arguments, and after a written type. Everywhere else, write `Shape.Rect(3, 4)`.

If no case has fields, `values` gives all of them in a `Vector`:

```jez
enum Color { case Red, Green, Blue }

fn main(): Unit = print(Color.values)
```

```text title="Output"
Vector(Red, Green, Blue)
```

An enum can have methods and can contain itself:

```jez
enum Tree {
  case Leaf
  case Node(left: Tree, value: Int, right: Tree)

  fn sum: Int = this match {
    case Leaf              => 0
    case Node(l, value, r) => l.sum + value + r.sum
  }
}

fn main(): Unit = {
  vl small = Tree.Node(Leaf, 5, Leaf)
  print(Tree.Node(small, 8, Leaf).sum)
}
```

```text title="Output"
13
```

## Match

A pattern can be a number, a string, a character, a `Boolean`, or a record or enum case taken apart. `|` joins patterns, `if` adds a condition and `_` fits everything.

```jez
fn describe(n: Int): String = n match {
  case 0          => "zero"
  case 1 | 2 | 3  => "a few"
  case x if x < 0 => "less than nothing"
  case _          => "many"
}

fn main(): Unit = for (n : Array(0, 2, -5, 100)) print(describe(n))
```

```text title="Output"
zero
a few
less than nothing
many
```

A missing case is an error:

```jez
enum Light { case Red, Yellow, Green }

fn canGo(light: Light): Boolean = light match {
  case Red   => false
  case Green => true
}

fn main(): Unit = print(canGo(Green))
```

```text title="Compiler error"
test.jez:3:35: this 'match' has no case for Light.Yellow
fn canGo(light: Light): Boolean = light match {
                                  ^
```

A case that can never be reached is an error too.

A pattern also works after `vl`:

```jez
record Point(x: Int, y: Int)

fn main(): Unit = {
  vl Point(x, y) = Point(1, 2)
  print(x + y)
}
```

```text title="Output"
3
```
