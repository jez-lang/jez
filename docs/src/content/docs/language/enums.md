---
title: Enums and match
description: Types with a fixed set of cases, and taking values apart.
---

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

Fields after the name of the enum are there for every case. Each case gives their values after `extends`:

```jez
enum Planet(mass: Double, moons: Int = 0) {
  case Venus extends Planet(4.87)
  case Earth extends Planet(5.97, 1)
  case Other(size: Double, moonCount: Int) extends Planet(size * 5.5, moons = moonCount)

  fn describe: String = "$mass with $moons moons"
}

fn main(): Unit = {
  print(Planet.Earth.mass)
  print(Planet.Venus.describe)
  print(Planet.Other(2, 12).describe)
}
```

```text title="Output"
5.97
4.87 with 0 moons
11.0 with 12 moons
```

jez works out a shared field each time you read it. `==`, `print`, patterns and files only know the fields of the case itself.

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

A pattern can be a number, a string, a character, a `Bool`, or a record or enum case taken apart. `|` joins patterns, `if` adds a condition and `_` fits everything.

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

A string can have holes. Each hole names what stands there, and can have a pattern of its own in braces:

```jez
fn run(line: String): String = line match {
  case "add $name for ${price}€" => "$name costs $price"
  case "remove $name"            => "no more $name"
  case "${"quit" | "exit"}"      => "bye"
  case "help${_}"                => "add, remove, quit"
  case _                         => "what?"
}

fn main(): Unit = for (line : Array("add green tea for 3€", "remove tea", "exit", "help me", "tea")) print(run(line))
```

```text title="Output"
green tea costs 3
no more tea
bye
add, remove, quit
what?
```

What a hole gives is always a `String`, and can be empty. It ends where the text behind it comes first: `"$a-$b"` splits `"1-2-3"` into `1` and `2-3`. The last text has to be at the end. For more than that, use [regular expressions](/docs/library/regex/).

A missing case is an error:

```jez
enum Light { case Red, Yellow, Green }

fn canGo(light: Light): Bool = light match {
  case Red   => false
  case Green => true
}

fn main(): Unit = print(canGo(Green))
```

```text title="Compiler error"
test.jez:3:32: this 'match' has no case for Light.Yellow
fn canGo(light: Light): Bool = light match {
                               ^
```

A case that can never be reached is an error too.

A pattern can also take apart a `List`, a `Vector`, an `MtVector` or an `Array`. `rest*` stands for the remaining elements, and `_*` leaves them out:

```jez
fn describe(words: Vector[String]): String = words match {
  case Vector()               => "nothing"
  case Vector("help")         => "help"
  case Vector("add", name)    => "add $name"
  case Vector(first, others*) => "$first and ${others.size} more"
}

fn main(): Unit =
  for (line : List("", "add tea", "buy tea and milk")) print(describe(line.split(" ").filter(_.nonEmpty)))
```

```text title="Output"
nothing
add tea
buy and 3 more
```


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
