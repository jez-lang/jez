package jez

import jez.lower.BuildMode

/** Schemas, places as text, patches, and JSON piece by piece. The official test suites were run by hand. */
class JsonExpertSuite extends WorkerChecks:

  /** Prints each value on a line. */
  private def lines(setup: String, values: (String, String)*)(using munit.Location): Unit =
    val source = s"import jez.json.*\n$setup\nfn run(): Result[Unit, Error] = {\n${values.map((value, _) => s"  print($value)\n").mkString}  Ok(())\n}\nfn main(): Unit = run() match {\n  case Ok(_) => ()\n  case Err(error) => print(error.message)\n}\n"
    for mode <- BuildMode.values do
      val outcome = run(source, mode)
      assertEquals((outcome.status, outcome.errors), (0, ""))
      assertNoDiff(outcome.output, values.map(_._2).mkString("", "\n", "\n"))

  private def text(json: String): String = "\"\"\"" + json.replace("$", "\\$") + "\"\"\""
  private def parsed(json: String): String = s"Json.parse(${text(json)})?"

  test("JSON Pointer") {
    val json = parsed("""{"a":[1,{"b/c":2,"~d":3,"":4}],"0":5}""")
    lines("",
      s"$json.at(\"/a/1/b~1c\")" -> "2",
      s"$json.at(\"/a/1/~0d\")" -> "3",
      s"$json.at(\"/a/1/\")" -> "4",
      s"$json.at(\"/0\")" -> "5",
      s"$json.at(\"\").at(\"/a/0\")" -> "1",
      s"$json.at(\"/a/01\").as[Int+]" -> "Ok(None)",
      s"$json.at(\"/a/-\").as[Int+]" -> "Ok(None)",
      s"$json.at(\"a\").as[Int+]" -> "Ok(None)")
  }

  test("JSONPath") {
    val json = parsed("""{"o":[{"p":3,"t":["x","y"]},{"p":8.5,"t":[]},{"q":null}],"p":1}""")
    def query(path: String) = s"$json.query(${text(path)}).mapErr(_.message)"
    lines("",
      query("$.o[0,2]") -> """Ok(Vector({"p":3,"t":["x","y"]}, {"q":null}))""",
      query("$.o[-1:]") -> """Ok(Vector({"q":null}))""",
      query("$.o[::-1].p") -> "Ok(Vector(8.5, 3))",
      query("$..p") -> "Ok(Vector(1, 3, 8.5))",
      query("$.o[?@.p > 3 || !@.t].p") -> "Ok(Vector(8.5))",
      query("$.o[?length(@.t) == 2].p") -> "Ok(Vector(3))",
      query("$.o[?count(@.*) == 1]") -> """Ok(Vector({"q":null}))""",
      query("$.o[?search(@.t[0], '[x-z]')].p") -> "Ok(Vector(3))",
      query("$.o[?@.p == $.o[1].p].p") -> "Ok(Vector(8.5))",
      query("$.none") -> "Ok(Vector())",
      s"JsonQuery.parse(${text("$..t[0]")})?.placesIn($json)" -> """Vector(($['o'][0]['t'][0], "x"))""",
      query("o") -> "Err(a query starts with '$' (line 1, column 1))",
      query("$.o[?@.* == 1]") -> "Err(only a query for a single value can be compared (line 1, column 6))")
  }

  test("diff, patch and canonical") {
    val a = parsed("""{"a":[1,2,3,4],"b":{"c":1,"d/e":2},"f":true}""")
    val b = parsed("""{"a":[2,3,9,4],"b":{"c":1,"d/e":[]},"g":null}""")
    lines("",
      s"$a.diff($a)" -> "[]",
      s"$a.patch($a.diff($b))?.canonical == $b.canonical" -> "true",
      s"$b.patch($b.diff($a))?.canonical == $a.canonical" -> "true",
      s"$a.patch(${parsed("""[{"op":"move","from":"/a/0","path":"/a/3"},{"op":"copy","from":"/f","path":"/b/x"},{"op":"test","path":"/b/c","value":1.0}]""")})?" -> """{"a":[2,3,4,1],"b":{"c":1,"d/e":2,"x":true},"f":true}""",
      s"$a.patch(${parsed("""[{"op":"add","path":"/z","value":1},{"op":"remove","path":"/a/9"}]""")}).isErr" -> "true",
      s"$a.patch(${parsed("""[{"op":"test","path":"/f","value":false}]""")}).isErr" -> "true",
      s"${parsed("""{"b":[1.0,1e21,0.000001,1e-7,-0.0],"a":"\u20ac\n","A":null}""")}.canonical" -> """{"A":null,"a":"€\n","b":[1,1e+21,0.000001,1e-7,0]}""")
  }

  test("schemas") {
    val setup =
      """fn check(schema: String, json: String, formats: Bool = false): String = JsonSchema.parse(schema, formats = formats) match {
        |  case Err(error) => "wrong schema: ${error.message}"
        |  case Ok(made) => Json.parse(json) match {
        |    case Err(error) => error.message
        |    case Ok(value) => {
        |      vl errors = made.validate(value)
        |      if (made.isValid(value) != errors.isEmpty) "isValid is wrong" else errors.map(_.message).toString
        |    }
        |  }
        |}""".stripMargin
    def check(schema: String, json: String, more: String = "") = s"check(${text(schema)}, ${text(json)}$more)"
    val tree = """{"$defs":{"t":{"type":"object","properties":{"v":{"type":"integer"},"next":{"$ref":"#/$defs/t"}},"required":["v"],"unevaluatedProperties":false}},"$ref":"#/$defs/t"}"""
    lines(setup,
      check(tree, """{"v":1,"next":{"v":2.0}}""") -> "Vector()",
      check(tree, """{"v":1,"next":{"next":{"v":"x"},"w":1}}""") -> "Vector(next.v: this is missing, next.next.v: expected a whole number, found a text, next.w: this key isn't expected here)",
      check("""{"items":{"multipleOf":0.1},"uniqueItems":true,"maxItems":3}""", "[0.3,1,1.0,0.25]") ->
        "Vector([2]: this element is there twice, 4 elements are too many, at most 3 are allowed, [3]: 0.25 is not a multiple of 0.1)",
      check("""{"oneOf":[{"type":"integer"},{"minimum":2}]}""", "3") -> "Vector(this fits more than one of the forms that exclude each other)",
      check("""{"if":{"properties":{"k":{"const":1}}},"then":{"required":["a"]},"else":{"required":["b"]}}""", """{"k":2}""") -> "Vector(b: this is missing)",
      check("""{"pattern":"^\\p{Lu}[a-z]{2,3}$"}""", "\"Łab\"") -> "Vector()",
      check("""{"pattern":"^\\p{Lu}[a-z]{2,3}$"}""", "\"Łabcd\"") -> """Vector("Łabcd" doesn't fit the pattern '^\p{Lu}[a-z]{2,3}$')""",
      check("""{"format":"date"}""", "\"2026-02-30\"") -> "Vector()",
      check("""{"format":"date"}""", "\"2026-02-30\"", ", formats = true") -> "Vector(\"2026-02-30\" is not a date, such as \"2026-03-05\")",
      check("""{"dependencies":{"a":["b"]}}""", """{"a":1}""") -> "Vector(b: this is missing, and 'a' needs it)",
      check("""{"$ref":"#"}""", "1") -> "Vector(the schema refers to itself without end)",
      check("false", "1") -> "Vector(nothing is allowed here)",
      s"""JsonSchema.parse(${text("""{"items":{"$ref":"https://e.com/n"}}""")}, schemas = Map("https://e.com/n" -> Json("type" -> "null")))?.isValid(Json.parse("[null]")?)""" -> "true",
      s"""JsonSchema.parse(${text("""{"items":{"$ref":"https://e.com/n"}}""")}).isErr""" -> "true",
      s"""JsonSchema.parse(${text("""{"$schema":"http://json-schema.org/draft-07/schema#"}""")}).mapErr(_.path)""" -> "Err([\"$schema\"])",
      s"""JsonSchema.parse(${text("""{"properties":{"a":{"pattern":"(?=x)"}}}""")}).isErr""" -> "true")
  }

  test("a schema with more nodes than fit at first") {
    val fields = (1 to 200).map(i => s""""k$i":{"oneOf":[{"type":"object","properties":{"a":{"type":"null"}},"required":["a"]},{"type":"integer"}]}""").mkString("{\"properties\":{", ",", "}}")
    lines("", s"JsonSchema.parse(${text(fields)})?.validate(Json(\"k7\" -> 1, \"k200\" -> \"x\"))" ->
      "Vector(JsonError(this fits none of the 2 forms that are allowed, k200, 0, 0))")
  }

  test("the schema of a type fits what toJson writes, and is one itself") {
    val setup =
      """@tag("type") enum Shape {
        |  case Circle(radius: Double)
        |  @name("box") case Box(width: Int, height: Int = 1)
        |}
        |enum Kind {
        |  case New
        |  @name("in-use") @alias("used") case Used
        |}
        |record Tree[T](value: T, children: List[Tree[T]] = List[Tree[T]]())
        |record All(a: Byte, b: Char, c: Int+, d: List[Kind], e: Map[String, Shape], f: (Int, String), g: Tree[Kind], h: Bytes, i: Json,
        |  @name("ess") @alias("s") j: Set[Int], k: All+, @skip l: Int = 5)
        |fn all(): All = All(1.toByte, 'x', None, List(Kind.New, Kind.Used), Map("m" -> Shape.Box(1, 2), "n" -> Shape.Circle(1.5)), (1, "t"),
        |  Tree(Kind.New, List(Tree(Kind.Used))), "abc".toBytes, Json("z" -> 1), Set(1), None)
        |fn schema(): Result[JsonSchema, JsonError] = JsonSchema.from(Json.schemaOf[All])""".stripMargin
    lines(setup,
      "Json.schemaOf[List[Int+]]" -> """{"$schema":"https://json-schema.org/draft/2020-12/schema","type":"array","items":{"type":["integer","null"],"minimum":-2147483648,"maximum":2147483647}}""",
      "Json.schemaOf[Shape]" -> ("""{"$schema":"https://json-schema.org/draft/2020-12/schema","oneOf":[{"type":"object","properties":{"type":{"const":"Circle"},"radius":{"type":"number"}},"required":["type","radius"]},""" +
        """{"type":"object","properties":{"type":{"const":"box"},"width":{"type":"integer","minimum":-2147483648,"maximum":2147483647},"height":{"type":"integer","minimum":-2147483648,"maximum":2147483647}},"required":["type","width"]}]}"""),
      "Json.schemaOf[Json]" -> """{"$schema":"https://json-schema.org/draft/2020-12/schema"}""",
      "schema()?.validate(all().toJsonValue)" -> "Vector()",
      "schema()?.validate(Json.parse(all().toJson(nulls = true))?)" -> "Vector()",
      "schema()?.validate(all().toJsonValue.set(_.a, 256).set(_.d[0], \"Old\").set(_.e.m.width, \"w\").set(_.f, 1).set(_.k, Json(\"a\" -> 1)).remove(_.ess)).map(_.path)" ->
        "Vector(a, d[0], e.m.width, f, k.b, k.d, k.e, k.f, k.g, k.h, k.i)",
      "JsonSchema.parse(\"{\\\"\\$ref\\\":\\\"https://json-schema.org/draft/2020-12/schema\\\"}\")?.validate(Json.schemaOf[All])" -> "Vector()")
  }

  test("the shape of a type") {
    val setup =
      """import jez.json.*
        |import jez.time.Date
        |enum Size { case Small, Large }
        |enum Part {
        |  case Plain(text: String)
        |  @name("link") @alias("a") case Link(to: Part+)
        |}
        |record Pair[T](left: T, right: T)
        |record All(@decimal(10, 2) a: Decimal, b: Map[String, (Int, Float)], @skip c: Int = 1, @name("dd") @alias("ddd") d: Bytes, e: Json, f: UShort)
        |record Two(a: Pair[Int], b: Pair[Date], c: Pair[Int]+)
        |fn back(shape: TypeShape): Bool = shape.toJsonValue.as[TypeShape]() == Ok(shape)""".stripMargin
    lines(setup,
      "TypeShape.of[Vector[Char]]" -> "List(Text)",
      "TypeShape.of[Size]" -> "Names(Size, Vector(ShapeCase(Small, Vector(), Vector()), ShapeCase(Large, Vector(), Vector())))",
      "TypeShape.of[Part]" -> ("Choice(Part, type, Vector(ShapeCase(Plain, Vector(ShapeField(text, Text, true, Vector())), Vector()), " +
        "ShapeCase(link, Vector(ShapeField(to, Optional(Within(Part)), false, Vector())), Vector(a))))"),
      "TypeShape.of[All]" -> ("Record(All, Vector(ShapeField(a, Decimal(Some(10), Some(2)), true, Vector()), ShapeField(b, Map(Text, Tuple(Vector(Whole(32, true), Number(32)))), true, Vector()), " +
        "ShapeField(dd, Bytes, true, Vector(ddd)), ShapeField(e, Anything, true, Vector()), ShapeField(f, Whole(16, false), true, Vector())))"),
      "TypeShape.of[Pair[Date]]" -> "Record(Pair[Date], Vector(ShapeField(left, Written(Date), true, Vector()), ShapeField(right, Written(Date), true, Vector())))",
      "back(TypeShape.of[All]) && back(TypeShape.of[Part]) && back(TypeShape.of[Two])" -> "true")
  }

  test("a schema and a query in several Futures") {
    val source =
      """import jez.json.*
        |fn main(): Result[Unit, JsonError] = {
        |  vl schema = JsonSchema.parse("{\"items\":{\"type\":\"integer\",\"maximum\":5}}")?
        |  vl query = JsonQuery.parse("\$[?@ > 5]")?
        |  vl counts = (0 until 200).toVector.parallel.map(i => {
        |    vl json = Json.parse("[1,$i,7]").getOrElse(Json.Null)
        |    schema.validate(json).size * 10 + query.valuesIn(json).size
        |  })
        |  print(counts.toVector.sum)
        |  Ok(())
        |}""".stripMargin
    val expected = (0 until 200).map(i => (if i > 5 then 2 else 1) * 11).sum
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 8)) do assertEquals((outcome.output, outcome.errors), (s"$expected\n", ""))
  }

  private val pieces =
    """class Place { mt at: Int = 0 }
      |fn pieces(text: String, size: Int): JsonReader = {
      |  vl bytes = text.toBytes
      |  vl place = Place()
      |  JsonReader.from(() => {
      |    vl next = bytes.drop(place.at).take(size)
      |    place.at += size
      |    Ok(next)
      |  })
      |}
      |fn all(reader: JsonReader): String = {
      |  mt out = ""
      |  mt goesOn = true
      |  while (goesOn) reader.next() match {
      |    case Ok(Some(part)) => out += "$part "
      |    case Ok(None) => {
      |      out += "END"
      |      goesOn = false
      |    }
      |    case Err(error) => {
      |      out += "${error.path}|${error.message}"
      |      goesOn = false
      |    }
      |  }
      |  out
      |}
      |// The text has to give the same in pieces of any size.
      |fn parts(text: String): String = {
      |  vl whole = all(JsonReader.of(text))
      |  vl skipped = JsonReader.of(text).skip().toString
      |  for (size : 1 to 9) {
      |    if (all(pieces(text, size)) != whole) print("different in pieces of $size")
      |    if (pieces(text, size).skip().toString != skipped) print("skip is different in pieces of $size")
      |  }
      |  whole
      |}""".stripMargin

  test("JsonReader gives the same in pieces of any size") {
    def parts(json: String) = s"parts(${text(json)})"
    lines(pieces,
      parts("""{"a": [1, -2.5e3, "zażółć \n", null], "b\u0041": {}, "c": [[]], "d": true}""") ->
        "ObjectStart Key(a) ListStart Value(1) Value(-2500.0) Value(\"zażółć \\n\") Value(null) ListEnd Key(bA) ObjectStart ObjectEnd Key(c) ListStart ListStart ListEnd ListEnd Key(d) Value(true) ObjectEnd END",
      parts(" 12 ") -> "Value(12) END",
      parts("[1 2]") -> "ListStart Value(1) [0]|[0]: expected ',' or ']', found '2' (line 1, column 4)",
      parts("{\"a\" 1}") -> "ObjectStart |expected ':', found '1' (line 1, column 6)",
      parts("{\"a\":1,}") -> "ObjectStart Key(a) Value(1) a|a: expected a key, found '}' (line 1, column 8)",
      parts("[1] 2") -> "ListStart Value(1) ListEnd |expected the end, found '2' (line 1, column 5)",
      parts("[1,\n@]") -> "ListStart Value(1) [1]|[1]: expected a number, found '@' (line 2, column 1)",
      parts("{\"a\":[tru]}") -> "ObjectStart Key(a) ListStart a[0]|a[0]: this value isn't complete (line 1, column 10)",
      parts("[\"ab") -> "ListStart [0]|[0]: the text ends in the middle of a value (line 1, column 5)",
      parts("") -> "|the text ends in the middle of a value (line 1, column 1)")
  }

  test("JsonReader.each and the mistakes in it") {
    val setup = pieces + "\nrecord Order(id: Int, tags: List[String])\nfn each(text: String, size: Int = 3): Unit = print(pieces(text, size).each[Order](_.orders.each, order => print(order)).mapErr(_.message))"
    val json = """{"meta": {"x": [1]}, "orders": [{"id": 1, "tags": ["a"]}, {"id": 2, "tags": []}], "rest": 1}"""
    val source = s"import jez.json.*\n$setup\nfn main(): Unit = {\n" + List(json, json.replace("2,", "\"x\","), json.replace("orders", "order"), json.replace("1]}", "1]"), json.dropRight(1), """{"orders": 5}""")
      .map(one => s"  each(${text(one)})\n").mkString + "}\n"
    for mode <- BuildMode.values do
      val outcome = run(source, mode)
      assertEquals(outcome.errors, "")
      assertNoDiff(outcome.output,
        """Order(1, List(a))
          |Order(2, List())
          |Ok(())
          |Order(1, List(a))
          |Err(orders[1].id: expected a whole number, found "x" (line 1, column 66))
          |Err(orders: this is missing (line 1, column 92))
          |Err(meta: expected ',' or '}', found the end (line 1, column 92))
          |Order(1, List(a))
          |Order(2, List())
          |Err(rest: expected ',' or '}', found the end (line 1, column 92))
          |Err(orders: expected a list or an object, found a number (line 1, column 12))
          |""".stripMargin)
  }

  test("JsonWriter writes a file that JsonReader reads with little memory") {
    val source =
      """import jez.json.*
        |import jez.io.File
        |record Order(id: Int, name: String)
        |class Sum { mt value: Long = 0L }
        |fn run(): Result[Unit, Error] = {
        |  vl writer = JsonWriter.file("big.json")?
        |  writer.beginObject()
        |  writer.key("orders")
        |  writer.beginList()
        |  for (i : 0 until 1000000) {
        |    writer.value(Order(i, "a name that makes it longer"))
        |    if (i == 500000) print(File("big.json").read().isOk)
        |  }
        |  writer.end()
        |  writer.field("last", true)
        |  writer.end()
        |  writer.close()?
        |  vl sum = Sum()
        |  JsonReader.file("big.json")?.each[Order](_.orders.each, one => { sum.value += one.id.toLong })?
        |  print(sum.value)
        |  vl reader = JsonReader.file("big.json")?
        |  reader.next()?
        |  reader.next()?
        |  reader.skip()?
        |  print(reader.next()?)
        |  print(reader.read[Bool]()?)
        |  print(JsonReader.file("nothing.json").mapErr(_.message))
        |  print(JsonWriter.file("no/thing.json").mapErr(_.message))
        |  Ok(())
        |}
        |fn main(): Unit = run() match {
        |  case Ok(_) => ()
        |  case Err(error) => print(error.message)
        |}""".stripMargin
    // The file has 51 MB.
    for outcome <- runWith(source, BuildMode.Release, List(2)) do
      assertNoDiff(outcome.output,
        """false
          |499999500000
          |Some(Key(last))
          |true
          |Err(can't read 'nothing.json': No such file or directory)
          |Err(can't write 'no/thing.json': No such file or directory)
          |""".stripMargin)
  }

  test("JsonWriter in memory and to a function") {
    lines(
      """import jez.io.File
        |class Parts { mt all: String = "" }
        |fn written(): String = {
        |  vl writer = JsonWriter.inMemory()
        |  writer.beginList()
        |  writer.value(Some(1))
        |  writer.beginObject()
        |  writer.end()
        |  writer.beginObject()
        |  writer.field("a\"b", List("x"))
        |  writer.key("c")
        |  writer.beginList()
        |  writer.end()
        |  writer.end()
        |  writer.end()
        |  writer.text
        |}
        |fn sent(fails: Bool): String = {
        |  vl parts = Parts()
        |  vl writer = JsonWriter.to(text => {
        |    parts.all += text
        |    if (fails) File("none").read().map(_ => ()) else Ok(())
        |  })
        |  writer.value("one")
        |  "${writer.close().mapErr(_.message)} ${parts.all}"
        |}""".stripMargin,
      "written()" -> """[1,{},{"a\"b":["x"],"c":[]}]""",
      "sent(false)" -> "Ok(()) \"one\"",
      "sent(true)" -> "Err(can't read 'none': No such file or directory) \"one\"")
  }

  for (calls, message) <- List(
      "writer.end()" -> "'end' needs an object or a list that has been begun",
      "writer.key(\"a\")" -> "the key 'a' needs an object around it",
      "writer.beginObject()\n  writer.value(1)" -> "a value in an object needs a key before it",
      "writer.beginObject()\n  writer.key(\"a\")\n  writer.end()" -> "a key needs a value before 'end'",
      "writer.value(1)\n  writer.value(2)" -> "a text in JSON has only one value",
      "writer.beginList()\n  print(writer.text)" -> "1 object or list has no 'end' yet"
    )
  do
    test(s"JsonWriter stops at a mistake: ${calls.linesIterator.map(_.trim).mkString(", ")}") {
      val outcome = run(s"import jez.json.*\nfn main(): Unit = {\n  vl writer = JsonWriter.inMemory()\n  $calls\n}", BuildMode.Development)
      assertEquals(outcome.status, 1)
      assert(outcome.errors.contains(message), outcome.errors)
    }
