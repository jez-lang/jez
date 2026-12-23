---
title: The jez language
description: What jez is, and what a program looks like.
---

jez is a programming language with syntax close to Scala's, compiled to native code. It supports both object-oriented and functional styles. Its goal is speed close to C++ and Rust, and always faster than Scala, Java and Kotlin.

```jez
trait Shape {
  fn area: Double
  fn isLarge: Boolean = area > 50
}

record Circle(r: Double) extends Shape {
  fn area: Double = 3.14 * r * r
}

record Rect(w: Double, h: Double) extends Shape {
  fn area: Double = w * h
}

fn main(): Unit = {
  vl shapes: Array[Shape] = Array(Circle(2), Rect(8, 9))
  for (shape : shapes) print("$shape has the area ${shape.area}")

  vl large = for (shape : shapes if shape.isLarge) yield shape
  print("Large: $large")
}
```

```text title="Output"
Circle(2.0) has the area 12.56
Rect(8.0, 9.0) has the area 72.0
Large: Array(Rect(8.0, 9.0))
```

## How to read these pages

jez is still being built. These pages describe the language as it has been decided, and the compiler doesn't handle all of it yet.

- **A sample followed by its output** works today. Every change to jez compiles and runs these samples and compares what they print.
- **A sample titled "Doesn't run yet"** shows decided syntax that the compiler still rejects.
- **Pages marked "Planned"** in the menu are about parts that don't work yet.

[What works today](/jez/start/status/) has the whole list.

Short samples leave out `main`. Put their code inside `fn main(): Unit = { ... }` to try them.
