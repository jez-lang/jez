package jez

import java.nio.file.Files

/** Printing decimal numbers with the fewest digits, and reading them, as Java 19 and later do. */
class DecimalSuite extends ProgramChecks:

  private val random = scala.util.Random(7)

  private val doubles = List(
    0.1, 1.0 / 3, 0.001, 9.999999999999998e-4, 9999999.999999998, 1e7, 123456789.125, 5e-324, 1e-323, 2.2250738585072014e-308, Double.MaxValue, 9007199254740993.0, 2e-3, 1e22, 1e23, 8.41e21, 2.0e-323
  ) ++ List.fill(200)(java.lang.Double.longBitsToDouble(random.nextLong())).filterNot(_.isNaN)

  testProgram(
    "a Double prints with the fewest digits and reads back as the same number",
    s"""fn main(): Unit = for (text : List(${doubles.map(value => s"\"$value\"").mkString(", ")})) print(text.toDouble)""".stripMargin
  )(doubles.map(value => s"Some($value)")*)

  // One of these lies closest to the middle between two numbers, and one has more digits than fit in a Long.
  private val hard = List("9007199254740993", "9007199254740993.00000000000000000001", "2.2250738585072011e-308", "2.4703282292062327e-324", "2.4703282292062328e-324", "0.1" + "0" * 400 + "1", "1" + "0" * 308, "1" + "0" * 309, "1e99999999999", "1e-99999999999", "-0.0", "+7E+2", "100000000000000000000000")

  testProgram(
    "reading rounds to the closest number",
    s"""fn main(): Unit = for (text : List(${hard.map(text => s"\"$text\"").mkString(", ")})) print(text.toDouble)"""
  )(hard.map(text => s"Some(${text.toDouble})")*)

  private val floats = List(0.1f, 1.0f / 3, 1.4e-45f, 3.4028235e38f, 16777216f, 1e7f, 0.001f, 1.17549435e-38f, 3.3554432e7f, 8.5899346e9f)

  testProgram(
    "a Float prints with the fewest digits",
    s"""fn main(): Unit = {
       |  vl values: List[Float] = List(${floats.map(value => BigDecimal(value.toDouble).bigDecimal.toPlainString).map(text => if text.contains(".") then text else s"$text.0").mkString(", ")})
       |  for (value : values) print(value)
       |}""".stripMargin
  )(floats.map(_.toString)*)

  // By way of a Double, this would be 1.0.
  private val file = Files.writeString(Files.createTempFile("jez", ".csv"), "x\n1.0000000596046447754\n0.1\n")
  file.toFile.deleteOnExit()

  testProgram(
    "a Float in a CSV file is rounded once",
    s"""record Row(x: Float)
       |fn main(): Unit = print(Dataset.readCsv[Row]("${Platform.written(file)}").map(_.toVector))""".stripMargin
  )("Ok(Vector(Row(1.0000001), Row(0.1)))")
