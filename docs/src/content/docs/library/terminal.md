---
title: Keys in a terminal
description: Single keys as soon as somebody types them, in the package jez.terminal.
---

`input()` waits for a whole line. `Terminal.keys` gives each key at once, and doesn't show it, as menus, games and editors need it:

```jez title="Needs a terminal"
import jez.terminal.*

fn main(): Result[Unit, Error] = Terminal.keys(keys => {
  mt chosen = 0
  mt goesOn = true
  while (goesOn) {
    printil("\r${if (chosen == 0) "[tea] coffee " else "tea [coffee]"}")
    keys.next() match {
      case Some(Left)                                     => chosen = 0
      case Some(Right)                                    => chosen = 1
      case Some(Enter) | Some(Escape) | Some(Letter('q')) | None => goesOn = false
      case _                                              => ()
    }
  }
  print("")
  Ok(())
})
```

Afterwards, the terminal works as before, also if the work is cancelled, Ctrl-C ends the program, or a mistake stops it. If the input is no terminal but a file or another program, `Terminal.keys` gives an error.

`keys.next()` waits as long as it takes, and `keys.next(within = 100.milliseconds)` at most this long, so that something can move in the meantime. It gives `None` if there was no key in that time, or if the terminal is gone. Other `Future`s go on while it waits.

| Key | What it is |
| --- | --- |
| `Letter(char)` | Any character: letters, digits, spaces |
| `Control(char)` | Ctrl with a small letter, such as `Control('d')`. Ctrl-C isn't one of them, because it ends the program |
| `Alt(char)` | Alt with a letter |
| `Up`, `Down`, `Left`, `Right` | The arrows |
| `Enter`, `Tab`, `BackTab`, `Escape`, `Backspace`, `Delete`, `Insert` | The keys with these names. `BackTab` is Shift-Tab |
| `Home`, `End`, `PageUp`, `PageDown` | To the start or the end, and by pages |
| `Function(number)` | F1 to F12 |
| `Other` | Anything else |

Terminals send some keys as the same: Ctrl-I is `Tab`, and Ctrl-M is `Enter`. They also don't tell whether Shift, Alt or Ctrl is pressed together with an arrow.

## The size

`Terminal.size` is how many characters fit into a line, and how many lines there are. `Terminal.isThere` tells whether somebody can see and answer at all, so that a program shows no menu in a script:

```jez
import jez.terminal.*

fn main(): Unit = {
  vl width = Terminal.size.map(size => size.columns).getOrElse(80)
  print(width > 0)
}
```

```text title="Output"
true
```

## All functions

The API has everything about [`jez.terminal`](/docs/api/jez.terminal/).
