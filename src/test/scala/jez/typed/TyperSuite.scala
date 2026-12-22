package jez.typed

import jez.syntax.Parser

/** Checks the errors. `ProgramSuite` covers programs without any. */
class TyperSuite extends munit.FunSuite:

  /** The error must start at the `«` in the source. */
  private def testError(marked: String, message: String)(using munit.Location): Unit =
    test(s"error: $marked") {
      val source = marked.replace("«", "")
      val errors = Parser.parse(source).left.map(List(_)).flatMap(Typer.check).left.getOrElse(Nil)
      assertEquals(errors.map(e => e.span.start -> e.message), List(marked.indexOf('«') -> message))
    }

  /** The code becomes the body of `main`, next to a few functions to call. */
  private def testBodyError(marked: String, message: String)(using munit.Location): Unit =
    testError(
      s"""fn main(): Unit = {
         |  $marked
         |}
         |fn one(a: Int): Int = a
         |fn two(a: Int, b: Int = 0): Int = a
         |fn seven: Int = 7
         |fn wide(n: Long): Long = n
         |""".stripMargin,
      message
    )

  private val twoTypes = "Convert one of them, for example with '.toDouble'"

  // Names
  testBodyError("«x", "'x' is not defined")
  testBodyError("«x()", "'x' is not defined")
  testBodyError("vl x = «y; vl y = 1", "'y' is used before it is defined")
  testBodyError("vl x = 1; { vl y = «x; vl x = 2 }", "'x' is used before it is defined")
  testBodyError("vl x = «x", "'x' is used before it is defined")
  testBodyError("vl x = 1; «vl x = 2", "'x' is defined twice in this block")
  testBodyError("{ vl x = 1 }; «x", "'x' is not defined")
  testBodyError("«one", "'one' is a function. Call it with parentheses")
  testBodyError("«seven()", "'seven' is called without parentheses")
  testBodyError("vl x = 1; «x()", "'x' is a value, not a function")
  testError("fn main(): Unit = ()\nfn f(): Int = 1\n«fn f(a: Int): Int = 1", "'f' is defined twice")
  testError("fn main(): Unit = ()\nfn f(a: Int, «a: Int): Int = 1", "the parameter 'a' is defined twice")
  testError("fn main(): Unit = ()\nfn f(a: «Itn): Int = 1", "there is no type 'Itn'")
  testError("fn main(): Unit = ()\nfn f(a: Int, b: Int = «a): Int = 1", "'a' is not defined")

  // Calls
  testBodyError("«one()", "this call of 'one' needs a value for 'a'")
  testBodyError("one(1, «2)", "'one' takes 1 argument, not 2")
  testBodyError("one(«c = 1)", "'one' has no parameter 'c'")
  testBodyError("two(1, «a = 2)", "the parameter 'a' is given twice")
  testBodyError("two(b = 1, «2)", "an argument without a name can't follow one with a name")
  testBodyError("one(«true)", "expected Int, found Boolean")
  testBodyError("«print(1, 2)", "'print' takes one value")
  testBodyError("«printch()", "'printch' takes one value")
  testBodyError("print(«())", "this has no value to print")

  // Types
  testBodyError("vl x: Int = «true", "expected Int, found Boolean")
  testBodyError("vl x = 1; vl y: Double = «x", "expected Double, found Int. Convert it with '.toDouble'")
  testBodyError("vl x: Int = «2.5", "expected Int, found Double. Convert it with '.toInt'")
  testBodyError("vl x: Double = «5L", "expected Double, found Long. Convert it with '.toDouble'")
  testBodyError("vl x: Int = «if (true) 1", "expected Int, found Unit. An 'if' without 'else' has no value")
  testBodyError("vl x: Int = «{ vl y = 1 }", "expected Int, but this block doesn't end with a value")
  testBodyError("vl x: Int = if (true) 1 else «false", "expected Int, found Boolean")
  testBodyError("vl x = «if (true) 1 else false", "the branches of this 'if' have different types, Int and Boolean")
  testBodyError("if («1) ()", "expected Boolean, found Int")
  testBodyError("while («1) ()", "expected Boolean, found Int")
  testBodyError("vl x = 1; «x + 2.5", s"'+' needs the same type on both sides, but has Int and Double. $twoTypes")
  testBodyError("«wide(1) == one(1)", s"'==' needs the same type on both sides, but has Long and Int. $twoTypes")
  testBodyError("«true + 1", "'+' doesn't work on Boolean")
  testBodyError("«true < false", "'<' doesn't work on Boolean")
  testBodyError("«1.5 & 1", "'&' doesn't work on Double")
  testBodyError("«~1.5", "'~' doesn't work on Double")
  testBodyError("«-true", "'-' doesn't work on Boolean")
  testBodyError("!«1", "expected Boolean, found Int")
  testBodyError("1 < 2 && «3", "expected Boolean, found Int")
  testBodyError("vl x = 1; «x.size", "Int has no member 'size'")
  testBodyError("vl x = 1; «x.toLong()", "'toLong' is called without parentheses")

  // Written numbers
  testBodyError("vl x = «3000000000", "this number doesn't fit in Int. Write an 'L' after it to make it a Long")
  testBodyError("vl x = «9223372036854775808L", "this number doesn't fit in Long")
  testBodyError("vl x = «0x1FFFFFFFF", "this number doesn't fit in Int. Write an 'L' after it to make it a Long")
  testBodyError("vl x = «1e999", "this number is too large for Double")
  testBodyError("vl x: Float = «1e-60", "this number is too close to 0 for Float")

  // Assignment
  testBodyError("vl x = 1; «x = 2", "'x' can't be changed. Only an 'mt' can")
  testBodyError("vl x = 1; «x += 2", "'x' can't be changed. Only an 'mt' can")
  testBodyError("mt x = 1; x = «true", "expected Int, found Boolean")
  testBodyError("mt x = 1; «x += 2.5", s"'+' needs the same type on both sides, but has Int and Double. $twoTypes")
  testBodyError("«one = 2", "'one' is a function, so it can't be assigned to")
  testError("fn main(): Unit = ()\nfn f(a: Int): Unit = «a = 2", "'a' can't be changed. Only an 'mt' can")

  // The start of the program
  testError("«fn f(): Unit = ()", "the program needs a 'fn main(): Unit' to start from")
  testError("«fn main: Unit = ()", "'main' needs parentheses: 'fn main(): Unit'")
  testError("fn main(): «Int = 1", "'main' must have the result type 'Unit'")
  testError("«fn main(a: Int): Unit = ()", "a 'main' with parameters can't be compiled yet")

  // Parts of jez that come later
  testBodyError("vl x = «\"text\"", "a string outside 'print' and 'printch' can't be compiled yet")
  testBodyError("«for (i : 0 to 5) print(i)", "'for' can't be compiled yet")
  testBodyError("vl x = «(1, 2)", "a tuple can't be compiled yet")
  testBodyError("«fn f(): Int = 1", "a function inside a function can't be compiled yet")
  testBodyError("«List(1)", "'List' can't be compiled yet")
  testError("fn main(): Unit = ()\nfn f(a: «String): Int = 1", "the type 'String' can't be compiled yet")
  testError("fn main(): Unit = ()\n«record P(x: Int)", "a record can't be compiled yet")
  testError("fn main(): Unit = ()\nfn f[«T](a: Int): Int = 1", "a function with type parameters can't be compiled yet")
  testError("fn main(): Unit = ()\nfn f(«a: Int*): Int = 1", "a parameter with '*' can't be compiled yet")

  test("one mistake gives one error, and separate mistakes are all reported") {
    val source = "fn main(): Unit = {\nvl a = x + 1\nvl b: Int = a * 2\nprint(b)\nprint(y)\n}"
    val errors = Parser.parse(source).left.map(List(_)).flatMap(Typer.check).left.getOrElse(Nil)
    assertEquals(errors.map(_.message), List("'x' is not defined", "'y' is not defined"))
  }
