# Language server

Decided on 2026-12-26. The last part, so that it is built once for the final syntax.

## Decisions

| Question | Decision |
| --- | --- |
| Features | Errors while typing, types on hover, go to definition, completion, references, rename, formatter, inlay hints, exact colors, quick fixes |
| Formatter | One fixed style without settings, as `jez format` and on saving. Comments stay, and line breaks where they are allowed. |
| Editors | VS Code and Zed |

## Stages

| Stage | What |
| --- | --- |
| 1 | A parser that goes on after a mistake, and a tree of types with places that keeps what is known when there are errors |
| 2 | `jez lsp`: errors, hover, go to definition, symbols |
| 3 | Completion, help with parameters |
| 4 | References, rename, inlay hints, exact colors |
| 5 | The formatter and `jez format`, with `--check` for CI |
| 6 | Quick fixes: a missing import, missing cases, methods of a trait |
| 7 | The extensions for VS Code and Zed |

## Rules worked out from the decisions

- The server is part of the compiler, so both always agree. It speaks the protocol itself, without a library.
- It checks the files of the project with the texts in the editor, also those that no program uses yet. It checks again after a short pause, and stops a check that is out of date.
- The goal is less than 200 ms from a key to the errors in a project of 10,000 lines. If checking everything is too slow, only files that a change can concern are checked again.
- Rename refuses names of the library and of dependencies, and names that would then mean something else.
- Inlay hints also show where `out` makes a copy.
- **How the formatter is tested:** all jez code of the library, tests and docs has the same tree before and after, and formatting twice changes nothing.
- The extensions are built here. Publishing them needs accounts, so that is left to the user.
