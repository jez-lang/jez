package jez.syntax

import java.nio.file.{Files, Path}

/** The grammar that colors jez code on the documentation site. */
class GrammarSuite extends munit.FunSuite:

  test("the grammar colors every keyword") {
    val grammar = Files.readString(Path.of("docs/src/jez.tmLanguage.json"))
    val groups = """\\\\b\(([a-z|]+)\)\\\\b""".r.findAllMatchIn(grammar).flatMap(_.group(1).split('|')).toSet
    assertEquals(Lexer.keywords -- groups, Set.empty[String])
  }
