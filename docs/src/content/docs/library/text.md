---
title: Long texts and Unicode
description: A text that changes quickly in the middle, normal forms, and what a reader sees as one character, in the package jez.text.
---

## Texts for editors

A `String` is copied when something changes in its middle. For a text of 10 MB, that takes 0.3 milliseconds for each letter. A `Rope` keeps the text in small pieces, so the same takes less than a microsecond, however long the text is:

```jez
import jez.text.Rope

fn main(): Unit = {
  vl text = Rope.from("fn main() = {\n  print(1)\n}\n")
  vl changed = text.replaced(22, 23, "1 + 1")
  print(changed.line(1))
  print(text.line(1))
  print(changed.lineCount)
}
```

```text title="Output"
  print(1 + 1)
  print(1)
4
```

A `Rope` can't be changed. Each change gives a new one, and both share all pieces that are the same. So a [`History`](/docs/library/more-collections/#undo-and-redo) of a thousand versions needs little memory, and another `Future` can read one version while somebody types.

| Method | Result |
| --- | --- |
| `insert(at, text)`, `removed(start, end)`, `replaced(start, end, text)` | The changed text. `end` is the first character that stays. |
| `rope[start:end]`, `take(n)`, `drop(n)`, `a + b` | Parts, and both together, as a `Rope` |
| `part(start, end)`, `toString` | A part or everything as a `String` |
| `line(n)`, `lineCount`, `lines` | Lines without their line breaks. The first one is 0. |
| `lineStart(n)`, `lineAt(position)` | Where a line starts, and the line that a position is in |
| `indexOf(text, from = 0)` | Where a text comes next, or `None` |
| `graphemeBefore(position)`, `graphemeAfter(position)` | Where the cursor goes with the arrow keys, as [below](#what-a-reader-sees-as-one-character) |
| `pieces` | The pieces, for example to write them to a file |

Positions count characters, as in a `String`. All of these except `lines`, `indexOf`, `pieces` and `toString` take about the same time for a short and a long text. A `String` is better for everything that is short or only grows at its end.

## What a reader sees as one character

`size` counts the characters of Unicode, but a reader can see several of them as one: a letter with marks, a flag, or a family of emojis. `graphemes` gives what the reader sees:

```jez
import jez.text.*

fn main(): Unit = {
  vl text = "Zoe\u0308 🇵🇱👩‍👩‍👧"
  print(text.size)
  print(text.graphemeCount)
  for (one : text.graphemes) print("$one ${one.size}")
}
```

```text title="Output"
12
6
Z 1
o 1
ë 2
  1
🇵🇱 2
👩‍👩‍👧 5
```

`text.graphemes.take(20).join("")` shortens a text without cutting such a character apart.

## Normal forms

Unicode can write the same text in several ways. `é` is one character, or an `e` and a mark behind it. Both look the same, but they aren't equal. `normalized` gives the form that most texts have:

```jez
import jez.text.*

fn main(): Unit = {
  vl typed = "cafe\u0301"
  print(typed == "café")
  print(typed.normalized() == "café")
  print("ﬁle ①".normalized(NormalForm.Nfkc))
}
```

```text title="Output"
false
true
file 1
```

- Use it for names and search words before you compare them or take them as keys, if they come from different systems.
- `NormalForm.Nfd` takes characters apart instead.
- `Nfkc` and `Nfkd` also turn other forms of a character into the usual one. That is good for a search, but `2²` becomes `22`, so keep the original text.

The tables are those of Unicode 16.0.
