---
title: Files
description: Paths, files, folders and temporary files.
---

`File` is in `jez.io`. Reading and writing can fail, so both give a [`Result`](/docs/language/errors/) with an `Error`.

```jez
import jez.io.File

fn copyNotes(): Result[Unit, Error] = {
  File("notes.txt").write("Buy milk")?
  vl text = File("notes.txt").read()?
  File("copy.txt").write(text)?
  Ok(())
}

fn main(): Unit = {
  copyNotes() match {
    case Ok(_)      => print("Copied")
    case Err(error) => print(error.message)
  }
  print(File("copy.txt").read())
  print(File("missing.txt").read().mapErr(_.message))
}
```

```text title="Output"
Copied
Ok(Buy milk)
Err(can't read 'missing.txt': No such file or directory)
```

`File("notes.txt")` only names a file, so it never fails. `path` gives its path back.

## Paths

A `Path` is the name of a file or a folder, and where it is. A `String` fits wherever a `Path` is needed, also in functions of your own. `/` puts two together:

```jez
import jez.io.*

fn backupOf(file: Path): Path = file.parent.getOrElse(".") / "backup" / file.withEnding("bak").name

fn main(): Unit = {
  vl path = Path("data") / "users" / "ann.txt"
  print(path)
  print("${path.name} ${path.stem} ${path.ending} ${path.parent}")
  print(backupOf("data/ann.txt"))
  print(Path("data/../x/./y").normal)
  print(Path("data/users/ann.txt").from("data"))
}
```

```text title="Output"
data/users/ann.txt
ann.txt ann Some(txt) Some(data/users)
data/backup/ann.bak
x/y
Some(users/ann.txt)
```

A path that doesn't start with `/` counts from the folder in which the program was started. `Path.current()` gives that folder, and `Path.home` the one of the user. `path.isAbsolute` tells whether it starts with `/`, or with a drive such as `C:/` on Windows, and `path.parts` has the names in it. If the part behind `/` starts with `/` itself, it counts alone. For a name from outside, such as from a request, check the result with `path.isIn(folder)`.

## Reading

