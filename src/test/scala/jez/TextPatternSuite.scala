package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** Strings with holes in patterns, such as `case "$key = $value"`. */
class TextPatternSuite extends ProgramChecks:

  /** Compares the first line of each error, which has its place and message. */
  private def testErrors(name: String, main: String)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") {
      val executable = Files.createTempFile("jez-test", "")
      try
        val errors = Compiler().compile("test.jez", main, BuildMode.Development, executable, Packages.none).left.getOrElse("")
        assertEquals(errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
      finally Files.deleteIfExists(executable): Unit
    }

  testProgram(
    "each text is taken where it comes first, and the last one at the end",
    """enum Line { case Entry(key: String, value: String); case Other(text: String) }
      |fn parse(line: String): Line = line match {
      |  case "#${_}"         => Line.Other("comment")
      |  case "$key = $value" => Line.Entry(key, value)
      |  case "[${name}]"     => Line.Other("section $name")
      |  case other           => Line.Other(other)
      |}
      |fn main(): Unit = for (line : List("a = b = c", " = ", "# x = y", "[main]", "[", "]", "[]", "żółw = 😀", "")) print(parse(line))
      |""".stripMargin
  )("Entry(a, b = c)", "Entry(, )", "Other(comment)", "Other(section main)", "Other([)", "Other(])", "Other(section )", "Entry(żółw, 😀)", "Other()")

  testProgram(
    "patterns inside the holes, conditions, and texts that can't overlap",
    """fn kind(name: String): Int = name match {
      |  case "_llvm_$rest" if rest.size > 3 => rest.size
      |  case "${"a" | "b"}-${last}!"        => 100 + last.size
      |  case "ż$x-$y-ż"                     => x.size * 10 + y.size
      |  case "aa${_}aa"                     => 7
      |  case ""                             => 0
      |  case _                              => -1
      |}
      |fn main(): Unit = {
      |  print(List("_llvm_sqrt", "_llvm_x", "a-xy!", "c-xy!", "żab-c-d-ż", "ż-ż", "ż--ż", "aaa", "aaaa", "", "ż").map(kind))
      |  print(List("x:1", "y:2", "z").map { case "$a:$b" => "$b$a"; case _ => "-" })
      |  print(Some("v1.2.3") match { case Some("v$major.$minor.$patch") => (major, minor, patch); case _ => ("", "", "") })
      |  print("a-b-c" match { case "$first-${"$second-$third"}" => "$third$second$first"; case _ => "" })
      |}
      |""".stripMargin
  )("List(4, -1, 102, -1, 23, -1, 0, -1, 7, 0, -1)", "List(1x, 2y, -)", "(1, 2, 3)", "cba")

  testProgram(
    "a long text in which most places look right at first",
    """fn main(): Unit = {
      |  vl text = (0 until 200000).map(_ => "a").join("") + "b"
      |  print((text + "c" + text) match { case "${start}aaaaaaaaaaaaaaaab${rest}" => (start.size, rest.size); case _ => (0, 0) })
      |  print(text match { case "${_}x${_}" => 1; case _ => 2 })
      |}
      |""".stripMargin
  )("(199984, 200002)", "2")

  testErrors("holes next to each other", "fn main(): Unit = print(\"a\" match { case \"$a$b\" => 1; case _ => 2 })")(
    "test.jez:1:46: two values in a pattern need a text between them, which tells where the first one ends"
  )
  testErrors("not a pattern in a hole", "fn main(): Unit = print(\"a\" match { case \"x${a + 1}\" => 1; case _ => 2 })")(
    "test.jez:1:48: expected '}' after the pattern, found '+'"
  )
  testErrors("no string", "fn main(): Unit = print(5 match { case \"x$a\" => 1; case _ => 2 })")(
    "test.jez:1:40: this pattern fits String, but the value is Int"
  )
  testErrors("a name twice", "fn main(): Unit = print(\"a\" match { case \"$a-$a\" => 1; case _ => 2 })")(
    "test.jez:1:47: 'a' is defined twice in this pattern"
  )
  testErrors("a case that is never reached", "fn main(): Unit = print(\"a\" match { case \"$a-$b\" => 1; case \"$c-${\"x\"}\" => 2; case _ => 3 })")(
    "test.jez:1:61: this case can never be reached, because the ones above it cover everything it does"
  )
  testErrors("not all strings", "fn main(): Unit = print(\"a\" match { case \"$a-$b\" => 1 })")(
    "test.jez:1:25: this 'match' doesn't cover every value. Add a 'case _'"
  )
