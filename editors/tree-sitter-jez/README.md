# A Tree-sitter grammar for jez

Editors such as Zed read jez code with it. `grammar.js` describes the syntax, and `src/scanner.c` finds which line breaks end a statement, nested comments and the texts in strings. `Parser.scala` of the compiler decides what is right, so a change there may need one here.

The other files in `src` are made from `grammar.js`. After a change, make them again with the [Tree-sitter CLI](https://github.com/tree-sitter/tree-sitter/releases) 0.27.3, and check that all files of the project can still be read:

```bash
tree-sitter generate
tree-sitter parse --quiet --stat all $(git ls-files --full-name ':/*.jez' | sed "s|^|$(git rev-parse --show-toplevel)/|")
```

The extension for Zed names the commit of the grammar that it uses, see [its page](../zed/README.md).
