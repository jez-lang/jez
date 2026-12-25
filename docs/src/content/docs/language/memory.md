---
title: Memory
description: How jez frees memory without a garbage collector.
---

jez has no garbage collector. A program counts the references to its data and frees the data as soon as nothing uses it. You write nothing for this.

## Where data is stored

- **In place:** numbers, and small records and enum values. They need no memory of their own. An optional string, array or object takes no more space than one that isn't optional, and an enum without fields takes one byte.
- **With a reference count:** objects of a class, arrays, strings, large records, and types that contain themselves.

The compiler leaves out the counting where it can see that it isn't needed, for example when a function only reads what it gets.

## Objects that refer to each other

Two objects that refer to each other keep each other alive, so they are never freed. Mark one direction with `weak`, which doesn't count as a use:

```jez
class Node(vl name: String) {
  weak mt parent: Node+ = None
  mt children: List[Node] = Nil

  fn add(child: Node): Unit = {
    children = child :: children
    child.parent = Some(this)
  }
}

fn show(node: Node): Unit = print(node.parent.map(_.name))

fn makeChild(): Node = {
  vl root = Node("root")
  vl child = Node("child")
  root.add(child)
  show(child)
  child
}

fn main(): Unit = show(makeChild())
```

```text title="Output"
Some(root)
None
```

A `weak` field has an optional type, and is `None` once the object is gone. Here, nothing uses `root` any more after `makeChild`.

An object lives at least until the end of the block of every variable that holds it, so a `weak` field can't become `None` before that.

:::caution
The type of a `weak` field has to be a class. A trait can't be compiled there yet.
:::
