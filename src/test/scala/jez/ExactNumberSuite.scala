package jez

import jez.lower.BuildMode

/** `Decimal`. The comparison with Java's `BigDecimal` was run by hand. */
class ExactNumberSuite extends WorkerChecks:

  /** Prints each value on a line. */
  private def lines(setup: String, values: (String, String)*)(using munit.Location): Unit =
    val source = s"$setup\nfn main(): Unit = {\n${values.map((value, _) => s"  print($value)\n").mkString}}\n"
    for mode <- BuildMode.values do
      val outcome = run(source, mode)
      assertEquals((outcome.status, outcome.errors), (0, ""))
      assertNoDiff(outcome.output, values.map(_._2).mkString("", "\n", "\n"))

  private def number(text: String) = s"Decimal(\"$text\")"

  private def stops(code: String, message: String)(using munit.Location): Unit =
    for mode <- BuildMode.values do
      val outcome = run(s"fn main(): Unit = print($code)\n", mode)
      assert(outcome.status != 0, code)
      assert(outcome.errors.contains(message), outcome.errors)

  private def refused(code: String, message: String)(using munit.Location): Unit =
    val source = s"fn main(): Unit = {\n  vl p = Decimal(\"1.5\")\n  vl d = 0.5\n  vl s = \"1\"\n  $code\n}\n"
    val result: Either[String, Unit] = inFolder(folder => Compiler().compile("test.jez", source, BuildMode.values.head, folder.resolve("test")))
    val errors = result.left.getOrElse(fail(s"'$code' was accepted"))
    assert(errors.contains(message), errors)

  test("calculating") {
    lines("vl p = Decimal(\"19.99\")\nvl n = 3\nvl big = Decimal(\"12345678901234567890.123\")",
      "p * 3" -> "59.97",
      "n * p + 1" -> "60.97",
      "1 - p" -> "-18.99",
      "-p" -> "-19.99",
      "Decimal(\"0.1\") + Decimal(\"0.2\") == Decimal(\"0.3\")" -> "true",
      "Decimal(\"0.10\") + Decimal(\"0.005\")" -> "0.105",
      "big + big" -> "24691357802469135780.246",
      "big - big" -> "0.000",
      "big * p" -> "246790121235679012123.55877",
      "-big * 5L" -> "-61728394506172839450.615",
      "Decimal(9223372036854775807L) + 1" -> "9223372036854775808",
      "Decimal(-9223372036854775807L) - 5" -> "-9223372036854775812",
      "-Decimal(\"18446744073709551616\")" -> "-18446744073709551616",
      "Decimal(\"-7.5\") % 2" -> "-1.5",
      "7 % Decimal(\"2.25\")" -> "0.25",
      "Decimal(\"1.05\").pow(10)" -> "1.62889462677744140625",
      "Decimal(5).pow(0)" -> "1")
  }

  test("dividing and rounding") {
    lines("vl a = Decimal(\"2.5\")",
      "Decimal(10) / 3" -> "3.3333333333333333333333333333333333333",
      "Decimal(2) / 3" -> "0.66666666666666666666666666666666666667",
      "Decimal(10) / 4" -> "2.5",
      "Decimal(\"1.00\") / 2" -> "0.50",
      "Decimal(\"6.00\") / 2" -> "3.00",
      "1 / Decimal(\"0.001\")" -> "1000",
      "Decimal(20).divide(3, 2)" -> "6.67",
      "Decimal(20).divide(3, 2, Down)" -> "6.66",
      "a.round()" -> "2",
      "Decimal(\"3.5\").round()" -> "4",
      "Rounding.values.map(r => a.round(0, r))" -> "Vector(2, 3, 2, 3, 2, 3, 2)",
      "Rounding.values.map(r => (-a).round(0, r))" -> "Vector(-2, -3, -2, -3, -2, -2, -3)",
      "Decimal(5).round(2)" -> "5.00",
      "Decimal(\"1250\").round(-2)" -> "1200",
      "Decimal(\"0.12345678901234567890123456789012345678\") * Decimal(\"0.1\")" -> "0.01234567890123456789012345678901234568")
  }

  test("comparing") {
    lines("vl p = Decimal(\"5.00\")\nvl n = 5",
      "p == 5" -> "true",
      "n == p" -> "true",
      "p != n" -> "false",
      "p > 4 && 4 < p && p >= n && p <= 5L" -> "true",
      "p between 5 and 6" -> "true",
      "p between 5- and 6" -> "false",
      "Decimal(\"-0.5\") < Decimal(\"-0.05\")" -> "true",
      "Decimal(\"99999999999999999999999999999999999999\") > Decimal(\"0.00000000000000000000000000000000000001\")" -> "true",
      "Set(p, Decimal(5), Decimal(\"5.0\")).size" -> "1",
      "Map(p -> 1)[Decimal(5)]" -> "1",
      "Vector(Decimal(3), Decimal(\"1.5\"), Decimal(\"2.25\")).sorted" -> "Vector(1.5, 2.25, 3)",
      "Vector(p, 2, Decimal(\"0.1\")).sum" -> "7.10",
      "Vector(p, 2).parallel.sum" -> "7.00",
      "Vector[Decimal]().sum" -> "0",
      "Vector(p, 2).max" -> "5.00")
  }

  test("converting") {
    lines("vl n = 3",
      "\"0.10\".toDecimal" -> "Some(0.10)",
      "\"-1.5e3\".toDecimal" -> "Some(-1500)",
      "\"1,5\".toDecimal" -> "None",
      "\"NaN\".toDecimal" -> "None",
      "\"1e39\".toDecimal" -> "None",
      "Decimal.parse(\"x\").mapErr(_.message)" -> "Err('x' is not a number)",
      "Decimal.parse(\"1e39\").mapErr(_.message)" -> "Err('1e39' needs more than 38 digits)",
      number("1.5e3") -> "1500",
      number("-.50") -> "-0.50",
      "Decimal(n)" -> "3",
      "n.toDecimal / 2" -> "1.5",
      "0.1.toDecimal" -> "0.1",
      "0.1f.toDecimal" -> "0.1",
      "1e20.toDecimal" -> "100000000000000000000",
      "Decimal(\"-2.9\").toInt" -> "-2",
      "Decimal(\"9223372036854775807.5\").toLong" -> "9223372036854775807",
      "Decimal(\"0.1\").toDouble" -> "0.1",
      "Decimal(\"1.500\").trimmed" -> "1.5",
      "Decimal(\"1.500\").scale" -> "3",
      "\"${Decimal(\"-2\").abs} ${Decimal(\"-2\").sign} ${Decimal(0).isZero} ${Decimal(\"-2\").isNegative} ${Decimal(\"2.0\").isWhole}\"" -> "2 -1 true true true")
  }

  test("results that don't fit") {
    val most = number("9" * 38)
    stops(s"$most + 1", "test.jez:1:25: the result has more than the 38 digits of a Decimal")
    stops(s"$most * 10", "the result has more than the 38 digits of a Decimal")
    stops("Decimal(1) / 0", "division by zero")
    stops("Decimal(1) % 0", "division by zero")
    stops("Decimal(1).divide(3, 39)", "0 to 38 digits behind the point, not 39")
    stops("Decimal(3000000000L).toInt", "3000000000 doesn't fit in an Int")
    stops(s"$most.toLong", "doesn't fit in a Long")
    stops("(0.0 / 0.0).toDecimal", "NaN can't be a Decimal")
  }

  test("mistakes that the compiler finds") {
    refused("print(p * d)", "'*' needs the same type on both sides, but has Decimal and Double. Convert the Double with '.toDecimal'")
    refused("print(p == d)", "Convert the Double with '.toDecimal'")
    refused("print(p * 0.20)", "this number is not exact. Write Decimal(\"0.20\")")
    refused("print(Decimal(0.25))", "a Double is not exact. Write it as a text, as in Decimal(\"0.25\")")
    refused("print(Decimal(s))", "this needs a text that is written here")
    refused("print(Decimal(\"1,5\"))", "\"1,5\" is not a number")
    refused("print(Decimal(\"1e40\"))", "\"1e40\" needs more than 38 digits")
    refused("vl x: Decimal = d", "expected Decimal, found Double. Convert it with '.toDecimal'")
    refused("vl x: Double = p", "expected Double, found Decimal. Convert it with '.toDouble'")
    refused("print(p & 1)", "'&' doesn't work on Decimal")
  }

  test("a type of the program with this name") {
    lines("record Decimal(text: String)\nenum Rounding {\n  case Up\n}", "Decimal(\"x\")" -> "Decimal(x)", "Rounding.Up" -> "Up")
  }

  test("JSON, YAML and HOCON") {
    lines("import jez.json.{Json, toJson}\nimport jez.yaml.{Yaml, toYaml}\nimport jez.hocon.Hocon\nrecord Item(name: String, price: Decimal, off: Decimal+ = None)",
      "Item(\"a\", Decimal(\"0.10\"), Some(Decimal(5))).toJson()" -> """{"name":"a","price":0.10,"off":5}""",
      "Item(\"a\", Decimal(\"0.10\")).toYaml()" -> "name: a\nprice: 0.10\n\"off\": null\n",
      "Json.read[Item](\"{\\\"name\\\":\\\"a\\\",\\\"price\\\":12345678901234567890.10}\")" -> "Ok(Item(a, 12345678901234567890.10, None))",
      "Json.read[Item](\"{\\\"name\\\":\\\"a\\\",\\\"price\\\":\\\"1\\\"}\").mapErr(_.message)" -> "Err(price: expected a number, found \"1\" (line 1, column 21))",
      "Json.read[Vector[Decimal]](\"[1, 1e99]\").mapErr(_.message)" -> "Err([1]: 1e99 doesn't fit in a Decimal, which has 38 digits (line 1, column 5))",
      "Json.read[Map[Decimal, Int]](\"{\\\"1.5\\\":2}\")" -> "Ok(Map(1.5 -> 2))",
      "Json.parse(\"{\\\"p\\\":0.12345678901234567890123}\").map(j => j.p.as[Decimal])" -> "Ok(Ok(0.12345678901234567890123))",
      "Yaml.read[Item](\"name: a\\nprice: 1.10\")" -> "Ok(Item(a, 1.10, None))",
      "Yaml.read[Item](\"name: a\\nprice: .nan\").isErr" -> "true",
      "Hocon.read[Item](\"name = a, price = \\\"1.10\\\"\")" -> "Ok(Item(a, 1.10, None))")
  }

  test("Datasets") {
    val file = java.nio.file.Files.createTempDirectory("jez-decimal").resolve("items.csv")
    lines("record Item(name: String, price: Decimal, off: Decimal+ = None)\nvl items = Vector(Item(\"a\", Decimal(\"19.99\")), Item(\"b\", 5, Some(Decimal(\"0.10\"))), Item(\"a\", Decimal(\"0.02\")))",
      s"items.toDataset.writeCsv(\"${Platform.written(file)}\")" -> "Ok(())",
      s"Dataset.readCsv[Item](\"${Platform.written(file)}\").map(_.toVector == items)" -> "Ok(true)",
      "items.toDataset.groupBy(_.name).agg(sum(price), avg(price), max(price)).toVector" -> "Vector((20.01, 10.005, 19.99), (5, 5, 5))",
      "items.toDataset.map((name, sum(price).over(Window.partitionBy(name)))).toVector" -> "Vector((a, 20.01), (b, 5), (a, 20.01))",
      "items.toDataset.agg(countDistinct(price), min(price))" -> "Dataset((3, 0.02))",
      "items.toDataset.sorted(price).map(price).toVector" -> "Vector(0.02, 5, 19.99)")
    assertNoDiff(java.nio.file.Files.readString(file), "name,price,off\na,19.99,\nb,5,0.10\na,0.02,\n")
  }
