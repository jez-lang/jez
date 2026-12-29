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
fn connect(host: String, port: Int = 80, secure: Bool = false): Unit =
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
fn rounds(times: Int, action: Int => Unit): Unit =
  for (i : 0 until times) action(i)

fn main(): Unit = rounds(3) { i =>
  vl square = i * i
  print(square)
}
```

```text title="Output"
0
1
4
```

It is for the last parameter that needs a value, so names and defaults can stand before it:

```jez
fn report(title: String, line: String = "-", work: => Int): Unit = {
  print("$line $title")
  print(work)
}

fn main(): Unit = {
  report("sum") { 1 + 2 }
  report(line = "*", title = "product") { 3 * 4 }
}
```

```text title="Output"
- sum
3
* product
12
```

Functions can't be printed or compared with `==`. Both are errors.

### Taking parameters apart

A parameter can be a pattern that fits every value, such as a tuple or a record:

```jez
record Point(x: Int, y: Int)

fn main(): Unit = {
  vl points = List(Point(1, 2), Point(3, 4))
  print(points.map((Point(x, y)) => x * y))

  vl nested = List(((1, 2), 3), ((4, 5), 6))
  print(nested.map(((a, b), c) => a + b + c))
}
```

```text title="Output"
List(2, 12)
List(6, 15)
```

For the elements of one tuple, the inner parentheses aren't needed: `ages.map((name, age) => …)`.

### What a lambda can change

A lambda is isolated from the variables around it. It can read them, but not assign to them:

```jez
fn rounds(times: Int, action: Int => Unit): Unit =
  for (i : 0 until times) action(i)

fn main(): Unit = {
  mt sum = 0
  rounds(3) { i => sum += i }
}
```

```text title="Compiler error"
test.jez:6:20: a function can't change 'sum', because it is defined outside it
  rounds(3) { i => sum += i }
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

## There and back

Some changes are easier in another form of a value: a text of JSON as a `Json`, a number as its logarithm, a list from its end. `value under function { … }` applies the function, then the block, and then goes back with the inverse of the function:

```jez
import jez.json.*
import jez.math.*

fn main(): Result[Unit, JsonError] = {
  print("{\"tea\": 1}" under Json.parse { json => json.tea = 2 }?)
  print(List(1, 2, 3, 4) under reversed { all => all.drop(1) })
  print(100.0 under log10 { x => x + 1 })
  Ok(())
}
```

```text title="Output"
{"tea":2}
List(1, 2, 3)
1000.0
```

- The block gives the changed value. A block that only assigns to its parameter can leave that out, as the first one does.
- After `under` comes a function with one value, or a method of the value, by its name alone. More arguments follow in parentheses, as in `user under toJson(pretty = true) { … }`.
- If the function, the block or the inverse gives a `Result`, `under` gives one too. `?` directly behind the block passes its error on.
- To go on with the result, put parentheses around all of it: `(names under reversed { … }).size`.

`@inverse` says which function undoes another one. It stands before one of the two, and holds for both:

```jez
@inverse(toCelsius)
fn toFahrenheit(c: Double): Double = c * 1.8 + 32
fn toCelsius(f: Double): Double = (f - 32) / 1.8

@inverse(unscaled)
fn scaled(x: Double, by: Double): Double = x * by
fn unscaled(x: Double, by: Double): Double = x / by

fn main(): Unit = {
  print(20 under toFahrenheit { f => f + 9 })
  print(68.0 under toCelsius { c => c + 5 })
  print(1.0 under scaled(4) { x => x + 2 })
  print(20 under (_ * 2, _ / 2) { x => x + 1 })
}
```

```text title="Output"
25.0
77.0
1.5
20
```

- It also works for methods. The name can be that of a method of the result, such as `@inverse(toFlat)` before `fn toPolar: Polar`, or that of a function in a type, such as `@inverse(Point.parse)`.
- An argument for a parameter that both functions have, such as `by`, goes to both.
- For functions without `@inverse`, both stand in parentheses, as in the last line.
- The compiler checks that the types fit. Whether the functions undo each other is up to you, and a test can show it. With `Double`, the last digits can change on the way.

In the library, these have an inverse: `Json.parse`, `Json.read` and `toJson`, also with bytes, `toHex` and `toBase64` of `Bytes`, `reversed`, `exp` and `log`, `exp2` and `log2`, `exp10` and `log10`, `expm1` and `log1p`, `toRadians` and `toDegrees`.

## Functions inside functions

A function can be defined inside another one. It sees the parameters and values around it:

```jez
fn repeated[T](value: T, times: Int): List[T] = {
  fn go(left: Int, found: List[T]): List[T] =
    if (left == 0) found else go(left - 1, value :: found)
  go(times, Nil)
}

fn main(): Unit = {
  fn half(x: Int): Int = x / 2
  print(half(9))
  print(repeated("a", 3))
}
```

```text title="Output"
4
List(a, a, a)
```

It can be used from its definition on. Functions that directly follow each other can call each other. Like a lambda, such a function can read a changeable variable from outside, but not assign to it. It reads the value that the variable has when it is called.

## Any number of arguments

The last parameter can take any number of arguments with `*`. Inside the function, it is a `Vector`. A `*` after an argument passes each element of a collection:

```jez
fn sum(xs: Int*): Int = {
  mt result = 0
  for (x : xs) result += x
  result
}

fn main(): Unit = {
  vl more = List(4, 5)
  print(sum())
  print(sum(1, 2, 3))
  print(sum(1, more*, 6))
}
```

```text title="Output"
0
6
16
```

The last field of a record can have a `*` too. `*` after an argument also works in `List(...)` and the other collections, as in `List(more*, 6)`.

## Arguments that may not be needed

An argument for a parameter with `=>` is evaluated only when the function uses it, and again each time:

```jez
fn unless(condition: Bool, body: => Unit): Unit = if (condition) () else body

fn main(): Unit = {
  unless(true, print("never"))
  unless(false) {
    print("printed")
  }
}
```

```text title="Output"
printed
```

Such an argument is like a lambda, so it can't assign to variables outside it.

## Arguments and errors of a program

`main` can take the arguments of the program:

```jez
fn main(args: Array[String]): Unit = print("Got ${args.size} arguments")
```

```text title="Output"
Got 0 arguments
```

With `jez run hello.jez one two`, the program gets `one` and `two`.

`main` can also return a `Result[Unit, ...]`, so that [`?`](/jez/language/errors/) works in it. For an `Err`, the program prints the `message` of the error, or the value if it has none, and ends with the status 1:

```jez
fn parse(text: String): Result[Int, String] = text.toInt match {
  case Some(number) => Ok(number)
  case None         => Err("'$text' is not a number")
}

fn main(): Result[Unit, String] = {
  print(parse("12")?)
  print(parse("12x")?)
  Ok(())
}
```

```text title="The program stops"
12
'12x' is not a number
```

## Types in functions

A record, an enum, a class, a trait or a type alias that only one function needs can stand inside it:

```jez
fn longest(words: List[String]): String = {
  record Found(word: String, length: Int)

  words.map(w => Found(w, w.size)).sorted(_.length).last.word
}

fn main(): Unit = print(longest(List("tea", "coffee", "milk")))
```

```text title="Output"
coffee
```

Such a type can't use the values and type parameters of the function. Give it a field for what it needs.
