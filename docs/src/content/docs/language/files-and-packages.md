---
title: Files and packages
description: How code is split into files, and how one file uses another.
---

Source files end in `.jez`. Functions and values can sit directly in a file, next to types.

The folder of a file decides its package, so there is no `package` line. Folders count from the one with the file that you compile, or from `src` in a [project](/jez/start/projects/). This file is in the package `shop.orders`:

```jez title="shop/orders/Order.jez"
record Order(id: Int, total: Double) {
  fn isLarge: Bool = total > limit()
}

fn sample(): Order = Order(1, 250.0)

private fn limit(): Double = 100.0
```

A file in the folder that contains `shop` can import the type and the function:

```jez
import shop.orders.{Order, sample}

fn main(): Unit = {
  print(sample().isLarge)
  print(Order(2, 19.5))
}
```

```text title="Output"
true
Order(2, 19.5)
```

## Imports

| Import | What it brings in |
| --- | --- |
| `import shop.orders.Order` | One definition |
| `import shop.orders.{Order, sample}` | Several |
| `import shop.orders.Order as Purchase` | One, with another name in this file |
| `import shop.orders.*` | Everything that isn't private |
| `import shop.orders.{sample as _, *}` | Everything except `sample` |
| `import shop.orders` | The package itself, as in `orders.Order` and `orders.sample()` |
| `import shop.Color.{Red, Green}` | Cases of an enum, or what else stands in a type or an [object](/jez/language/classes-and-traits/#single-objects) |

A path can also start with the name of a [package of others](/jez/start/packages/). Otherwise, it always starts at that same folder, also in files that are deeper down.

Files in the same folder see each other's definitions without an import. If a name has several meanings, the file's own definition counts first, then an import by name, then one with `*`, then the rest of the folder, and the standard library last. If two files fit equally well, using the name is an error.

A package that is imported as a whole can get another name too, as in `import jez.math as m`. It doesn't bring in the methods of extensions.

The methods of an [extension](/jez/language/classes-and-traits/#extensions) are imported by their names too, as in `import text.shout`. If several extensions have a `shout`, for different types, that brings in all of them.

Everything is public unless it is marked `private`. A private definition can be used in all files of its package, but not outside it.

## Values outside functions

A `vl` can stand outside functions, where the whole file can use it. Other files can import it like a function.

```jez
vl limit = 100
vl small = List(20, 150, 90).filter(_ < limit)

fn main(): Unit = print(small)
```

```text title="Output"
List(20, 90)
```

A pattern in front of the `=` gives names to several parts at once, as in `vl (host, port) = ("localhost", 8080)`.

Each value is worked out once, before `main` starts. They go from top to bottom, but a value that another one needs comes first, so their order in the file doesn't matter. A value that needs itself is an error. A value that the program never uses isn't worked out at all.

There is no `mt` outside functions.

## Several programs in a folder

From other files, the compiler only takes those that define a name which the program mentions. So a folder can hold several programs, each with its own `main`. A `main` can't be used from another file.

## What needs no import

Numbers, `String`, `Array`, the usual [collections](/jez/library/collections/), `Result`, `Some`, `None`, `print`, `printch` and `input` are always there. Everything else in the standard library is imported, such as [`jez.io.File`](/jez/library/files/), [`jez.time`](/jez/library/time/), [`jez.math`](/jez/library/random-math/), [`jez.random`](/jez/library/random-math/#random-numbers), the special types in [`jez.collections`](/jez/library/more-collections/) and [`jez.graph`](/jez/library/graphs/):

```jez
import jez.math.*

fn main(): Unit = print(sqrt(2))
```

```text title="Output"
1.4142135623730951
```
