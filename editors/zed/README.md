# jez for Zed

Shows errors, types and definitions of jez code, leads from a trait or a parameter of a service to what stands behind it, completes and renames names, offers fixes, colors the code, and formats it when you save. It also [debugs](https://jez-lang.github.io/jez/reference/commands/#in-an-editor) programs and tests. The `jez` command does the work, so [install it](https://jez-lang.github.io/jez/start/first-program/) too. It has to be on your `PATH`, or in the settings of Zed:

```json
{ "lsp": { "jez": { "binary": { "path": "/Users/ann/.local/bin/jez", "arguments": ["lsp"] } } } }
```

To install it, choose **zed: install dev extension** in the command palette of Zed, and pick this folder. This needs [Rust](https://rustup.rs/). Zed downloads the grammar from GitHub, and builds it and `src/lib.rs`, which starts the language server. The first time, it also downloads the compiler it needs for that.

The grammar is in [`../tree-sitter-jez`](../tree-sitter-jez). `extension.toml` names the commit that Zed takes it from. So after a change to the grammar has been pushed, put its commit there.

Unlike the rest of jez, this folder has the [Apache License 2.0](LICENSE), because Zed only takes extensions with certain licenses.
