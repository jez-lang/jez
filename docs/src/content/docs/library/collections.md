---
title: Collections
description: Lists, vectors, maps and sets.
---

## Which one to use

| Can't be changed | Changeable | Good at |
| --- | --- | --- |
| `List` | `MtList` | Adding and removing at the front. It is a linked list. |
| `Vector` | `MtVector` | Fast `xs[i]`. An `MtVector` can also grow. |
| `Map` | `MtMap` | Finding a value by its key |
| `Set` | `MtSet` | Checking whether something is in it |
| | [`MtPriorityQueue`](#priority-queues) | Taking out the smallest element again and again |
| | [`Array`](/jez/library/arrays/) | Fast `xs[i]`, with a fixed size |

For tables of records, see [Datasets](/jez/library/datasets/).

`Map` and `Set` promise no order. That lets them be as fast as possible.

## Lists

`::` puts an element in front of a list, and `Nil` is the empty list. Both work in patterns too.

```jez
fn sum(xs: List[Int]): Int = xs match {
  case head :: tail => head + sum(tail)
  case Nil          => 0
}

fn main(): Unit = print(sum(0 :: List(1, 2, 3)))
```

```text title="Output"
6
```

`xs[i]` works on a list too, but has to walk to the element.

## Maps

```jez
vl ages = Map("Ann" -> 31, "Bob" -> 25)
print(ages["Ann"])
print(ages.get("Eve"))
print(ages.removed("Bob").updated("Ann", 32))

mt sum = 0
for ((name, age) : ages) sum += age
print(sum)
```

```text title="Output"
31
None
Map(Ann -> 32)
56
```

`ages["Eve"]` stops the program if the key is missing. `ages.get("Eve")` gives an `Int+`.

`ages.keys` gives a `Set`, and `ages.values` gives a `Vector`. Methods such as `map` go through pairs, and a lambda can name both values of a pair:

```jez
vl ages = Map("Ann" -> 31)
print(ages.keys)
print(ages.values)
print(ages.map((name, age) => (name, age + 1)))
print(ages.map((name, age) => "$name is $age"))
```

```text title="Output"
Set(Ann)
Vector(31)
Map(Ann -> 32)
Vector(Ann is 31)
```

`map` on a map gives a map if the results are pairs, and a `Vector` otherwise.

## Adding and joining

`+` joins two collections. `append` gives a new collection with one more element. A set can also drop one with `removed`.

```jez
vl xs = Vector(1, 2) + Vector(3)
print(xs.append(4))
print(Set(7, 8).removed(7))
```

```text title="Output"
Vector(1, 2, 3, 4)
Set(8)
```

## Changing a collection

The `Mt` collections change in place with `add`, `insert`, `remove`, `removeAt` and `clear`.

```jez
vl xs = MtVector(1, 2)
xs.add(5)
xs.insert(0, 9)
print(xs)
xs.remove(5)
xs.removeAt(0)
print(xs)
xs.clear()
print(xs)
```

```text title="Output"
MtVector(9, 1, 2, 5)
MtVector(1, 2)
MtVector()
```

An `MtMap` changes with `ages["Ann"] = 32`. `append` makes a new collection here too.

## Priority queues

An `MtPriorityQueue` gives its elements back in order, the smallest first. Give it a function to say what decides the order, as for `sorted`, and `reverse = true` to get the largest first.

```jez
record Task(name: String, due: Int)

fn main(): Unit = {
  vl tasks = MtPriorityQueue[Task](_.due)
  tasks.add(Task("Write", 3))
  tasks.add(Task("Plan", 1))
  tasks.add(Task("Publish", 7))
  print(tasks.head)
  print(tasks.removeHead())
  print(tasks.removeHead())
  print(tasks.size)
}
```

```text title="Output"
Task(Plan, 1)
Task(Plan, 1)
Task(Write, 3)
1
```

`dequeue()` and `pop()` do the same as `removeHead()`. All three stop the program if the queue is empty, while `removeHeadOption()` gives an optional.

Elements with the same priority come out in no particular order, and `for` and `print` promise no order either. Methods such as `map` and `filter` give a `Vector`. Two priority queues can't be compared with `==`.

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

### Indexes and slices

`[]` works as in Python. An index can count from the end, and a slice gives the same kind of collection. A slice that reaches past the end is cut short, while a single index that doesn't exist stops the program.

```jez
vl xs = Vector(0, 1, 2, 3, 4)
print(xs[-1])
print(xs[1:4])
print(xs[:2])
print(xs[::2])
print(xs[::-1])
```

```text title="Output"
4
Vector(1, 2, 3)
Vector(0, 1)
Vector(0, 2, 4)
Vector(4, 3, 2, 1, 0)
```

`Map` and `Set` have no slices, because they have no order.

### Sorting

`sorted` and `reversed` always give a new collection. `sorted` can take what to sort by, and `reverse = true` for the opposite order. Equal elements keep their order.

```jez
record Person(name: String, age: Int)

fn main(): Unit = {
  vl people = List(Person("Ann", 31), Person("Bob", 25))
  print(people.sorted(_.age))
  print(people.sorted(_.age, reverse = true))
}
```

```text title="Output"
List(Person(Bob, 25), Person(Ann, 31))
List(Person(Ann, 31), Person(Bob, 25))
```

### Chains

```jez
vl xs = List(1, 2, 3)
print(xs.map(_ * 2).filter(_ > 2))
```

```text title="Output"
List(4, 6)
```

Each step of a chain acts as if it runs right away.

Two decided parts are not built yet: the compiler will merge steps without side effects into one loop, and `xs.lazy` will run the steps only when needed.
