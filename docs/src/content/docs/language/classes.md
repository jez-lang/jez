---
title: Classes and objects
description: Objects that can change, and objects that exist once.
---

## Classes

Use a class for something that changes, or that has an identity. An object of a class is shared, not copied.

```jez
class Counter(vl start: Int, step: Int = 1) {
  mt count = start

  fn next(): Int = {
    count += step
    count
  }
}

fn main(): Unit = {
  vl counter = Counter(10, step = 5)
  vl same = counter
  counter.next()
  same.next()
  print("${counter.start} ${counter.count}")
}
```

```text title="Output"
10 20
```

Everything is public unless it is marked `private`. Class parameters are the exception: they can be read from outside only with `vl` or `mt` in front. Here, `counter.step` would be an error.

Code directly in the class body runs when an object is created. `this` is the object itself.

### Comparing and printing objects

`==` is true only for the same object, unless the class defines its own `==`. `print` shows the name of the class and a hash of the object's memory address, so that you can tell objects apart.

```jez
class Room(vl name: String)

fn main(): Unit = {
  vl room = Room("Kitchen")
  print(room == room)
  print(room == Room("Kitchen"))
  print(room)
}
```

```text title="Output"
true
false
Room@13ac7ab8
```

### Indexing

`[]` and `[]=` define reading and changing by index.

```jez
class Grid(width: Int, height: Int) {
  private vl cells = Array.fill(width * height, 0)

  fn [](i: Int): Int = cells[i]
  fn []=(i: Int, value: Int): Unit = cells[i] = value
}

fn main(): Unit = {
  vl grid = Grid(2, 2)
  grid[3] = 7
  print(grid[3])
}
```

```text title="Output"
7
```

## Single objects

An `object` with a name exists once. It holds values, functions and types that belong together, and it can extend traits.

```jez
object Config {
  vl port = 8000 + offset
  private vl offset = 80

  record Limits(size: Int, seconds: Int)

  vl limits = Limits(1024, 30)
  fn url(path: String): String = "http://localhost:$port/$path"
}

fn main(): Unit = {
  print(Config.port)
  print(Config.url("tea"))
  print(Config.limits == Config.Limits(1024, 30))
}
```

```text title="Output"
8080
http://localhost:8080/tea
true
```

An object can't change, so it has no `mt`. What changes goes into a [`Shared`](/docs/library/concurrency/), which also several threads can use. Its values follow the [rules for values outside functions](/docs/language/files-and-packages/#values-outside-functions).

The `object` without a name inside a type can have values and types too, as in `Point.origin`.
