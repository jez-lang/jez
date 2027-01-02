---
title: Differences
description: What has changed between two versions, and how to put two changes together, in the package jez.diff.
---

`jez.diff` compares two versions of a map, a vector or a text. The result is a patch, which can make the same changes somewhere else, or take them back:

```jez
import jez.diff.*

fn main(): Unit = {
  vl before = Map("name" -> "Ann", "city" -> "Oslo")
  vl patch = Diff.maps(before, Map("name" -> "Ann", "city" -> "Bergen", "team" -> "blue"))
  for ((key, change) : patch.changes) print("$key: $change")
  print(patch.applyTo(Map("name" -> "Bob", "city" -> "Oslo")))
  print(patch.applyTo(Map("name" -> "Bob", "city" -> "Rome")))
}
```

```text title="Output"
city: Replaced(Oslo, Bergen)
team: Added(blue)
Ok(Map(name -> Bob, city -> Bergen, team -> blue))
Err(PatchError(the patch expects 'Oslo' for the key 'city', and not 'Rome'))
```

`applyTo` checks that everything the patch changes is as it was before, and gives an error otherwise. So nobody's work is overwritten. `patch.inverse` takes the changes back, and `patch.isEmpty` tells whether there are none.

| Function | What it compares |
| --- | --- |
| `Diff.maps(before, after)` | The keys of two maps |
| `Diff.items(before, after)` | The elements of two vectors, in their order |
| `Diff.texts(before, after)` | The lines of two texts |

The patch of a vector has a `Hunk` for each place where something has changed, with its `start` and the elements `before` and `after`. It is as short as possible, or nearly so if very much has changed.

## Texts

`show` writes the patch of a text as Git and `diff -u` do. The programs `git apply` and `patch` understand it:

```jez
import jez.diff.*

fn main(): Unit = {
  vl before = "eggs\nmilk\nbread\n"
  vl patch = Diff.texts(before, "eggs\noat milk\nbread\nsalt\n")
  printil(patch.show(before, from = "list.txt", to = "list.txt"))
}
```

```text title="Output"
--- list.txt
+++ list.txt
@@ -1,3 +1,4 @@
 eggs
-milk
+oat milk
 bread
+salt
```

## Merging

Two people can change the same thing at the same time. With the version that both started from, `Merge` puts their changes together:

```jez
import jez.diff.*

fn main(): Unit = {
  vl base = "eggs\nmilk\nbread\nsalt\n"
  print(Merge.texts(base, "eggs\noat milk\nbread\nsalt\n", "eggs\nmilk\nbread\nsalt\nrice\n").text)
  vl merged = Merge.texts(base, "eggs\noat milk\nbread\nsalt\n", "eggs\ncream\nbread\nsalt\n")
  print("${merged.isClean} ${merged.conflictCount}")
  printil(merged.withMarks("Ann", "Bob"))
}
```

```text title="Output"
Some(eggs
oat milk
bread
salt
rice
)
false 1
eggs
<<<<<<< Ann
oat milk
=======
cream
>>>>>>> Bob
bread
salt
```

If both have changed the same place in another way, that is a conflict, and `text` is `None`. `withMarks` shows both versions with the marks that Git uses. `Merge.items` does the same for vectors, and `Merge.maps` for maps, where each key counts on its own. Their `resolved` asks for an answer to each conflict:

```jez
import jez.diff.*

fn main(): Unit = {
  vl merged = Merge.maps(Map("price" -> 10), Map("price" -> 12), Map("price" -> 11, "stock" -> 5))
  print(merged)
  print(merged.resolved((key, conflict) => conflict.ours))
}
```

```text title="Output"
MergedMap(Map(stock -> 5), Map(price -> MapConflict(Some(10), Some(12), Some(11))))
Map(stock -> 5, price -> 12)
```

## All functions

The API has everything about [`jez.diff`](/docs/api/jez.diff/).
