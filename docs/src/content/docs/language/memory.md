---
title: Memory
description: How jez frees memory without a garbage collector.
---

jez has no garbage collector. A program counts the references to its data and frees the data as soon as nothing uses it. You write nothing for this.

## Where data is stored

- **In place:** numbers, and small records and enum values. They need no memory of their own.
- **With a reference count:** objects of a class, arrays, strings, large records, and types that contain themselves.

The compiler leaves out the counting where it can see that it isn't needed, for example when a function only reads what it gets.

## Objects that refer to each other

Two objects that refer to each other keep each other alive, so they are never freed. Mark one direction with `weak`, which doesn't count as a use:

```jez title="Doesn't run yet"
class Node(vl name: String) {
  weak mt parent: Node+ = None
}

fn main(): Unit = {
  vl root = Node("root")
  vl child = Node("child")
  child.parent = Some(root)
}
```

:::caution
`weak` can't be compiled yet. Until then, objects that refer to each other in a circle stay in memory until the program ends.
:::
