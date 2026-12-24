package jez

import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}

import jez.lower.BuildMode

/** What a program gets from outside: its arguments and its input. It can end with an error. */
class InputSuite extends ProgramChecks:

  private def testWith(name: String, source: String, arguments: List[String] = Nil, input: Array[Byte] = Array.empty)(expected: Outcome)(using munit.Location): Unit =
    test(name) {
      for mode <- BuildMode.values do assertEquals(run(source, mode, arguments = arguments, input = input), expected, mode)
    }

  private val showsArguments = "fn main(args: Array[String]): Unit = { print(args.size); for (a : args) print(a) }"
  testWith("arguments", showsArguments, List("one", "two words", "--release", ""))(Outcome(0, "4\none\ntwo words\n--release\n\n", ""))
  testWith("no arguments", showsArguments)(Outcome(0, "0\n", ""))

  private val echo =
    """fn main(): Unit = {
      |  print(input("Name? "))
      |  mt line = input()
      |  while (line != None) { print("<${line.getOrElse("")}>"); line = input() }
      |  print(input("More? "))
      |}
      |""".stripMargin
  testWith("input", echo, input = "Zoë\r\n\n a \nlast".getBytes(UTF_8))(Outcome(0, "Name? Some(Zoë)\n<>\n< a >\n<last>\nMore? None\n", ""))
  testWith("empty input", echo)(Outcome(0, "Name? None\nMore? None\n", ""))
  testWith("input that is not text", echo, input = "a\u00ffb\n\u00c3".getBytes(ISO_8859_1))(Outcome(0, "Name? Some(a\uFFFDb)\n<\uFFFD>\nMore? None\n", ""))

  testProgram("a program can have its own 'input'", "fn input(x: Int): Int = x + 1\nfn main(): Unit = print(input(2))")("3")

  private def ending(result: String, tpe: String = "Error") =
    s"""record TooMany(count: Int) extends Error { fn message: String = "$$count is too many" }
       |record Simple(message: String) extends Error
       |fn check(n: Int): Result[Int, TooMany] = if (n > 1) Err(TooMany(n)) else Ok(n)
       |fn main(): Result[Unit, $tpe] = { print("start"); $result }
       |""".stripMargin
  testWith("'main' ends well", ending("print(check(1)?); Ok(())"))(Outcome(0, "start\n1\n", ""))
  testWith("'main' ends with an error", ending("print(check(2)?); Ok(())"))(Outcome(1, "start\n", "2 is too many\n"))
  testWith("'main' ends with an error that has its message in a field", ending("Err(Simple(\"no\"))"))(Outcome(1, "start\n", "no\n"))
  testWith("'main' ends with one kind of error", ending("Err(TooMany(3))", "TooMany"))(Outcome(1, "start\n", "3 is too many\n"))
  testWith("'main' ends with a text", ending("Err(\"text\")", "String"))(Outcome(1, "start\n", "text\n"))
  testWith("'main' ends with a number", ending("Err(7)", "Int"))(Outcome(1, "start\n", "7\n"))
  testWith("'main' with arguments and a result", "fn main(args: Array[String]): Result[Unit, String] = if (args.size == 1) Ok(()) else Err(\"needs 1\")", List("a"))(Outcome(0, "", ""))
