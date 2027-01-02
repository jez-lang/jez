---
title: Extensions
description: New methods and traits for types that exist already.
---

An extension adds methods to a type that already exists, also to one of the library. Inside it, the value has the name that stands in front of its type, and there is no `this`.

```jez
extension (s: String) {
  fn shout(times: Int = 1): String = s + "!" * times
  fn *(n: Int): String = (for (i : 0 until n) yield s).join("")
}

extension [T](xs: List[T]) {
  fn second: T+ = if (xs.size > 1) Some(xs[1]) else None
}

fn main(): Unit = {
  print("hey".shout(3))
  print(List(4, 5, 6).second)
}
```

```text title="Output"
hey!!!
Some(5)
```

- The type can be any type, such as `Int`, `Int => Int`, `(Int, Int)` or a trait. An extension of `List[Int]` is only for lists of `Int`, and one of `[T: Ordered](x: T)` is for every type with an order.
- An extension sees a type from outside, so it can't use what is private.
- It can't replace what a type already has. If two extensions fit, the one for the more exact type counts.
- Other files import the methods by their names, as in [`import text.shout`](/docs/language/files-and-packages/#imports).

## Adding a trait

An extension can also add a trait to a record, an enum or a class:

```jez
record Version(major: Int, minor: Int)

extension (v: Version) extends Ordered[Version] {
  fn compare(other: Version): Int =
    if (v.major != other.major) v.major - other.major else v.minor - other.minor
}

fn main(): Unit = print(List(Version(2, 0), Version(1, 5)).sorted)
```

```text title="Output"
List(Version(1, 5), Version(2, 0))
```

It has to be in the file that defines the type or the trait. So the type has the trait in the whole program, and nobody has to import that.

The same works for types of the library, in the file that defines the trait. A requirement such as `[T: Show]` gives the trait only to types that fit it:

```jez
trait Show {
  fn show: String
  fn loud: String = show + "!"
}

extension (n: Int) extends Show { fn show: String = "number $n" }
extension (s: String) extends Show { fn show: String = "text $s" }
extension [T: Show](xs: List[T]) extends Show {
  fn show: String = xs.map(_.show).join(", ")
}

fn main(): Unit = {
  print(5.loud)
  vl all: List[Show] = List(1, "a", List(2, 3))
  for (one : all) print(one.show)
}
```

```text title="Output"
number 5!
number 1
text a
number 2, number 3
```

- With `[T: Ordered](b: Box[T]) extends Ordered[Box[T]]`, boxes have an order if their values have one.
- Only one extension can give a trait to a type. Two for `List[T]` and `List[Int]` are an error.
- A file that uses such a method of a library's type has to know the trait, for example with `import text.Show`.
- A type of the library can't get a trait of the library.
