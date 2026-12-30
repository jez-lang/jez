package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** Reading and writing CSV, also with several threads. */
class CsvSuite extends WorkerChecks:

  private val types =
    """import jez.io.File
      |import jez.time.*
      |enum Kind { case Tea, Pot }
      |record Row(id: Int, name: String, price: Double, day: Date, at: DateTime, moment: Instant+, kind: Kind, isNew: Bool, note: String+)
      |fn show[T](result: Result[Dataset[T], Error]): Unit = result match {
      |  case Ok(rows)   => print(rows.size)
      |  case Err(error) => print(error.message.replace("FOLDER/", ""))
      |}
      |""".stripMargin

  private val header = "id,name,price,day,at,moment,kind,isNew,note\n"

  /** Some rows have quotes, delimiters and line breaks in their texts. */
  private def row(i: Int): String =
    val name = if i % 7 == 0 then s"\"a \"\"$i\"\", b\nc\"" else if i % 11 == 0 then "Zoë" else s"name $i"
    val moment = if i % 3 == 0 then "" else "2026-03-04T05:06:07.500Z"
    val note = if i % 5 == 0 then "" else if i % 13 == 0 then "\"\"" else "x" * (i % 40 + 1)
    s"$i,$name,${i % 1000}.${i % 9 + 1},2026-${10 + i % 3}-${10 + i % 20},2026-01-02T${10 + i % 13}:30,$moment,${if i % 2 == 0 then "Tea" else "Pot"},${i % 4 == 0},$note\n"

  /** The line of a row, where the ones with a line break count as two. */
  private def lineOf(i: Int): Int = i + 2 + (0 until i).count(_ % 7 == 0)

  private def program(folder: java.nio.file.Path, body: String): String =
    s"${types}fn main(): Unit = {\n${body.stripMargin}\n}\n".replace("FOLDER", Platform.written(folder))

  private val copying =
    """vl rows = Dataset.readCsv[Row]("FOLDER/in.csv").getOrElse(List[Row]().toDataset)
      |print(rows.size)
      |print(rows.filter(isNew).map(id.toLong).toVector.sum)
      |print(rows.writeCsv("FOLDER/out.csv"))
      |print(File("FOLDER/out.csv").read().getOrElse("") == File("FOLDER/in.csv").read().getOrElse("none"))
      |show(Dataset.readCsv[Row]("FOLDER/broken.csv"))
      |show(Dataset.readCsv[Row]("FOLDER/broken.csv", ignoreInvalidRows = true))
      |show(Dataset.readCsv[Row]("FOLDER/open.csv"))"""

  private def writeFiles(folder: java.nio.file.Path, count: Int): String =
    val rows = (0 until count).map(row)
    val late = count - count / 10
    Files.writeString(folder.resolve("in.csv"), rows.mkString(header, "", ""))
    Files.writeString(folder.resolve("broken.csv"), rows.updated(late, row(late).replace("2026-01-02T", "2026-13-02T")).updated(late + 500, "1,2\n").mkString(header, "", ""))
    Files.writeString(folder.resolve("open.csv"), rows.updated(late, "\"" + row(late).replace("\"", "")).mkString(header, "", ""))
    val sum = (0 until count).filter(_ % 4 == 0).map(_.toLong).sum
    val wrongTime = s"2026-13-02T${10 + late % 13}:30"
    s"$count\n$sum\nOk(())\ntrue\nbroken.csv:${lineOf(late)}: '$wrongTime' in the column 'at' is not a DateTime\n${count - 2}\n"

  test("rows are the same with any number of threads, and after writing them") {
    inFolder { folder =>
      val expected = writeFiles(folder, 30000)
      for mode <- BuildMode.values do
        val outcomes = runWith(program(folder, copying), mode, List(1, 2, 8))
        assertEquals((outcomes.head.status, outcomes.head.errors), (0, ""), mode)
        assert(outcomes.head.output.startsWith(expected), outcomes.head.output)
        for outcome <- outcomes.tail do assertEquals(outcome, outcomes.head, mode)
    }
  }

  test("reading and writing have no races") {
    inFolder { folder =>
      writeFiles(folder, 30000)
      val outcomes = runWith(program(folder, copying), BuildMode.Release, List(1, 4), List("-fsanitize=thread"))
      assertEquals(outcomes.last, outcomes.head)
      assertEquals(outcomes.head.errors, "")
    }
  }

  test("a file that is larger than what is read at once") {
    inFolder { folder =>
      val expected = writeFiles(folder, 450000)
      assert(Files.size(folder.resolve("in.csv")) > (40 << 20))
      val outcomes = runWith(program(folder, copying), BuildMode.Release, List(1, 8))
      assert(outcomes.head.output.startsWith(expected), outcomes.head.output)
      assertEquals(outcomes.last, outcomes.head)
    }
  }

  test("a row that is larger than what is read at once") {
    inFolder { folder =>
      val long = "\"" + "a,\n" * 12000000 + "\""
      Files.writeString(folder.resolve("long.csv"), s"id,text\n1,x\n2,$long\n3,y\n")
      val source = """record Entry(id: Int, text: String)
        |fn main(): Unit = print(Dataset.readCsv[Entry]("FOLDER/long.csv").map(rows => rows.map((id, text.size)).toVector))
        |""".stripMargin.replace("FOLDER", Platform.written(folder))
      assertEquals(runWith(source, BuildMode.Release, List(1, 8)).map(_.output).distinct, List("Ok(Vector((1, 1), (2, 36000000), (3, 1)))\n"))
    }
  }

  test("columns of all kinds of numbers") {
    inFolder { folder =>
      val source =
        s"""import jez.io.*
           |record Numbers(a: Float, b: Float+, c: Long, d: Byte, e: Short, f: UInt, g: Decimal, h: ULong, i: Half+)
           |fn main(): Unit = {
           |  vl file = File("${Platform.written(folder)}/n.csv")
           |  vl rows = List(Numbers(1.5.toFloat, None, -5L, 200, -3, 4000000000, Decimal("0.10"), 18446744073709551615, Some(0.1)), Numbers(0.1.toFloat, Some(2.0.toFloat), 7L, 0, 9, 1, Decimal("2"), 0, None)).toDataset
           |  print(rows.writeCsv(file))
           |  printil(file.read().getOrElse("?"))
           |  print(Dataset.readCsv[Numbers](file).map(_.toVector == rows.toVector))
           |}""".stripMargin
      for mode <- BuildMode.values do
        val outcome = runWith(source, mode, List(1)).head
        assertEquals((outcome.status, outcome.errors), (0, ""))
        assertNoDiff(outcome.output, "Ok(())\na,b,c,d,e,f,g,h,i\n1.5,,-5,200,-3,4000000000,0.10,18446744073709551615,0.1\n0.1,2.0,7,0,9,1,2,0,\nOk(true)")
    }
  }

  test("special values, delimiters and names") {
    inFolder { folder =>
      val source =
      """import jez.io.*
        |import jez.time.*
        |enum Size { @name("s") case Small
        |  @name("l") @alias("big") case Large }
        |record R(id: Int, size: Size+, day: Date+, @name("full name") text: String, x: Double, c: Char)
        |record S(a: String+)
        |record N(a: Int, inner: S)
        |fn show[T](result: Result[T, Error]): Unit = print(result.mapErr(_.message.replace("FOLDER/", "")))
        |fn main(): Unit = {
        |  vl f = "FOLDER"
        |  vl rows = List(R(1, Some(Size.Small), None, "a,b \"q\"\nz", 0.0 / 0.0, '"'), R(2, None, Some(Date(2026, 2, 28)), "", 1.0 / 0.0, ',')).toDataset
        |  vl file = File("$f/r.csv")
        |  show(rows.writeCsv(file))
        |  printil(file.read().getOrElse("?"))
        |  show(Dataset.readCsv[R](file))
        |  show(rows.writeCsv(path = "$f/r.csv", delimiter = "1", header = false, nullValue = "2"))
        |  printil(file.read().getOrElse("?"))
        |  show(Dataset.readCsv[R](file, "1", header = false, nullValue = "2"))
        |  show(List(S(None), S(Some("")), S(Some("x"))).toDataset.writeCsv(file))
        |  show(List(S(None), S(Some("")), S(Some("NA"))).toDataset.writeCsv(file, nullValue = "NA"))
        |  printil(file.read().getOrElse("?"))
        |  show(Dataset.readCsv[S](file, nullValue = "NA"))
        |  show(rows.groupBy(size).agg(size, count(), sum(x) as total).writeCsv(file))
        |  printil(file.read().getOrElse("?"))
        |  show(List(1, 2).toDataset.writeCsv(file))
        |  printil(file.read().getOrElse("?"))
        |  show(rows.filter(id > 5).writeCsv(file))
        |  printil(file.read().getOrElse("?"))
        |  show(rows.writeCsv("$f/none/x.csv"))
        |  show(rows.writeCsv(file, nullValue = ","))
        |  show(rows.map(id).writeCsv("/dev/stdout"))
        |}""".stripMargin.replace("FOLDER", Platform.written(folder))
      for mode <- BuildMode.values do
        val outcome = runWith(source, mode, List(4)).head
        assertEquals((outcome.status, outcome.errors), (0, ""))
        assertNoDiff(outcome.output, CsvSuite.special)
      // Nothing is left of files that aren't complete.
      val names = scala.util.Using.resource(Files.list(folder))(_.map(_.getFileName.toString).toArray.toList)
      assertEquals(names, List("r.csv"))
    }
  }

