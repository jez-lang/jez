---
title: Traits
description: What types can have in common.
---

A trait says what a type can do. Classes, records and enums can extend several traits, separated by commas. A class can't extend another class.

```jez
trait Named {
  fn name: String
}

trait Greeter extends Named {
  fn greet(): Unit = print("Hi, I'm $name")
}

record Person(name: String) extends Greeter

class Robot(vl id: Int) extends Greeter {
  fn name: String = "robot $id"
  override fn greet(): Unit = {
    super.greet()
    print("Beep")
  }
}

fn main(): Unit = {
  vl all: Array[Greeter] = Array(Person("Ann"), Robot(7))
  for (one : all) one.greet()
}
```

```text title="Output"
Hi, I'm Ann
Hi, I'm robot 7
Beep
```

- A trait can have finished methods, but no stored fields.
- Replacing a finished method needs `override`.
- The defaults of a method's parameters stand in the trait. They also count when the method is called on a type that replaces it.
- A field can fill in a method without parentheses, as `name` does in `Person`.
- `super.greet()` calls the method that was replaced. `super` always means the traits that the type itself extends.

If two traits bring the same finished method, the type has to write its own. `super[Name]` chooses one of them:

```jez
trait Polite { fn greet(): Unit = print("Good day") }
trait Loud { fn greet(): Unit = print("HEY") }

class Host extends Polite, Loud {
  override fn greet(): Unit = {
    super[Loud].greet()
    super[Polite].greet()
  }
}

fn main(): Unit = Host().greet()
```

```text title="Output"
HEY
Good day
```

## Comparing values of a trait

Two values with the type of a trait are equal if the same type is behind both and says so. A trait can define its own `==`, which then counts for everything that extends it:

```jez
trait Shape {
  fn area: Double
  fn ==(other: Shape): Bool = area == other.area
}
record Square(side: Double) extends Shape { fn area: Double = side * side }
record Rect(width: Double, height: Double) extends Shape { fn area: Double = width * height }

fn main(): Unit = {
  vl square: Shape = Square(2)
  print(square == Rect(1, 4))
  print(Square(3) == Square(-3))
}
```

```text title="Output"
true
true
```

A type can replace it with `override fn ==(other: Shape)`.

## Finding the type behind a trait

`case c: Circle` fits if the value is a `Circle`. It needs a `case _`, because other types can extend the trait.

```jez
trait Shape { fn area: Double }
record Circle(r: Double) extends Shape { fn area: Double = 3.14 * r * r }
record Square(side: Double) extends Shape { fn area: Double = side * side }

fn describe(shape: Shape): String = shape match {
  case c: Circle => "a circle with the radius ${c.r}"
  case _         => "something with the area ${shape.area}"
}

fn main(): Unit = {
  print(describe(Circle(1)))
  print(describe(Square(2)))
}
```

```text title="Output"
a circle with the radius 1.0
something with the area 4.0
```
