package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** `Byte`, `Short` and `Bytes`. */
class ByteSuite extends ProgramChecks:

  private def testErrors(name: String, source: String)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") {
      val executable = Files.createTempFile("jez-test", "")
      val errors =
        try Compiler().compile("test.jez", source, BuildMode.Development, executable, Packages.none).left.getOrElse("")
        finally Files.deleteIfExists(executable): Unit
      assertEquals(errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
    }

  testProgram(
    "calculations give an Int",
    """record Small(a: Byte, b: Short, c: Byte+)
      |fn twice[T](x: T): List[T] = List(x, x)
      |fn main(): Unit = {
      |  vl a: Byte = 100
      |  vl b: Short = 30000
      |  print("${a + a} ${a * b} ${-a} ${~a} ${a << 2} ${a / 7}")
      |  vl wide: Long = a.toLong + b.toLong
      |  print(wide)
      |  print(a > 99 && a == 100 && a != 5)
      |  print(a match { case 100 => "hundred"; case _ => "other" })
      |  print(Small(a, b, Some(3)) == Small(100, 30000, Some(3)))
      |  print(Small(a, b, None).copy(c = Some(-1)))
      |  print(twice(b))
      |  print((a.toString + b.toString).size)
      |}""".stripMargin
  )("200 3000000 -100 -101 400 14", "30100", "true", "hundred", "true", "Small(100, 30000, Some(-1))", "List(30000, 30000)", "8")

  testProgram(
    "conversions",
    """fn main(): Unit = {
      |  vl ff: Byte = 0xFF
      |  vl high: Short = 0xFFFF
      |  print("$ff ${ff.toUnsigned} $high ${high.toUnsigned}")
      |  print("${127.toByte} ${(-128).toByte} ${3.9.toByte} ${300L.toShort} ${ff.toShort} ${ff.toDouble}")
      |  print("${255.lowByte} ${256.lowByte} ${(-1).lowByte.toUnsigned}")
      |}""".stripMargin
  )("-1 255 -1 65535", "127 -128 3 300 -1 -1.0", "-1 0 255")

  test("a conversion that doesn't fit stops a development build") {
    val source = "fn main(): Unit = {\n  vl big = 300\n  print(big.toByte)\n}"
    assertEquals(run(source, BuildMode.Development).errors.linesIterator.next(), "test.jez:3:9: the result doesn't fit in Byte")
    assertEquals(run(source, BuildMode.Release), Outcome(0, "44\n", ""))
  }

  testProgram(
    "in collections",
    """fn main(): Unit = {
      |  vl bytes = List[Byte](3, -1, 2)
      |  print(bytes.sorted)
      |  print(bytes.max)
      |  print(bytes.toSet.contains(2))
      |  print(bytes.map(_.toInt).sum)
      |  print(Map[Byte, Short](1 -> 2, 3 -> 4)[3])
      |  vl array = Array.fill[Short](3, 7)
      |  array[1] = -7
      |  print(array.toList)
      |  vl more = MtVector[Byte](1)
      |  for (i : 2 to 5) more.add(i.toByte)
      |  print(more)
      |}""".stripMargin
  )("List(-1, 2, 3)", "3", "true", "4", "4", "List(7, -7, 7)", "MtVector(1, 2, 3, 4, 5)")

  testErrors(
    "numbers that don't fit, and types that differ",
    """fn main(): Unit = {
      |  vl a: Byte = 300
      |  vl b: Byte = 1
      |  vl c: Byte = b + b
      |  vl d = 5
      |  print(b == d)
      |  print(List(b).sum)
      |}""".stripMargin
  )(
    "test.jez:2:16: this number doesn't fit in Byte",
    "test.jez:4:16: expected Byte, found Int. Convert it with '.toByte'",
    "test.jez:6:9: '==' needs the same type on both sides, but has Byte and Int. Convert one of them, for example with '.toInt'",
    "test.jez:7:9: 'sum' doesn't work here, because a sum of Byte hardly ever fits in a Byte. Use 'map(_.toInt)' first"
  )

  testProgram(
    "Bytes is a Vector[Byte] with methods for text, hexadecimal digits and Base64",
    """record Blob(name: String, content: Bytes)
      |fn size(bytes: Bytes): Int = bytes.size
      |fn main(): Unit = {
      |  vl bytes = "żółw 🐢".toBytes
      |  print(bytes)
      |  print(bytes.toHex)
      |  print(bytes.toBase64())
      |  print(bytes.toText)
      |  print(Bytes.fromHex("C5BC").map(_.toText))
      |  print(size(Bytes()) + size(Vector[Byte](1, 2)))
      |  print(Blob("a", Bytes(1, 0xFF)) == Blob("a", Vector[Byte](1, -1)))
      |  print((bytes.take(2) + Bytes(33)).toText)
      |  print(Map(bytes -> 1).contains("żółw 🐢".toBytes))
      |  print(Bytes(0xFB, 0xFF).toBase64() + " " + Bytes(0xFB, 0xFF).toBase64(forUrl = true))
      |}""".stripMargin
  )(
    "Vector(-59, -68, -61, -77, -59, -126, 119, 32, -16, -97, -112, -94)",
    "c5bcc3b3c5827720f09f90a2",
    "xbzDs8WCdyDwn5Ci",
    "Ok(żółw 🐢)",
    "Ok(Ok(ż))",
    "2",
    "true",
    "Ok(ż!)",
    "true",
    "+/8= -_8"
  )

  testProgram(
    "every length survives Base64 and hexadecimal digits",
    """fn main(): Unit = {
      |  mt bytes = Bytes()
      |  mt good = 0
      |  for (i : 0 until 600) {
      |    vl plain = Bytes.fromBase64(bytes.toBase64())
      |    vl url = Bytes.fromBase64(bytes.toBase64(forUrl = true))
      |    vl hex = Bytes.fromHex(bytes.toHex)
      |    if (plain == Ok(bytes) && url == Ok(bytes) && hex == Ok(bytes)) good += 1
      |    bytes = bytes.append((i * 37).lowByte)
      |  }
      |  print(good)
      |}""".stripMargin
  )("600")

  testProgram(
    "texts that are not Base64 or hexadecimal digits",
    """fn main(): Unit = {
      |  print(List("a", "Zg=", "Zh==", "Zm9*", "====", "Zg==Zg==", "Z g=").exists(Bytes.fromBase64(_).isOk))
      |  print(Bytes.fromBase64("Zg"))
      |  print(Bytes.fromBase64("*").mapErr(_.message))
      |  print(List("a", "0g", "ż").exists(Bytes.fromHex(_).isOk))
      |  print(Bytes.fromHex("").mapErr(_.message))
      |  print(Bytes.fromHex("x").mapErr(_.message))
      |}""".stripMargin
  )(
    "false",
    "Ok(Vector(102))",
    "Err(this is not a text in Base64)",
    "false",
    "Ok(Vector())",
    "Err(this is not a text of pairs of hexadecimal digits)"
  )

  // The check goes through 16 bytes at once, so the wrong byte stands at each place of such a part.
  testProgram(
    "bytes that are not text",
    """fn main(): Unit = {
      |  mt found = 0
      |  for (size : 1 to 40) for (i : 0 until size) {
      |    vl wrong = Array.tabulate[Byte](size, at => if (at == i) -1 else 97).toVector
      |    if (!wrong.toText.isOk) found += 1
      |  }
      |  print(found)
      |  vl wrong = List("c0af", "eda080", "f4908080", "e282", "80", "61616161616161616161616161616161c5")
      |  print(wrong.map(hex => Bytes.fromHex(hex).map(_.toText.isOk) == Ok(false)))
      |  print(Bytes(0xC3).toText.mapErr(_.message))
      |}""".stripMargin
  )("820", "List(true, true, true, true, true, true)", "Err(these bytes are not text in UTF-8)")

  testErrors(
    "wrong uses of Bytes",
    """fn main(): Unit = {
      |  vl a = Bytes[Int](1)
      |  vl b = Bytes(300)
      |  print(Bytes)
      |  print(Bytes.nothing())
      |  print(Vector(1).toHex)
      |}""".stripMargin
  )(
    "test.jez:2:10: 'Bytes' takes no type arguments",
    "test.jez:3:16: this number doesn't fit in Byte",
    "test.jez:4:9: 'Bytes' is a type. Create a value with parentheses",
    "test.jez:5:9: 'Bytes' has no 'nothing'",
    "test.jez:6:9: Vector[Int] has no member 'toHex'"
  )
