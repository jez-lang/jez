package jez

/** Queries that the compiler makes from code on the fields of records. */
class SqlQuerySuite extends Databases:

  private val types =
    """|enum Kind { case Tea, Pot }
       |@table("people")
       |record User(id: Int, name: String, age: Int+, city: String, joined: Date)
       |@table("people")
       |record NewUser(name: String, age: Int+, city: String, joined: Date = Date(2026, 1, 2))
       |record OrderItem(id: Int, userId: Int, kind: Kind, price: Decimal, tags: List[String])
       |record Total(city: String, count: Long)""".stripMargin

  test("queries from code") {
    checkQueries(
      17,
      """|db.runScript("drop table if exists people, order_item; create table people (id serial primary key, name text unique not null, age int, city text not null, joined date not null); create table order_item (id int, user_id int, kind text, price numeric, tags text[])")?
         |print(db.into[User].insert(NewUser("Ann", Some(30), "Rome")))
         |print(db.into[User].insertAll(Vector(NewUser("Bob", None, "Oslo"), NewUser("Cid", Some(17), "Rome"), NewUser("Dan", Some(50), "Oslo")))?.size)
         |print(db.insert(User(100, "Eve", Some(41), "Bern", Date(2025, 12, 31))))
         |print(db.insertAll(Vector(OrderItem(1, 1, Kind.Tea, Decimal("2.50"), List("a", "b")), OrderItem(2, 1, Kind.Pot, Decimal("30"), List()), OrderItem(3, 2, Kind.Tea, Decimal("4"), List("b")))))
         |vl least = 18
         |vl adults = db.from[User].where(_.age.exists(_ >= least)).orderBy(_.name).take(10)
         |print(adults.sql)
         |print(adults.map(name).all()?)
         |print(db.from[User].where(name == "Ann").first()?)
         |print(db.from[User].where(age == None).map((id, name)).all()?)
         |vl some: Int+ = Some(17)
         |print(db.from[User].where(age == some || name.startsWith("D")).map(_.name).all()?)
         |print(db.from[User].where(age != some).count()?)
         |vl ids = List(1, 3)
         |print(db.from[User].where(ids.contains(id) && !(city == "Oslo")).orderBy(desc(id)).map(u => (u.name, u.age.getOrElse(0) + 1, "x ${u.name}")).all()?)
         |print(db.from[User].groupBy(city).agg(city, count() as people, max(age), avg(age) as mean).orderBy(desc(people), city).all()?)
         |print(db.from[User].groupBy(city).agg(city, count() as people).where(people > 1L).sql)
         |print(db.from[User].agg(count(), min(joined)).one()?)
         |vl both = db.from[User].join(db.from[OrderItem], _.id == _.userId)
         |print(both.sql)
         |print(both.where(price > Decimal(3)).map((name, kind, price)).orderBy(price).all()?)
         |print(db.from[User].leftJoin(db.from[OrderItem].where(kind == Kind.Tea), _.id == _.userId).where(_[1].isEmpty).map(_[0].name).orderBy(name).all()?)
         |print(db.from[User].leftJoin(db.from[OrderItem], _.id == _.userId).orderBy(_[0].id).map(p => (p[0].name, p[1].map(o => o.price))).take(3).all()?)
         |print(both.groupBy(name).agg(name, sum(price) as total, countDistinct(kind)).where(total > Decimal(5)).all()?)
         |print(db.from[User].groupBy(age.map(a => a / 10)).agg(count()).all()?.size)
         |print(db.from[User].map(city).distinct().orderBy(city).all())
         |print(db.from[User].map(city).distinct().count())
         |print(db.from[User].where(id == 1).update(name = "Anna", age = age.map(a => a + 1)))
         |print(db.from[User].where(id == 1).one())
         |print(db.from[User].where(joined.year == 2025).exists())
         |print(db.from[OrderItem].where(tags.contains("b") && price * Decimal(2) < Decimal(10)).map(u => Total(u.kind match { case Tea => "t"; case Pot => "p" }, 1L)).sql)
         |print(db.from[User].where(age.exists(a => a between 1 and 20)).delete())
         |print(db.from[User].drop(1).take(2).where(id > 0).sql)
         |print(db.from[User].stream(rows = 2).map(u => u.id).toVector())""".stripMargin,
      types,
      workers = List(4)
    )(
      "Ok(User(1, Ann, Some(30), Rome, 2026-01-02))",
      "3",
      "Ok(1)",
      "Ok(3)",
      """select t1."id", t1."name", t1."age", t1."city", t1."joined" from "people" t1 where (t1."age" is not null) and (t1."age" >= $1) order by t1."name" limit $2""",
      "Vector(Ann, Dan, Eve)",
      "Some(User(1, Ann, Some(30), Rome, 2026-01-02))",
      "Vector((2, Bob))",
      "Vector(Cid, Dan)",
      "4",
      "Vector((Cid, 18, x Cid), (Ann, 31, x Ann))",
      "Vector((Oslo, 2, Some(50), Some(50.0)), (Rome, 2, Some(30), Some(23.5)), (Bern, 1, Some(41), Some(41.0)))",
      """select t1.c1, t1.c2 from (select t1."city" as "c1", count(*) as "c2" from "people" t1 group by t1."city") t1 where t1.c2 > 1""",
      "(5, 2025-12-31)",
      """select t1."id", t1."name", t1."age", t1."city", t1."joined", t2."id", t2."user_id", t2."kind", t2."price", t2."tags" from "people" t1 join "order_item" t2 on t1."id" = t2."user_id"""",
      "Vector((Bob, Tea, 4), (Ann, Pot, 30))",
      "Vector(Cid, Dan, Eve)",
      "Vector((Ann, Some(2.50)), (Ann, Some(30)), (Bob, Some(4)))",
      "Vector((Ann, 32.50, 2))",
      "5",
      "Ok(Vector(Bern, Oslo, Rome))",
      "Ok(3)",
      "Ok(1)",
      "Ok(User(1, Anna, Some(31), Rome, 2026-01-02))",
      "Ok(true)",
      """select case when t1."kind" = $1 then $2::text else $3::text end as "city", 1::int8 as "count" from "order_item" t1 where ($4::text = any(t1."tags")) and ((t1."price" * $5) < $6)""",
      "Ok(1)",
      """select t1.c1 as "id", t1.c2 as "name", t1.c3 as "age", t1.c4 as "city", t1.c5 as "joined" from (select t1."id" as "c1", t1."name" as "c2", t1."age" as "c3", t1."city" as "c4", t1."joined" as "c5" from "people" t1 limit $1 offset $2) t1 where t1.c1 > 0""",
      "Ok(Vector(2, 4, 100, 1))"
    )
  }

  testMistakes(
    "what a database can't do",
    """|import jez.sql.*
       |import jez.time.*
       |enum Shape {
       |  case Circle(r: Double)
       |  case Point
       |}
       |record Address(street: String, city: String)
       |record User(id: Int, name: String, age: Int+, address: Address, shape: Shape, since: Instant)
       |record Bad(id: Int, c: Char)
       |class Thing(vl a: Int)
       |fn half(n: Int): Int = n / 2
       |fn work(db: Database): Unit = {
       |  db.from[User].where(half(id) == 2)
       |  db.from[User].where(_.address.city == "x")
       |  db.from[User].where(u => u == u)
       |  db.from[User].where(age > 3)
       |  db.from[User].where(name)
       |  db.from[User].orderBy(3)
       |  db.from[User].groupBy(name).agg(age)
       |  db.from[User].agg(sum(name))
       |  db.from[User].update(nam = "x")
       |  db.from[User].update(name = 3)
       |  db.from[User].update()
       |  db.from[User].update("x")
       |  db.from[Int]
       |  db.from[Bad]
       |  db.from[Thing]
       |  db.insert((1, 2)).isOk
       |  db.from[User].join(db.from[User], _.id == _.id).where(name == "a")
       |  db.from[User].where(_.shape == Shape.Point)
       |  db.from[User].map(u => u.name.trim)
       |  db.from[User].map(u => u.name.split(","))
       |  db.from[User].where(id == 1).take(1).delete()
       |  db.from[User].map(name).update(name = "a")
       |  db.from[User].where(1, 2)
       |  db.from[User].where(id = 3)
       |  db.from[User].map((name, Thing(id)))
       |  db.from[User].where(id > any((1 to 3).toList))
       |}
       |fn main(): Unit = ()""".stripMargin
  )(
    "test.jez:13:23: a database can't call 'half'. Do it with the rows that come back, or write the query as a text",
    "test.jez:14:23: 'city' is inside of a column with JSON, where a query can't look this way. Write the query as a text, with '->>'",
    "test.jez:15:23: this is a whole User. Use one of its fields",
    "test.jez:16:23: '>' doesn't work on Int+",
    "test.jez:17:23: expected Bool, found String",
    "test.jez:18:25: this is the same for all rows, so it says nothing about their order",
    "test.jez:19:35: a group has many values of 'age'. Use a function such as 'max(age)', or put 'age' in 'groupBy'",
    "test.jez:20:21: 'sum' doesn't work here, because String is not a number",
    "test.jez:21:24: User has no field 'nam'",
    "test.jez:22:31: expected String, found Int",
    """test.jez:23:3: 'update' needs the fields that change, as in 'update(name = "Ann")'""",
    """test.jez:24:24: 'update' needs the names of the fields that change, as in 'update(name = "Ann")'""",
    "test.jez:25:3: Int has no table. Use a record with a field for each column",
    "test.jez:26:3: the field 'c' of Bad can't be a Char, because databases have no type for it. Use a String",
    "test.jez:27:3: Thing has no table. Use a record with a field for each column",
    "test.jez:28:3: (Int, Int) has no table. Use a record with a field for each column",
    "test.jez:29:57: several columns are called 'name'. Write a function, such as '_[0].name' for the first one",
    "test.jez:30:23: a query can't compare JSON this way. Write it as a text",
    "test.jez:31:21: a database can't call 'trim' here. Do it with the rows that come back, or write the query as a text",
    "test.jez:32:21: a database can't call 'split' here. Do it with the rows that come back, or write the query as a text",
    "test.jez:33:3: Query[User] has no member 'delete'",
    "test.jez:34:3: Query[String] has no member 'update'",
    "test.jez:35:3: 'where' takes 1 argument, not 2",
    "test.jez:36:23: 'where' has no parameter 'id'",
    "test.jez:37:28: a database can't run this. Do it with the rows that come back, or write the query as a text",
    "test.jez:38:23: a database can't go through a collection of the program here. '== any(...)' and '== none(...)' work, and others with the values themselves, as in '> any(1, 2)'"
  )
