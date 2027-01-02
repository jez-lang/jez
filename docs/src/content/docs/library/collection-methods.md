---
title: Working with collections
description: Methods, slices, sorting, chains of steps and lazy chains.
---

Most loops over a collection can be a chain of a few methods. This one finds the most common words of a text:

```jez
vl text = "the cat and the dog and the bird"
vl common = text.split(" ")
  .groupBy(word => word)
  .map((word, all) => (word, all.size))
  .toVector
  .filter((word, count) => count > 1)
  .sorted((word, count) => count, reverse = true)
for (word, count : common) print("$word: $count")
```

```text title="Output"
the: 3
and: 2
```

## All methods

The names are Scala's, with a few exceptions: `reversed` stands for `reverse`, `join` for `mkString`, and `sorted` also does the job of `sortBy`.

| For | Methods |
| --- | --- |
| Going through | `map`, `flatMap`, `flatten`, `filter`, `foreach`, `foldLeft`, `reduce` |
| Asking | `exists`, `forall`, `find`, `count`, `contains`, `indexOf`, `size`, `isEmpty`, `nonEmpty` |
| Taking a part | `head`, `last`, `tail`, `take`, `drop`, `takeWhile`, `dropWhile` |
| Rearranging | `reversed`, `sorted`, `distinct`, `zip`, `enumerate`, `zipWithIndex`, `partition`, `groupBy`, `updated` |
| Summing up | `sum`, `min`, `max`, `join` |
| Converting | `toList`, `toVector`, `toArray`, `toSet`, `toMap`, `toSortedSet`, `toSortedMap` |

`head`, `min` and `max` stop the program if the collection is empty. `headOption`, `minOption`, `maxOption`, `find` and `indexOf` give an optional instead, such as `Int+`.

`xs.enumerate()` gives pairs with the index first, such as `(0, "a")`, and can start at another number. `zipWithIndex` gives the index last. With a [`for`](/docs/language/loops/#two-values-at-once), neither makes a collection.

`flatten()` puts the elements of inner collections in one collection. It goes one level deep:

```jez
print(Vector(Vector(1, 2), Vector(3)).flatten())
```

```text title="Output"
Vector(1, 2, 3)
```

## Indexes and slices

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

`Map` and `Set` have no slices, because they have no order. `SortedMap` and `SortedSet` have `between`, `take` and `drop` instead, because `[]` stands for a key there.

## Sorting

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

## Chains

```jez
vl xs = List(1, 2, 3)
print(xs.map(_ * 2).filter(_ > 2))
```

```text title="Output"
List(4, 6)
```

Each step of a chain acts as if it runs right away.

The compiler turns `map`, `filter`, `flatMap`, `flatten`, `take`, `drop`, `takeWhile`, `dropWhile`, `zip`, `enumerate` and `zipWithIndex` and the method after them into one loop if nobody can notice. The same goes for `for (x : xs.map(f))`. Then a chain is about as fast as a loop that you write yourself, and it makes no collections in between. This works for functions that only calculate. A step that prints, changes something or uses a random number runs for all elements before the next step starts.

If an element can stop the program, for example with a division by zero, another element may now be the first to do that. The program still stops before anything else happens.

A single value can go through steps too, with [`pipe` and `tap`](/docs/language/more-functions/#one-step-after-another).

## Lazy chains

After `xs.lazy`, each step runs for one element after the other, and only when something needs that element. Use it to stop early, or for steps that print, change something or may fail:

```jez
fn load(id: Int): Int = { print("loading $id"); id * 100 }

fn main(): Unit = {
  vl found = Vector(1, 2, 3, 4).lazy.map(id => load(id)).find(_ > 100)
  print(found)
}
```

```text title="Output"
loading 1
loading 2
Some(200)
```

`map`, `filter`, `flatMap`, `flatten`, `take`, `drop`, `takeWhile`, `dropWhile`, `zip`, `enumerate` and `zipWithIndex` give another `Lazy[T]`. For `zip`, the other collection has to be lazy too. All other methods run the steps, and those that give a collection give a `Vector`.

A `Lazy[T]` keeps its steps, not their results. If you use it twice, the steps run twice. Keep the results with `toVector` if you need them again.

An array's `lazy` takes a snapshot of its elements. Changing the array later leaves the snapshot alone. The elements themselves are shared. A `Future` can only use a lazy collection if its elements and the values captured by its steps can be shared.

It doesn't need to have an end. Three functions make one from nothing:

| Function | Elements |
| --- | --- |
| `Lazy.iterate(1, x => x * 2)` | The start, then what the function makes of the last one: 1, 2, 4, 8 |
| `Lazy.repeat(() => random.int(1 to 6))` | What the function gives each time |
| `Lazy.unfold(start, f)` | `f` takes a state and gives `Some((element, next state))`, or `None` at the end |

```jez
vl powers = Lazy.iterate(1, x => x * 2)
print(powers.filter(_ > 10).take(3).toVector)
print(powers.takeWhile(_ < 50).sum)
```

```text title="Output"
Vector(16, 32, 64)
63
```

Methods that need all elements, such as `size` or `sum`, never finish without an end. So use `take` or `takeWhile` first. There are no slices.
