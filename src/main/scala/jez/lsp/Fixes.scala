package jez.lsp

import java.nio.file.Path

import jez.syntax.{Expr, Import, ImportSelector, Node, Source, Span, Statement}
import jez.typed.Notes

/** A change that solves an error in `span`. Its edits are in one file. */
final case class Fix(title: String, span: Span, edits: List[(Span, String)])

/** What an editor can offer for the errors in a file. */
final class Fixes(workspace: Workspace, file: Path, analysis: Analysis, source: Source):

  private val statements: List[Statement] = analysis.file(source.name).fold(Nil)(_.tree.statements)

  private def isHere(span: Span): Boolean = source.start <= span.start && span.end <= source.start + source.text.length

  private def textOf(span: Span): String = source.text.substring(span.start - source.start, span.end - source.start)

  def all: List[Fix] =
    val notes = analysis.notes
    (notes.undefined.toList.flatMap(imports) ++ notes.missingCases.toList.flatMap(cases) ++ notes.missingMethods.toList.flatMap(methods) ++ notes.replacements.toList.map { one =>
      Fix(one.title, one.span, List(one.span -> one.text))
    } ++ notes.forgotten.toList.filter(one => isHere(one.span)).flatMap(results)).filter(fix => isHere(fix.span)).distinct

  // Imports

  private lazy val exports = workspace.exports(file)

  private def imports(missing: Notes.Undefined): List[Fix] = if !isHere(missing.span) then Nil else
    val paths = exports.toList.collect {
      case (path, names) if path.nonEmpty && names.exists(one => one.name == missing.name && (one.kind == Notes.Kind.Method) == missing.isMember) => path
    }
    paths.sortBy(_.mkString(".")).map(path => Fix(s"Import ${path.mkString(".")}.${missing.name}", missing.span, List(importOf(path, missing.name))))

  private def importOf(path: List[String], name: String): (Span, String) =
    val before = statements.collect { case one: Import => one }
    val same = before.find(one => one.path == path && !one.selectors.exists(_.isInstanceOf[ImportSelector.All]))
    same match
      case Some(one) =>
        // The names keep their own text, with 'as'.
        one.span -> s"import ${path.mkString(".")}.{${(one.selectors.map(selector => textOf(selector.span)) :+ name).mkString(", ")}}"
      case None =>
        val line = s"import ${path.mkString(".")}.$name\n"
        before.lastOption match
          case Some(last) =>
            val lineEnd = source.text.indexOf('\n', last.span.end - source.start)
            if lineEnd < 0 then Span(last.span.end, last.span.end) -> s"\n${line.stripLineEnd}" else Span(source.start + lineEnd + 1, source.start + lineEnd + 1) -> line
          case None => Span(source.start, source.start) -> s"$line\n"

  // Results

  private lazy val lines: Set[Span] = nodes(statements).collect { case Expr.Block(inside) => inside.collect { case line: Expr => line.span } }.flatten.toSet

  private def results(one: Notes.Forgotten): List[Fix] =
    def at(offset: Int, text: String) = Span(offset, offset) -> text
    val span = one.span
    val isSimple = nodes(statements).exists {
      case expr: (Expr.Call | Expr.Name | Expr.Select) => expr.span == span
      case _                                           => false
    }
    val passOn = if isSimple then List(at(span.end, "?")) else List(at(span.start, "("), at(span.end, ")?"))
    val ignore = if lines(span) then List(at(span.start, "vl _ = ")) else List(at(span.start, "{ vl _ = "), at(span.end, " }"))
    Option.when(one.canPassOn)(Fix("Pass the error on with '?'", span, passOn)).toList :+ Fix("Ignore the error with 'vl _ ='", span, ignore)

  // Cases and methods

  private def cases(missing: Notes.Missing): Option[Fix] =
    val found = nodes(statements).collect { case one: (Expr.Match | Expr.MatchLambda) if one.span.start <= missing.span.start && missing.span.end <= one.span.end => one }
    found.minByOption(one => one.span.end - one.span.start).flatMap { one =>
      inside(one.span, missing.lines.map(line => s"case $line => ()")).map(edit => Fix(if missing.lines.length == 1 then s"Add 'case ${missing.lines.head}'" else "Add the missing cases", missing.span, List(edit)))
    }

  private def methods(missing: Notes.Missing): Option[Fix] =
    val lines = missing.lines.map(line => s"$line = ()")
    val edit = inside(missing.span, lines).getOrElse {
      val indent = indentAt(missing.span.start)
      Span(missing.span.end, missing.span.end) -> s" {\n${lines.map(line => s"$indent  $line\n").mkString}$indent}"
    }
    val title = if lines.length == 1 then s"Add '${missing.lines.head}'" else "Add the missing methods"
    Some(Fix(title, missing.span, List(edit)))

  /** Adds lines before the closing brace that `span` ends with. */
  private def inside(span: Span, lines: List[String]): Option[(Span, String)] =
    val end = span.end - source.start - 1
    Option.when(source.text.lift(end).contains('}')) {
      val before = source.text.substring(0, end)
      val code = before.reverse.dropWhile(_.isWhitespace).reverse
      val indent = indentAt(source.start + end)
      // The line of the closing brace has the indentation of the whole.
      Span(source.start + code.length, source.start + end) -> (lines.map(line => s"\n$indent  $line").mkString + s"\n$indent")
    }

  private def indentAt(offset: Int): String =
    val text = source.text
    text.substring(text.lastIndexOf('\n', offset - source.start - 1) + 1).takeWhile(_ == ' ')

  private def nodes(part: Any): Iterator[Node] =
    val own = part match
      case node: Node => Iterator(node)
      case _          => Iterator.empty
    val inner = part match
      case parts: Iterable[?] => parts.iterator
      case part: Product      => part.productIterator
      case _                  => Iterator.empty
    own ++ inner.flatMap(nodes)
