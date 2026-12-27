package jez

/** Checks `jez.binary`. */
class BinarySuite extends ProgramChecks:

  testProgram(
    "write and read",
    """import jez.binary.*
      |fn main(): Result[Unit, Error] = {
      |  for (little : Vector(false, true)) {
      |    vl out = ByteWriter(little)
      |    out.byte(7)
      |    out.short(-2.toShort)
      |    out.ushort(65535.toUShort)
      |    out.int(-123)
      |    out.uint(4000000000L.toUInt)
      |    out.long(-7L)
      |    out.float(1.5.toFloat)
      |    out.double(-0.1)
      |    out.varint(-1L)
      |    out.varint(300L)
      |    out.text("é語")
      |    vl early = out.bytes
      |    out.write(Bytes(1, 2))
      |    print("${early.size} ${out.size} ${early[:11].toHex}")
      |    vl in = ByteReader(out.bytes, little)
      |    print("${in.byte()?} ${in.short()?} ${in.ushort()?} ${in.int()?} ${in.uint()?} ${in.long()?} ${in.float()?} ${in.double()?}")
      |    print("${in.varint()?} ${in.varint()?} ${in.text()?} ${in.take(2)?.toBytes} ${in.remaining}")
      |  }
      |  vl empty = ByteWriter()
      |  empty.double(0.0 / 0.0)
      |  empty.text("")
      |  vl in = ByteReader(empty.bytes)
      |  vl number = in.double()?
      |  print("${number != number} [${in.text()?}]")
      |  Ok(())
      |}""".stripMargin
  )(
    "51 53 07fffeffffffffff85ee6b",
    "7 -2 65535 -123 4000000000 -7 1.5 -0.1",
    "-1 300 é語 Vector(1, 2) 0",
    "51 53 07feffffff85ffffff0028",
    "7 -2 65535 -123 4000000000 -7 1.5 -0.1",
    "-1 300 é語 Vector(1, 2) 0",
    "true []"
  )

  testProgram(
    "wrong bytes leave the reader where it was",
    """import jez.binary.*
      |fn show[T](name: String, in: ByteReader, result: Result[T, BinaryError]): Unit = print("$name: ${result.mapErr(e => e.message)} ${in.offset}")
      |fn main(): Unit = {
      |  vl long = ByteReader(Bytes(128, 128, 128, 128, 128, 128, 128, 128, 128, 2))
      |  show("long", long, long.varint())
      |  vl most = ByteReader(Bytes(255, 255, 255, 255, 255, 255, 255, 255, 255, 1))
      |  show("most", most, most.varint())
      |  vl short = ByteReader(Bytes(128))
      |  show("short", short, short.varint())
      |  vl text = ByteReader(Bytes(3, 65))
      |  show("text", text, text.text())
      |  vl wrong = ByteReader(Bytes(1, 255))
      |  show("wrong", wrong, wrong.text())
      |  vl none = ByteReader(Bytes(1, 2, 3))
      |  show("int", none, none.int())
      |  show("take", none, none.take(-1).map(part => part.size))
      |  show("rest", none, none.take(3).map(part => part.size))
      |}""".stripMargin
  )(
    "long: Err(the number has more than 64 bits) 0",
    "most: Ok(-1) 10",
    "short: Err(the bytes end in the middle of a number) 0",
    "text: Err(the text is longer than the 1 bytes that are left) 0",
    "wrong: Err(these bytes are not text in UTF-8) 0",
    "int: Err(4 bytes don't fit in the 3 that are left) 0",
    "take: Err(-1 bytes don't fit in the 3 that are left) 0",
    "rest: Ok(3) 3"
  )