`read()` gives the whole text. The file has to be in UTF-8. To read or write a table, use [`Dataset.readCsv` and `writeCsv`](/docs/library/dataset-files/#csv-files).

`readBytes()` accepts any file, such as an image, and gives its [`Bytes`](/docs/library/strings/#bytes).

For a large file, `lines()` gives its lines as a [stream](/docs/library/streams/), and `stream()` its bytes in parts. Only a part of the file is in memory at a time:

```jez
import jez.io.*

fn main(): Result[Unit, Error] = {
  File("log.txt").write("ok a\nbad b\nok c\nbad d\n")?
  print(File("log.txt").lines().filter(line => line.startsWith("bad")).toVector()?)
  Ok(())
}
```

```text title="Output"
Vector(bad b, bad d)
```

## Writing

`write` creates the file, or replaces what is in it. `append` adds to it. `writeBytes` and `appendBytes` do the same with `Bytes`:

```jez
import jez.io.File

fn main(): Result[Unit, Error] = {
  vl log = File("visits.txt")
  log.write("Ann\n")?
  log.append("Bob\n")?
  print(log.read()?.trim)
  File("data.bin").writeBytes(Bytes(1, 2, 0xFF))?
  print(File("data.bin").readBytes()?)
  Ok(())
}
```

```text title="Output"
Ann
Bob
Vector(1, 2, 255)
```

`write` never leaves half a file behind. It puts the text into a new file in the same folder, which then takes the place of the old one. So other programs see either the old text or the new one, and the program needs the right to create files in that folder. After a power cut, the last changes can still be missing.

You don't have to close anything. A file is only open during a call. That takes some microseconds each time, so first make one text of many small parts with `join`.

`copyTo(path)` and `moveTo(path)` replace a file that is there. Moving only works on the same disk. `delete()` is an error if there is no file. `exists` tells whether there is one, and `info()` gives its kind, size, time and permissions.

## Folders

```jez
import jez.io.*

fn main(): Result[Unit, Error] = {
  vl shop = Folder("shop")
  shop.folder("orders/2026").create()?
  shop.file("orders/2026/a.txt").write("tea")?
  shop.file("readme.md").write("The shop")?
  print(shop.files()?.map(_.path.name))
  print(shop.folders()?.map(_.path.name))
  print(shop.walk().filter(path => path.ending == Some("txt")).toVector()?)
  shop.deleteAll()
}
```

```text title="Output"
Vector(readme.md)
Vector(orders)
Vector(shop/orders/2026/a.txt)
```

| Function | What it does |
| --- | --- |
| `entries()` | The paths of everything directly in the folder, in the order of the names |
| `files()`, `folders()` | Only those, as `File` and `Folder` |
| `walk()` | A stream of all paths, also deeper. It doesn't go into links. |
| `create()` | Creates the folder and those above it. It is fine if it exists. |
| `delete()` | Deletes an empty folder |
| `deleteAll()` | Deletes the folder and everything in it. Of links, only the links are deleted. |

## Permissions

`setPermissions` decides who can read, write and run a file, or who can go into a folder. It takes the nine letters that `ls -l` shows, or the three digits that `chmod` knows, and `permissionText` in `info()` has the letters:

```jez
import jez.io.*

fn main(): Result[Unit, Error] = {
  vl script = File("hello.sh")
  script.write("echo Hello")?
  script.setPermissions("rwxr-xr-x")?
  print(script.info()?.permissionText)
  script.setPermissions("600")?
  print(script.info()?.permissionText)
  Ok(())
}
```

```text title="Output"
rwxr-xr-x
rw-------
```

The first three letters are for the owner, the next three for the group, and the last three for all others. Windows only knows whether a file can be written, and nothing of this for folders.

## One program at a time

`File.locked` does some work while no other program does, and no other `Future` either. All of them have to name the same file:

```jez
import jez.io.*

fn main(): Result[Unit, Error] = {
  File("count.lock").locked(() => {
    vl file = File("count.txt")
    vl count = if (file.exists) file.read()?.toInt.getOrElse(0) else 0
    file.write("${count + 1}")
  })?
  print(File("count.txt").read()?)
  Ok(())
}
```

```text title="Output"
1
```

The file of the lock is made if it isn't there, and stays afterwards. Lock a file of its own and not the one that you change, because `write` puts a new file into its place. `locked(work, within = 5.seconds)` gives an error if the others take longer than that. If a program stops in the middle, its lock ends too. The lock only helps against programs that ask for it, and not always on a disk in the network.

## Temporary files

`Folder.temporary` and `File.temporary` create something that only this function needs. It is deleted afterwards, also if the function gives an error, is cancelled, or the program stops:

```jez
import jez.io.*

fn main(): Result[Unit, Error] = {
  vl size = Folder.temporary(folder => {
    vl draft = folder.file("draft.txt")
    draft.write("Hello")?
    Ok(draft.info()?.size)
  })?
  print(size)
  Ok(())
}
```

```text title="Output"
5
```

## Files inside the program

`embedText("help.txt")` puts a file into the program when it is compiled. Then the program is a single file, and doesn't need the other one when it runs:

```text
vl help = embedText("help.txt")
vl icon = embedBytes("images/icon.png")
vl pages = embedFolder("site")
```

`embedText` gives a `String`, `embedBytes` gives `Bytes`, and `embedFolder` a `Map` from the path of each file in the folder to its `Bytes`, such as `"css/main.css"`, without files and folders whose names start with a point. The path counts from the folder of the source file, and can't lead out of it. It has to stand there as a plain text, because the compiler reads the file. If the file is missing, that is a compiler error. One call can take 100 MB at most.

To run other programs, see [processes](/docs/library/processes/).

## All functions

The API has everything about [`jez.io`](/docs/api/jez.io/).
