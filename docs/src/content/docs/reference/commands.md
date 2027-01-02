---
title: Commands
description: Everything that the jez command can do, its options and variables.
---

In the folder of a [project](/docs/start/projects/) and all folders inside it, the commands work on the project. With a file behind them, they work on the program that starts there.

| Command | In a project | With a file |
| --- | --- | --- |
| `jez run` | Compiles the program and runs it. What follows a `--` are [its arguments](/docs/language/functions/#arguments-and-errors-of-a-program): `jez run -- fast` | `jez run fib.jez fast` |
| `jez debug` | Runs the program in a [debugger](#debugging) | `jez debug fib.jez fast` |
| `jez build` | Writes the executable to `build/shop` | Writes `fib` to the current folder |
| `jez check` | Looks for errors in all files, also in those that the program doesn't use, and in [what only shows later](#what-check-finds) | Only in this program |
| `jez check --services` | Shows what each call of [`inject`](/docs/language/services/) creates | The same |
| `jez test` | Runs all [tests](/docs/start/tests/). `jez test discount` runs those with this text in their name | Runs the tests in this file |
| `jez format` | Writes all files in [one style](/docs/start/editors/#formatting) | Only this file |

A file can also be a second program of a project, as in `jez run src/tools/clean.jez`. It then has the packages of the project.

These only make sense in a project:

| Command | What it does |
| --- | --- |
| `jez new shop` | Starts a project in the new folder `shop` |
| `jez add money`, `jez remove money` | Adds or removes a [package](/docs/start/packages/) |
| `jez update`, `jez update money` | Gets the newest versions of the packages, or of one, that fit |
| `jez sql check`, `jez sql migrate` | Compares the queries with the [database](/docs/library/migrations/), and brings that up to date |
| `jez doc`, `jez doc pages` | Writes [pages about the code](/docs/start/projects/#pages-about-the-code) to `build/doc`, or to this folder |

And these work everywhere:

| Command | What it does |
| --- | --- |
| `jez repl` | Runs code [line by line](/docs/start/repl/), and keeps what it defines |
| `jez tree fib.jez` | Prints the syntax tree |
| `jez lsp` | Answers the questions of an [editor](/docs/start/editors/#other-editors) |
| `jez index folder` | Looks for mistakes in the files of an [index](/docs/start/packages/#publish-a-package) |
| `jez stop` | Ends the compilers that [wait in the background](#the-compiler-in-the-background) |
| `jez version`, `jez help` | Print the version, and the list of commands |

## Options

| Option | For | Meaning |
| --- | --- | --- |
| `--release` | `run`, `build` | Makes a [release build](#development-and-release-builds) |
| `--report` | `build` | Says [why a loop is slow](#why-is-this-loop-slow) |
| `--debug` | `build` | Makes a program for [another debugger](#in-an-editor) |
| `--services` | `check` | Shows what each call of [`inject`](/docs/language/services/) creates |
| `--memory` | `run` | Tells how many objects were [never freed](/docs/language/memory/#objects-that-refer-to-each-other), and which fields keep them alive |
| `--check` | `format` | Changes nothing, and ends with the status 1 if a file isn't in the style |
| `--sequential` | `test` | Runs one test after the other |
| `--runs 1000` | `test` | How often tests with [random inputs](/docs/start/tests/#random-inputs) or `@simulated` run, instead of 100 times |
| `--seed 1` | `test` | Repeats the random inputs and orders of an earlier run |
| `--locked` | all with packages | Stops if [`project.lock`](/docs/start/packages/#the-lock-file) would have to change |
| `--offline` | all with packages | Only uses packages that are on this computer already |

### On a server

These find the most on a server that tests every change. For GitHub Actions, [setup-jez](https://github.com/jez-lang/setup-jez) installs jez on Linux, macOS and Windows, and keeps compiled C code and packages for the next run:

```yaml title=".github/workflows/test.yml"
name: Test
on: [push, pull_request]
jobs:
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v6
      - uses: jez-lang/setup-jez@v1
      - run: jez format --check
      - run: jez check --locked
      - run: jez test --locked
```

`with: { version: 0.8.0 }` chooses a version, from 0.8.0 on. Elsewhere, such as in GitLab, the [image for Docker](/docs/start/first-program/#docker) has all that these commands need.

## Variables

| Variable | Meaning |
| --- | --- |
| `JEZ_CACHE` | The folder for compiled C code and packages, instead of `~/Library/Caches/jez` or `~/.cache/jez` |
| `JEZ_HISTORY` | The file with the earlier lines of [`jez repl`](/docs/start/repl/#commands), or `off` |
| `JEZ_SERVER` | With `off`, no compiler [waits in the background](#the-compiler-in-the-background) |
| `JEZ_INDEX` | The Git address of another [index](/docs/start/packages/#publish-a-package) |
| `DATABASE_URL` | The database for `jez sql` |

## The compiler in the background

On macOS and Linux, the first `jez run`, `build`, `check` or `test` in a folder starts a compiler that waits in the background. It has checked the library already, so the next commands there are much faster: `jez check` of a small program takes 0.07 instead of 0.3 seconds on an Apple M4 Pro. Programs still run in your terminal, and are the same as without it.

It ends after ten minutes without work, and at most three wait at the same time, with about 250 MB of memory each. Another folder or other variables in the environment need another one. `jez stop` ends all of them. With `JEZ_SERVER=off`, or where the variable `CI` is set as on most build servers, none starts.

## What check finds

- **`jez check`** reads all files with their tests. It reports wrong syntax and types, warnings, and what only shows when functions become machine code, such as changeable data that two `Future`s would share. It looks at functions with type parameters as if they were for `Int`. Those whose types need a certain trait are only looked at this closely once a program or a test uses them.
- **`jez check file.jez`** looks at the program that starts in this file, and at what that uses.
- **`jez sql check`** compares the queries with the database.
- None of them runs the program. `jez test` does that with the tests.

## Development and release builds

`run` and `build` make a development build. Add `--release` for a release build:

```sh
jez build --release fib.jez
```

They differ in what happens to whole numbers:

| | Development | Release |
| --- | --- | --- |
| A result is too big for its type | The program stops | The number wraps around |
| `toInt` or `toLong` doesn't fit | The program stops | Gives the same result as Scala |

Dividing a whole number by zero, or using an index that doesn't exist, stops the program in both.

jez compiles a large program in parts for a development build and for tests, and after a change only those that differ. A release build is always compiled as a whole, which takes longer but makes faster programs.

## Debugging

`jez debug` compiles the program and starts lldb with it, or gdb if there is no lldb:

```sh
jez debug fib.jez
```

On macOS, lldb comes with `xcode-select --install`, and asks for a password before it runs a program for the first time. On Linux, install the package `lldb`, version 17 or newer. gdb shows lines, functions and numbers, but not the content of texts, collections and enums.

These commands of lldb are enough for most problems:

| Command | What it does |
| --- | --- |
| `b shop.jez:12` | Stops whenever the program gets to line 12 |
| `run` | Starts the program |
| `n`, `s`, `finish` | Go to the next line, into the function that is called, or out of the current one. Steps go over the library |
| `c` | Goes on until the next stop |
| `bt` | Shows which functions are active, and with which arguments |
| `up`, `down` | Look at the function that called this one, and back |
| `v`, `v people` | Show all variables, or one |

Values look as in the source:

```text
(Map[String, Int]) people = Map("a" -> 1, "b" -> 2)
(Shape) shape = Circle(Point(1, 2.0), 3.0)
```

If the program stops because of a mistake, such as an index that doesn't exist, the debugger goes to the line where that happened, with all variables still there.

### In an editor

With the [extension or the plugin](/docs/start/editors/) for your editor, click next to a line to stop there, and then choose **Debug**:

- **VS Code:** above `main` and each test, or **jez: Debug this file** behind the button with the triangle. F5 works too.
- **IntelliJ IDEA:** in the menu of the arrow next to `main`, a test or the name in `project.jp`.
- **Zed:** **debugger: start** in the command palette. It needs the file with `main` as the program.

A configuration such as this one in `.vscode/launch.json` has arguments for the program. Without `program`, it debugs the program of the project, and with `"test": "doublesNumbers"` that test:

```json
{ "type": "jez", "request": "launch", "name": "shop", "program": "${workspaceFolder}/src/main.jez", "args": ["fast"] }
```

This needs `lldb-dap`, which comes with lldb. If it isn't on the `PATH`, its path can be in the variable `JEZ_LLDB_DAP`. Other editors with the Debug Adapter Protocol can start `jez debug --adapter`, and launch with the same settings.

For all others, `jez build --debug` makes a program that a debugger understands. It also writes the file `~/Library/Caches/jez/debugger/jez_lldb.py`, on Linux `~/.cache/jez/debugger/jez_lldb.py`, with which lldb shows the values, after `command script import`.

A program for a debugger does each step as it is written, and a variable keeps its value to the end of its block. So it is much slower, copies collections that other builds change in place, and needs more memory for functions that call themselves.

## Why is this loop slow?

`jez build --report` also prints what the compiler did with each loop and each chain of steps, and what kept it from doing more:

```sh
jez build --release --report shop.jez
```

```text
shop.jez:5:9: 'map', 'filter' and 'sum' share one loop
shop.jez:5:9: LLVM works on 4 elements at once, in 4 groups for each round
shop.jez:9:3: the loop checks an index in each round, because only a 'for' over elements or over a range whose step is a constant can check them before it starts
```

- **Steps** that run one after the other make a collection for each step. `lazy` in front of them asks for one loop.
- **Indexes** that are checked once, before the loop, let the processor work on several elements at once.
- **References** to data have to be counted when a loop hands them on, which takes some time in each round.
- **LLVM** is what turns the program into machine code. Its reasons are in its own words. Sums of `Double` and `Float`, for example, keep their order, because another one would give another result.

The report changes nothing about the program. Loops inside the library only show up as the step of a chain that uses them.
