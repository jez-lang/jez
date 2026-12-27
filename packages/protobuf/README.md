# Protocol Buffers for jez

```sh
jez add protobuf
```

```jez
import protobuf.*

record Count(value: Long)

fn main(): Result[Unit, Error] = {
  vl codec = Codec[Count](c => Vector(Field.Varint(1, c.value)), fields => {
    mt value = 0L
    for (field : fields) field match {
      case Field.Varint(1, n) => value = n
      case _ => ()
    }
    Ok(Count(value))
  })
  vl data = codec.encode(Count(150L))?
  print(data.toHex)
  print(codec.decode(data)?)
  Ok(())
}
```

The example encodes field 1 as an int64 and prints `089601`. Define a typed Codec with explicit field numbers. Preserve those numbers across schema revisions. `Proto.decode` retains repeated and unknown fields in order. The record mapping decides which to consume and how to handle defaults.

Wire types 0, 1, 2 and 5 are supported. Use `Proto.zigZag` and `Proto.signed` for sint values. Fixed32 uses an unsigned bit pattern held in a Long. Length-delimited data holds UTF-8 bytes, packed values or an encoded nested message. Deprecated groups, .proto parsing and source generation are outside this version.

Run `jez test` here. The package uses [MPL 2.0](LICENSE).
