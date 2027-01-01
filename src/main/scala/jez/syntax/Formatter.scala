package jez.syntax

import scala.collection.mutable

import jez.syntax.TokenKind.{Keyword, Symbol}

/** Writes code in the one style of jez. It decides about spaces, indentation,
  * blank lines and the arrows of cases, which stand below each other. Line
  * breaks stay where they are.
  */
object Formatter:

  /** Returns the formatted text, or a mistake in the syntax. */
  def format(source: String): Either[SourceError, String] =
    Parser.parse(source).map { tree =>
      val text = write(source, tree)
      // Nothing is worse than a formatter that changes a program.
      if Parser.parse(text) != Right(tree) then throw IllegalStateException("the formatter would have changed what this file means. This is a mistake in jez")
      text
    }

  private[syntax] def write(source: String, tree: SourceFile): String = Formatter(source, tree).result

  /** A token or a comment. `breaks` counts the line breaks before it. */
  private final case class Piece(text: String, token: Option[Token], start: Int, breaks: Int):
    def end: Int = start + text.length
    def isLineComment: Boolean = token.isEmpty && text.startsWith("//")
    def symbol: String = token.map(_.kind) match
      case Some(Symbol(text))  => text
      case Some(Keyword(text)) => text
      case _                   => ""

  /** These always have spaces around them. The others can also stand before or after a value. */
  private def isOperator(symbol: String) = symbol.nonEmpty && !symbol.head.isLetter && !Set("+", "-", "*", "!", "~", "?", ":", ".", ",", ";", "@", "_", "(", ")", "[", "]", "{", "}")(symbol)

