package jez

import java.nio.file.{Files, Path}

import jez.lower.BuildMode

/** Files that are read in chunks, and those with a value in JSON on each line. */
class ChunkedSuite extends WorkerChecks:

  private val types =
    """import jez.io.File
      |import jez.json.*
      |import jez.time.Date
      |enum Kind { case Tea, Pot }
      |record Sale(id: Int, kind: Kind, price: Double, day: Date, city: String, note: String+)
      |record City(city: String, zone: Int)
      |fn told[T](result: Result[T, Error]): String = result match {
      |  case Ok(value)  => "$value"
      |  case Err(error) => error.message.replace("FOLDER/", "")
      |}
      |""".stripMargin

  private def program(folder: Path, body: String): String =
    s"${types}fn run(): Result[Unit, Error] = {\n${body.stripMargin}\n  Ok(())\n}\nfn main(): Unit = print(told(run()))\n".replace("FOLDER", folder.toString)

  /** Many rows have the same price, so that their order matters. */
  private def row(i: Int): String =
    val note = if i % 5 == 0 then "" else if i % 7 == 0 then "\"a, \"\"b\"\"\nc\"" else s"note $i"
    s"$i,${if i % 3 == 0 then "Tea" else "Pot"},${i * 7919L % 1000}.${i % 9 + 1},2026-${10 + i % 3}-${10 + i % 20},city ${i * 31L % 60},$note\n"

  private def write(folder: Path, name: String, rows: Seq[String]): Unit =
    Files.writeString(folder.resolve(name), rows.mkString("id,kind,price,day,city,note\n", "", "")): Unit

  /** Each line has the result in chunks, and whether it is the same as in memory. */
  private val comparing =
    """  vl cities = (for (i : 0 until 40) yield City("city $i", i % 7)).toVector.toDataset
      |  vl all = Dataset.readCsv[Sale]("FOLDER/a*.csv")?
      |  vl chunks = Dataset.readCsv[Sale]("FOLDER/a*.csv", inChunks = true)?
      |  fn same[T](inChunks: Result[T, Error], inMemory: T): Unit = print(told(inChunks) == "$inMemory")
      |  print(chunks.size?)
      |  same(chunks.size, all.size.toLong)
      |  same(chunks.collect(), all)
      |  same(chunks.filter(price > 500).map((id, city)).collect(), all.filter(price > 500).map((id, city)))
      |  same(chunks.groupBy(city, kind).agg(city, kind, sum(price), avg(price), count(), countDistinct(day), first(note), last(id)),
      |    all.groupBy(city, kind).agg(city, kind, sum(price), avg(price), count(), countDistinct(day), first(note), last(id)))
      |  same(chunks.groupBy(id).agg(id, max(note.getOrElse(""))), all.groupBy(id).agg(id, max(note.getOrElse(""))))
      |  same(chunks.agg(count(), sum(price)), all.agg(count(), sum(price)))
      |  same(chunks.top(2000, desc(price)), all.sorted(desc(price)).take(2000))
      |  same(chunks.top(3, day, desc(price)), all.top(3, day, desc(price)))
      |  same(chunks.top(1000000, price), all.sorted(price))
      |  same(chunks.join(cities, _.city == _.city).groupBy(zone).agg(zone, sum(price)), all.join(cities, _.city == _.city).groupBy(zone).agg(zone, sum(price)))
      |  same(chunks.leftJoin(cities, (a, b) => a.city == b.city && a.id > b.zone * 100).collect(), all.leftJoin(cities, (a, b) => a.city == b.city && a.id > b.zone * 100))
      |  for (n : List(0, 1, 1500, 70000, 1000000)) same(chunks.take(n).collect(), all.take(n))
      |  mt sum = 0L
      |  vl counted = MtVector(0L)
      |  chunks.foreach(sale => counted[0] = counted[0] + sale.id.toLong)?
      |  print(counted[0] == all.toVector.map(_.id.toLong).sum)
      |  chunks.writeCsv("FOLDER/b.csv")?
      |  chunks.writeJsonl("FOLDER/b.jsonl")?
      |  all.writeJsonl("FOLDER/c.jsonl")?
      |  print(File("FOLDER/b.jsonl").read()? == File("FOLDER/c.jsonl").read()?)
      |  same(Dataset.readCsv[Sale]("FOLDER/b.csv"), all)
      |  same(Dataset.readJsonl[Sale]("FOLDER/b.jsonl"), all)
      |  same(Dataset.readJsonl[Sale]("FOLDER/b.jsonl", inChunks = true)?.collect(), all)
      |  print(told(Dataset.readCsv[Sale]("FOLDER/*d.csv", inChunks = true)?.groupBy(kind).agg(kind, count())))
      |  print(told(Dataset.readCsv[Sale]("FOLDER/*d.csv", inChunks = true)?.writeCsv("FOLDER/never.csv")))
      |  print(told(Dataset.readCsv[Sale]("FOLDER/*d.csv", inChunks = true, ignoreInvalidRows = true)?.size))""".replace("  |  mt sum = 0L\n", "")

  private def writeFiles(folder: Path, count: Int): String =
    val rows = (0 until count).map(row)
    write(folder, "a1.csv", rows.take(count / 3))
    write(folder, "a2.csv", Nil)
    write(folder, "a3.csv", rows.drop(count / 3))
    write(folder, "d.csv", rows)
    val late = count - 10
    write(folder, "ed.csv", rows.updated(late, row(late).replace("2026-", "2027x")))
    val line = late + 2 + rows.take(late).map(_.count(_ == '\n') - 1).sum
    val error = s"ed.csv:$line: '2027x${10 + late % 3}-${10 + late % 20}' in the column 'day' is not a Date"
    (count.toString :: List.fill(21)("true") ::: List(error, error, (2 * count - 1).toString, "()")).mkString("", "\n", "\n")

  private def check(count: Int, modes: List[BuildMode], workers: List[Int], options: List[String] = Nil)(using munit.Location): Unit =
    inFolder { folder =>
      val expected = writeFiles(folder, count)
      for mode <- modes; outcome <- runWith(program(folder, comparing), mode, workers, options) do
        assertEquals((outcome.status, outcome.errors), (0, ""))
        assertNoDiff(outcome.output, expected)
      assert(Files.list(folder).noneMatch(file => file.toString.contains(".part-") || file.endsWith("never.csv")))
    }

  test("chunks give the same as a Dataset in memory") {
    check(9000, BuildMode.values.toList, List(1, 2, 8))
  }

  test("also in a file with several groups") {
    check(700000, List(BuildMode.Release), List(1, 8))
  }

  test("chunks have no races") {
    check(9000, List(BuildMode.Release), List(4), List("-fsanitize=thread"))
  }

  test("lines in JSON") {
    inFolder { folder =>
      def file(name: String, text: String) = Files.writeString(folder.resolve(name), text)
      file("good.jsonl", "\uFEFF{\"id\": 1, \"tags\": [\"a\"]}\r\n\r\n  \n{\"id\":2,\"tags\":[],\"more\":{\"x\":[1]}}")
      file("empty.jsonl", "")
      file("wrong.jsonl", "{\"id\":1,\"tags\":[]}\n\n{\"id\":2,\"tags\":[1]}\n{\"id\":3,\"tags\":[]\n{\"id\":4}\n{\"id\":5,\"tags\":[]} x\n{\"id\":6,\"tags\":[]}\n")
      Files.write(folder.resolve("bytes.jsonl"), "{\"id\":1,\"tags\":[]}\n{\"id\":2,\"tags\":[\"?\"]}\n".getBytes("UTF-8").map(b => if b == '?' then 0xff.toByte else b))
      file("long.jsonl", s"[1]\n[${"1, " * 12000000}1]\n[2]\n")
      val source = program(folder, """  print(told(Dataset.readJsonl[Item]("FOLDER/good.jsonl")))
        |  print(told(Dataset.readJsonl[Json](File("FOLDER/good.jsonl"))))
        |  print(told(Dataset.readJsonl[Item]("FOLDER/good.jsonl", strict = true)))
        |  print(told(Dataset.readJsonl[Item]("FOLDER/empty.jsonl")))
        |  print(told(Dataset.readJsonl[Item]("FOLDER/wrong.jsonl")))
        |  print(told(Dataset.readJsonl[Item]("FOLDER/wrong.jsonl", inChunks = true)?.size))
        |  print(told(Dataset.readJsonl[Item]("FOLDER/wrong.jsonl", ignoreInvalidRows = true)))
        |  print(told(Dataset.readJsonl[Item]("FOLDER/bytes.jsonl")))
        |  print(told(Dataset.readJsonl[List[Int]]("FOLDER/long.jsonl").map(_.map(_.size))))
        |  print(told(Dataset.readJsonl[Item]("FOLDER/none*.jsonl")))
        |  print(told(Dataset.readJsonl[Item]("FOLDER/none.jsonl", inChunks = true).map(_ => 1)))
        |  vl items = Dataset(Item(1, List("a")), Item(2, Nil))
        |  items.map((id, tags.headOption as first, tags.size, Point(id, 0) as at)).writeJsonl("FOLDER/x.jsonl")?
        |  printch(File("FOLDER/x.jsonl").read()?)
        |  items.join(Dataset(Point(1, 5)), _.id == _.x).writeJsonl(File("FOLDER/x.jsonl"))?
        |  printch(File("FOLDER/x.jsonl").read()?)
        |  items.map(tags).writeJsonl(path = "FOLDER/x.jsonl")?
        |  printch(File("FOLDER/x.jsonl").read()?)
        |  vl counts = Dataset.readJsonl[Item]("FOLDER/good.jsonl", inChunks = true)?.groupBy(id).agg(id, count() as n)
        |  counts match {
        |    case Ok(rows) => print(rows.filter(n == 1).sorted(desc(id)).map(id))
        |    case Err(_)   => ()
        |  }
        |  print(counts?.map(n))""") + "record Item(id: Int, tags: List[String])\nrecord Point(x: Int, y: Int)\n"
      for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 4)) do
        assertEquals((outcome.status, outcome.errors), (0, ""))
        assertNoDiff(outcome.output, """Dataset(Item(1, List(a)), Item(2, List()))
          |Dataset({"id":1,"tags":["a"]}, {"id":2,"tags":[],"more":{"x":[1]}})
          |good.jsonl:4: more: the key 'more' isn't expected here (column 19)
          |Dataset()
          |wrong.jsonl:3: tags[0]: expected a text, found 1 (column 17)
          |wrong.jsonl:3: tags[0]: expected a text, found 1 (column 17)
          |Dataset(Item(1, List()), Item(6, List()))
          |bytes.jsonl:2: this line is not a text in UTF-8
          |Dataset(1, 12000001, 1)
          |no file fits 'none*.jsonl'
          |can't read 'none.jsonl': No such file or directory
          |{"id":1,"first":"a","column3":1,"at":{"x":1,"y":0}}
          |{"id":2,"column3":0,"at":{"x":2,"y":0}}
          |{"id":1,"tags":["a"],"x":1,"y":5}
          |["a"]
          |[]
          |Dataset(2, 1)
          |Dataset(1, 1)
          |()""".stripMargin)
    }
  }

  test("a file can be its own target, and a Future can read chunks") {
    inFolder { folder =>
      write(folder, "a.csv", (0 until 5000).map(row))
      val source = program(folder, """  vl chunks = Dataset.readCsv[Sale]("FOLDER/a.csv", inChunks = true)?
        |  chunks.filter(id >= 4000).writeCsv("FOLDER/a.csv")?
        |  vl sizes = Vector(Future(chunks.size), Future(chunks.agg(count()).map(_.head.toLong)), Future(chunks.top(1, id).map(_.head.id.toLong)))
        |  print(sizes.map(_.await()))""")
      for outcome <- runWith(source, BuildMode.Development, List(1, 4)) do
        assertEquals((outcome.output, outcome.errors), ("Vector(Ok(1000), Ok(1000), Ok(4000))\n()\n", ""))
    }
  }

  test("a file that isn't complete is deleted if its Future is cancelled, or if the program stops") {
    inFolder { folder =>
      write(folder, "a.csv", (0 until 60000).map(row))
      val source = program(folder, """  vl chunks = Dataset.readCsv[Sale]("FOLDER/a*.csv", inChunks = true)?
        |  vl writing = Future(chunks.filter(sale => Vector(1, 2).parallel.map(_ + sale.id % 2).size > 0).writeCsv("FOLDER/b.csv"))
        |  vl slow = Future(chunks.map(sale => { if (sale.id == 50000) Future.check(); sale }).writeCsv("FOLDER/c.csv"))
        |  writing.cancel()
        |  slow.cancel()
        |  chunks.map(sale => { if (sale.id == 59000) print(Vector(1)[sale.id]); sale }).writeCsv("FOLDER/d.csv")?""")
      for outcome <- runWith(source, BuildMode.Release, List(1, 4)) do assertEquals(outcome.status, 1)
      val names = scala.util.Using.resource(Files.list(folder))(_.map(_.getFileName.toString).toArray.toList.map(_.toString).sorted)
      assertEquals(names, List("a.csv"))
    }
  }
