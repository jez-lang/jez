package jez

import jez.lower.BuildMode

/** Connections to PostgreSQL: how they begin and end, and how several `Future`s share them. */
class SqlPoolSuite extends Databases:

  test("transactions") {
    checkQueries(
      17,
      """|db.runScript("drop table if exists items; create table items (id int primary key, name text unique not null)")?
         |print(db.transaction(tx => {
         |  tx.run("insert into items values (1, 'a')")?
         |  vl inner = tx.transaction(t2 => {
         |    t2.run("insert into items values (2, 'a')")?
         |    Ok(1)
         |  })
         |  print(inner.isOk)
         |  print(tx.one[Long]("select count(*) from items")?)
         |  print(db.one[Long]("select count(*) from items")?)
         |  tx.run("insert into items values (3, 'c')")
         |}))
         |vl failed: Result[Int, Error] = db.transaction(tx => {
         |  tx.run("insert into items values (5, 'e')")?
         |  Err(SqlError(SqlProblem.Other, "no"))
         |})
         |print(failed.mapErr(e => e.message))
         |print(db.transaction(tx => { print(tx.run("insert into items values (1, 'zz')").isOk); Ok(1) }).mapErr(e => e.message))
         |print(db.transaction(tx => tx.run("insert into items values (9, 'i')"), readOnly = true).mapErr(e => e.message))
         |print(db.transaction(tx => tx.one[String]("show transaction_isolation"), isolation = Isolation.Serializable))
         |vl kept = db.transaction(tx => Ok(tx))?
         |print(shown(kept.run("select 1")))
         |print(db.all[(Int, String)]("select id, name from items order by id")?)
         |// Nobody waits for the rest of this one any more.
         |vl lost = Future { db.transaction(tx => { tx.run("insert into items values (7, 'g')")?; sleep(60.seconds); Ok(1) }) }
         |sleep(200.milliseconds)
         |lost.cancel()
         |print(db.within(5.seconds).run("insert into items values (7, 'g')")?)""".stripMargin
    )(
      "false", "1", "0", "Ok(1)", "Err(no)", "false", "Err(nothing of the transaction has happened, because one of its queries had an error)",
      "Err(cannot execute INSERT in a read-only transaction)", "Ok(serializable)", "Other: the transaction has ended, so nothing can use it any more", "Vector((1, a), (3, c))", "1"
    )
  }

  private val manyAtOnce =
    """|vl busy = (0 until 32).toVector.map(t => Future { (1 to 100).toVector.map(i => db.one[Int]("select ${t * 100 + i}::int").getOrElse(0)).sum })
       |print(busy.map(b => b.await()).sum)
       |vl parts = (0 until 200).toVector.map(i => Future { (0 until 5).toVector.map(j => db.one[Int]("select $i::int + $j::int").getOrElse(-1)).sum })
       |print(parts.map(p => p.await()).sum)
       |vl totals = (1 to 20).toVector.map(i => Future { db.transaction(tx => tx.one[Int]("select $i::int")).getOrElse(-1) })
       |print(totals.map(p => p.await()).sum)
       |print(db.stream[Int]("select generate_series(1, 25000)", rows = 1000).fold(0L, (a, b) => a + b.toLong))
       |print((1 to 15).toVector.map(i => db.stream[Int]("select generate_series(1, 25000)").take(i).toVector().map(v => v.size)).filter(r => r.isOk).size)
       |print(db.stream[Int]("select 10 / (3 - i) from generate_series(1, 5) i").toVector().mapErr(e => e.message))
       |vl long = db.all[(Int, String)]("select i, repeat('x', i % 1000) from generate_series(1, 20000) i")?
       |print("${long.size} ${long.map(r => r[1].size).sum}")
       |vl large = db.one[String]("select repeat('é', 5000000)")?
       |print(large.size)
       |print(db.one[Int]("select length(${large})")?)""".stripMargin
  private val manyShown = List("5121600", "101500", "210", "Ok(312512500)", "15", "Err(division by zero)", "20000 9990000", "5000000", "5000000")

  test("many queries at once, streams and long texts")(checkQueries(17, manyAtOnce)(manyShown*))

  test("queries have no races") {
    for options <- List("-fsanitize=thread", "-fsanitize=address"); outcome <- runWith(withDatabase(17, manyAtOnce), BuildMode.Release, List(4), List(options)) do
      assertEquals(outcome, Outcome(0, manyShown.map(_ + "\n").mkString, ""), options)
  }

  test("time limits, and queries that nobody waits for any more") {
    checkQueries(
      17,
      """|fn active: Long = db.one[Long]("select count(*) from pg_stat_activity where query like '%pg_sleep(30%' and state = 'active' and pid <> pg_backend_pid()").getOrElse(-1L)
         |print(shown(db.within(200.milliseconds).run("select pg_sleep(30.1)")))
         |vl slow = Future { db.run("select pg_sleep(30.2)") }
         |sleep(300.milliseconds)
         |print(active > 0L)
         |slow.cancel()
         |mt tries = 0
         |while (active > 0L && tries < 50) { sleep(100.milliseconds); tries += 1 }
         |print(active)
         |vl few = Postgres.open(address, timeout = 300.milliseconds, connections = 1)?
         |few.transaction(tx => {
         |  print(shown(few.one[Int]("select 1")))
         |  tx.one[Int]("select 1")
         |})?
         |print(shown(few.one[Int]("select 1")))
         |few.close()
         |print(shown(few.one[Int]("select 1")))""".stripMargin
    )("TimedOut: the query took longer than PT0.2S", "true", "0", "TimedOut: no connection to the database 'jez' at localhost:PORT was free within PT0.3S, because transactions and streams have all 1".replace("PORT", database(17).toString), "1", "Connection: this database is closed")
  }

  test("tables that change, and connections that end") {
    checkQueries(
      17,
      """|db.runScript("drop table if exists changing; create table changing (id int); insert into changing values (1)")?
         |vl few = Postgres.open(address, connections = 1)?
         |print(few.all[Row]("select * from changing")?)
         |db.run("alter table changing add column name text default 'a'")?
         |print(few.all[Row]("select * from changing")?)
         |few.run("deallocate all")?
         |print(few.all[Row]("select * from changing")?)
         |// More queries than a connection remembers
         |print((1 to 1200).toVector.map(i => few.one[Int](Sql.raw("select $i::int")).getOrElse(0)).sum)
         |print(few.one[Long]("select count(*) from pg_prepared_statements")? < 600L)
         |print(shown(few.run("select pg_terminate_backend(pg_backend_pid())")))
         |print(few.one[Int]("select 1")?)""".stripMargin,
      """record Row(id: Int, name: String = "none")"""
    )("Vector(Row(1, none))", "Vector(Row(1, a))", "Vector(Row(1, a))", "720600", "true", "Connection: terminating connection due to administrator command", "1")
  }

  test("ways to log in") {
    val port = database(17)
    checkQueries(
      17,
      s"""|vl trust = Trust.read("$folder/ca.pem")?
          |fn attempt(address: String, trust: Trust+ = None): Unit = Postgres.open(address, trust = trust).flatMap(d => d.one[(String, Bool)]("select current_user::text, ssl from pg_stat_ssl where pid = pg_backend_pid()")) match {
          |  case Ok(x)  => print(x)
          |  case Err(e) => print("$${e.problem} $${e.message.replace("$port", "PORT").split(": ").drop(1).join(": ")}")
          |}
          |attempt("postgres://jez:jez-test@localhost:$port")
          |attempt("postgresql://jez:jez-test@127.0.0.1:$port/jez?sslmode=require&application_name=a%20b", Some(trust))
          |attempt("postgres://secret:p@ss%3A/w%rd@localhost:$port/jez?sslmode=require", Some(trust))
          |attempt("postgres://secret:p%40ss%3A%2Fw%25rd@localhost:$port/jez?sslmode=verify-full", Some(trust))
          |attempt("postgres://old:old@localhost:$port/jez")
          |attempt("postgres://plain:plain@localhost:$port/jez")
          |attempt("postgres://plain:plain@localhost:$port/jez?sslmode=require", Some(trust))
          |attempt("postgres://jez:wrong@localhost:$port/jez")
          |attempt("postgres://jez@localhost:$port/jez")
          |attempt("postgres://jez:jez-test@localhost:$port/nothing")
          |attempt("postgres://jez:jez-test@localhost:$port/jez?sslmode=require")
          |attempt("postgres://jez:jez-test@localhost:$port/jez?sslmode=prefer")
          |attempt("postgres://jez:jez-test@localhost:1/jez")
          |attempt("mysql://jez:jez-test@localhost/jez")
          |attempt("postgres://localhost/jez")""".stripMargin
    )(
      "(jez, false)", "(jez, true)", "Connection can't connect to [ss:]:5432: there is no such host", "(secret, true)", "(old, false)",
      "Refused the server wants the password in plain text, and that only works with TLS", "(plain, true)",
      "Refused ", "Refused the server wants a password for 'jez', and the address has none", "Query ",
      "Connection the certificate can't be trusted: unable to get local issuer certificate",
      "Connection 'sslmode=prefer' would go on without TLS if somebody on the way asks for that. Use 'require' or 'disable'",
      "Connection can't connect to localhost:1: Connection refused", "Connection it has to start with 'postgres://'", "Connection it has no user"
    )
  }
