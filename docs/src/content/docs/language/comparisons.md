---
title: Comparisons
description: Chains such as 0 < x < 10, any and all, between and in.
---

`==`, `!=`, `<`, `<=`, `>` and `>=` work as in other languages. `==` compares the content of records, enums and collections, and whether two objects of a [class](/docs/language/classes/) are the same one. Some questions that need `&&`, `||` or a loop elsewhere are a single comparison in jez:

```jez
vl age = 30
vl limits = List(10, 20, 40)

print(18 <= age < 65)
print(age between 18 and 65)
print(age > any(limits))
print(age in limits)
```

```text title="Output"
true
true
true
false
```

## Several comparisons

Comparisons can follow each other, as in mathematics:

```jez
vl age = 23
vl other = 23
print(0 < age < 18)
print(18 <= age < 65)
print(age == other == 23)
```

```text title="Output"
false
true
true
```

`a < b < c` means `a < b && b < c`, but calculates `b` only once, and `c` only if `a < b`. It is just as fast. `==` and `!=` work the same way among themselves. Write parentheses to compare the result of a comparison, as in `(a == b) == isExpected`.

[`x in xs`](#in) tells whether a collection contains a value.

## Between

`x between a and b` tests a number against two bounds, which are included. A `-` behind a bound leaves it out. A `+` in front says that it is included, which is the same as no mark. Values of a type that extends `Ordered`, such as a `Duration`, work too.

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

## Comparing with several values

`any`, `all` and `none` compare with all values of a collection at once:

```jez
vl age = 25
vl limits = List(10, 20, 30)
print(age > any(limits))
print(age < all(40, 50, 60))
print(age == none(limits))
print(age > atLeast(2, limits))
```

```text title="Output"
true
true
true
true
```

| Comparison | True if it holds for |
| --- | --- |
| `age > any(limits)` | at least one value |
| `age > all(limits)` | every value, also if there are none |
| `age > none(limits)` | no value |
| `age > atLeast(2, limits)` | 2 values or more |
| `age > atMost(2, limits)` | 2 values or fewer |
| `age > exactly(2, limits)` | 2 values, no more and no fewer |

- They work with `==`, `!=`, `<`, `<=`, `>` and `>=`, on one of the sides. Alone they have no value.
- All comparisons of a chain are for the same value: `0 < any(xs) < 9` needs one that is between both.
- Everything is evaluated once, and it stops as soon as the answer is clear, like `exists` and `forall`.
- `!= any(...)` would be true nearly always, so it isn't allowed. Write `== none(...)`.

A function of your own with one of these names counts first.

## `in`

`x in xs` tells whether a collection contains a value. `x.in(xs)` and `xs.contains(x)` do the same.

```jez
vl names = Set("Ann", "Bob")
print("Ann" in names)
print(3.in(Vector(1, 2)))
print("b" in Map("a" -> 1))
print("ell" in "hello")
print(7 in 1 to 10)
```

```text title="Output"
true
false
false
true
true
```

For a map, it looks at the keys. In a string, it looks for a string or a character. It binds like `<`, so `a + 1 in xs && b` needs no parentheses, but `!(x in xs)` does.

A test against a range compares with its bounds, and one against a few written values, as in `x in List(1, 2, 3)`, compares with each of them. Neither makes a collection.

A type can have its own `in`, as [`DateTime`](/docs/library/time/) does. Then `x.in(y)` calls that one.
