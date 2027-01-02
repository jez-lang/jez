---
title: Projects
description: A folder with a name, a version and its own commands.
---

A small program needs nothing but its file. For everything larger, there are projects:

```sh
jez new shop
cd shop
jez run
```

This makes a folder with these files:

| File | What it is |
| --- | --- |
| `project.jp` | Tells what the project is called and where its parts are |
| `src/main.jez` | The program |
| `.gitignore` | Keeps the executable out of Git |

Inside the folder, the commands need no file: `jez run`, `jez build`, `jez check`, `jez test`, `jez format` and `jez doc` work on the whole project. [Commands](/docs/reference/commands/) describes them all.

## `project.jp`

The file is written in [HOCON](/docs/library/hocon/):

```text
name = shop
version = 1.2.0
main = src/main.jez

folders { source = src, test = test }
```

| Key | Meaning |
| --- | --- |
| `name` | Small letters, digits, `-` and `_`. The only one that every project needs. |
| `version` | Three numbers. `0.1.0` if there is none. |
| `main` | The file with the `main` to start from. `src/main.jez` if it exists. Without one, the project is only for others to use. |
| `dependencies` | [Packages of others](/docs/start/packages/) |
| `sql` | The [database](/docs/library/migrations/#migrations) for `jez sql`, as in `sql { database = "postgres://...", migrations = migrations }` |
| `c` | `1` if the project has [functions in C](/docs/start/packages/#functions-in-c) |
| `allow-c` | The [addresses of packages](/docs/start/packages/#what-a-package-can-use) that may have C |
| `native` | Only for [native packages](/docs/start/packages/#native-packages), which contain C |
| `description`, `license` | For people who look at the project |
| `folders` | Where the source files and the tests are. `src` and `test` are the usual ones. |

`${name}` stands for another value of the same file. `include` and variables of the system aren't possible here, so that a project means the same on every computer. A key that doesn't exist is an error.

## Packages

The [packages](/docs/language/files-and-packages/) of a project start in `src`, so `src/orders/Order.jez` belongs to the package `orders`. Files in `test/orders` belong to it too, and can use what is `private` there. The program can't use anything from `test`.

## Pages about the code

`jez doc` writes a page in Markdown for each package of the project, and one for each type with methods. They have everything that isn't private, with links between the types. The [API of the library](/docs/api/jez/) is made the same way.

The comment right above a declaration is its description, and can use Markdown. A name in single quotes becomes code:

```jez
// What a customer pays for 'count' of these.
fn total(price: Decimal, count: Int): Decimal = price * count.toDecimal
```

- A comment followed by an empty line is a note for those who read the code, and isn't on the page. Only at the start of a file, it describes the package.
- A method without a comment has the one from its trait.
- For the case of an enum, the comment can also stand behind it.
