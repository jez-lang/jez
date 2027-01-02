---
title: Compression
description: Making data smaller with Zstandard, Gzip, Brotli, Snappy and LZ4.
---

`jez add compression` adds five formats with the same two methods:

```jez title="Needs the library for Zstandard"
import compression.Compression

fn main(): Result[Unit, Error] = {
  vl text = List("the same words again and again" for i : 1 to 100).join(", ").toBytes
  vl small = Compression.Zstd.compress(text)?
  print("${text.size} bytes became ${small.size}")
  print(Compression.Zstd.decompress(small, maxBytes = 1000000)? == text)
  Ok(())
}
```

| Format | Good for |
| --- | --- |
| `Compression.Zstd` | Nearly everything: small and fast |
| `Compression.Gzip` | Programs that know nothing else |
| `Compression.Brotli` | Texts for browsers |
| `Compression.Snappy`, `Compression.Lz4` | Speed, if the size matters less |

- **`maxBytes` protects the memory.** A few bytes can stand for gigabytes, so `decompress` stops at 64 MiB, or at the limit that you give. It is an error if there is more.
- **The libraries** of the formats have to be installed: `brew install zstd brotli snappy lz4` on macOS, and `libzstd1 zlib1g libbrotli1 libsnappy1v5 liblz4-1` on Ubuntu. On Windows, their files such as `zstd.dll` have to be next to the program or in a folder of `PATH`. A program only loads those that it uses.
- **LZ4 and Snappy** are single blocks, not the files of their command line tools. LZ4 can't always tell broken data from a limit that is too small.
- **HTTP** needs none of this. [Servers](/docs/library/http/#steps-around-requests) and [clients](/docs/library/http-client/) know gzip already.

The API has everything about [`compression`](/docs/api/compression/).
