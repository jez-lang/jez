---
title: Strings and characters
description: Building, reading and comparing text.
---

## Values in strings

`$name` and `${...}` work in every string. Write `\$` for a dollar sign.

```jez
vl name = "Ann"
vl price = 5
print("Hi $name, two cost \$${price * 2}")
```

```text title="Output"
Hi Ann, two cost $10
```

Special characters are written as in Scala: `\n`, `\t`, `\"`, `\\` and `\u0041`.

## Several lines

Strings in `"""` can take several lines. They drop the indentation that all lines share, and the first and last line breaks. A backslash in them is an ordinary character, except in `\$`.

```jez
vl poem = """
  Roses are red,
    C:\new is a folder.
  """
print(poem)
```

```text title="Output"
Roses are red,
  C:\new is a folder.
```

## Joining

`+` joins a string only with another string. For anything else, use `"$n"` or `n.toString`.

```jez
mt text = "one"
text += ", two"
text += ", " + 3.toString
print(text)
```

```text title="Output"
one, two, 3
```

Adding to the end of a string is fast, so long strings need no special builder.

## Characters

A string is stored as UTF-8. `size` counts whole characters, and `s[i]` is always a whole character, of the type `Char`. This is instant if the text is plain ASCII, and slower otherwise.

```jez
vl word = "żółw"
print(word.size)
print(word[1])
print(word[0] == 'ż')
print('a'.toInt)
```

```text title="Output"
4
ó
true
97
```

There is no arithmetic on characters, such as `c + 1`.

## Comparing

`==` compares the text. `<`, `<=`, `>` and `>=` follow the order of the characters' Unicode numbers.

```jez
print("jez" == "je" + "z")
print("abc" < "abd")
```

```text title="Output"
true
true
```

## Planned methods

These are decided, but don't run yet.

**On strings:** `toUpperCase`, `toLowerCase`, `trim`, `split`, `contains`, `startsWith`, `endsWith`, `indexOf`, `replace`, `take`, `drop`, `isEmpty`, `nonEmpty`, `toInt`, `toLong` and `toDouble`.

- `split(",")` gives a `Vector`.
- `"42".toInt` gives an `Int+`, because the text may not be a number.
- `[]` also takes slices as in Python, which give a part of the string.

**On characters:** `isDigit`, `isLetter`, `isWhitespace`, `toUpper` and `toLower`. `65.toChar` turns a number into a character.

```jez title="Doesn't run yet"
for (part : "a, b, c".split(",")) print(part.trim.toUpperCase)
```

## Input

`input` shows a question and reads a line. It gives a `String+`, which is `None` when the input has ended.

```jez title="Doesn't run yet"
input("Name? ") match {
  case Some(name) => print("Hi $name")
  case None       => print("Bye")
}
```
