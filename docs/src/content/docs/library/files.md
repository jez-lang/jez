---
title: Files
description: Reading and writing files.
---

:::caution[Planned]
This page describes decided parts of jez that don't run yet.
:::

`File` is in `jez.io`. Reading and writing can fail, so both give a [`Result`](/jez/language/errors/).

```jez title="Doesn't run yet"
import jez.io.File

fn copyNotes(): Result[Unit, Error] = {
  vl text = File("notes.txt").read()?
  File("copy.txt").write(text)?
  Ok(())
}

fn main(): Unit = copyNotes() match {
  case Ok(_)  => print("Copied")
  case Err(_) => print("That didn't work")
}
```

A file closes itself as soon as nothing uses it. You can also call `close()`.
