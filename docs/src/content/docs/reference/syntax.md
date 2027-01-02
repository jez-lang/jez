---
title: Signs and words
description: All operators in their order, the words of the language, and how values are written.
---

## Operators

Those at the top bind first. In one row, they go from left to right, except for `::`.

| Operators | Meaning |
| --- | --- |
| `x.y`, `f(x)`, `xs[i]`, `x?` | Member, call, index, [passing an error on](/docs/language/errors/#results) |
| `-x`, `!x`, `~x` | Minus sign, not, all bits turned around |
| `*`, `/`, `%` | Multiply, divide, remainder |
| `+`, `-` | Add, also two strings or collections, and subtract |
| `::` | Puts an element [in front of a list](/docs/library/collections/#lists) |
| `<`, `<=`, `>`, `>=`, `<<`, `>>`, `>>>`, [`between`](/docs/language/comparisons/#between), [`in`](/docs/language/comparisons/#in) | Comparisons, and shifts of bits |
| `==`, `!=` | Equal or not |
| `&`, `&&` | And, for bits and for conditions |
| `^` | Either or, for bits |
| `\|`, `\|\|` | Or, for bits and for conditions |
| `a -> b`, `1 to 3`, `0 until n`, `by 2`, names of `infix` functions, `under` | Pairs, [ranges](/docs/language/loops/#ranges), [calls without a dot](/docs/language/more-functions/#calls-without-a-dot) |

`=`, `+=`, `-=`, `*=`, `/=` and `%=` change a variable, a field or an element, and have no value.

```jez
vl n = 5
print(1 + 2 * 3 == 7 && !(n in 1 to 3))
print((n & 1) == 1)
print(0 until n - 2)
```

```text title="Output"
true
true
Range(0, 1, 2)
```

`&`, `|` and `^` come after `==`, as in C, so `(n & 1) == 1` needs its parentheses.

A [type can define](/docs/language/records/#methods-and-operators) `+`, `-`, `*`, `/`, `%`, `==`, `[]`, `[]=` and the bit operators for itself, but no new signs. For types with an order, the trait `Ordered` gives `<` and the others.

## Other signs

| Written | Meaning |
| --- | --- |
| `String+` | A `String` that [can be missing](/docs/language/errors/#missing-values) |
| `Int => Int`, `x => x + 1` | The type of a function, and a function |
| `people.map(name)` | [A field without its parameter](/docs/language/functions/#fields-without-a-parameter), short for `people.map(p => p.name)` |
| `fn f() { … }` | Short for `fn f(): Unit = { … }` |
| `for (x : xs while x < 3)` | Ends the loop with the [first element that doesn't fit](/docs/language/loops/#ending-a-loop-early) |
| `for (x : xs) { … } else { … }` | `else` runs [if there was no round](/docs/language/loops/#when-there-was-no-round) |
| `=> Unit` as the type of a parameter | It is [evaluated when it is used](/docs/language/more-functions/#arguments-that-may-not-be-needed) |
| `Int*`, `xs*` | [Any number](/docs/language/functions/#any-number-of-arguments) of arguments, and all elements as arguments |
| `_` | A value that nobody needs, the parameter of a [short lambda](/docs/language/functions/#functions-as-values), or [an argument that comes later](/docs/language/functions/#leaving-out-arguments) |
| `[T: Ordered]` | A [type parameter](/docs/language/generics/) with a requirement |
| `xs[1:3]`, `xs[::-1]` | A [slice](/docs/library/collection-methods/#indexes-and-slices) |
| `case 1 \| 2`, `case x @ Point(_, 0)` | One of several patterns, and a name for the whole value |
| `"$name"`, `"${a + b}"` | Values [in a string](/docs/library/strings/#values-in-strings) |
| `@name("…")` | An [annotation](/docs/reference/annotations/) |
| `` `type` `` | A word of the language [as a name](/docs/language/basics/#names-in-backticks) |
| `// …`, `/* … */` | Comments |

## Words

These can only be names in backticks:

| Words | For |
| --- | --- |
| `vl`, `mt`, `fn`, `type` | Values, variables, functions, [names for types](/docs/language/generics/#type-aliases) |
| `record`, `enum`, `class`, `trait`, `object`, `extension`, `extends` | Types |
| `private`, `override`, `infix`, `weak` | What stands before a definition |
| `if`, `else`, `match`, `case`, `for`, `yield`, `while`, `repeat` | Conditions and loops |
| `import` | [Other files and packages](/docs/language/files-and-packages/) |
| `this`, `super`, `true`, `false` | Values |

`in`, `out`, `between`, `and`, `as`, `under`, `using`, `unit`, `any`, `all`, `none`, `inject`, `given`, `when` and `then` only mean something in their places. Elsewhere, they are names like all others.

## Written values

| Written | Type |
| --- | --- |
| `42`, `1_000_000`, `0xFF` | `Int`, or the type that is needed |
| `5L`, `1.5`, `1e9`, `1.5f` | `Long`, `Double`, `Double`, `Float` |
| `10s`, `1.5h`, `2 weeks`, `20km/h` | [Time](/docs/library/time/#units-behind-a-number) and [units](/docs/library/units/) |
| `true`, `false` | `Bool` |
| `'a'`, `'\n'`, `'\u0041'` | `Char` |
| `"text"`, `"""…"""` | `String`, also in [several lines](/docs/library/strings/#several-lines) |
| `(1, "one")` | A [tuple](/docs/language/basics/#tuples) |
| `()` | The only value of `Unit` |
| `List(1, 2)`, `Map("a" -> 1)`, `Set(x * 2 for x : xs)` | [Collections](/docs/library/collections/) |
| `Some(1)`, `None`, `Ok(1)`, `Err("no")` | [Optionals and results](/docs/language/errors/) |
