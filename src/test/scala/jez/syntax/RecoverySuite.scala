package jez.syntax

import java.nio.file.{Files, Path}

import scala.util.Random

/** What the parser makes of files with errors, for an editor. */
class RecoverySuite extends munit.FunSuite:

  /** The names of the definitions and values that are left, and the errors with their lines. */
  private def recovered(source: String): (String, List[String], Boolean) =
    val found = Parser.recover(source)
    val names = List.newBuilder[String]
    def visit(part: Any): Unit =
      part match
        case Definition.Function(_, name, _, _, _, _, _)  => names += name
        case Definition.Record(_, name, _, _, _, _, _)    => names += name
        case Definition.Class(_, name, _, _, _, _, _)     => names += name
        case Definition.EnumCase(name, _, _)              => names += name
        case Definition.Value(_, _, target, _, _)         => names ++= target.names
        case Expr.Call(Expr.Name(name), _)                => names += s"$name()"
        case _                                            => ()
      part match
        case parts: Iterable[?] => parts.foreach(visit)
        case part: Product      => part.productIterator.foreach(visit)
        case _                  => ()
    visit(found.tree)
    (names.result().mkString(" "), found.errors.map(error => s"${Lines(source).position(error.span.start)._1}: ${error.message}"), found.isIncomplete)

  test("a statement that stops in the middle") {
    val source =
      """fn first(): Unit = {
        |  vl a =
        |  vl b = 2
        |  user.
        |}
        |
        |fn second(): Unit = {
        |  vl c = (1 +
        |  vl d = foo(1, 2
        |  vl e = 3
        |  if (e > 
        |  bar()
        |}
        |fn third(): Unit = print("x")
        |""".stripMargin
    val (names, errors, isIncomplete) = recovered(source)
    assertEquals(names, "first a b second c d foo() e bar() third print()")
    assertEquals(isIncomplete, false)
    assertEquals(errors, List(
      "3: expected an expression, found 'vl'",
      "5: expected a member name, found '}'",
      "9: expected an expression, found 'vl'",
      "10: expected ')' or ',', found 'vl'",
      "13: expected ')' to close the '(' after 'if', found '}'"
    ))
  }

  test("definitions with errors") {
    val source =
      """record User(name String)
        |record Order(id: Int)
        |enum Color {
        |  case Red
        |  case 5
        |  case Blue
        |}
        |class Box {
        |  fn one(): Int = 1
        |  fn (): Int
        |  fn two(): Int = "a
        |}
        |}
        |fn main(): Unit = {
        |  vl x = 1
        |
        |fn last(): Unit = done()
        |""".stripMargin
    val (names, errors, isIncomplete) = recovered(source)
    assertEquals(names, "Order Red Blue Box one two main x last done()")
    assertEquals(isIncomplete, true)
    assertEquals(errors.map(_.takeWhile(_ != ':')), List("1", "5", "10", "11", "13", "17"))
  }

  test("a file without errors stays the same") {
    val source = "fn main(): Unit = {\n      vl x = 1\n  print(x)\n}\n"
    assertEquals(Parser.recover(source).tree, Parser.parse(source).toOption.get)
    assertEquals(Parser.recover(source).errors, Nil)
  }

  test("any damage") {
    val random = Random(7)
    val files = List("library.jez", "sql/queries.jez", "json/json.jez", "http/server.jez").map(name => Path.of("src/main/resources/jez", name)).filter(Files.exists(_))
    assert(files.length > 1)
    for file <- files do
      val lines = Files.readString(file).linesIterator.toVector
      for _ <- 1 to 60 do
        val start = random.nextInt(lines.length - 40)
        val part = lines.slice(start, start + 40).mkString("\n")
        val at = random.nextInt(part.length - 1)
        val damaged = random.nextInt(4) match
          case 0 => part.take(at)
          case 1 => part.patch(at, "", 1 + random.nextInt(9))
          case 2 => part.patch(at, List("(", "{", "\"", "}", ")", "/*", "'", "`", "${", ".")(random.nextInt(10)), 0)
          case _ => part
        val found = Parser.recover(damaged)
        assertEquals(found.errors.isEmpty, Parser.parse(damaged).isRight, damaged)
  }
