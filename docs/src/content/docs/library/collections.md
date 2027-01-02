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
| [`SortedMap`](#sorted-maps-and-sets) | | The same as `Map`, with the keys in order |
| [`SortedSet`](#sorted-maps-and-sets) | | The same as `Set`, with the elements in order |
| | [`MtPriorityQueue`](#priority-queues) | Taking out the smallest element again and again |
| | [`Array`](/docs/library/arrays/) | Fast `xs[i]`, with a fixed size |

For tables of records, see [Datasets](/docs/library/datasets/). [More collections](/docs/library/more-collections/), such as `Counter`, need an import.

`Map` and `Set` promise no order. That lets them be as fast as possible. If you need an order, use `SortedMap` and `SortedSet`.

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

Map keys and set elements treat all `NaN` values of the same type as equal. This also applies when comparing the contents of collections and the fields of records and enums with generated equality. The numbers `0.0` and `-0.0` have the same key. Comparing two floating-point numbers directly still gives `false` for `NaN == NaN`.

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

## Sorted maps and sets

A `SortedMap` works like a `Map` and keeps its keys in order. It can also look for what is near a key:

```jez
vl prices = SortedMap(100 -> "bronze", 500 -> "gold", 250 -> "silver")
print(prices)
print(prices.atOrBefore(300))
print(prices.from(250))
print(prices.updated(1000, "platinum").last)
```

```text title="Output"
SortedMap(100 -> bronze, 250 -> silver, 500 -> gold)
Some((250, silver))
SortedMap(250 -> silver, 500 -> gold)
(1000, platinum)
```

A `SortedSet` does the same for single elements:

```jez
vl primes = SortedSet(7, 2, 5, 3)
print(primes)
print(primes.atOrAfter(4))
print(primes.rank(5))
print(primes.elementAt(-1))
```

```text title="Output"
SortedSet(2, 3, 5, 7)
Some(5)
2
7
```

The keys can be whatever `sorted` can sort: numbers, characters, strings, types that extend `Ordered`, and tuples of these. Two keys count as the same if neither comes before the other.

| Method | Result |
| --- | --- |
| `from(key)`, `until(key)` | The part that starts at a key, or ends before it |
| `between(start, end)` | The part from `start` up to `end`, without `end` |
| `atOrBefore(key)`, `atOrAfter(key)` | The nearest entry in each direction, as an optional |
| `rank(key)` | How many keys come before this one |
| `entryAt(index)`, or `elementAt(index)` for a set | The entry at a position. Negative indexes count from the end. |
| `head`, `last` | The first and the last entry |

`filter`, `partition`, `take` and `drop` give a sorted collection again. `map`, `reversed` and `sorted` give a `Vector`, because their results can have any order. `toSortedMap` and `toSortedSet` convert other collections.

Finding, adding and removing take 5 to 10 times as long as with a `Map`, so use one only if you need the order. Keeping many versions is much faster, though: `updated` copies only a small part of a `SortedMap` if something still uses the old version, but all of a `Map`.

## Adding and joining

`+` joins two collections. `append` gives a new collection with one more element. A set can also drop one with `removed`. The old collection stays as it is, so `xs.append(4)` on a line of its own is an error: nothing would use the result.

```jez
vl xs = Vector(1, 2) + Vector(3)
print(xs.append(4))
print(Set(7, 8).removed(7))
```

```text title="Output"
Vector(1, 2, 3, 4)
Set(8)
```

Sets can be compared with any other collection:

```jez
vl even = Set(2, 4, 6)
print(even.intersect(List(1, 2, 3)))
print(even.diff(List(2, 4)))
print(even.isSubsetOf(1 to 6))
```

```text title="Output"
Set(2)
Set(6)
true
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

`removeHead()` stops the program if the queue is empty, while `removeHeadOption()` gives an optional.

Elements with the same priority come out in no particular order, and `for` and `print` promise no order either. Methods such as `map` and `filter` give a `Vector`. Two priority queues can't be compared with `==`.

## All functions

The API has everything about [`Collection`](/docs/api/jez/collection/), [`List`](/docs/api/jez/list/), [`Vector`](/docs/api/jez/vector/), [`Map`](/docs/api/jez/map/) and [`Set`](/docs/api/jez/set/).
