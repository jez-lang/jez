---
title: Functions
description: Defining functions, passing them around and leaving out arguments.
---

## Defining a function

A function starts with `fn`. It has a result type and an `=` before the body.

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

The type is `Unit` if there is nothing to return. Before a block, `: Unit =` can be left out:

```jez
fn greet(name: String) {
  print("Hello, $name")
}

fn main() {
  greet("Ann")
}
```

```text title="Output"
Hello, Ann
```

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

### Fields without a parameter

If an argument has to be a function with one parameter, the fields of the parameter can stand alone:

```jez
record Address(city: String)
record Person(name: String, age: Int, address: Address)

fn main() {
  vl people = List(Person("Ann", 30, Address("Oslo")), Person("Bob", 12, Address("Bergen")))
  print(people.map(name.toUpperCase))
  print(people.filter(age > 18 && address.city == "Oslo").map("$name is $age"))
  print(people.sorted(age).map(name))
}
```

```text title="Output"
List(ANN, BOB)
List(Ann is 30)
List(Bob, Ann)
```

`people.map(name.toUpperCase)` is short for `people.map(person => person.name.toUpperCase)`. It works for your own functions too. Two rules keep it clear what a name means:

- Only the fields of your own records and classes can stand alone, not their methods. For a method, write `names.map(_.size)`.
- If something outside has the same name as a field, the compiler asks you to name the parameter:

```jez
record Person(name: String, age: Int)

fn main() {
  vl people = List(Person("Ann", 30))
  vl age = 18
  print(people.filter(age > 18))
}
```

```text title="Compiler error"
test.jez:6:23: 'age' is a field of Person, but also defined outside of it. Name the parameter, as in 'x => x.age'
  print(people.filter(age > 18))
                      ^
```

In the operations of a [`Dataset`](/docs/library/datasets/#columns), the field wins instead.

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

## Arguments and errors of a program

`main` can take the arguments of the program:

```jez
fn main(args: Array[String]): Unit = print("Got ${args.size} arguments")
```

```text title="Output"
Got 0 arguments
```

With `jez run hello.jez one two`, the program gets `one` and `two`.

`main` can also return a `Result[Unit, ...]`, so that [`?`](/docs/language/errors/) works in it. For an `Err`, the program prints the `message` of the error, or the value if it has none, and ends with the status 1:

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
