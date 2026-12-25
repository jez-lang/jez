package jez.syntax

import java.nio.file.{Files, Path}

/** The grammar that colors jez code in VS Code and on the documentation site. */
class GrammarSuite extends munit.FunSuite:

  test("the grammar colors every keyword") {
    val grammar = Files.readString(Path.of("editors/vscode/syntaxes/jez.tmLanguage.json"))
    val groups = """\\\\b\(([a-z|]+)\)\\\\b""".r.findAllMatchIn(grammar).flatMap(_.group(1).split('|')).toSet
    assertEquals(Lexer.keywords -- groups, Set.empty[String])
  }
