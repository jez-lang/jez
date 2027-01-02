---
title: Processes
description: Running other programs.
---

`jez.process` runs other programs. `run()` waits for the end, and gives what the program has written:

```jez
import jez.process.*

fn main(): Result[Unit, Error] = {
  print(Command("echo", "2 * 3", "\$HOME").run()?.output.trim)
  print(Command("sort").run(input = "pear\napple\n")?.output.trim)
  Ok(())
}
```

```text title="Output"
2 * 3 $HOME
apple
pear
```

No shell reads the arguments, so each one arrives as it is. A name with spaces, a `*` or a `;` in it does no harm. For something that needs a shell, such as `|`, run `Command("sh", "-c", text)`, and never put anything from outside into that text.

## Errors

Programs end with a number, their status, and 0 means that all went well. `run()` gives an error for any other one, with the end of what the program has written about it:

```jez
import jez.process.*

fn main(): Unit = {
  print(Command("sh", "-c", "echo 'no space left' >&2; exit 3").run().mapErr(_.message))
  print(Command("no-such-program").run().mapErr(_.message))
}
```

```text title="Output"
Err('sh -c echo 'no space left' >&2; exit 3' ended with 3: no space left)
Err(can't run 'no-such-program': No such file or directory)
```

For some programs, such as `grep` and `diff`, 1 is an answer and no error. `finish()` accepts any status:

```jez
import jez.process.*

fn main(): Result[Unit, Error] = {
  vl found = Command("grep", "tea").finish(input = "coffee\n")?
  print(if (found.status == 1) "nothing found" else found.output)
  Ok(())
}
```

```text title="Output"
nothing found
```

`output` and `errors` are texts, in which U+FFFD stands for what isn't UTF-8. `bytes` and `errorBytes` have exactly what the program has written. Without an `input`, the program finds nothing to read.

## Options

| Option | Meaning |
| --- | --- |
| `folder = "shop"` | Where the program starts |
| `input = text` | What it reads |
| `variables = Map("LANG" -> "C")` | Variables of the system, in addition to those of your program |
| `timeout = 10.seconds` | After this time it is killed, and the result is an error. It needs `jez.time`. |

Programs that a [`within` or a `Scope`](/docs/library/cancelling/#limits-for-a-piece-of-work) ends are killed as well, so one limit can be for several of them.

## While it runs

`lines()` is a [stream](/docs/library/streams/) of the lines that the program writes, as soon as they are there. `stream()` gives the bytes. If you stop reading, the program is killed:

```jez
import jez.process.*
import jez.stream.*

fn main(): Result[Unit, Error] = {
  vl endless = Command("sh", "-c", "i=0; while true; do i=\$((i+1)); echo \$i; done")
  print(endless.lines().take(3).toVector()?)
  Ok(())
}
```

```text title="Output"
Vector(1, 2, 3)
```

`show()` shares the input and the output of your program, so that people see what happens and can answer questions.

`start()` is for a program to talk with. It gives a `Process` with `write`, `endInput`, `output`, `errors`, `await`, `stop` and `kill`:

```jez
import jez.process.*
import jez.stream.*

fn main(): Result[Unit, Error] = {
  vl cat = Command("cat").start()?
  cat.write("hello\n")?
  print(cat.output.lines().take(1).toVector()?)
  cat.endInput()
  print(cat.await())
  Ok(())
}
```

```text title="Output"
Vector(hello)
0
```

Read both `output` and `errors` if the program writes much, because it waits when nobody does.

## The end

A program ends with the work that has started it. It is killed if the `Future` that runs it is cancelled, if nothing uses its `Process` any more, and when your program stops. Programs that it has started itself can go on.

On Windows, `stop` sends Ctrl+Break, which only programs with a console understand; others end at once. Names can leave out `.exe`. The arguments of a batch file (`.bat` or `.cmd`) can't have characters such as `"`, `%` or `&`, because the shell that reads it would run them.

Waiting for a program takes no processor core, so many can run at once in [`Future`s](/docs/library/concurrency/).

## All functions

The API has everything about [`jez.process`](/docs/api/jez.process/).
