---
title: Memory
description: How jez frees memory without a garbage collector.
---

jez has no garbage collector. A program counts the references to its data and frees the data as soon as nothing uses it. You write nothing for this.

## Where data is stored

- **In place:** numbers, and small records and enum values. They need no memory of their own. An optional string, array or object takes no more space than one that isn't optional, and an enum without fields takes one byte.
- **With a reference count:** objects of a class, arrays, strings, large records, and types that contain themselves.

The compiler leaves out the counting where it can see that it isn't needed, for example when a function only reads what it gets.

## Changing data that nothing else uses

Records, enum values and collections like `Vector` never change, so each step makes a new one. If nothing else uses the old one, the program takes its place instead of copying it:

```jez
record State(items: Vector[Int], count: Int)

fn added(state: State, x: Int): State =
  state.copy(items = state.items.append(x), count = state.count + 1)

fn main(): Unit = {
  mt state = State(Vector(), 0)
  for (x : 1 to 3) state = added(state, x)
  vl before = state
  state = added(state, 4)
  print(before)
  print(state)
}
```

```text title="Output"
State(Vector(1, 2, 3), 3)
State(Vector(1, 2, 3, 4), 4)
```

The first three calls of `added` add to the same vector. The last one copies it, because `before` still needs the old one. The same goes for a field of an object, as in `items = items.append(x)`, and for a function that takes a tree apart and makes a new one from its parts.

The same goes for parts of strings. If the program only looks at a part, it doesn't copy it:

```jez
fn main(): Unit = {
  vl line = "ann,42,berlin"
  vl parts = line.split(",")
  if (parts[2].startsWith("b")) print(parts[1].toInt)
}
```

```text title="Output"
Some(42)
```

Nothing here makes a string for a part of the line. A part that you keep, for example in a record or a `Vector`, becomes a string of its own. So a small part never keeps a large string in memory for longer.

Such a part doesn't know how many characters it has, so `size` counts them. In a loop that also changes something, that can happen in each round. Take the size once, before the loop:

```jez
fn main(): Unit = {
  vl word = " żółw ".trim
  vl size = word.size
  vl places = MtVector[Int]()
  for (i : 0 until 3) places.add(size * i)
  print(places)
}
```

```text title="Output"
MtVector(0, 4, 8)
```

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

`jez run --memory file.jez` tells how many objects a program never freed, and which fields keep them alive. If it says nothing, there are no such circles. Without `weak`, it says this about the program above:

```text
3 objects not freed
  Node.parent -> Node.children -> Node
```

One of the fields in a line has to be `weak`. Objects that lead to each other in several ways get only one line, so run the program again after the change. Lists and other types of the library are left out. The number also counts what the objects in a circle refer to.

The functions of a class can be part of a circle too: a function value that an object keeps, and that uses this object. The line is then `Button.action -> Button`, or `Button.action -> a function in Button.listen -> Button`.

The type of a `weak` field is a class, or a trait that only classes extend.

## Functions that never ask for memory

Code that has to be done in time, such as the sound of the next few milliseconds, should not ask for memory or wait for anything. `@noAllocation` and `@noWaiting` promise that, and the compiler checks it:

```jez
class LowPass(mt last: Float, vl rate: Float) {
  fn next(x: Float): Float = {
    last += (x - last) * rate
    last
  }
}

@noAllocation @noWaiting
fn play(from: Array[Float], to: Array[Float], filter: LowPass): Unit =
  for (i : 0 until from.size) to[i] = filter.next(from[i])

fn main(): Unit = {
  vl sound = Array.fill(3, 0.0f)
  play(Array(1.0f, 1, 1), sound, LowPass(0, 0.5))
  print(sound)
}
```

```text title="Output"
Array(0.5, 0.75, 0.875)
```

The compiler also looks at everything that the function calls, and tells where the promise breaks:

```jez
class Peak(vl level: Float)

fn peakOf(samples: Array[Float]): Peak = Peak(samples.max)

@noAllocation
fn isLoud(samples: Array[Float]): Bool = peakOf(samples).level > 0.9

fn main(): Unit = print(isLoud(Array(0.5f)))
```

```text title="Compiler error"
test.jez:3:42: this creates 'Peak' on the heap, but 'isLoud' has '@noAllocation'. It gets here through 'peakOf'
fn peakOf(samples: Array[Float]): Peak = Peak(samples.max)
                                         ^
```

- `@noAllocation` allows numbers, small records, reading, and changing elements of an `Array`. New objects, texts and collections break it, and so does adding to a collection, because that can need more room. An array or a vector with up to 16 numbers is fine if only the code around it uses it, as in `for (dx : Vector(-1, 0, 1))`, because it is in the memory of the function. Steps such as `xs.map(f).sum` make nothing in between, so they are fine.
- `@noWaiting` forbids files, the network, `print`, `sleep`, waiting for a `Future`, and `use` of a `Shared`, which waits for its lock.
- A function value or a trait can stand for many things. The compiler looks at all of the program's functions and types that fit there.
- Stopping the program breaks no promise, and neither does freeing what nothing uses any more. Freeing a large collection takes time, though.
