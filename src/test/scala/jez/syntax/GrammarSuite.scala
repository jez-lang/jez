package jez.syntax

import java.nio.file.{Files, Path}

/** The grammars that color jez code in editors and on the documentation site. */
class GrammarSuite extends munit.FunSuite:

  test("the grammar colors every keyword") {
    val grammar = Files.readString(Path.of("editors/vscode/syntaxes/jez.tmLanguage.json"))
    val groups = """\\\\b\(([a-z|]+)\)\\\\b""".r.findAllMatchIn(grammar).flatMap(_.group(1).split('|')).toSet
    assertEquals(Lexer.keywords -- groups, Set.empty[String])
  }

  test("the grammar for Tree-sitter has every keyword") {
    val grammar = Files.readString(Path.of("editors/tree-sitter-jez/grammar.js"))
    assertEquals(Lexer.keywords.filterNot(word => grammar.contains(s"'$word'")), Set.empty[String])
  }
