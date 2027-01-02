---
title: Nearest places and vectors
description: Finds what is closest to a place or most similar to something, in the package jez.nearest.
---

## Places

`SpatialIndex` finds the closest of many things with a place, such as shops on a map, without looking at all of them:

```jez
import jez.nearest.*

record Shop(name: String, x: Double, y: Double)

fn main(): Unit = {
  vl shops = Vector(Shop("bakery", 1.0, 2.0), Shop("bank", 4.0, 6.0), Shop("cafe", 2.0, 2.0))
  vl index = SpatialIndex.from(shops, shop => Vector(shop.x, shop.y))
  print(index.nearest(Vector(1.0, 1.0)))
  for (near : index.within(Vector(1.0, 2.0), 5.0)) print("${near.item.name}: ${near.distance}")
  print(index.inBox(Vector(0.0, 0.0), Vector(3.0, 3.0)).map(shop => shop.name))
}
```

```text title="Output"
Vector(Near(Shop(bakery, 1.0, 2.0), 1.0))
bakery: 0.0
cafe: 1.0
bank: 5.0
Vector(bakery, cafe)
```

| Method | Result |
| --- | --- |
| `nearest(place, count = 1)` | The closest ones, with their distance |
| `within(place, radius)` | All that are at most this far away, the closest first |
| `inBox(low, high)` | All between two corners, in the order in which they were added |

A place can have two numbers, three, or more. Up to about ten, the index helps; with more, use a `MtVectorIndex`. The distance is a straight line, so convert degrees of latitude and longitude into meters first. The index can't change: make a new one when the places have. For 200,000 places that takes 0.06 seconds, and finding the five closest ones less than a microsecond, measured on an Apple M4 Pro.

## Similar vectors

Neural networks turn a text or a picture into a vector with hundreds of numbers, and similar ones into similar vectors. `MtVectorIndex` finds the most similar ones:

```jez
import jez.nearest.*

fn main(): Unit = {
  vl index = MtVectorIndex[String](3)
  index.add("cat", Vector(0.9f, 0.1f, 0.0f))
  index.add("tiger", Vector(0.8f, 0.3f, 0.0f))
  index.add("car", Vector(0.0f, 0.1f, 0.9f))
  print(index.nearest(Vector(1.0f, 0.1f, 0.0f), 2).map(near => near.item))
}
```

```text title="Output"
Vector(cat, tiger)
```

`MtVectorIndex[K](axes)` needs the count of numbers in each vector. `add(key, vector)` adds one or replaces it, and `remove(key)` removes it. What counts as similar is the second argument:

| `likeness` | Distance |
| --- | --- |
| `Likeness.Cosine`, if you don't say anything else | By the direction: 0 for the same one, 1 for a right angle, 2 for the opposite |
| `Likeness.Straight` | The length of the line between both |
| `Likeness.Product` | The product of both with a minus, for networks that were made for it |

`nearest` looks at only a few vectors, so it **can miss some** of the closest ones. With a larger `effort` it misses fewer and takes longer. `exact` looks at all and misses none. With 30,000 vectors of 128 numbers in 200 groups, on an Apple M4 Pro:

| | Time | Found of the 10 closest |
| --- | --- | --- |
| `nearest(v, effort = 16)` | 0.02 ms | 96.6% |
| `nearest(v)`, which has an effort of 64 | 0.05 ms | 99.96% |
| `exact(v)` | 0.8 ms | 100% |

Adding takes longer, about 0.1 ms for each vector. For a few thousand vectors, `exact` is fast enough. The same vectors, added in the same order, always give the same results.

The index is in memory only. Keep the vectors in a file or a database, and add them again when the program starts.

## All functions

The API has everything about [`jez.nearest`](/docs/api/jez.nearest/).
