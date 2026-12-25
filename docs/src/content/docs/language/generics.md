---
title: Generics
description: Types and functions that work with any type.
---

## Type parameters

Type parameters are in square brackets. The compiler works out what they stand for, or you write it.

```jez
record Pair[A, B](first: A, second: B) {
  fn swapped: Pair[B, A] = Pair(second, first)
}

fn choose[T](first: Bool, a: T, b: T): T = if (first) a else b

fn main(): Unit = {
  print(Pair(1, "one").swapped)
  print(Pair[Long, Int](1, 2))
  print(choose(false, "left", "right"))
}
```

```text title="Output"
Pair(one, 1)
Pair(1, 2)
right
```

The compiler makes a copy of generic code for each type it is used with, so numbers in it are as fast as elsewhere.

If nothing says what a type parameter stands for, that is an error:

```jez
enum Opt[T] {
  case Full(value: T)
  case Empty
}

fn main(): Unit = {
  vl known: Opt[Int] = Empty
  vl unknown = Opt.Empty
}
```

```text title="Compiler error"
test.jez:8:16: can't tell which type 'T' stands for here. Write the type of the value
  vl unknown = Opt.Empty
               ^
```

## Requirements

A trait after `:` says what the type must be able to do.

```jez
trait Priced { fn price: Int }

record Book(price: Int) extends Priced
record Pen(price: Int) extends Priced

fn cheaper[T: Priced](a: T, b: T): T = if (a.price < b.price) a else b

fn main(): Unit = print(cheaper(Book(30), Book(20)))
```

```text title="Output"
Book(20)
```

There is no `given` or `using`.

`Ordered` is the built-in trait for types that have an order. It asks for one method, `compare`, which gives a negative number, 0 or a positive number. Numbers and strings have an order already.

```jez
fn largest[T: Ordered](a: T, b: T): T = if (a > b) a else b

fn main(): Unit = print(largest(1, 2))
```

```text title="Output"
2
```

```jez
record Version(major: Int, minor: Int) extends Ordered[Version] {
  fn compare(other: Version): Int =
    if (major != other.major) major - other.major else minor - other.minor
}

fn main(): Unit = {
  print(Version(1, 9) < Version(2, 0))
  print(List(Version(2, 0), Version(1, 9)).sorted)
}
```

```text title="Output"
true
List(Version(1, 9), Version(2, 0))
```

## `in` and `out`

`out` marks a type parameter that only comes out of a type. A `Box[Circle]` can then be used as a `Box[Shape]`. `in` marks the opposite direction. Without a mark, only the exact type fits. The compiler checks the marks.

```jez
trait Shape { fn area: Double }
record Circle(area: Double) extends Shape

record Box[out T](value: T)

fn show(box: Box[Shape]): Unit = print(box.value.area)
fn total(shapes: List[Shape]): Double = shapes.map(_.area).sum

fn main(): Unit = {
  vl box = Box(Circle(3))
  show(box)
  vl circles = List(Circle(1), Circle(2))
  print(total(circles))
}
```

```text title="Output"
3.0
3.0
```

A `List[Circle]` stores its values in another way than a `List[Shape]`. So jez makes a copy where the type changes, which takes time in proportion to the size. In a loop, change the type once before it, for example with `vl shapes: List[Shape] = circles`. Values behind a trait, such as a `Source[Circle]` as a `Source[Shape]`, need no copy of what is in them.

An object of a class can't be copied, because the copy would be another object. So a `Room[Circle]` isn't a `Room[Shape]` if `Room` is a class, even with `out`. The same goes for a `Future`.

These built-in types are marked:

| Marked `out` | Only the exact type |
| --- | --- |
| `List`, `Vector`, optionals, `Result`, tuples, the values of a `Map`, `Lazy`, `Stream` | `Set`, the keys of a `Map`, `Array`, all `Mt` collections |

Function types use `in` for parameters and `out` for results.

## Type aliases

`type` gives a type another name:

```jez
type UserId = Int
type Pairs[T] = List[(T, T)]

fn show(id: UserId): Unit = print(id)

fn main(): Unit = {
  show(5)
  vl pairs: Pairs[String] = List(("a", "b"))
  print(pairs)
}
```

```text title="Output"
5
List((a, b))
```

The two names mean the same type, so an `Int` fits where a `UserId` is needed. To keep them apart, use a record with one field.

An alias stands outside of functions and types, and other files can import it. If it only renames a record, a class or an enum, it can also create values and stand in patterns.
