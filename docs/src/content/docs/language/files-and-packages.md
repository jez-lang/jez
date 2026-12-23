---
title: Files and packages
description: How code is split into files, and how one file uses another.
---

Source files end in `.jez`. Functions can sit directly in a file, next to types.

The folder of a file decides its package, so there is no `package` line. Folders count from the one with the file that you compile. This file is in the package `shop.orders`:

```jez title="shop/orders/Order.jez"
record Order(id: Int, total: Double) {
  fn isLarge: Boolean = total > limit()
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

The path always starts at the folder of the file that you compile, also in files that are deeper down.

Files in the same folder see each other's definitions without an import. If a name has several meanings, the file's own definition counts first, then an import by name, then one with `*`, then the rest of the folder, and the standard library last. If two files fit equally well, using the name is an error.

Everything is public unless it is marked `private`. A private function or type can be used in all files of its package, but not outside it.

## Several programs in a folder

From other files, the compiler only takes those that define a name which the program mentions. So a folder can hold several programs, each with its own `main`. A `main` can't be used from another file.

## What needs no import

Numbers, `String`, `Array`, the collections, `Result`, `Some`, `None`, `print`, `printch` and `input` are always there. Everything else in the standard library is imported, such as [`jez.io.File`](/jez/library/files/). `jez.math` doesn't run yet, and neither do values outside functions:

```jez title="Doesn't run yet"
import jez.math.*

vl limit = 100

fn main(): Unit = print(sqrt(limit.toDouble))
```
