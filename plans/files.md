# Files and processes

Started on 2026-12-26. It follows from the list of everyday gaps in the [review](review-2026-12-26.md).

## Decisions

| Question | Decision |
| --- | --- |
| Names of files | `Path` in `jez.io` only knows the text. `File` and `Folder` do the work. |
| A `String` as a path | A `String` fits wherever a `Path` is needed, so `File("notes.txt")` stays. It is the only type for which this holds. |
| `File.write` | Always replaces the whole file, and safely: the text goes into a new file next to it, which then gets its name. `append` adds. `close()` is gone. |
| Reading a folder | `entries`, `files` and `folders` give what is directly in it, in the order of their names. `walk()` is a stream that also goes deeper, but not into links. |
| Temporary files | `Folder.temporary(folder => ...)` and `File.temporary` delete them after the function, also if it is cancelled or the program stops. |
| Other programs | `jez.process` with `Command("git", "log")`. No shell reads the arguments, so nothing in them has a special meaning. |
| A status other than 0 | `run()` gives an `Err` with the end of what the program wrote about its errors. `finish()` gives the status. |
| End of a program | If nothing uses it any more, its work is cancelled or its time is up, it is killed. The same happens to all of them at the end of this program. |

## How

- Work with files runs in the helper threads of `Future`, so that other ones go on.
- A process is a socket of `net.c` that gives its status, with pipes for its input and output. A thread of its own waits for its end, so that its number can't belong to another process when it is killed.

## Results

Done on 2026-12-26. `FileSuite` and `ProcessSuite` have the tests.

- `extension` is a word of the language, so a path has `ending` and `withEnding`.
- Only the program itself is killed, and not those that it has started. A group of its own would reach them, but then Ctrl-C in a terminal wouldn't.
- On the same disk only: `moveTo` doesn't copy to another one.
