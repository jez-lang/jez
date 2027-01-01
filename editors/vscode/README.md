# jez for VS Code

Shows errors, types and definitions of jez code, leads from a trait or a parameter of a service to what stands behind it, completes and renames names, offers fixes, colors the code, and formats it when you save. All of that comes from the `jez` command, so [install it](https://jez-lang.github.io/jez/start/first-program/) too. It has to be on your `PATH`, or in the setting `jez.path`.

**Run** and **Debug** stand above `main` and each test. The debugger stops at the lines that you have marked, and shows the variables as jez writes them. It needs `lldb-dap`, which comes with lldb: on macOS with `xcode-select --install`, and on Linux with the package `lldb`. [Debugging](https://jez-lang.github.io/jez/reference/commands/#debugging) tells more.

**jez: Restart the language server** in the command palette starts it again, for example after a new version of the compiler.

## From source

This needs Python and npm:

```bash
python3 package.py
```

Then choose **Extensions: Install from VSIX…** in the command palette of VS Code, and pick `jez.vsix`.

`syntaxes/jez.tmLanguage.json` is the grammar. The documentation site uses the same file. `extension.js` starts the language server `jez lsp` and the debugger `jez debug --adapter`. `.vscodeignore` lists what the store doesn't get.
