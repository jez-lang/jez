---
title: Loops and ranges
description: for, repeat, while, yield, comprehensions and ranges.
---

## `for`

`for` goes through a range, a [collection](/docs/library/collections/) or the characters of a string. `:` means "in".

```jez
for (i : 1 to 3) printil("$i ")
for (name : Array("Ann", "Bob")) printil("$name ")
for (c : "żółw") printil("$c ")
print()
```

```text title="Output"
1 2 3 Ann Bob ż ó ł w 
```

You can't write a type for the loop variable.

It takes several sources, separated by commas, and conditions:

```jez
for (x : 1 to 3, y : 1 to 3 if x < y) print("$x $y")
```

```text title="Output"
1 2
1 3
2 3
```

A pattern can take the elements apart:

```jez
record Point(x: Int, y: Int)

fn main(): Unit = for (Point(x, y) : Array(Point(1, 2), Point(3, 4))) print(x * y)
```

```text title="Output"
2
12
```

### Ending a loop early

`while` after the values ends the loop with the first element that doesn't fit. `if` only leaves elements out.

```jez
vl xs = Vector(2, 4, 7, 8)
for (x : xs while x % 2 == 0) printil("$x ")
print()
for (x : xs if x % 2 == 0) printil("$x ")
print()
```

```text title="Output"
2 4 
2 4 8 
```

The condition can also look at a variable from outside that the body changes. Put it in front of the loop, because the names inside the body are new in each round:

```jez
vl prices = Vector(30, 50, 40, 10)
mt spent = 0
for (price : prices while spent + price <= 100) spent += price
print(spent)
```

```text title="Output"
80
```

- The loop takes no more elements after that, so it also ends for an endless `Lazy` and reads no further in a stream.
- Several conditions are checked from left to right: in `x : xs if a while b`, an element that `a` leaves out can't end the loop.
- With several sources, `while` ends the loop over the one in front of it. In `x : xs, y : ys while y < x`, the next `x` still follows.
- It also works with `yield` and in comprehensions, but not for optionals and results, which have at most one round.
- `for (x : xs) while (…) …`, with the `while` behind the parentheses, is a loop inside the loop.

### When there was no round

`else` after the body runs if the body never did: because there are no elements, or because the conditions let none through.

```jez
fn show(names: Vector[String]): Unit =
  for (name : names if !name.isEmpty) print("Hello, $name")
  else print("Nobody is here")

fn main(): Unit = {
  show(Vector("Ann", "Bob"))
  show(Vector(""))
}
```

```text title="Output"
Hello, Ann
Hello, Bob
Nobody is here
```

In Python, `else` after a loop means something else, that no `break` ended it. After `if (a) for (…) b else c` without braces, the `else` belongs to the `if`. A loop with `yield` has no `else`.

### Two values at once

`enumerate` gives each element with its index. `zip` goes through two collections together and ends with the shorter one. Pairs need no parentheses in front of the `:`.

```jez
vl names = Vector("Ann", "Bob", "Eve")
vl ages = Vector(31, 45)

for (i, name : names.enumerate()) print("$i $name")
for (i, name : names.enumerate(start = 1)) print("$i. $name")
for (name, age : names.zip(ages)) print("$name is $age")
for (i, (name, age) : names.zip(ages).enumerate()) print("$i $name $age")
```

```text title="Output"
0 Ann
1 Bob
2 Eve
1. Ann
2. Bob
3. Eve
Ann is 31
Bob is 45
0 Ann 31
1 Bob 45
```

Such a loop makes no collection of pairs, so it is as fast as one with an index that you write yourself. This also works with `yield`, and `enumerate` works on strings. Like any `for`, it goes through the collection itself. So if the body changes an array, the loop sees the new elements.

## `yield`

`yield` builds a new collection of the same kind as the one that the loop goes through.

```jez
vl xs = Array(1, 2, 3, 4)
print(for (x : xs if x > 2) yield x * 10)
```

```text title="Output"
Array(30, 40)
```

For a range, it gives a `Vector`:

```jez
vl squares = for (i : 1 to 3) yield i * i
print(squares)
```

```text title="Output"
Vector(1, 4, 9)
```

To choose the kind of collection, write a [comprehension](#comprehensions), such as `Set(i * i for i : 1 to 3)`.

A loop can also go through [optionals and results](/docs/language/errors/#loops-over-optionals-and-results).

## Comprehensions

Write a calculation and a `for` in the parentheses to fill a new collection:

```jez
record User(name: String, age: Int)

fn main(): Unit = {
  vl users = Vector(User("Ann", 31), User("Bob", 7))
  print(List(u.name for u : users))
  print(Set(i % 3 for i : 0 to 10))
  print(Map(u.name -> u.age for u : users if u.age >= 18))
  print(Vector(x * y for x : 1 to 3, y : 1 to 2))
}
```

```text title="Output"
List(Ann, Bob)
Set(0, 1, 2)
Map(Ann -> 31)
Vector(1, 2, 2, 4, 3, 6)
```

After `for` stands the same as in the parentheses of a [`for` loop](/docs/language/loops/): patterns, conditions and several sources, with a comma or another `for` between them. Unlike `yield`, which keeps the kind of collection, this makes the one that you name.

It works for `List`, `Vector`, `Map`, `Set`, `Array`, `SortedMap`, `SortedSet`, `Dataset`, `Bytes` and the changeable collections, and for every function with a [`*` parameter](/docs/language/functions/). It is as fast as a loop with `yield`.

## `repeat`

`repeat` runs something a number of times. The number is an `Int`, and is calculated once. With 0 or less, nothing happens.

```jez
mt sum = 1
repeat(3) sum *= 2
print(sum)

repeat(2) {
  printil("tick ")
  print("tock")
}
```

```text title="Output"
8
tick tock
tick tock
```

It is as fast as `for (i : 0 until n)`. Use that one if you need the number of the round.

`repeat` is a reserved word. After a dot, as in `Lazy.repeat`, it is still a normal name.

## `while`

```jez
mt n = 100
while (n > 1) n /= 3
print(n)
```

```text title="Output"
1
```

## Ranges

`to` includes the end and `until` doesn't. `by` sets the step.

```jez
for (i : 0 to 3) printil("$i ")
print()
for (i : 0 until 3) printil("$i ")
print()
for (i : 10 to 0 by -5) printil("$i ")
print()
```

```text title="Output"
0 1 2 3 
0 1 2 
10 5 0 
```

A range can be stored:

```jez
vl days = 1 to 7
mt sum = 0
for (day : days) sum += day
print(sum)
```

```text title="Output"
28
```

The numbers can also be of the type `Long`, as in `1L to 5000000000L`. With a name, that is a `LongRange`.

A range can contain more than 2,147,483,647 elements. Then `size` stops the program because the count doesn't fit in an `Int`. You can still go through the range with `for` or read a few elements with `lazy.take`.

`print` shows the numbers of a range, and `==` compares them:

```jez
print(1 to 3)
print((1 to 3) == (1 until 4))
```

```text title="Output"
Range(1, 2, 3)
true
```

## What is left out

There is no three-part `for` as in C, and no `break`, `continue` or early `return`. [`while` in a `for`](#ending-a-loop-early) ends it early, and an `if` around the rest of the body skips it.
