# Compression for jez

```sh
jez add compression
```

```jez
import compression.Compression

fn main(): Result[Unit, Error] = {
  vl codec = Compression.Zstd
  vl text = "hello".toBytes
  vl encoded = codec.compress(text)?
  print(codec.decompress(encoded, maxBytes = 1024)? == text)
  Ok(())
}
```

Each codec loads its system shared library on first use. Linux packages include `libzstd1 zlib1g libbrotli1 libsnappy1v5 liblz4-1` and the zlib development headers for compilation. On macOS, use `brew install zstd brotli snappy lz4` and the command line tools.

Choose Zstd, Gzip, Brotli, Snappy or Lz4. Snappy and LZ4 use raw blocks. Gzip accepts one member. The input limit is 1 GiB. Decompression grows its destination up to the configured cap, 64 MiB by default. Choose a cap appropriate to the message. Raw LZ4 cannot always distinguish corruption from a short output buffer.

Run `jez test` here. The package uses [MPL 2.0](LICENSE).
