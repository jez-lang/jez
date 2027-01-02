---
title: Binary data
description: Numbers and texts in the bytes of files and messages.
---

`jez.binary` puts numbers and texts into bytes, and reads them again:

```jez
import jez.binary.*

fn main(): Result[Unit, Error] = {
  vl out = ByteWriter()
  out.int(258)
  out.double(0.5)
  out.text("Zürich")
  print(out.bytes.toHex)

  vl in = ByteReader(out.bytes)
  print("${in.int()?} ${in.double()?} ${in.text()?}")
  print(in.byte())
  Ok(())
}
```

```text title="Output"
000001023fe0000000000000075ac3bc72696368
258 0.5 Zürich
Err(BinaryError(1 bytes don't fit in the 0 that are left, 20))
```

The reader gives an error instead of stopping the program, because bytes often come from outside. Its `offset` is the place of the problem, and the reader stays there.

| Functions | In the bytes |
| --- | --- |
| `byte`, `short`, `int`, `long`, `ushort`, `uint` | 1, 2, 4 or 8 bytes |
| `float`, `double` | 4 or 8 bytes, as in IEEE 754 |
| `varint` | A `Long` in 1 to 10 bytes. Small numbers need the fewest. |
| `text` | The count of the bytes as a `varint`, and the text in UTF-8 |

Numbers start with their highest byte, as in most protocols. `ByteWriter(littleEndian = true)` and `ByteReader(bytes, littleEndian = true)` start with the lowest one.

`write` adds bytes without their count. `take` reads some without copying them: the `ByteRange` only knows where they are, and keeps all of the bytes in memory. Its `toBytes` makes a copy, which is better for a small part of something large.

The API has everything about [`jez.binary`](/docs/api/jez.binary/). For Protocol Buffers, there is the package [`protobuf`](https://github.com/jez-lang/protobuf).
