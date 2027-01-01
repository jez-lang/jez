package jez

import java.nio.file.{Files, Path}

import jez.lower.BuildMode
import jez.typed.Annotations

/** Annotations such as `@name("e-mail")`. */
class AnnotationSuite extends ProgramChecks:

  private def errorsOf(source: String): List[String] =
    val executable = Files.createTempFile("jez-test", "")
    val errors =
      try Compiler().compile("test.jez", source, BuildMode.Development, executable, Packages.none).left.getOrElse("")
      finally Files.deleteIfExists(executable): Unit
    errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse(""))

  private def testErrors(name: String, source: String)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") { assertEquals(errorsOf(s"$source\nfn main(): Unit = ()"), expected.toList) }

  private val folder = FunFixture[Path](
    _ => Files.createTempDirectory("jez-annotations"),
    folder =>
      Files.list(folder).forEach(Files.delete(_))
      Files.delete(folder)
  )

  folder.test("columns of CSV files") { folder =>
    def file(name: String, text: String): String = Files.writeString(folder.resolve(name), text).toString
    val renamed = file("a.csv", "tel,id,home_city,name\n5,1,Gdynia,Ann\n6,2,,Bob\n")
    val both = file("b.csv", "name,full-name,id,home_city,phone_number\nx,Ann,1,,5\n")
    val missing = file("c.csv", "id,home_city,phone_number\n")
    val plain = file("d.csv", "1,Ann,,x\n")
    val source =
      s"""@names(snakeCase)
         |record User(
         |  id: Int,
         |  @name("full-name") @alias("name") name: String,
         |  homeCity: String+,
         |  @alias("phone") @alias("tel")
         |  phoneNumber: Long,
         |  @skip password: String = "none"
         |)
         |fn main(): Unit = {
         |  for (file : List("$renamed", "$both", "$missing")) print(Dataset.readCsv[User](file).mapErr(_.message))
         |  print(Dataset.readCsv[User]("$plain", header = false).mapErr(_.message))
         |}""".stripMargin
    for mode <- BuildMode.values do
      val outcome = run(source, mode)
      assertEquals(
        outcome.copy(output = outcome.output.replace(folder.toString, "...")),
        Outcome(0, lines(List(
          "Ok(Dataset(User(1, Ann, Some(Gdynia), 5, none), User(2, Bob, None, 6, none)))",
          "Ok(Dataset(User(1, Ann, None, 5, none)))",
          "Err(.../c.csv:1: the header has no column 'full-name')",
          "Err(.../d.csv:1: 'x' in the column 'phone_number' is not a Long)"
        )), ""),
        mode
      )
  }

  testProgram(
    "they don't change the program itself",
    """@names(upperCase) @tag("kind")
      |private enum Shape {
      |  @name("circle") case Circle(@name("radius") r: Double)
      |  @name("sq")
      |  case Square(side: Double)
      |  case Dot
      |}
      |@names(kebabCase) record One(@skip firstName: String = "a", b: Int)
      |fn main(): Unit = {
      |  print(List(Shape.Circle(2), Shape.Square(1), Shape.Dot))
      |  print(One(b = 1).copy(firstName = "x"))
      |}""".stripMargin
  )("List(Circle(2.0), Square(1.0), Dot)", "One(x, 1)")

  test("the words of a name") {
    for (name, expected) <- List(
        "fullName" -> "full Name", "HTTPServer" -> "HTTP Server", "userID" -> "user ID", "line2Text" -> "line2 Text", "a" -> "a",
        "snake_case" -> "snake case", "_x" -> "x", "żółtyŻółw" -> "żółty Żółw", "DarkRed" -> "Dark Red"
      )
    do assertEquals(Annotations.words(name).mkString(" "), expected, name)
  }

  testErrors(
    "wrong places and arguments",
    """@names(snake)
      |record A(@skip x: Int, @names(snakeCase) y: Int, @foo z: Int, @name() w: Int, @name("a", "b") v: Int)
      |@name("x") @tag("kind") record C(a: Int)
      |enum D {
      |  @skip case X(a: Int)
      |}
      |record G(@skip(1) a: Int = 1, @skip @name("b") b: Int = 2, @name(a) c: Int, @name("$a") d: Int)""".stripMargin
  )(
    "test.jez:1:1: '@names' needs 'snakeCase', 'kebabCase', 'camelCase' or 'upperCase', as in '@names(snakeCase)'",
    "test.jez:2:10: '@skip' needs a default value for 'x', because nothing else gives it one",
    "test.jez:2:24: '@names' can't stand before a field, only before a record or an enum",
    "test.jez:2:50: there is no annotation '@foo'. jez has '@name', '@names', '@alias', '@skip', '@tag', '@table', '@decimal', '@unit', '@text', '@path', '@get', '@post', '@put', '@patch', '@delete', '@header', '@cookie', '@test', '@simulated', '@service', '@open', '@close', '@inverse', '@noAllocation', '@noWaiting'",
    "test.jez:2:63: '@name' needs one text, as in '@name(\"e-mail\")'",
    "test.jez:2:79: '@name' needs one text, as in '@name(\"e-mail\")'",
    "test.jez:3:1: '@name' can't stand before a record, only before a field, a case or a parameter",
    "test.jez:3:12: '@tag' can't stand before a record, only before an enum",
    "test.jez:5:3: '@skip' can't stand before a case, only before a field",
    "test.jez:7:10: '@skip' takes no arguments",
    "test.jez:7:37: 'b' has '@skip', so it needs no '@name'",
    "test.jez:7:60: '@name' needs one text, as in '@name(\"e-mail\")'",
    "test.jez:7:77: '@name' needs one text, as in '@name(\"e-mail\")'"
  )

  testErrors(
    "'@text' in wrong places",
    """record A(@text a: Int, @text @decimal(3, 1) b: Decimal, @text(1) c: Decimal, @text d: List[Decimal], @text e: Decimal++)
      |@text record B(a: Int)""".stripMargin
  )(
    "test.jez:1:10: '@text' is for a Decimal, and 'a' is an Int",
    "test.jez:1:30: 'b' is a text in files, so it needs no '@decimal'",
    "test.jez:1:57: '@text' takes no arguments",
    "test.jez:1:78: '@text' is for a Decimal, and 'd' is a List[Decimal]",
    "test.jez:1:102: '@text' is for a Decimal, and 'e' is a Decimal++",
    "test.jez:2:1: '@text' can't stand before a record, only before a field"
  )

  testProgram(
    "a Decimal as a text",
    """import jez.json.*
      |import jez.yaml.*
      |record Price(@text @name("net") amount: Decimal, @text tax: Decimal+, @text fee: Decimal = Decimal("0.10"))
      |fn read(text: String): Unit = print(Json.read[Price](text).mapErr(_.message))
      |fn main(): Unit = {
      |  print(Price(Decimal("0.10"), None).toJson)
      |  print(Price(Decimal("12.50"), Some(Decimal("1"))).toYaml)
      |  read("{\"net\": \"-0.10\", \"tax\": \"2.00\"}")
      |  read("{\"net\": \"12345678901234567890.10\", \"tax\": null, \"fee\": \"1e2\"}")
      |  read("{\"net\": \"x\"}")
      |  read("{\"net\": \"\"}")
      |  read("{\"net\": 0.10}")
      |  read("{\"net\": \"1\", \"tax\": \"1,5\"}")
      |}""".stripMargin
  )(
    """{"net":"0.10","fee":"0.10"}""",
    "net: \"12.50\"",
    "tax: \"1\"",
    "fee: \"0.10\"",
    "",
    "Ok(Price(-0.10, Some(2.00), 0.10))",
    "Ok(Price(12345678901234567890.10, None, 100))",
    "Err(net: this text is not a number (line 1, column 9))",
    "Err(net: this text is not a number (line 1, column 9))",
    "Err(net: expected a text, found 0.10 (line 1, column 9))",
    "Err(tax: this text is not a number (line 1, column 21))"
  )

  testErrors(
    "the same name twice",
    """record B(@name("b") a: Int, b: Int, @name("q") @name("r") c: Int, @alias("d") d: Int)
      |@tag("a") enum D {
      |  case X(a: Int)
      |  @name("X") case Y
      |}
      |@tag("a") enum E { case P, Q }
      |@names(upperCase) enum F { case AB, Ab }""".stripMargin
  )(
    "test.jez:1:29: the fields 'a' and 'b' both have the name 'b'",
    "test.jez:1:48: '@name' is written twice",
    "test.jez:1:67: 'd' has the name 'd' twice",
    "test.jez:2:1: the tag 'a' is also the name of a field of 'X'",
    "test.jez:4:3: the cases 'X' and 'Y' both have the name 'X'",
    "test.jez:6:1: '@tag' needs a case with fields, and 'E' has none",
    "test.jez:7:1: the cases 'AB' and 'Ab' both have the name 'AB'"
  )

  for (source, expected) <- List(
      "@name(\"a\") fn f(): Int = 1\nfn main(): Unit = ()" -> "1:1: '@name' can't stand before a function, only before a field, a case or a parameter",
      "@names(snakeCase) private class A(x: Int)\nfn main(): Unit = ()" -> "1:1: '@names' can't stand before a class, only before a record or an enum",
      "fn f(@tag(\"x\") a: Int): Int = a\nfn main(): Unit = ()" -> "1:6: '@tag' can't stand before a parameter, only before an enum",
      "class A(@name(\"x\") a: Int)" -> "1:9: an annotation can't stand before a class parameter, only before a record, an enum, a class, an object, a function, a parameter, a field or a case",
      "fn f(): Unit = { @name(\"a\") print(1) }" -> "1:18: an annotation can't stand before 'print', only before a record, an enum, a class, an object, a function, a parameter, a field or a case",
      "enum A { @name(\"x\") case B, C }" -> "1:27: a 'case' with an annotation needs its own line and its own 'case'",
      "record A(@name(\"a\\nb\") x: Int)\nfn main(): Unit = ()" -> "1:10: the text of '@name' can't have a line break or another control character in it",
      "enum A { case B; @name(\"a\") }" -> "1:18: an annotation needs a record, an enum, a class, an object, a function, a field or a case after it"
    )
  do test(s"error: $source") { assertEquals(errorsOf(source), List(s"test.jez:$expected")) }
