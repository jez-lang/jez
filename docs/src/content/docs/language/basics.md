---
title: Basics
description: Values, variables, blocks, conditions, printing and tuples.
---

## Values and variables

`vl` defines a value, which can't be reassigned. `mt` defines a variable, which can.

```jez
vl name = "jez"
mt count = 1
count = 5
count += 1
print("$name $count")
```

```text title="Output"
jez 6
```

`+=`, `-=`, `*=`, `/=` and `%=` change a variable. There is no `count++`.

The type is worked out from the value, or you write it after a colon:

```jez
vl price: Double = 5
print(price)
```

```text title="Output"
5.0
```

`vl` protects only the name. Arrays and objects of a class are shared, and their content can change through a `vl`:

```jez
vl xs = Array(1, 2)
vl same = xs
xs[0] = 5
print(same)
```

```text title="Output"
Array(5, 2)
```

### Names in backticks

A name in backticks can be a word of the language, or have a `-` or a space in it. This helps with names that come from somewhere else, such as the fields of a file:

```jez
import jez.json.toJson

record Item(`type`: String, `unit-price`: Double)

fn main(): Unit = print(Item("tea", 2.5).toJson())
```

```text title="Output"
{"type":"tea","unit-price":2.5}
```

## Blocks and lines

Braces group code, and indentation has no meaning. The last expression in a block is its value.

```jez
vl area = {
  vl width = 3
  vl height = 4
  width * height
}
print(area)
```

```text title="Output"
12
```

You can leave the braces out around a single expression and in the body of a `case`.

A new line ends a statement, unless the line is clearly unfinished, for example because it ends in `+`. A line that starts with `.` or `else` continues the one before. `;` separates statements on one line.

## Comments

```jez
// The rest of this line is a comment.
/* This one can take
   several lines. */
print("done")
```

```text title="Output"
done
```

## Conditions

The condition is in parentheses. `if` gives a value.

```jez
vl points = 72
vl grade = if (points > 90) "great" else if (points > 50) "good" else "try again"
print(grade)
```

```text title="Output"
good
```

## Printing

`print` ends the line and `printil` doesn't. `print()` prints an empty line.

```jez
printil("a")
printil("b")
print("c")
```

```text title="Output"
abc
```

`"$name"` and `"${a + b}"` put values into a string. [Strings and characters](/docs/library/strings/) has more about them.

## Tuples

A tuple holds a few values of different types. Read it by index, or take it apart.

```jez
vl pair = (1, "one")
print(pair[0])

vl (id, name) = pair
print("$id is $name")
```

```text title="Output"
1
1 is one
```

## What comes next

[Numbers](/docs/language/numbers/) and [comparisons](/docs/language/comparisons/) can do more than in most languages, and [strings](/docs/library/strings/) have a page of their own.
