---
title: Functions
description: Defining functions, passing them around and leaving out arguments.
---

## Defining a function

A function starts with `fn`. It always has a result type and an `=` before the body. The type is `Unit` if there is nothing to return.

```jez
fn twice(x: Int): Int = x * 2

fn greet(name: String): Unit = {
  vl greeting = "Hello, $name"
  print(greeting)
}

fn main(): Unit = {
  greet("Ann")
  print(twice(21))
}
```

```text title="Output"
Hello, Ann
42
```

The last expression of the body is the result. There is no early `return`.

## Defaults and named arguments

```jez
fn connect(host: String, port: Int = 80, secure: Boolean = false): Unit =
  print("$host:$port, secure: $secure")

fn main(): Unit = {
  connect("example.com")
  connect("example.com", port = 8080)
  connect("example.com", secure = true, port = 443)
}
```

```text title="Output"
example.com:80, secure: false
example.com:8080, secure: false
example.com:443, secure: true
```

## Functions as values

A function type is written `Int => Int`, or `(Int, Int) => Int` for several parameters. A lambda has no written result type, and `_` is a short form for its parameter.

```jez
fn twice(f: Int => Int, x: Int): Int = f(f(x))
fn addOne(x: Int): Int = x + 1

fn main(): Unit = {
  print(twice(x => x * 3, 2))
  print(twice(_ * 3, 2))
  print(twice(addOne, 2))

  vl add = (a: Int, b: Int) => a + b
  print(add(1, 2))
}
```

```text title="Output"
18
18
4
3
```

A block after the parentheses is the last argument:

```jez
fn repeat(times: Int, action: Int => Unit): Unit =
  for (i : 0 until times) action(i)

fn main(): Unit = repeat(3) { i =>
  vl square = i * i
  print(square)
}
```

```text title="Output"
0
1
4
```

Functions can't be printed or compared with `==`. Both are errors.

### What a lambda can change

A lambda is isolated from the variables around it. It can read them, but not assign to them:

```jez
fn repeat(times: Int, action: Int => Unit): Unit =
  for (i : 0 until times) action(i)

fn main(): Unit = {
  mt sum = 0
  repeat(3) { i => sum += i }
}
```

```text title="Compiler error"
test.jez:6:20: a function value can't change 'sum', because it is defined outside it
  repeat(3) { i => sum += i }
                   ^
```

What it reads keeps the value from when the lambda was created:

```jez
mt n = 1
vl show = () => print("n is $n")
n = 2
show()
```

```text title="Output"
n is 1
```

A lambda can still print and call methods that change an object. Inside a class it can also assign the object's own `mt` fields.

## Leaving out arguments

Put a `_` in place of an argument to get a function that waits for it. Use one `_` for each missing argument.

```jez
fn add(a: Int, b: Int): Int = a + b

fn main(): Unit = {
  vl addFive = add(5, _)
  print(addFive(3))
}
```

```text title="Output"
8
```

This works for any function, so functions don't have several lists of parameters.

## Calls without a dot

Only a method marked `infix` can be called without a dot.

```jez
record Team(size: Int) {
  infix fn plus(more: Int): Team = Team(size + more)
}

fn main(): Unit = print(Team(3) plus 2)
```

```text title="Output"
Team(5)
```

## Not built yet

Functions and types can be defined inside functions. A parameter can take any number of arguments with `*`, or evaluate its argument only when it is used with `=>`.

```jez title="Doesn't run yet"
fn sum(xs: Int*): Int = {
  mt result = 0
  for (x : xs) result += x
  result
}

fn unless(condition: Boolean, body: => Unit): Unit = if (condition) () else body

fn main(): Unit = {
  fn half(x: Int): Int = x / 2
  unless(false, print(half(sum(1, 2, 3))))
}
```

`main` can take the arguments of the program, or return a [`Result`](/jez/language/errors/):

```jez title="Doesn't run yet"
fn main(args: Array[String]): Unit = print("Got ${args.size} arguments")
```
