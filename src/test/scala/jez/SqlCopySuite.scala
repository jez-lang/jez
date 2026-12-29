package jez

import jez.lower.BuildMode

/** Many rows at once with COPY, and messages with LISTEN and NOTIFY. */
class SqlCopySuite extends Databases:

  private val item = """|import jez.stream.*
                        |record Item(id: Int, itemName: String, price: Decimal+, tags: List[String], raw: Bytes = "a\\".toBytes)""".stripMargin

  private val copying =
    """|db.runScript("drop table if exists goods; create table goods (raw bytea, id int primary key, item_name text, price numeric, tags text[])")?
       |vl items = Vector(Item(1, "a\tb\n\\N\r", Some(Decimal("1.50")), List("x\"\\", "\t")), Item(2, "ł", None, List("")), Item(3, "\\N", None, List()))
       |print(db.copyInto("public.goods", items)?)
       |print(db.all[Item]("select * from goods order by id")? == items)
       |vl twice = db.copyInto("goods", Vector(Item(4, "", None, List()), Item(1, "", None, List())))
       |print(twice.mapErr(e => "${e.problem} ${e.detail}"))
       |print(db.copyInto("nowhere", items).mapErr(e => e.message))
       |print(db.copyInto("goods", Vector(Item(0, "", None, List())).take(0)))
       |print(db.one[Long]("select count(*) from goods")?)
       |db.runScript("drop table if exists numbers; create table numbers (a int, b text)")?
       |vl rows = (1 to 50000).toVector.map(i => (i, "name $i"))
       |print(db.copyStreamInto("numbers", rows.toStream.filter(r => r[0] % 2 == 0))?)
       |print(db.copyInto("numbers", rows.toDataset)?)
       |print(db.one[(Long, Long)]("select count(*), sum(a) from numbers")?)
       |print(db.copyStreamInto("numbers", rows.toStream.tryMap(r => if (r[0] < 9000) Ok(r) else Err(SqlError(SqlProblem.Other, "stop")))).mapErr(e => e.message))
       |print(db.transaction(tx => { tx.copyInto("numbers", rows.take(10))?; tx.one[Long]("select count(*) from numbers") }))
       |vl undone: Result[Int, Error] = db.transaction(tx => { tx.copyInto("numbers", rows)?; Err(SqlError(SqlProblem.Other, "no")) })
       |print(undone.isOk)
       |vl gone = Future { db.copyStreamInto("numbers", rows.toStream.map(r => { sleep(10.seconds); r })) }
       |sleep(300.milliseconds)
       |gone.cancel()
       |print(db.one[Long]("select count(*) from numbers")?)""".stripMargin
  private val copied = List(
    "3", "true", "Err(Unique Key (id)=(1) already exists. COPY goods, line 2)", "Err(relation \"nowhere\" does not exist)", "Ok(0)", "3",
    "25000", "50000", "(75000, 1875050000)", "Err(stop)", "Ok(75010)", "false", "75010"
  )

  test("rows into a table")(checkQueries(17, copying, item)(copied*))

  test("copying has no races") {
    for options <- List("-fsanitize=thread", "-fsanitize=address"); outcome <- runWith(withDatabase(17, copying, item), BuildMode.Release, List(4), List(options)) do
      assertEquals(outcome, Outcome(0, copied.map(_ + "\n").mkString, ""), options)
  }

  test("nothing else on a connection while rows go into a table") {
    checkQueries(
      17,
      """|db.runScript("drop table if exists few; create table few (a int)")?
         |print(db.transaction(tx => {
         |  vl rows = Stream(1, 2, 3).map(i => { if (i == 2) print(shown(tx.one[Int]("select 1"))); i })
         |  tx.copyStreamInto("few", rows)
         |}))
         |print(db.transaction(tx => tx.listen("a").map(s => 1)).mapErr(e => e.message))""".stripMargin,
      "import jez.stream.*"
    )("Other: rows are going into a table on this connection, so nothing else can use it until that is done", "Ok(3)", "Err(a transaction can't listen, because it only hears something after its end)")
  }

  test("messages between programs") {
    checkQueries(
      14,
      """|vl heard = db.listen("news", "Other")?
         |db.notify("news", "one")?
         |db.notify("Other")?
         |vl _ = db.transaction(tx => { tx.notify("news", "never")?; vl r: Result[Int, Error] = Err(SqlError(SqlProblem.Other, "no")); r })
         |db.transaction(tx => { tx.notify("news", "two") })?
         |print(heard.take(3).toVector())
         |vl more = db.listen("it's \"so\"")?
         |vl next = Future { more.take(2).toVector() }
         |db.notify("it's \"so\"", "late")?
         |sleep(300.milliseconds)
         |db.run("select pg_terminate_backend(pid) from pg_stat_activity where query like 'listen%' and pid <> pg_backend_pid()")?
         |print(next.await().mapErr(e => e.message))""".stripMargin,
      "import jez.stream.*"
    )("Ok(Vector(Notice(news, one), Notice(Other, ), Notice(news, two)))", "Err(terminating connection due to administrator command)")
  }