object CsvSuite:
  private val special: String = List(
    "Ok(())",
    "id,size,day,full name,x,c",
    "1,s,,\"a,b \"\"q\"\"",
    "z\",NaN,\"\"\"\"",
    "2,,2026-02-28,,Infinity,\",\"",
    "Ok(Dataset(R(1, Some(Small), None, a,b \"q\"",
    "z, NaN, \"), R(2, None, Some(2026-02-28), , Infinity, ,)))",
    "Ok(())",
    "\"1\"1s121\"a,b \"\"q\"\"",
    "z\"1NaN1\"\"\"\"",
    "\"2\"1212026-02-2811Infinity1,",
    "Ok(Dataset(R(1, Some(Small), None, a,b \"q\"",
    "z, NaN, \"), R(2, None, Some(2026-02-28), , Infinity, ,)))",
    "Err(a missing value in the only column would be an empty line. Choose a 'nullValue')",
    "Ok(())",
    "a",
    "NA",
    "\"\"",
    "\"NA\"",
    "Ok(Dataset(S(None), S(Some()), S(Some(NA))))",
    "Ok(())",
    "size,column2,total",
    "s,1,NaN",
    ",1,Infinity",
    "Ok(())",
    "value",
    "1",
    "2",
    "Ok(())",
    "id,size,day,full name,x,c",
    "Err(can't write 'none/x.csv': No such file or directory)",
    "Err(the 'nullValue' can't have quotes, line breaks or the delimiter in it)",
    "id",
    "1",
    "2",
    "Ok(())"
  ).mkString("", "\n", "\n")
