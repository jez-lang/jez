---
title: Files and packages
description: How code is split into files, and how one file uses another.
---

:::caution[Planned]
A program has to be a single file for now. The rest of this page is decided, but doesn't run yet.
:::

Source files end in `.jez`. Functions and values can sit directly in a file, next to types.

The folder of a file decides its package, so there is no `package` line. A type `Order` in the folder `shop/orders` is imported like this:

```jez title="Doesn't run yet"
import shop.orders.Order
import jez.math.*

vl limit = 100

fn main(): Unit = print(sqrt(limit.toDouble))
```

Everything is public unless it is marked `private`.

## What needs no import

Numbers, `String`, `Array`, the collections, `Result`, `Some`, `None`, `print`, `printch` and `input` are always there. Everything else in the standard library is imported.
