---
title: Collections
description: Lists, vectors, maps and sets.
---

:::caution[Planned]
This page describes decided parts of jez that don't run yet. [Arrays](/library/arrays/) already work.
:::

## Which one to use

| Can't be changed | Changeable | Good at |
| --- | --- | --- |
| `List` | `MtList` | Adding and removing at the front. It is a linked list. |
| `Vector` | `MtVector` | Fast `xs[i]`. An `MtVector` can also grow. |
| `Map` | `MtMap` | Finding a value by its key |
| `Set` | `MtSet` | Checking whether something is in it |
| | [`Array`](/library/arrays/) | Fast `xs[i]`, with a fixed size |

`Map` and `Set` promise no order. That lets them be as fast as possible.

## Lists

`::` puts an element in front of a list, and `Nil` is the empty list. Both work in patterns too.

```jez title="Doesn't run yet"
fn sum(xs: List[Int]): Int = xs match {
  case head :: tail => head + sum(tail)
  case Nil          => 0
}

fn main(): Unit = print(sum(0 :: List(1, 2, 3)))
```

`xs[i]` works on a list too, but has to walk to the element.

## Maps

```jez title="Doesn't run yet" not-parsed
vl ages = Map("Ann" -> 31, "Bob" -> 25)
print(ages["Ann"])
print(ages.get("Eve"))
vl older = ages.updated("Ann", 32)
vl fewer = ages.removed("Bob")
```

`ages["Eve"]` stops the program if the key is missing. `ages.get("Eve")` gives an `Int+`.

## Adding and joining

`+` joins two collections. `append` gives a new collection with one more element. A set can also drop one with `removed`.

```jez title="Doesn't run yet"
vl xs = Vector(1, 2) + Vector(3)
vl more = xs.append(4)
vl ids = Set(7, 8).removed(7)
```

## Changing a collection

The `Mt` collections change in place with `add`, `insert`, `remove`, `removeAt` and `clear`.

```jez title="Doesn't run yet"
vl xs = MtVector(1, 2)
xs.add(5)
xs.insert(0, 9)
xs.remove(5)
xs.removeAt(0)
xs.clear()
```

`append` makes a new collection here too.

## Methods

The names are Scala's, with a few exceptions: `reversed` stands for `reverse`, `join` for `mkString`, and `sorted` also does the job of `sortBy`.

| For | Methods |
| --- | --- |
| Going through | `map`, `flatMap`, `filter`, `foreach`, `foldLeft`, `reduce` |
| Asking | `exists`, `forall`, `find`, `count`, `contains`, `indexOf`, `size`, `isEmpty`, `nonEmpty` |
| Taking a part | `head`, `last`, `tail`, `take`, `drop`, `takeWhile`, `dropWhile` |
| Rearranging | `reversed`, `sorted`, `distinct`, `zip`, `zipWithIndex`, `partition`, `groupBy`, `updated` |
| Summing up | `sum`, `min`, `max`, `join` |
| Converting | `toList`, `toVector`, `toArray`, `toSet`, `toMap` |

`head`, `min` and `max` stop the program if the collection is empty. `headOption`, `minOption`, `maxOption`, `find` and `indexOf` give an optional instead, such as `Int+`.

`[]` also takes slices, as in Python.

### Sorting

`sorted` and `reversed` always give a new collection. `sorted` can take what to sort by, and `reverse = true` for the opposite order. Equal elements keep their order.

```jez title="Doesn't run yet"
record Person(name: String, age: Int)

fn main(): Unit = {
  vl people = List(Person("Ann", 31), Person("Bob", 25))
  print(people.sorted(_.age))
  print(people.sorted(_.age, reverse = true))
}
```

### Chains

```jez title="Doesn't run yet"
vl xs = List(1, 2, 3)
print(xs.map(_ * 2).filter(_ > 2))
```

A chain acts as if each step runs right away. The compiler merges steps without side effects into one loop. `xs.lazy` is there for when you want the steps to run only when needed.
