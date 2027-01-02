# The jez documentation

A [Starlight](https://starlight.astro.build/) site. The pages are the Markdown files in `src/content/docs`, and `astro.config.mjs` holds the menu. You need Node.js 22.23.4 or newer.

```
sbt "Test/runMain jez.ApiSite"   # in the folder above: writes the pages of the API
npm ci
npm run dev     # shows the site while you edit it
npm run build   # writes it to `dist` and checks the links between pages
```

Links between pages start with `/docs/`, as in `/docs/language/basics/`, because the website has them there. Every change to `main` that passes the tests is published at https://jezlang.org/docs/: `ci.yml` puts the pages into the branch `docs` of [`landing-page`](https://github.com/jez-lang/landing-page), which uploads them. It needs the secret `WEBSITE_KEY`, which [Publishing a version](../tools/RELEASE.md#the-stores) tells how to make.

`src/styles/website.css` and two components for the top of the page make them look like the website.

GitHub Pages had them before. It still serves `moved`, so that old links lead to the new place.

`../editors/vscode/syntaxes/jez.tmLanguage.json` is the grammar that colors jez code. The extension for VS Code uses it too.

## The playground

`/docs/playground/` runs programs in the browser, and samples have a "Run" button. Both need the files that this writes, which aren't in Git. Without them, the samples have no buttons:

```
node web/build.mjs docs/public/playground   # in the folder above
node web/test.mjs docs/public/playground    # runs all samples and `web/examples` as the playground does
```

It needs `clang` and `wasm-ld`, a part of LLVM (`lld` on Ubuntu). The one that comes with Rust works too, and `WASM_LD` can name another.

- The compiler becomes JavaScript with Scala.js. `web/build.sbt` lists its files: all up to Core, without what reads files or starts programs. Code there can't use classes of Java that Scala.js doesn't have.
- `web/src/JavaScript.scala` turns Core into JavaScript, as `Emitter.scala` turns it into machine code.
- The runtime in C becomes WebAssembly, with a small C library in `web/libc`. `web/page/runtime.js` has what a page lacks, above all waiting: it is `futures.c` for one thread, with generators.
- `web/page/sample.js` decides which samples have a button. The test fails if one of them needs a file or the network.

`/docs/browser-repl/` is `jez repl` in a page. `web/src/Repl.scala` has the same `Session` as on a computer, and `keep.c` writes the values of each entry into memory instead of a file. One worker compiles the entries and another runs them, so that the page can end a program without losing what is defined. `web/repl.txt` has more entries for the test.

A new function in C that `futures.c` or `input.c` has for the system may need a version in `runtime.js`. The test then says "there is no function …".

## The API

The pages in `src/content/docs/api` are made from the comments in the library and in `packages`, and aren't in Git. A comment belongs to the declaration directly below it. If a blank line follows, it is a note for those who change the code, and doesn't get to the pages.

`api/compiler.jez` has what the compiler makes itself, such as `print` and the steps of a `Dataset`, and the text at the top of each package. `sbt "testOnly jez.ApiSuite"` checks that everything public has a comment.

## Code samples

`sbt "testOnly jez.DocsSuite"` checks every `jez` block. Samples without a `fn main` are put inside one. The titles, which readers see too, say what must happen:

| Block | What is checked |
| --- | --- |
| `jez`, then `text title="Output"` | The program prints exactly this, in both kinds of build |
| `jez`, then `text title="The program stops"` | The program prints this and ends with status 1 |
| The same, then `text title="jez check --services"` | `jez check --services` shows this for the program |
| `jez` with `@test`, then `text title="jez test"` | `jez test` shows this |
| `jez`, then `text title="Compiler error"` | The compiler reports exactly this |
| `jez` alone | The program runs and prints nothing |
| `jez title="shop/orders/Order.jez"` | The next sample can import this file. The title needs a folder. |
| `jez title="Needs Redis"`, or something else after `Needs` | The compiler accepts the program, but it doesn't run |
| `jez title="Doesn't run yet"` | The compiler rejects the sample. Add `not-parsed` if the parser does too. |

When a new part of jez makes a "Doesn't run yet" sample work, the check fails. Remove the title, add the output, and update `start/status.md`.

Samples can import the packages in `packages`, as if the project had them as dependencies. Samples with the address `postgres://me:secret@localhost/shop` run with a PostgreSQL in Docker. Without Docker, they are skipped.
