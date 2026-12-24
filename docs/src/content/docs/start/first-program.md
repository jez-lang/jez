---
title: Your first program
description: Build the compiler, then compile and run a jez program.
---

## What you need

There is no ready-made download yet, so you run the compiler from its source code. You need:

- JDK 17 or newer
- [sbt](https://www.scala-sbt.org/)
- `clang` on your `PATH`

```sh
git clone https://github.com/miloszszymczak/jez
cd jez
```

## Write and run it

Save this as `fib.jez`:

```jez title="fib.jez"
fn fib(n: Int): Int = if (n < 2) n else fib(n - 1) + fib(n - 2)

fn main(): Unit = print("fib(30) is ${fib(30)}")
```

```text title="Output"
fib(30) is 832040
```

A program starts at `main`. Run it with:

```sh
sbt "run run fib.jez"
```

:::note
The first `run` belongs to sbt and the second one to jez. Later there will be a `jez` command, so that this becomes `jez run fib.jez`.
:::

## Commands

| Command | What it does |
| --- | --- |
| `sbt "run run fib.jez"` | Compiles the program and runs it. What follows the file are [its arguments](/jez/language/functions/#arguments-and-errors-of-a-program). |
| `sbt "run build fib.jez"` | Writes the executable `fib` to the current folder |
| `sbt "run tree fib.jez"` | Prints the syntax tree |

## Development and release builds

`run` and `build` make a development build. Add `--release` for a release build:

```sh
sbt "run build --release fib.jez"
```

They differ in what happens to whole numbers:

| | Development | Release |
| --- | --- | --- |
| A result is too big for its type | The program stops | The number wraps around |
| `toInt` or `toLong` doesn't fit | The program stops | Gives the same result as Scala |

Dividing a whole number by zero, or using an index that doesn't exist, stops the program in both.

## When something is wrong

The compiler shows the place of an error:

```jez
fn main(): Unit = {
  vl count = 1
  count = 2
}
```

```text title="Compiler error"
test.jez:3:3: 'count' can't be changed. Only an 'mt' can
  count = 2
  ^
```
