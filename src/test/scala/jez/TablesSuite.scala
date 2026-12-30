package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** Rows whose columns are only known while the program runs, in `jez.tables`. */
class TablesSuite extends WorkerChecks:

  private val files = Map(
    "in.csv" -> """name,age,city,zip,score,active,when
      |Ann,30,Oslo,0150,1.5,true,2026-01-02
      |Bo,41,,0250,2,false,2026-02-03
      |"Cy, Jr",17,Rome,00100,3.25,true,2026-03-04""".stripMargin,
    "lines.jsonl" -> "{\"name\":\"Ann\",\"age\":30}\n{\"name\":\"Bo\",\"age\":41,\"city\":\"Oslo\"}\n",
    "h.csv" -> "a,b\n",
    "e.csv" -> "",
    "tw.csv" -> "a,a\n1,2\n",
    "nh.csv" -> "1,x\n,y\n",
    "m.jsonl" -> "{\"a\":1,\"b\":[1,2]}\n{\"a\":2.5,\"c\":\"x\"}\n7\n",
    "big.csv" -> "n,z\n12345678901234567890,1e3\n1,2\n",
    "part-1.csv" -> "a\n1\n",
    "part-2.csv" -> "a\n2.5\n",
    "ids.jsonl" -> "{\"x\":1,\"id\":9007199254740993}\n{\"x\":\"2\",\"id\":0.5}\n{\"id\":-9007199254740993}\n{\"id\":9223372036854775807}\n",
    "di.jsonl" -> "{\"id\":0.5}\n{\"id\":9007199254740993}\n",
    "forms.jsonl" -> "{\"n\":1,\"t\":\"007\",\"b\":true}\n{\"n\":\"2\",\"t\":7,\"b\":\"false\"}\n{\"n\":3,\"t\":\"x\",\"b\":false,\"more\":4}\n{\"n\":\"4\",\"t\":true,\"b\":true,\"more\":\"5\"}\n",
    "wrong.jsonl" -> "{\"n\":1,\"t\":\"a\",\"b\":true}\n{\"n\":\"2\",\"t\":\"b\",\"b\":true}\n{\"n\":\"3\",\"t\":4,\"b\":5}\n",
    "other-1.csv" -> "a\n1\n",
    "other-2.csv" -> "b\n1\n"
  )

  private def check(name: String, source: String)(output: String)(using munit.Location): Unit = test(name) {
    val folder = Files.createTempDirectory("jez-tables")
    for (file, text) <- files do Files.writeString(folder.resolve(file), text)
    for mode <- BuildMode.values; outcome <- runWith(source.replace("FOLDER", Platform.written(folder)), mode, List(1, 4)) do
      assertEquals(outcome.copy(output = outcome.output.replace(s"${Platform.written(folder)}/", "")), Outcome(0, output + "\n", ""), s"$mode")
  }

  check(
    "steps, types and files",
    """import jez.tables.*
      |import jez.json.*
      |import jez.time.Date
      |import jez.io.*
      |
      |record Visit(name: String, age: Int, city: String+, when: Date)
      |record Loose(name: String, age: String, score: Double)
      |record Wrong(name: Int, agee: Int, city: String)
      |
      |fn main(): Result[Unit, Error] = {
      |  vl table = Dataset.readCsv[Row]("FOLDER/in.csv")?
      |  print(table.columns)
      |  print(table.show())
      |  print(table)
      |  print(table.filter(r => r["age"] >= 18).size)
      |  print(table.filter(r => 18 < r["age"] && r["city"] == "Oslo").size)
      |  print(table.filter(r => r["age"].as[Int].exists(_ >= 18)).map(r => r[0].as[String]))
      |  print(table.filter(r => r["score"] == 2).map(r => r["name"].toString))
      |  print(table.filter(r => r["city"] != "Oslo").size)
      |  print(table.sortBy("age").column("name"))
      |  print(table.sortBy("city", reverse = true).select("city", "age").show())
      |  print(table.to[Visit]?)
      |  print(table.to[Loose]?)
      |  print(table.to[Wrong].mapErr(_.message))
      |  print(table.groupBy(r => r["active"]).agg(sum(r => r["age"].or(0)), count()))
      |  print(table.map(r => r.get("nope")))
      |  table.filter(r => r["age"] < 40).writeCsv("FOLDER/out.csv")?
      |  printil(File("FOLDER/out.csv").read()?)
      |  table.writeJsonl("FOLDER/out.jsonl")?
      |  printil(File("FOLDER/out.jsonl").read()?)
      |  print(Dataset.readJsonl[Row]("FOLDER/lines.jsonl")?.columns)
      |  print(Dataset.readCsv[Row]("FOLDER/in.csv", types = false)?.columns)
      |  print(Dataset.readCsv[Row]("FOLDER/nix.csv").mapErr(_.message))
      |  print(table.map(r => r["when"].as[Date]).toVector)
      |  for (row : table.take(1)) print(row)
      |  Ok(())
      |}""".stripMargin
  )("""Vector(name: String, age: Int, city: String+, zip: String, score: Double, active: Bool, when: String)
      |name    age  city  zip    score  active  when
      |------  ---  ----  -----  -----  ------  ----------
      |Ann      30  Oslo  0150     1.5  true    2026-01-02
      |Bo       41        0250     2.0  false   2026-02-03
      |Cy, Jr   17  Rome  00100   3.25  true    2026-03-04
      |Dataset(Row(name: Ann, age: 30, city: Oslo, zip: 0150, score: 1.5, active: true, when: 2026-01-02), Row(name: Bo, age: 41, city: , zip: 0250, score: 2.0, active: false, when: 2026-02-03), Row(name: Cy, Jr, age: 17, city: Rome, zip: 00100, score: 3.25, active: true, when: 2026-03-04))
      |2
      |1
      |Dataset(Some(Ann), Some(Bo))
      |Dataset(Bo)
      |2
      |Vector(Cy, Jr, Ann, Bo)
      |city  age
      |----  ---
      |Rome   17
      |Oslo   30
      |       41
      |Dataset(Visit(Ann, 30, Some(Oslo), 2026-01-02), Visit(Bo, 41, None, 2026-02-03), Visit(Cy, Jr, 17, Some(Rome), 2026-03-04))
      |Dataset(Loose(Ann, 30, 1.5), Loose(Bo, 41, 2.0), Loose(Cy, Jr, 17, 3.25))
      |Err(row 1: name: expected a whole number, found "Ann"; the key 'agee' is missing)
      |Dataset((47, 2), (41, 1))
      |Dataset(None, None, None)
      |name,age,city,zip,score,active,when
      |Ann,30,Oslo,0150,1.5,true,2026-01-02
      |"Cy, Jr",17,Rome,00100,3.25,true,2026-03-04
      |{"name":"Ann","age":30,"city":"Oslo","zip":"0150","score":1.5,"active":true,"when":"2026-01-02"}
      |{"name":"Bo","age":41,"zip":"0250","score":2.0,"active":false,"when":"2026-02-03"}
      |{"name":"Cy, Jr","age":17,"city":"Rome","zip":"00100","score":3.25,"active":true,"when":"2026-03-04"}
      |Vector(name: String, age: Int, city: String+)
      |Vector(name: String, age: String, city: String+, zip: String, score: String, active: String, when: String)
      |Err(can't read 'nix.csv': No such file or directory)
      |Vector(Some(2026-01-02), Some(2026-02-03), Some(2026-03-04))
      |Row(name: Ann, age: 30, city: Oslo, zip: 0150, score: 1.5, active: true, when: 2026-01-02)""".stripMargin)

  check(
    "files without rows, wrong ones, several ones, and comparisons",
    """import jez.tables.*
      |fn main(): Unit = {
      |  for (f : List("h.csv", "e.csv", "tw.csv", "big.csv")) Dataset.readCsv[Row]("FOLDER/$f") match {
      |    case Ok(t) => print("$f ${t.columns} ${t.size}\n${t.show()}")
      |    case Err(e) => print(e.message)
      |  }
      |  print(Dataset.readCsv[Row]("FOLDER/nh.csv", header = false).map(_.show()))
      |  print(Dataset.readJsonl[Row]("FOLDER/m.jsonl").map(_.show()))
      |  vl t = Dataset.readCsv[Row]("FOLDER/in.csv").getOrElse(List[Row]().toDataset)
      |  print(t.filter(r => r["age"] == any(30, 17)).size)
      |  print(t.filter(r => r["age"] between 18 and 35).size)
      |  print(t.filter(r => 10 < r["age"] < 35).size)
      |  print(t.filter(r => r[-1] == "2026-01-02").size)
      |  print(t.top(1, r => r["age"]).column("name"))
      |  print(t.join(t, (a, b) => a["name"] == b["name"]).size)
      |  print(Dataset.readCsv[Row]("FOLDER/part-*.csv").map(_.column("a")))
      |  print(Dataset.readCsv[Row]("FOLDER/other-*.csv").mapErr(_.message))
      |}""".stripMargin
  )("""h.csv Vector() 0
      |(no rows)
      |e.csv is empty, but needs a header
      |tw.csv:1: the header has the column 'a' twice
      |big.csv Vector(n: String, z: Double) 2
      |n                          z
      |--------------------  ------
      |12345678901234567890  1000.0
      |1                        2.0
      |Ok(column1  column2
      |-------  -------
      |      1  x
      |         y)
      |Ok(  a  b      c  value
      |---  -----  -  -----
      |1.0  [1,2]
      |2.5         x
      |                   7)
      |2
      |1
      |2
      |1
      |Vector(Cy, Jr)
      |3
      |Ok(Vector(1.0, 2.5))
      |Err(other-2.csv has other columns than the files before it: b)""".stripMargin)

  check(
    "numbers that a Double can't hold, and columns whose values have several forms",
    """import jez.tables.*
      |import jez.json.*
      |import jez.io.*
      |record Form(n: Int, t: String, b: Bool, more: Int+)
      |fn main(): Result[Unit, Error] = {
      |  vl ids = Dataset.readJsonl[Row]("FOLDER/ids.jsonl")?
      |  print("${ids.columns} ${ids.column("id")} ${ids.column("id")[0].as[Long]}")
      |  print(ids.select("id").filter(r => r["id"] == 9007199254740993L).size)
      |  print(Dataset.readJsonl[Row]("FOLDER/di.jsonl")?.column("id"))
      |  ids.writeJsonl("FOLDER/copy.jsonl")?
      |  print(File("FOLDER/copy.jsonl").read()? == File("FOLDER/ids.jsonl").read()?)
      |  print(Dataset.readJsonl[Row]("FOLDER/forms.jsonl")?.to[Form]?)
      |  print(Dataset.readJsonl[Row]("FOLDER/wrong.jsonl")?.to[Form].mapErr(_.message))
      |  Ok(())
      |}""".stripMargin
  )("""Vector(x: Json+, id: Json) Vector(9007199254740993, 0.5, -9007199254740993, 9223372036854775807) Some(9007199254740993)
      |1
      |Vector(0.5, 9007199254740993)
      |true
      |Dataset(Form(1, 007, true, None), Form(2, 7, false, None), Form(3, x, false, Some(4)), Form(4, true, true, Some(5)))
      |Err(row 3: b: expected true or false, found 5)""".stripMargin)

  check(
    "the order of cells, and cells as keys",
    """import jez.tables.*
      |record Pair(cell: Cell, n: Int)
      |fn main(): Unit = {
      |  vl (a, b, c) = (Cell.Whole(9007199254740992L), Cell.Number(9007199254740992.0), Cell.Whole(9007199254740993L))
      |  print((a.compare(b), b.compare(c), a.compare(c), c.compare(b), a == b, b == c, a == c))
      |  vl most = 9223372036854775807L
      |  vl (large, small) = (Cell.Number(9223372036854775808.0), Cell.Number(-9223372036854775808.0))
      |  print((Cell.Whole(most) == large, Cell.Whole(most) < large, Cell.Whole(-1L - most) == small, Cell.Number(1.0 / 0.0) > Cell.Whole(most), Cell.Number(5e-324) > Cell.Whole(0L)))
      |  vl nan = Cell.Number(0.0 / 0.0)
      |  print((nan == nan, nan == Cell.Whole(1L), nan < 5, nan > 5, nan >= nan, nan != 5))
      |  print((Cell.Missing == Cell.Missing, Cell.Missing != Cell.Missing, Cell.Missing != Cell.Whole(1L), Cell.Missing < Cell.Whole(1L)))
      |  print(List(Cell.Text("a"), nan, c, b, Cell.Number(1.5), Cell.Whole(1L), Cell.Number(-1.0 / 0.0), Cell.Missing).sorted)
      |  print(Set(Cell.Whole(1L), Cell.Number(1.0), Cell.Text("1"), Cell.Number(-0.0), Cell.Whole(0L), nan, nan, b, a, c).size)
      |  print(Set(Pair(Cell.Whole(1L), 1), Pair(Cell.Number(1.0), 1), Pair(Cell.Number(1.5), 1)).size)
      |  print(Pair(Cell.Whole(1L), 1) == Pair(Cell.Number(1.0), 1))
      |  print("${Map(Cell.Whole(1L) -> "a").updated(Cell.Number(1.0), "b")} ${Vector(a, b, c).distinct}")
      |  print(List((Cell.Whole(2L), 1), (Cell.Number(2.0), 2), (Cell.Whole(3L), 3)).toDataset.groupBy(_[0]).agg(sum(_[1])).collect().sorted)
      |}""".stripMargin
  )("""(0, -1, -1, 1, true, false, false)
      |(false, true, true, true, true)
      |(true, false, false, false, false, true)
      |(true, false, true, false)
      |List(, -Infinity, 1, 1.5, 9.007199254740992E15, 9007199254740993, NaN, a)
      |6
      |2
      |true
      |Map(1 -> b) Vector(9007199254740992, 9007199254740993)
      |Dataset(3, 3)""".stripMargin)

  check(
    "other comparisons are the same with this package",
    """import jez.tables.*
      |enum Kind[T] { case Empty; case Full(value: T) }
      |fn main(): Unit = {
      |  vl a: Int+ = Some(3)
      |  print((None == a, a == None, None != a, Kind.Empty == Kind.Full(1), List[Int]() == List(1), (1 == 1) == (2 < 3)))
      |}""".stripMargin
  )("(false, false, true, false, false, true)")

  test("nested comparisons take no longer with this package") {
    val count = 60
    val source = s"fn main(): Unit = print(${"(" * count}true${" == true)" * count})"
    for start <- List("", "import jez.tables.*\n") do assertEquals(Compiler().check("test.jez", start + source, NativePackages.all, Nil), Right(()))
  }

  testMistakes(
    "what a row can't do",
    """import jez.tables.*
      |import jez.time.Date
      |fn main(): Unit = {
      |  vl table = Dataset.readCsv[Row]("a.csv").getOrElse(List[Row]().toDataset)
      |  print(table.filter(r => r["a"] == Date(2026, 1, 1)).size)
      |  print(table.map(r => r[1.5]))
      |  vl a = Dataset.readCsv[Row]("a.csv", inChunks = true)
      |  vl b = Dataset.readCsv[Row]("a.csv", kinds = false)
      |}""".stripMargin
  )(
    "test.jez:5:37: a cell can be compared with a number, a String or a Bool, not with Date. Convert the cell with '.as[Date]'",
    "test.jez:6:26: a column of a Row has a name or an index, so this can't be Double",
    "test.jez:7:10: rows without a known type need the whole file, so 'inChunks' doesn't work with Row",
    "test.jez:8:40: 'readCsv' has no parameter 'kinds'"
  )
