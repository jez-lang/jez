---
title: Regular expressions
description: Finding, checking, replacing and splitting texts by a pattern, in the package jez.regex.
---

A `Regex` describes how a text can look. Write patterns in quotes of three, where a `\` needs no second one:

```jez
import jez.regex.*

fn main(): Unit = {
  vl date = Regex("""(\d{4})-(\d\d)-(\d\d)""")
  vl text = "From 2027-01-04 to 2027-02-11"
  print(date.isIn(text))
  print(date.findAll(text))
  for (found : date.find(text)) print("${found[1]} at ${found.start}")
  print(date.replace(text, "then"))
}
```

```text title="Output"
true
Vector(2027-01-04, 2027-02-11)
Some(2027) at 5
From then to then
```

| Function | Result |
| --- | --- |
| `matches(text)` | Whether the whole text fits |
| `isIn(text)` | Whether some part of it fits |
| `find(text)`, `matchWhole(text)` | The first part that fits, or the whole text, as a `Match+` |
| `findAll(text)` | All parts that fit, one after the other |
| `replace(text, "new")`, `replaceBy(text, f)` | The text with something else there. `f` gets each `Match`. |
| `split(text)` | The parts between those that fit |

For a fixed text, `contains`, `replace` and `split` of a [String](/docs/library/strings/#methods) are simpler and faster.

## Groups

A `Match` has the `text` that was found, its `start` and its `end`. `found[1]` is what the first pair of parentheses has found, or `None` if it took no part. `(?<name>...)` gives a group a name, and `(?:...)` is none.

```jez
import jez.regex.*

fn main(): Unit = {
  vl setting = Regex("""(?<key>\w+)\s*=\s*(?<value>.*)""")
  for (found : setting.matchWhole("size = 12")) print("${found.named("key")} ${found.named("value")}")
  print(Regex("""\d+""").replaceBy("2 of 10", found => "<${found.text}>"))
  print(Regex("""\s*[,;]\s*""").split("a , b;c"))
}
```

```text title="Output"
Some(size) Some(12)
<2> of <10>
Vector(a, b, c)
```

## Patterns

They are those of JavaScript with the flag `u`:

| Pattern | Fits |
| --- | --- |
| `.` | Any character but a line break |
| `[a-z_]`, `[^a-z]` | One of these, or none of these |
| `\d`, `\w`, `\s` | A digit, a letter of ASCII or digit or `_`, a space. `\D`, `\W` and `\S` are the opposites. |
| `\p{L}`, `\p{Lu}` | A letter or a capital letter of any language, and the other categories of Unicode |
| `a*`, `a+`, `a?`, `a{2,4}` | Any number, at least one, at most one, 2 to 4. They take as much as they can, and with a `?` behind, as little. |
| `a\|b` | One or the other |
| `^`, `$`, `\b` | The start, the end, and the edge of a word |

`Regex(pattern, ignoreCase = true)` doesn't tell capital letters from small ones. With `eachLine = true`, `^` and `$` also fit at each line. `Regex.escaped(text)` makes a pattern for exactly this text.

The time for a search only grows with the length of the text, whatever the pattern is, so nobody can stop a server with a text that takes forever. That is why there is no looking ahead with `(?=...)` and no `\1`.

A pattern with a mistake stops the program. For one that comes from outside, use `Regex.parse`:

```jez
import jez.regex.*

fn main(): Unit = print(Regex.parse("(a"))
```

```text title="Output"
Err(RegexError(a '(' has no ')'))
```
