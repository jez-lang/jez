package jez

import java.nio.file.{Files, Path}

import jez.syntax.Parser

/** Parses a source file and prints its tree, or the first error. */
@main def printTree(file: String): Unit =
  val source = Files.readString(Path.of(file))
  Parser.parse(source) match
    case Right(tree) => println(indented(tree, ""))
    case Left(error) =>
      Console.err.println(error.render(file, source))
      sys.exit(1)

/** Puts each part of a node on its own line, unless the node has no parts below it. */
private def indented(value: Any, margin: String): String =
  def parts(name: String, items: Iterator[Any]): String =
    items.map(item => s"\n$margin  ${indented(item, margin + "  ")}").mkString(name, "", "")
  value match
    case text: String                          => s"\"$text\""
    case Nil                                   => "Nil"
    case list: List[?]                         => parts("List", list.iterator)
    case node: Product if node.productArity > 0 => parts(node.productPrefix, node.productIterator)
    case other                                 => other.toString
