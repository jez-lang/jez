---
title: Editors
description: Errors, completion, fixes and a debugger while you type, in VS Code, Zed, IntelliJ IDEA and other editors, and jez format.
---

The `jez` command has a language server, which tells an editor what the compiler knows. There are extensions for VS Code, Zed and IntelliJ IDEA. All need the [`jez` command](/docs/start/first-program/).

## VS Code

Search for `jez` under **Extensions**, or install it from the [Marketplace](https://marketplace.visualstudio.com/items?itemName=jez-lang.jez). VSCodium, Cursor and others find it at [Open VSX](https://open-vsx.org/extension/jez-lang/jez). If VS Code doesn't find the `jez` command, write its path into the setting `jez.path`.

## Zed

Choose **zed: install dev extension** in the command palette, and pick the folder `editors/zed` of the [repository](https://github.com/jez-lang/jez). This needs [Rust](https://rustup.rs/). If Zed doesn't find the `jez` command, name it in the settings:

```json
{ "lsp": { "jez": { "binary": { "path": "/Users/ann/.local/bin/jez", "arguments": ["lsp"] } } } }
```

## IntelliJ IDEA

Search for `jez` under **Settings | Plugins | Marketplace**, and choose **Install**. This needs IntelliJ IDEA 2026.3 or newer. If the plugin doesn't find the `jez` command, write its path into **Settings | Languages & Frameworks | jez**.

**File | New | Project** has jez in its list. The arrows next to `fn main`, `@test` and the name in `project.jp` run and debug programs and tests, and **Build Project** calls `jez build`. **Settings | Editor | Color Scheme | jez** changes the colors.

## Other editors

Every editor that knows the Language Server Protocol can start `jez lsp`, which reads from its input and writes to its output.

## A new version

The language server is a part of the `jez` command. After you have installed a new version, choose **jez: Restart the language server** in the command palette of VS Code. In other editors, restart the language server or the editor.

## What the editor can do

| | |
| --- | --- |
| Errors | In all files of the [project](/docs/start/projects/) while you type, also in those that no program uses yet. A file outside of a project is checked together with the files next to it. |
| Types | Of the name under the pointer, with the comment above its definition. On an annotation, what it does, and on `inject`, what it creates |
| Go to definition | Also into the library |
| Go to implementations | From a trait to what extends it, from a method to those that replace it, and from a parameter of a [service](/docs/language/services/) to what `inject` gives it |
| References | In all files of the project |
| Symbols | The definitions in a file, or all in the project by a part of their name |
| Completion | Names, members, cases, packages, and annotations behind `@` |
| Arguments | The parameters of a call while you write it |
| Rename | Everywhere, with the methods that replace each other. It refuses names that would then mean something else. |
| Hints | The types of values and parameters that don't have one written, and `copy` where a value [is copied](/docs/language/generics/) to use it as a more general type |
| Fixes | A missing import, missing cases of a `match`, missing methods of a trait, `override`, and the name of an enum in front of a case |
| Format | The file, also when you save it |
| Run and debug | The program or a single test, with a click. [Debugging](/docs/reference/commands/#in-an-editor) tells more |

After a mistake in the syntax, the rest of the file still has its types and completion.

## Formatting

`jez format` writes all files of the project in one style, which has no settings. `jez format main.jez` does this for one file.

```jez
fn describe(numbers: List[Int]): String = {
  vl total = numbers.sum  // of all
  vl most = numbers.max   // the largest
  total match {
    case 0          => "nothing"
    case n if n < 0 => "less than nothing"
    case _          => "$total, at most $most"
  }
}
```

It decides about spaces, indentation and blank lines, and puts the arrows of short cases and the comments at the ends of lines below each other. Line breaks stay where you put them.

`jez format --check` changes nothing. It lists the files that aren't formatted, and fails if there is one, so it can run in CI.