private final class Formatter(source: String, tree: SourceFile):
  import Formatter.*

  private val pieces: Vector[Piece] =
    val found = Vector.newBuilder[Piece]
    var at = 0
    for token <- Lexer.tokens(source, 0) do
      var breaks = 0
      while at < token.span.start do
        if source.startsWith("//", at) then
          val end = source.indexOf('\n', at) match
            case -1  => source.length
            case end => end
          found += Piece(source.substring(at, end).stripTrailing, None, at, breaks)
          at = end
          breaks = 0
        else if source.startsWith("/*", at) then
          val start = at
          var depth = 0
          while
            if source.startsWith("/*", at) then
              depth += 1
              at += 2
            else if source.startsWith("*/", at) then
              depth -= 1
              at += 2
            else at += 1
            depth > 0
          do ()
          found += Piece(source.substring(start, at), None, start, breaks)
          breaks = 0
        else
          if source.charAt(at) == '\n' then breaks += 1
          at += 1
      if token.kind != TokenKind.End then found += Piece(source.substring(token.span.start, token.span.end), Some(token), token.span.start, breaks)
      at = token.span.end.max(at)
    found.result()

  private val indexAt: Map[Int, Int] = pieces.iterator.zipWithIndex.map((piece, index) => piece.start -> index).toMap

  /** The first token between two places with this text. Code in strings has no tokens here. */
  private def find(text: String, offset: Int, end: Int): Option[Int] =
    var (low, high) = (0, pieces.length)
    while low < high do
      val middle = (low + high) / 2
      if pieces(middle).start < offset then low = middle + 1 else high = middle
    (low until pieces.length).iterator.takeWhile(pieces(_).start < end).find(index => pieces(index).token.isDefined && pieces(index).text == text)

  // What the tree says about the tokens

  /** Operators between two values. */
  private val between = mutable.Set.empty[Int]

  /** Operators in front of a value. */
  private val before = mutable.Set.empty[Int]

  /** The colons and the `::` in a slice. */
  private val inSlice = mutable.Set.empty[Int]

  /** An `else` with its `if`. */
  private val ifOf = mutable.Map.empty[Int, Int]

  /** Parts that can start on a line of their own, with their ends. */
  private val parts = mutable.Set.empty[Span]
  private val annotationEnds = mutable.Set.empty[Int]
  private val cases = mutable.Map.empty[Int, MatchCase]

  /** Where the code after a condition in parentheses starts. */
  private val bodyStarts = mutable.Set.empty[Int]

  /** Parts of a name such as `[]=`. */
  private val glued = mutable.Set.empty[Int]

  /** The braces around a body, with what the body belongs to. Its lines don't depend on those of a long header. */
  private val headerOf = mutable.Map.empty[Int, Int]

  /** Where definitions with a body start. The other lines of their headers are indented more than the body. */
  private val headers = mutable.Set.empty[Int]

  /** The opening bracket for each closing one. */
  private val openers: Map[Int, Int] =
    var open = List.empty[Int]
    pieces.indices.flatMap { index =>
      if Set("(", "[", "{")(pieces(index).symbol) then
        open ::= index
        None
      else if Set(")", "]", "}")(pieces(index).symbol) then
        val found = index -> open.head
        open = open.tail
        Some(found)
      else None
    }.toMap

  private val indexOfEnd: Map[Int, Int] = pieces.iterator.zipWithIndex.collect { case (piece, index) if piece.token.isDefined => piece.end -> index }.toMap

  private def visit(part: Any): Unit =
    part match
      case one: (Definition.Record | Definition.Class | Definition.Trait | Definition.Enum | Definition.Object | Definition.Extension) =>
        for last <- indexOfEnd.get(one.span.end); opener <- openers.get(last) if pieces(opener).symbol == "{"; start <- indexAt.get(one.span.start) do
          headerOf(opener) = start
          headers += start
      case _ => ()
    part match
      case Expr.Infix(left, operator, right) => find(operator, left.span.end, right.span.start).foreach(between += _)
      case Expr.Chain(operands, operators) =>
        for ((left, right), operator) <- operands.zip(operands.drop(1)).zip(operators) do find(operator, left.span.end, right.span.start).foreach(between += _)
      case one: Expr.Prefix                 => indexAt.get(one.span.start).foreach(before += _)
      case one: Expr.Slice =>
        var depth = 0
        for index <- (indexAt.getOrElse(one.span.start, pieces.length) until pieces.length).iterator.takeWhile(pieces(_).start < one.span.end) do
          val symbol = pieces(index).symbol
          if Set("(", "[", "{")(symbol) then depth += 1
          else if Set(")", "]", "}")(symbol) then depth -= 1
          else if depth == 0 && Set(":", "::")(symbol) then inSlice += index
      case Expr.Between(value, low, high) =>
        find("between", value.span.end, low.span.start).foreach(between += _)
        find("and", low.span.end, high.span.start).foreach(between += _)
      case one @ Pattern.Alias(_, inner)    => find("@", one.span.start, inner.span.start).foreach(between += _)
      case one: ForSource                   => find(":", one.target.span.end, one.values.span.start).foreach(between += _)
      case one: Annotation                  => annotationEnds += one.span.end
      case one: MatchCase                   => cases(one.span.start) = one
      case one @ Expr.If(_, thenBranch, Some(elseBranch)) => find("else", thenBranch.span.end, elseBranch.span.start).foreach(ifOf(_) = one.span.start)
      case one @ Expr.For(_, _, body, Some(orElse)) => find("else", body.span.end, orElse.span.start).foreach(ifOf(_) = one.span.start)
      case _                                => ()
    val bodies = part match
      case one: Definition.Function => one.body.toList
      case one: Definition.Value    => List(one.value)
      case one: Definition.Alias    => List(one.tpe)
      case one: Definition.Unit     => List(one.size)
      case one: Expr.Assign         => List(one.value)
      case one: Expr.Lambda         => List(one.body)
      case one: Expr.If             => one.thenBranch :: one.elseBranch.toList
      case one: Expr.While          => List(one.body)
      case one: Expr.Repeat         => List(one.body)
      case one: Expr.For            => one.body :: one.orElse.toList
      case one: MatchCase           => List(one.body)
      case one: Argument            => List(one.value)
      case _                        => Nil
    // The statements of a block without braces are parts of their own.
    for body <- bodies if !body.isInstanceOf[Expr.Block] do parts += body.span
    part match
      case one: (Definition.Function | Expr.If | Expr.While | Expr.Repeat | Expr.For) =>
        for body <- bodies; index <- indexAt.get(body.span.start) if pieces(index).symbol == "{"; start <- indexAt.get(one.span.start) do headerOf(index) = start
      case _ => ()
    part match
      case _: (Expr.If | Expr.While | Expr.Repeat | Expr.For) => for body <- bodies; index <- indexAt.get(body.span.start) do
          bodyStarts += Iterator.iterate(index)(_ - 1).find(at => at == 0 || pieces(at - 1).symbol != "(").get
      case one: Definition.Function if one.name.startsWith("[") =>
        for index <- find("fn", one.span.start, one.span.end) do glued ++= index + 2 to index + one.name.length
      case one: (Expr.WholeNumber | Expr.DecimalNumber | Expr.Measure) => for index <- indexAt.get(one.span.start) if pieces(index).symbol == "-" do before += index
      case _ => ()
    part match
      case all: Iterable[?] =>
        all.foreach {
          case node: Node => parts += node.span
          case _          => ()
        }
        all.foreach(visit)
      case part: Product => part.productIterator.foreach(visit)
      case _             => ()

  visit(tree)

  // Lines

  /** The indentation of the line that each piece is in. */
  private val indents = Array.fill(pieces.length)(0)

  private def indentOf(index: Int): Int = indents(headerOf.getOrElse(index, index))

  /** Where a piece was in its line. */
  private def columnOf(piece: Piece): Int = piece.start - source.lastIndexOf('\n', piece.start - 1) - 1

  private def startsLine(index: Int): Boolean = index == 0 || pieces(index).breaks > 0

  private def findIndents(): Unit =
    val waiting = parts.toArray.sortBy(span => (span.start, -span.end))
    var next = 0
    var around: List[Span] = Nil
    var opened: List[Int] = Nil
    var line = 0
    val comments = mutable.ListBuffer.empty[Int]
    for (piece, index) <- pieces.zipWithIndex do
      val isClosing = Set(")", "]", "}")(piece.symbol)
      if piece.token.isEmpty && startsLine(index) then comments += index
      else if piece.token.isDefined then
        while next < waiting.length && waiting(next).start < piece.start do
          around ::= waiting(next)
          next += 1
        around = around.dropWhile(_.end <= piece.start)
        if startsLine(index) || comments.nonEmpty then
          // What starts later decides.
          val container = (opened.headOption ++ around.find(_.end > piece.start).flatMap(span => indexAt.get(span.start))).maxOption
          val inside = container.fold(0)(at => if headers(at) then indents(at) + 4 else indentOf(at) + 2)
          val previous = pieces.lastIndexWhere(_.token.isDefined, index - 1)
          val own =
            if isClosing then indentOf(opened.head)
            else if ifOf.contains(index) then indents(indexAt(ifOf(index)))
            else if previous >= 0 && annotationEnds(pieces(previous).end) && !opened.headOption.exists(_ > previous) then indents(previous)
            else inside
          for comment <- comments do
            // The last comment of a case belongs to it if it stands below its code.
            val belongsAbove = cases.contains(piece.start) && columnOf(pieces(comment)) > columnOf(piece)
            indents(comment) = if isClosing then inside else if belongsAbove then own + 2 else own
          comments.clear()
          if startsLine(index) then line = own
        indents(index) = line
        if Set("(", "[", "{")(piece.symbol) then opened ::= index
        else if isClosing then opened = opened.tail
      else indents(index) = line

  findIndents()

  // Spaces

  private def isName(index: Int) = index > 0 && Set("fn", ".")(pieces(index - 1).symbol)

  /** Whether a piece ends a value, so that a `(` after it is a call. */
  private def endsValue(index: Int): Boolean = pieces(index).token.map(_.kind) match
    case Some(Keyword(word))  => Set("this", "super", "true", "false")(word)
    case Some(Symbol(symbol)) => Set(")", "]", "}", "_")(symbol) || isName(index) || Set("?", "+", "*", "!")(symbol) && !between(index) && !before(index)
    case Some(_)              => !between(index)
    case None                 => false

  private def isImport(index: Int) = pieces(index).symbol == "{" && index > 0 && pieces(index - 1).symbol == "."

  private val closesImport: Set[Int] = pieces.indices.filter(isImport).flatMap(index => pieces.indices.drop(index).find(pieces(_).symbol == "}")).toSet

  /** Whether a `/` or `*` is a part of a unit, as in `speed.to(km/h)` or `Quantity[km/h]`. */
  private def isInUnit(index: Int): Boolean =
    def isUnit(at: Int) = at >= 0 && at < pieces.length && pieces(at).token.exists(_.kind.isInstanceOf[TokenKind.Identifier])
    def isPart(at: Int) = at > 0 && at + 1 < pieces.length && (pieces(at).symbol == "/" || pieces(at).symbol == "*") && isUnit(at - 1) && isUnit(at + 1)
    var (first, last) = (index, index)
    while isPart(first - 2) do first -= 2
    while isPart(last + 2) do last += 2
    def isTo = first > 3 && pieces(first - 2).symbol == "(" && Set("to", "in")(pieces(first - 3).text) && pieces(first - 4).symbol == "."
    def isType = first > 2 && pieces(first - 2).symbol == "[" && pieces(first - 3).text == "Quantity"
    // `1.to(n / m)` is no unit.
    def isKnown = (first - 1 to last + 1 by 2).exists(at => Units.factor(pieces(at).text).isDefined)
    isPart(index) && (isTo && isKnown || isType)

  /** Whether there is a space between a piece and the one before it. */
  private def hasSpace(index: Int): Boolean =
    val (left, right) = (pieces(index - 1), pieces(index))
    if glued(index) then false
    else if bodyStarts(index) then true
    else if left.token.isEmpty || right.token.isEmpty then !Set("(", "[")(left.symbol) && !Set(")", "]", ",")(right.symbol)
    else if Set("(", "[", ".")(left.symbol) || left.symbol == "@" && !between(index - 1) || Set(")", "]", ",", ";", ".")(right.symbol) then false
    else if inSlice(index) || inSlice(index - 1) then left.symbol == ","
    else if isImport(index - 1) || closesImport(index) then false
    else if left.symbol == "{" && right.symbol == "}" then false
    else if isInUnit(index) || isInUnit(index - 1) then false
    else if between(index) || between(index - 1) then true
    else if before(index - 1) then false
    else if before(index) then true
    else right.symbol match
      case "(" | "["            => !endsValue(index - 1) && !glued(index - 1)
      case ":"                  => false
      case _ if isName(index)   => left.symbol != "."
      case symbol if isOperator(symbol) => true
      case "+" | "-" | "*" | "!" | "~" | "?" => false
      case _                    => true

  // The arrows of cases

  /** The number of spaces to add before some pieces. */
  private val added = mutable.Map.empty[Int, Int]

  private def alignArrows(): Unit =
    val starts = pieces.indices.filter(startsLine)
    /** The arrow of the case in a line, if the line has the whole case, and how much stands before it. */
    def arrowIn(start: Int, end: Int): Option[(Int, Int)] = cases.get(pieces(start).start).flatMap { one =>
      val isWhole = end == pieces.length || one.span.end <= pieces(end).start
      if !isWhole || pieces(end - 1).text.contains('\n') then None
      else find("=>", one.condition.fold(one.pattern.span.end)(_.span.end), one.span.end).map { arrow =>
        arrow -> (start until arrow).map(index => pieces(index).text.length + (if index > start && hasSpace(index) then 1 else 0)).sum
      }
    }
    val group = mutable.ListBuffer.empty[(Int, Int)]
    def close(): Unit =
      val widest = group.map(_._2).maxOption.getOrElse(0)
      for (arrow, width) <- group do added(arrow) = widest - width
      group.clear()
    var indent = -1
    for (start, end) <- starts.zip(starts.drop(1) :+ pieces.length) do
      arrowIn(start, end) match
        case Some(found) =>
          if indents(start) != indent || pieces(start).breaks > 1 then close()
          indent = indents(start)
          group += found
        case None => close()
    close()

  alignArrows()

  /** Comments at the ends of lines without a blank line between them stand below each other, after at least two spaces. */
  private def alignComments(): Unit =
    val starts = pieces.indices.filter(startsLine)
    val group = mutable.ListBuffer.empty[(Int, Int)]
    def close(): Unit =
      val widest = group.map(_._2).maxOption.getOrElse(0)
      for (comment, width) <- group do added(comment) = widest - width + 1
      group.clear()
    for (start, end) <- starts.zip(starts.drop(1) :+ pieces.length) do
      if pieces(start).breaks > 1 || group.nonEmpty && indents(group.head._1) != indents(start) then close()
      val last = end - 1
      if last > start && pieces(last).isLineComment then
        val width = (start until last).map { index =>
          pieces(index).text.length - pieces(index).text.lastIndexOf('\n') - 1 + (if index > start && hasSpace(index) then 1 + added.getOrElse(index, 0) else 0)
        }.sum
        group += last -> width
    close()

  alignComments()

  // The result

  /** Moves the other lines of a text or a comment along with the first one. */
  private def moved(piece: Piece, indent: Int): String =
    if !piece.text.contains('\n') then piece.text
    else
      val lineStart = source.lastIndexOf('\n', piece.start - 1) + 1
      val old = source.substring(lineStart).takeWhile(_ == ' ').length
      val lines = piece.text.split("\n", -1).toList
      val others = lines.tail
      val smallest = others.filter(_.exists(!_.isWhitespace)).map(_.takeWhile(_ == ' ').length).minOption.getOrElse(0)
      val step = (indent - old).max(-smallest)
      val result = others.map(line => if line.isBlank && piece.token.isEmpty then "" else if line.isBlank then line else if step >= 0 then " " * step + line else line.drop(-step))
      (lines.head :: result).mkString("\n")

  def result: String =
    val out = StringBuilder()
    for (piece, index) <- pieces.zipWithIndex do
      if index > 0 then
        if startsLine(index) then
          val isTight = pieces(index - 1).symbol == "{" || pieces(index).symbol == "}"
          out ++= (if piece.breaks > 1 && !isTight then "\n\n" else "\n")
          out ++= " " * indents(index)
        else if hasSpace(index) then out ++= " " * (1 + added.getOrElse(index, 0))
      out ++= moved(piece, indents(index))
    if out.nonEmpty then out += '\n'
    out.result()
