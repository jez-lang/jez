package jez

/** Queries for PostgreSQL. */
class SqlSuite extends Databases:

  private val types =
    """|enum Mood { case Happy, Sad }
       |record Place(city: String, zip: Int)
       |record All(aLong: Long, small: Short, real: Float, exact: Decimal, isOn: Bool, raw: Bytes, day: Date, clock: Time, here: DateTime, at: Instant, took: Duration, every: Period, extra: Json, place: Place, places: List[Place], tags: List[String], moods: Vector[Mood], maybe: Vector[Int+], id: String, mood: Mood)""".stripMargin

  private val everything =
    """|db.runScript("drop table if exists everything; drop type if exists mood; create type mood as enum ('Happy', 'Sad'); create table everything (a_long bigint, small smallint, real real, exact numeric(20,5), is_on boolean, raw bytea, day date, clock time, here timestamp, at timestamptz, took interval, every interval, extra jsonb, place jsonb, places json, tags text[], moods mood[], maybe int[], id uuid, mood mood)")?
       |vl x = All(-5000000000L, -7, 1.5f, Decimal("-12345.678"), true, "aé\\".toBytes, Date(1999, 12, 31), Time(23, 59, 58, 123456000), DateTime(Date(2026, 2, 3), Time(4, 5, 6, 0)), Instant.epoch, -1.5.hours, Period.parse("P1Y2M3D")?, Json.parse("{\"a\": [1, null]}")?, Place("Łódź", 90), List(Place("a\"b", 1), Place("", 2)), List("x,y", "q\"\\", "", "NULL", "it's"), Vector(Mood.Sad, Mood.Happy), Vector(Some(1), None), "0b5e3f2a-1111-2222-3333-444455556666", Mood.Sad)
       |print(db.run("insert into everything values (${x.aLong}, ${x.small}, ${x.real}, ${x.exact}, ${x.isOn}, ${x.raw}, ${x.day}, ${x.clock}, ${x.here}, ${x.at}, ${x.took}, ${x.every}, ${x.extra}, ${x.place}, ${x.places}, ${x.tags}, ${x.moods}, ${x.maybe}, ${x.id}, ${x.mood})")?)
       |print(db.one[All]("select * from everything")? == x)
       |print(db.one[(Double, Double, Double, Long, Double, Decimal, Decimal)]("select 0.1::numeric, 'NaN'::float8, 1e300::numeric, 9223372036854775807::numeric, 123456789.123456789::numeric, 0.00012::numeric, 120000::numeric")?)
       |print(db.one[(Date, DateTime, Instant)]("select date '0001-01-01', timestamp '1969-12-31 23:59:59.999999', timestamptz '1900-01-01 00:00:00.5Z'")?)
       |print(db.one[Duration]("select timestamp '2026-03-03 12:00' - timestamp '2026-03-01'")?)
       |print(db.one[Vector[Bytes]]("select ${Vector("ab".toBytes, "".toBytes)}::bytea[]")?.map(b => b.toHex))
       |print(db.one[(String, String, String)]("select inet '10.0.0.1', 'x'::char(3), array[1, 2]::text")?)""".stripMargin

  private val everythingShown = List(
    "1", "true", "(0.1, NaN, 1.0E300, 9223372036854775807, 1.2345678912345679E8, 0.00012, 120000)",
    "(0001-01-01, 1969-12-31T23:59:59.999999, 1900-01-01T00:00:00.500Z)", "PT60H", "Vector(6162, )", "(10.0.0.1, x  , {1,2})"
  )

  for version <- List(14, 17, 18) do test(s"all types, with PostgreSQL $version")(checkQueries(version, everything, types)(everythingShown*))

  test("rows as records, tuples and single values") {
    checkQueries(
      17,
      """|print(db.all[(Int, String+)]("select i, case when i % 2 = 0 then 'even' end from generate_series(1, 3) i")?)
         |print(db.first[User]("select 1 as id, 'Ann' as fullName, 'Ann B' as full_name, 7 as unused")?)
         |print(db.first[User]("select 1 as id, 'Ann' as full_name, 'x' as \"e-mail\", 30 as age where false")?)
         |print(db.one[User]("select 1 as id, 'Ann' as full_name, 'x' as \"e-mail\", null::int as age")?)
         |print(db.one[(User, Pet+, Int)]("select 1 as id, 'Ann' as full_name, 2 as id, 'Rex' as name, 3")?)
         |print(db.one[(User, Pet+, Int)]("select 1 as id, 'Ann' as full_name, null::int as id, null as name, 3")?)
         |vl ids = Vector(1, 3)
         |vl name = "O'Neil; drop table x --"
         |vl filter: Sql = "i = any($ids)"
         |print(db.all[(Int, String)]("select i, $name from generate_series(1, 5) i where $filter order by ${Sql.name("i")} desc")?)
         |print(db.all[Int]("select i from generate_series(1, 3) i where i in (${Sql.join(ids.map(i => named(i)))})")?)
         |vl none: Int+ = None
         |print(db.one[Bool]("select ${none}::int is null")?)
         |print(filter)""".stripMargin,
      """|record User(id: Int, fullName: String, @name("e-mail") mail: String = "none", age: Int+ = Some(0))
         |record Pet(id: Int, name: String)
         |fn named(i: Int): Sql = "$i"""".stripMargin
    )(
      "Vector((1, None), (2, Some(even)), (3, None))", "Some(User(1, Ann B, none, Some(0)))", "None", "User(1, Ann, x, None)",
      "(User(1, Ann, none, Some(0)), Some(Pet(2, Rex)), 3)", "(User(1, Ann, none, Some(0)), None, 3)",
      "Vector((3, O'Neil; drop table x --), (1, O'Neil; drop table x --))", "Vector(1, 3)", "true", "i = any($1)"
    )
  }

  test("mistakes that only show with the database") {
    checkQueries(
      17,
      """|print(shown(db.one[Int]("select 3000000000")))
         |print(shown(db.one[Int]("select null::int as age")))
         |print(shown(db.one[Int]("select 'a' as name")))
         |print(shown(db.one[Int]("select 1, 2")))
         |print(shown(db.one[(Int, Int)]("select 1")))
         |print(shown(db.one[Int]("select 1 where false")))
         |print(shown(db.one[Int]("select generate_series(1, 5)")))
         |print(shown(db.one[Mood]("select 'Angry' as mood")))
         |print(shown(db.one[Place]("select 'x' as city")))
         |print(shown(db.one[(Place, Json)]("select 'x' as city, 1 as zip, 'nothing'")))
         |print(shown(db.one[Vector[Int]]("select array[[1], [2]] as grid")))
         |print(shown(db.first[Int]("select ${5000000000L}::int")))
         |print(shown(db.first[Int]("select ${"a"}::int")))
         |print(shown(db.first[Vector[Int]]("select ${Vector("a")}::int[]")))
         |print(shown(db.first[Int](Sql.raw("select \$1::int"))))
         |print(shown(db.run("selec 1")))
         |print(shown(db.run("select a\nfrom nowhere\nwhere x")))
         |print(shown(db.run("copy pg_class from stdin")))
         |db.runScript("drop table if exists rules; create table rules (id int primary key, age int not null check (age > 0), other int references rules)")?
         |db.run("insert into rules values (1, 1)")?
         |vl errors = Vector[Sql]("insert into rules values (1, 1)", "insert into rules values (2, null)", "insert into rules values (2, -1)", "insert into rules values (2, 1, 9)").map(q => db.run(q))
         |for (e : errors) e match {
         |  case Err(e) => print("${e.problem} ${e.code} ${e.table} ${e.column} ${e.constraint}")
         |  case Ok(_)  => print("?")
         |}
         |print(db.one[Int]("select 1")?)""".stripMargin,
      """|enum Mood { case Happy, Sad }
         |record Place(city: String, zip: Int)""".stripMargin
    )(
      "WrongType: the column '?column?' has a value of the type bigint that doesn't fit the type in the program",
      "WrongType: the column 'age' is null, but the type in the program doesn't allow that. Write a '+' behind the type",
      "WrongType: the column 'name' is text, which can't be Int",
      "WrongType: the query gives 2 columns, but the type in the program has room for 1",
      "WrongType: the query gives 1 column, but the type in the program needs more",
      "NotFound: the query found no row", "TooMany: the query found more than one row",
      "WrongType: the column 'mood': expected \"Happy\" or \"Sad\", found \"Angry\"",
      "WrongType: the query gives no column 'zip', only city",
      "WrongType: the column '?column?': expected null, found 'o' (line 1, column 2)",
      "WrongType: the column 'grid': it has an array of 2 dimensions, and only one is possible",
      "WrongType: the value $1 is too large for integer",
      "WrongType: the value $1 is a String, but the query needs integer there",
      "WrongType: the value $1 is a collection, but the query needs integer[] there",
      "WrongType: the query needs 1 value, but has 0. Only '$' in a text of the program makes them",
      "Query: syntax error at or near \"selec\", at: selec 1",
      "Query: relation \"nowhere\" does not exist, at: nowhere",
      "Cancelled: COPY from stdin failed: this query needs data. Use 'copyInto' for it",
      "Unique 23505 rules  rules_pkey", "NotNull 23502 rules age ", "Check 23514 rules  rules_age_check", "ForeignKey 23503 rules  rules_other_fkey", "1"
    )
  }

  private def mistakes(name: String, line: String)(expected: String*)(using munit.Location): Unit =
    testMistakes(name, s"""|import jez.sql.*
                           |import jez.time.*
                           |class Thing(vl a: Int)
                           |record WithThing(id: Int, thing: Thing)
                           |fn work(db: Database, text: String, thing: Thing): Unit = { $line }
                           |fn main(): Unit = ()""".stripMargin)(expected*)

  mistakes("an ordinary text", "db.run(text)")(
    "test.jez:5:68: expected Sql, found String. A query has to be a text right here, so that its values can't change what it does. 'Sql.raw' takes any text, but nothing from outside may be in it"
  )
  mistakes("a value in quotes", """db.run("select '$text' /* $text */ -- $text\n, $text")""")(
    "test.jez:5:78: a value in quotes or in a comment is not a value for the database. Leave out the quotes, also for a text",
    "test.jez:5:88: a value in quotes or in a comment is not a value for the database. Leave out the quotes, also for a text",
    "test.jez:5:100: a value in quotes or in a comment is not a value for the database. Leave out the quotes, also for a text"
  )
  mistakes("a value without a form", """vl _ = db.run("select $thing, ${'a'}")""")(
    "test.jez:5:84: a value of a query is JSON in a database, but it is a class. Use a record for data",
    "test.jez:5:93: a value of a query can't be a Char, because databases have no type for it. Use a String"
  )
  mistakes("a type that can't be a row", """vl _ = db.all[WithThing]("select 1"); vl _ = db.all[Zoned]("select 1")""")(
    "test.jez:5:68: the field 'thing' of WithThing is JSON in a database, but it is a class. Use a record for data",
    "test.jez:5:106: a column can't be a Zoned, because databases don't keep the zone. Use '.instant'"
  )
