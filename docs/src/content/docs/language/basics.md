---
title: Basics
description: Values, variables, blocks, numbers and conditions in jez.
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

## Numbers

The number types are the same as in Scala. `Int` has 32 bits and `Long` has 64. `Float` and `Double` are for decimals. For amounts of money and other exact numbers, there is [`Decimal`](/jez/library/decimal/). `Byte` and `Short` have 8 and 16 bits, and are described [below](#small-numbers).

| Written | Type |
| --- | --- |
| `42`, `1_000`, `0xFF` | `Int` |
| `5L` | `Long` |
| `1.5`, `1e9` | `Double` |
| `1.5f` | `Float` |

Written numbers adapt to the type that is needed, and so does a calculation made only of written numbers. A variable needs a conversion:

```jez
vl half: Double = 1 / 2
vl count = 3
print(half)
print(count.toDouble / 2)
print(count / 2)
```

```text title="Output"
0.5
1.5
1
```

The conversions are `toInt`, `toLong`, `toFloat`, `toDouble`, `toByte` and `toShort`.

A whole number that gets too big stops the program in a development build and wraps around in a release build. Dividing a whole number by zero always stops it:

```jez
fn share(sweets: Int, children: Int): Int = sweets / children

fn main(): Unit = print(share(10, 0))
```

```text title="The program stops"
test.jez:1:45: division by zero
```

Decimals print as in Scala:

```jez
print(2.0)
print(1e10)
```

```text title="Output"
2.0
1.0E10
```

### Small numbers

A `Byte` goes from -128 to 127 and a `Short` from -32,768 to 32,767. They save memory in arrays, collections and records. Calculations with them give an `Int`, as in Scala:

```jez
vl level: Byte = 100
vl sum = level + level
print(sum)
print((sum / 2).toByte)
```

```text title="Output"
200
100
```

Like a calculation, a conversion to `Byte` or `Short` that doesn't fit stops a development build. In a release build, it keeps the lowest bits.

Data from outside often counts bytes from 0 to 255. `toUnsigned` gives such a number, and `lowByte` turns it back into a `Byte`. A written `0xFF` fits as well:

```jez
vl last: Byte = 0xFF
print(last)
print(last.toUnsigned)
print(255.lowByte == last)
```

```text title="Output"
-1
255
true
```

`sum` and `avg` don't work on them, because the result would hardly ever fit. Use `map(_.toInt)` first. For many bytes, see [`Bytes`](/jez/library/strings/#bytes).

## Operators

Operators and their order are the same as in Scala, so `0 until n + 1` means `0 until (n + 1)`. The bit operators `&`, `|`, `^`, `~`, `<<`, `>>` and `>>>` work only on whole numbers.

### Between

`x between a and b` tests a number against two bounds, which are included. A `-` behind a bound leaves it out. A `+` in front says that it is included, which is the same as no mark.

```jez
vl low = 20
vl age = 23
print(age between 20 and 23)
print(age between low and 23-)
print(age between low- and +age)
```

```text title="Output"
true
false
true
```

## Printing

`print` ends the line and `printch` doesn't. `print()` prints an empty line.

```jez
printch("a")
printch("b")
print("c")
```

```text title="Output"
abc
```

`"$name"` and `"${a + b}"` put values into a string. [Strings and characters](/jez/library/strings/) has more about them.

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
