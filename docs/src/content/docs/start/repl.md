---
title: The REPL
description: Run jez code line by line with jez repl, and keep what each line defines.
---

`jez repl` runs what you type at once, and keeps it for the next lines. To try it without installing jez, there is a [REPL in the browser](/docs/browser-repl/).

```text title="jez repl"
1> vl prices = Map("tea" -> 3, "cake" -> 5)
prices: Map[String, Int] = Map(tea -> 3, cake -> 5)
2> prices["tea"] + prices["cake"]
it: Int = 8
3> fn discount(total: Int): Int = {
 |   total - total / 10
 | }
defined discount
4> discount(it * 10)
it: Int = 72
5> record Order(name: String, count: Int)
defined Order
6> vl orders = MtVector(Order("tea", 2))
orders: MtVector[Order] = MtVector(Order(tea, 2))
7> orders.add(Order("cake", 1))
8> orders.map(one => prices[one.name] * one.count).sum
it: Int = 11
```

An entry is an expression, a `vl` or `mt`, a definition or an import, or several of them. `it` is the last result. An entry that isn't complete goes on in the next line, and an empty line ends it.

An entry that starts with a dot goes on with the last value, whether it is `it` or a variable:

```text title="jez repl"
1> vl names = Vector("Cat", "Ann", "Bob")
names: Vector[String] = Vector(Cat, Ann, Bob)
2> .sorted
it: Vector[String] = Vector(Ann, Bob, Cat)
3> .map(name => name.size).sum
it: Int = 9
```

Nothing runs twice. Each entry is compiled to a small program for your computer, and the next one takes over its values. So a file is only written once, and `orders` above is still the same object. An entry takes about a quarter of a second.

## Commands

| Command | What it does |
| --- | --- |
| `:type 1 + 2` | Prints the type of an expression, without running it |
| `:names` | Prints what the entries have defined |
| `:reset` | Forgets all of it |
| `:help` | Prints the commands |
| `:quit`, or Ctrl-D | Ends the REPL |

The tab key completes the name before the cursor: a variable, a function, a type, a field or method after a dot, or a package in an import. If several names fit, it prints them.

The arrow keys go through the line and through earlier ones, also those of earlier runs. Ctrl-R searches in them: type a part of a line, and Ctrl-R again finds the next older one. Enter runs the line, an arrow key lets you change it, and Ctrl-C goes back to what was there before.

The last 1,000 lines are in `~/.local/state/jez/history`, and on macOS and Linux only you can read that file. A line that starts with a space isn't kept there, which is useful for passwords. The variable `JEZ_HISTORY` chooses another file, and with `JEZ_HISTORY=off` there is none.

With the variable `NO_COLOR`, there are no colors.

Ctrl-C ends an entry that runs for too long, and the REPL goes on.

## Change something

A new definition replaces the one with the same name, and functions that use it call the new one. If one of them no longer fits, the REPL says so and keeps the old definition. Then both have to change in the same entry.

Variables keep their values. Only if their type is another one now, they are gone:

```text title="jez repl"
1> record User(name: String)
defined User
2> vl ann = User("Ann"); vl name = ann.name
ann: User = User(Ann)
name: String = Ann
3> record User(name: String, age: Int)
defined User
4> name
it: String = Ann
ann is gone, because its type has changed
```

An entry that stops the program changes nothing, also not the data that it had changed before that.

## Use a project

In the folder of a [project](/docs/start/projects/), entries can use its code and its packages. The code of the folder `src` needs no import, and the rest does:

```text
1> import tools.cleaned
2> cleaned(" tea ")
it: String = tea
```

Outside of a project, they can import from the folders below the current one.

With input from a file, as in `jez repl < entries.txt`, there are only the results. The status is 1 if an entry had a mistake.

## What can't stay

- A running `Future`, a `Channel`, a server, an open file and everything else that ends with its program. The REPL says so for a variable with one. Use it inside of a single entry, with `{ … }` around several lines.
- Definitions can't use an `mt` of another entry. They can use a `vl`, also one with data that changes, such as a `MtVector`.
- `vl n = None` needs a type, as everywhere: `vl n: Int+ = None`.
