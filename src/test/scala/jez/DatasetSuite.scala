package jez

import java.nio.file.{Files, Path}

/** Runs programs with `between` and `Dataset`. */
class DatasetSuite extends ProgramChecks:

  private val people = """
    record Person(name: String, age: Int)
    record Order(id: Int, buyer: String, price: Double)
    fn people(): Dataset[Person] = Dataset(Person("Maciej", 21), Person("Andrzej", 22), Person("Andrzej", 23))
    fn orders(): Dataset[Order] = Dataset(Order(1, "Andrzej", 2.5), Order(2, "Maciej", 4.0), Order(3, "Eve", 1.0), Order(4, "Andrzej", 0.5))
  """

  private def testDataset(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, s"$people\nfn main(): Unit = {\n$body\n}")(expected*)

  testProgram(
    "between",
    """
    fn main(): Unit = {
      vl low = 20
      vl high = 23
      for (x : 19 to 24)
        print("$x ${x between low and high} ${x between low- and +high} ${x between +low and high-} ${x between 20- and 23-} ${x between low and high-1}")
      print(3.5 between 1 and 3.5 && low > 2)
      print(5 + 1 between low-15 and (low - 10)-)
      print(!(5 between 1 and 4))
      print(5L between 5 and 5)
      vl isInside = low between 0- and high-
      print(isInside)
    }
    """
  )(
    "19 false false false false false",
    "20 true false true false true",
    "21 true true true true true",
    "22 true true true true true",
    "23 true true false false false",
    "24 false false false false false",
    "true",
    "true",
    "true",
    "true",
    "true"
  )

  testDataset(
    "the example from the decision",
    """
    vl upperLimit = 23
    vl ds = people()
    print(ds.filter(name.size < 10).filter(age between 20 and +upperLimit).groupBy(name).toMap["Andrzej"])
    vl oldest = ds.filter(name.size < 10).filter(age between 20 and +upperLimit).groupBy(name).agg(name, max(age)).toMap
    print(oldest == Map("Maciej" -> ("Maciej", 21), "Andrzej" -> ("Andrzej", 23)))
    """
  )("Vector(Person(Andrzej, 22), Person(Andrzej, 23))", "true")

  testDataset(
    "filter, where, map and sorted",
    """
    vl ds = people()
    vl age = 100
    print(ds.filter(age > 21))
    print(ds.where(_.age > 21).map(age * 2))
    print(ds.filter(p => p == Person("Maciej", 21)))
    print(ds.map((name, age + 1 as next)).filter(next > 23 || name == "Maciej"))
    print(ds.map(Person("$name!", age)).map(name))
    print(ds.sorted(desc(age)))
    print(ds.sorted(name, desc(age)).toList)
    print(ds.sorted(_.age, reverse = true).map(age))
    print(ds.map(age).sorted)
    print(ds.filter(age > 50).sorted(age).map(name))
    """
  )(
    "Dataset(Person(Andrzej, 22), Person(Andrzej, 23))",
    "Dataset(44, 46)",
    "Dataset(Person(Maciej, 21))",
    "Dataset((Maciej, 22), (Andrzej, 24))",
    "Dataset(Maciej!, Andrzej!, Andrzej!)",
    "Dataset(Person(Andrzej, 23), Person(Andrzej, 22), Person(Maciej, 21))",
    "List(Person(Andrzej, 23), Person(Andrzej, 22), Person(Maciej, 21))",
    "Dataset(23, 22, 21)",
    "Dataset(21, 22, 23)",
    "Dataset()"
  )

  testDataset(
    "a chain runs when it is needed, and again each time",
    """
    vl ds = people().map { p =>
      print("run")
      p.age
    }
    print("made")
    print(ds.size)
    vl kept = ds.take(1).collect()
    print("kept")
    print(kept)
    print(kept.toVector)
    """
  )("made", "run", "run", "run", "3", "run", "run", "run", "kept", "Dataset(21)", "Vector(21)")

  testDataset(
    "conversions, 'for' and changeable variables",
    """
    mt limit = 21
    vl ds = people().filter(age > limit)
    limit = 100
    print(ds)
    for (p : ds) print(p.name)
    vl both = Vector(1, 2).toDataset
    print(both.map((_, true)).toMap)
    print(ds.head)
    print(ds.isEmpty)
    print(ds.filter(age > 90).headOption)
    """
  )("Dataset(Person(Andrzej, 22), Person(Andrzej, 23))", "Andrzej", "Andrzej", "Map(1 -> true, 2 -> true)", "Person(Andrzej, 22)", "false", "None")

  testDataset(
    "every function in agg",
    """
    vl ds = people()
    vl all = ds.groupBy(name).agg(name, count(), sum(age), min(age), max(age), avg(age), countDistinct(name), first(age), last(age))
    print(all.sorted(_[0]))
    vl named = ds.groupBy(name).agg(name, max(age) as oldest, max(age) - min(age) as range)
    print(named.filter(oldest between 20 and 22))
    print(named.filter(range > 0).map(oldest))
    print(named.filter(range > 0).toMap)
    print(named.toMap["Maciej"])
    print(ds.groupBy(name).agg(Person(name, sum(age))).filter(age > 30).toMap)
    print(ds.groupBy(name).agg(max(_.age)).sorted)
    vl groups = ds.groupBy(age / 22, name)
    print(groups.agg(name, count()).toMap[(1, "Andrzej")])
    print(ds.groupBy(age).agg(age).map(_ + 1).sorted)
    """
  )(
    "Dataset((Andrzej, 2, 45, 22, 23, 22.5, 1, 22, 23), (Maciej, 1, 21, 21, 21, 21.0, 1, 21, 21))",
    "Dataset((Maciej, 21, 0))",
    "Dataset(23)",
    "Map(Andrzej -> (Andrzej, 23, 1))",
    "(Maciej, 21, 0)",
    "Map(Andrzej -> Person(Andrzej, 45))",
    "Dataset(21, 23)",
    "(Andrzej, 2)",
    "Dataset(22, 23, 24)"
  )

  testDataset(
    "joins",
    """
    vl both = people().join(orders(), _.name == _.buyer)
    print(both.map((age, id)))
    print(both.filter(price > 2 && age < 23).map((name, price)))
    print(people().join(orders(), (p, o) => p.name == o.buyer && o.price < 1.0).size)
    print(people().join(orders(), _.age > 10 * _.id).map((age, id)))
    print(orders().leftJoin(people(), _.buyer == _.name).map((id, _[1].map(_.age))))
    print(people().leftJoin(orders().filter(id > 10), _.name == _.buyer).filter(_[1].isEmpty).size)
    vl same = people().join(people(), _.age == _.age)
    print(same.filter(p => p[0].name == p[1].name).size)
    """
  )(
    "Dataset((21, 2), (22, 1), (22, 4), (23, 1), (23, 4))",
    "Dataset((Maciej, 4.0), (Andrzej, 2.5))",
    "2",
    "Dataset((21, 1), (21, 2), (22, 1), (22, 2), (23, 1), (23, 2))",
    "Dataset((1, Some(22)), (1, Some(23)), (2, Some(21)), (3, None), (4, Some(22)), (4, Some(23)))",
    "3",
    "3"
  )

  testProgram(
    "windows",
    """
    record Score(team: String, player: String, points: Int)
    fn main(): Unit = {
      vl ds = Dataset(Score("a", "x", 5), Score("b", "y", 1), Score("a", "z", 7), Score("a", "u", 5), Score("b", "v", 3))
      vl best = Window.partitionBy(team).orderBy(desc(points))
      print(ds.map((player, rowNumber().over(best), rank().over(best))))
      print(ds.map((player, lag(points).over(best), lead(points).over(best))))
      print(ds.map((player, sum(points).over(best), sum(points).over(Window.partitionBy(team)), count().over(Window.orderBy(points)))))
      print(ds.map((player, rowNumber().over(best) as place)).filter(place == 1).map(player))
      print(ds.map((player, points * 100 / sum(points).over(Window.partitionBy(team)))))
      print(ds.map((avg(points).over(best), countDistinct(points).over(best), last(player).over(best))))
      print(ds.filter(points > 100).map(rank().over(best)))
    }
    """
  )(
    "Dataset((x, 2, 2), (y, 2, 2), (z, 1, 1), (u, 3, 2), (v, 1, 1))",
    "Dataset((x, Some(7), Some(5)), (y, Some(3), None), (z, None, Some(5)), (u, Some(5), None), (v, None, Some(1)))",
    "Dataset((x, 17, 17, 4), (y, 4, 4, 1), (z, 7, 17, 5), (u, 17, 17, 4), (v, 3, 4, 2))",
    "Dataset(z, v)",
    "Dataset((x, 29), (y, 25), (z, 41), (u, 29), (v, 75))",
    "Dataset((5.666666666666667, 2, u), (2.0, 2, y), (7.0, 1, z), (5.666666666666667, 2, u), (3.0, 1, v))",
    "Dataset()"
  )

  // More rows than a batch has, records in records, more than 8 columns, and the same results as with a Vector.
  testProgram(
    "many rows",
    """
    record Place(city: String, zone: Int)
    record Row(id: Int, group: Int, name: String, place: Place, a: Double, b: Long, c: Bool, d: Char, e: Int+)
    fn row(i: Int): Row = Row(i, i * 7919 % 13, "n${i % 50}", Place("c${i % 7}", i % 3), i.toDouble / 2, i.toLong, i % 2 == 0, 'x', if (i % 4 == 0) None else Some(i))
    fn main(): Unit = {
      vl rows = (0 until 5000).map(row(_))
      vl ds = rows.toDataset
      print(ds.toVector == rows)
      print(ds.filter(group > 3).filter(c).toVector == rows.filter(r => r.group > 3 && r.c))
      print(ds.filter(place.zone == 1).map(place.city).toVector == rows.filter(_.place.zone == 1).map(_.place.city))
      print(ds.filter(place == Place("c1", 1)).map(place).toVector == rows.map(_.place).filter(_ == Place("c1", 1)))
      print(ds.groupBy(group).toMap == rows.groupBy(_.group))
      print(ds.groupBy(group).agg(sum(id)).toMap == (rows.groupBy(_.group).map((k, v) => (k, v.map(_.id).sum))))
      print(ds.sorted(name, desc(id)).toVector == rows.sorted(r => (r.name, -r.id)))
      print(ds.take(1500).size)
      print(ds.filter(id > 100).take(1030).toVector == rows.filter(_.id > 100).take(1030))
      vl small = ds.filter(id < 60)
      print(ds.join(small, _.name == _.name).size)
      print(ds.leftJoin(small, _.id == _.id).filter(_[1].nonEmpty).size)
      print(ds.collect().collect().sorted(group).toVector == rows.sorted(_.group))
      print(ds.map((group, rowNumber().over(Window.partitionBy(group).orderBy(id)) as n)).filter(n == 1).size)
    }
    """
  )("true", "true", "true", "true", "true", "true", "true", "1500", "true", "6000", "60", "true", "13")

  test("CSV files") {
    val folder = Files.createTempDirectory("jez-csv")
    def file(name: String, text: String): String = Platform.written(Files.writeString(folder.resolve(name), text))
    val good = file("good.csv", "\ufeffage,extra,name,city\r\n21,x,\"Ann, \"\"A\"\"\nB\",\r\n\r\n22,y,Bóbr,Oslo")
    val bad = file("bad.csv", "a;1\nb;x\nc\n;4\nd;\ne;\"5\"\n\"f;6")
    try
      val source = s"""
        record Person(name: String, age: Int, city: String+)
        record Pair(key: String, value: Int)
        record Maybe(key: String+, value: Int+)
        fn load(): Result[Int, Error] = Ok(Dataset.readCsv[Person]("$good")?.filter(age > 21).size)
        fn show[T](result: Result[Dataset[T], Error]): Unit = result match {
          case Ok(rows)   => print(rows)
          case Err(error) => print(error.message.replace("${Platform.written(folder)}/", ""))
        }
        fn main(): Unit = {
          print(load().getOrElse(0))
          show(Dataset.readCsv[Person]("$good"))
          show(Dataset.readCsv[Pair]("$bad", ";", header = false))
          show(Dataset.readCsv[Pair]("$bad", ";", header = false, ignoreInvalidRows = true))
          show(Dataset.readCsv[Maybe]("$bad", delimiter = ";", header = false, ignoreInvalidRows = true))
          show(Dataset.readCsv[Maybe]("$bad", delimiter = ";", header = false, nullValue = "x", ignoreInvalidRows = true))
          show(Dataset.readCsv[Pair]("$bad"))
          show(Dataset.readCsv[Pair]("$bad", delimiter = ""))
          show(Dataset.readCsv[Pair]("${Platform.written(folder)}/none.csv"))
        }
      """
      val expected = List(
        "1",
        "Dataset(Person(Ann, \"A\"\nB, 21, None), Person(Bóbr, 22, Some(Oslo)))",
        "bad.csv:2: 'x' in the column 'value' is not an Int",
        "Dataset(Pair(a, 1), Pair(, 4), Pair(e, 5))",
        "Dataset(Maybe(Some(a), Some(1)), Maybe(None, Some(4)), Maybe(Some(d), None), Maybe(Some(e), Some(5)))",
        "Dataset(Maybe(Some(a), Some(1)), Maybe(Some(b), None), Maybe(Some(), Some(4)), Maybe(Some(e), Some(5)))",
        "bad.csv:1: the header has no column 'key'",
        "the delimiter can't be empty or have quotes or line breaks in it",
        "can't read 'none.csv': No such file or directory"
      )
      for mode <- lower.BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
    finally
      for path <- List(Path.of(good), Path.of(bad), folder) do Files.delete(path)
  }
