---
title: Loops and ranges
description: for, repeat, while, yield and ranges.
---

## `for`

`for` goes through a range, a [collection](/jez/library/collections/) or the characters of a string. `:` means "in".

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

To choose the kind of collection, write a [comprehension](/jez/library/collections/#comprehensions), such as `Set(i * i for i : 1 to 3)`.

A loop can also go through [optionals and results](/jez/language/errors/#loops-over-optionals-and-results).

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

## `while`

```jez
mt n = 100
while (n > 1) n /= 3
print(n)
```

```text title="Output"
1
```

## What is left out

There is no three-part `for` as in C, and no `break`, `continue` or early `return`.
