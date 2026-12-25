package jez

import scala.collection.mutable
import scala.collection.mutable.ListBuffer

import jez.syntax.{SourceError, Span}

/** The part of HOCON that `project.jp` and the index use: objects, lists,
  * texts, comments, and `${a.b}` for another value of the same file. There are
  * no includes and no variables of the system, so that a project means the same
  * on every computer.
  */
object ProjectFile:

  sealed trait Value:
    def span: Span
  final case class Text(text: String, span: Span) extends Value
  final case class Items(values: List[Value], span: Span) extends Value

  /** The fields are in the order of the file. */
  final case class Fields(fields: List[Field], span: Span) extends Value:
    def get(name: String): Option[Value] = fields.find(_.name == name).map(_.value)

  /** `span` is the place of the name. */
  final case class Field(name: String, value: Value, span: Span)

  final class Failure(val error: SourceError) extends Exception(error.message, null, false, false)

  def fail(message: String, span: Span): Nothing = throw Failure(SourceError(message, span))

  def parse(text: String): Either[SourceError, Fields] =
    try Right(resolved(Reader(text).file()))
    catch case failure: Failure => Left(failure.error)

  /** Text that still has `${...}` in it. It doesn't leave this file. */
  private final case class Joined(parts: List[Value], span: Span) extends Value
  private final case class Reference(path: List[String], isOptional: Boolean, span: Span) extends Value

  private final class Reader(text: String):
    private var at = 0

    private def peek(ahead: Int = 0): Char = if at + ahead < text.length then text.charAt(at + ahead) else '\u0000'
    private def isEnd: Boolean = at >= text.length
    private def starts(word: String): Boolean = text.startsWith(word, at)
    private def here: Span = Span(at, (at + 1).min(text.length))

    private def skipLine(): Unit = while !isEnd && peek() != '\n' do at += 1

    /** Skips spaces and comments, and also line ends if `lines` is true. */
    private def skip(lines: Boolean): Unit =
      var goesOn = true
      while goesOn && !isEnd do
        if peek() == '#' || starts("//") then skipLine()
        else if peek() == '\n' && !lines then goesOn = false
        else if peek().isWhitespace || peek() == '\ufeff' then at += 1
        else goesOn = false

    def file(): Fields =
      skip(lines = true)
      val result =
        if peek() == '{' then
          val inner = value().asInstanceOf[Fields]
          skip(lines = true)
          inner
        else fields(None, 0)
      if !isEnd then fail(s"unexpected '${peek()}'", here)
      result

    /** Reads fields up to `closing`, or up to the end of the file. */
    private def fields(closing: Option[Char], start: Int): Fields =
      var found = List.empty[Field]
      separated(closing, start, "the object") {
        val nameStart = at
        val path = this.path()
        val span = Span(nameStart, at)
        skip(lines = false)
        val value =
          if peek() == '{' then this.value()
          else
            if peek() == '+' then fail("'+=' isn't possible here. Write the whole list", Span(at, at + 2))
            if peek() != '=' && peek() != ':' then fail(s"expected '=' or '{' after '${path.mkString(".")}'", here)
            at += 1
            skip(lines = true)
            this.value()
        found = added(found, path, value, span)
      }
      Fields(found, Span(start, at))

    private def added(fields: List[Field], path: List[String], value: Value, span: Span): List[Field] =
      val name = path.head
      val inner = (before: List[Field]) => if path.length == 1 then value else Fields(added(before, path.tail, value, span), span)
      fields.find(_.name == name) match
        case None => fields :+ Field(name, inner(Nil), span)
        case Some(before) =>
          val merged = (before.value, value) match
            case (Fields(old, _), _) if path.length > 1 => inner(old)
            case (Fields(old, place), Fields(more, _))  =>
              Fields(more.foldLeft(old)((all, one) => added(all, List(one.name), one.value, one.span)), place)
            case _                                      => fail(s"'$name' is defined twice", span)
          fields.map(field => if field.name == name then field.copy(value = merged) else field)

    /** Calls `one` for each part of an object or a list. Parts stand on their own lines or have a ',' between them. */
    private def separated(closing: Option[Char], start: Int, what: String)(one: => Unit): Unit =
      skip(lines = true)
      while !isEnd && !closing.contains(peek()) do
        if closing.isEmpty && (peek() == '}' || peek() == ']') then fail(s"unexpected '${peek()}'", here)
        one
        val before = at
        skip(lines = false)
        val ended = isEnd || peek() == '\n' || closing.contains(peek())
        skip(lines = true)
        if peek() == ',' then
          at += 1
          skip(lines = true)
        else if !ended then fail("expected a new line or ','", Span(before, before + 1))
      if closing.isDefined then
        if isEnd then fail(s"$what is never closed", Span(start, start + 1))
        at += 1

    private def path(): List[String] =
      val names = ListBuffer(name())
      while peek() == '.' do
        at += 1
        names += name()
      names.toList

    private def isPlain(c: Char): Boolean = Character.isLetterOrDigit(c) || c == '_' || c == '-'

    private def name(): String =
      if peek() == '"' then quoted()
      else
        val start = at
        while !isEnd && isPlain(peek()) do at += 1
        if at == start then fail(if isEnd then "expected a name" else s"expected a name, but found '${peek()}'", here)
        text.substring(start, at)

    private def value(): Value =
      val start = at
      peek() match
        case '{' =>
          at += 1
          fields(Some('}'), start)
        case '[' =>
          at += 1
          val values = ListBuffer.empty[Value]
          separated(Some(']'), start, "the list")(values += value())
          Items(values.toList, Span(start, at))
        case _ => simple()

    /** A text, which can consist of several parts, such as `${name}-tools`. */
    private def simple(): Value =
      val start = at
      val parts = ListBuffer.empty[Value]
      var end = at
      def isOver = isEnd || "\n,}]{[#".contains(peek()) || starts("//") && !(at > start && text.charAt(at - 1) == ':')
      while !isOver do
        val partStart = at
        if peek() == '"' then parts += Text(quoted(), Span(partStart, at))
        else if starts("${") then
          at += 2
          val isOptional = peek() == '?'
          if isOptional then at += 1
          val path = this.path()
          if peek() != '}' then fail("expected '}'", here)
          at += 1
          parts += Reference(path, isOptional, Span(partStart, at))
        else if peek() == ' ' || peek() == '\t' || peek() == '\r' then
          while !isEnd && " \t\r".contains(peek()) do at += 1
          // Spaces only count between two parts.
          if !isOver && parts.nonEmpty then parts += Text(text.substring(partStart, at), Span(partStart, at))
        else
          at += 1
          while !isOver && !" \t\r\"".contains(peek()) && !starts("${") do at += 1
          parts += Text(text.substring(partStart, at), Span(partStart, at))
        if !text.charAt(at - 1).isWhitespace then end = at
      if parts.isEmpty then fail(if isEnd || peek() == '\n' then "expected a value" else s"expected a value, but found '${peek()}'", here)
      Joined(parts.toList, Span(start, end))

    private def quoted(): String =
      val start = at
      if starts("\"\"\"") then
        val end = text.indexOf("\"\"\"", at + 3)
        if end < 0 then fail("this text is never closed", Span(start, start + 3))
        at = end + 3
        while peek() == '"' do at += 1
        text.substring(start + 3, at - 3)
      else
        at += 1
        val result = StringBuilder()
        while !isEnd && peek() != '"' && peek() != '\n' do
          if peek() == '\\' then
            peek(1) match
              case c @ ('"' | '\\' | '/') => result += c
              case 'n'                    => result += '\n'
              case 't'                    => result += '\t'
              case 'r'                    => result += '\r'
              case 'u' if at + 6 <= text.length && text.substring(at + 2, at + 6).forall(Character.digit(_, 16) >= 0) =>
                result += Integer.parseInt(text.substring(at + 2, at + 6), 16).toChar
                at += 4
              case c => fail(s"'\\$c' has no meaning in a text", Span(at, at + 2))
            at += 2
          else
            result += peek()
            at += 1
        if peek() != '"' then fail("this text is never closed", Span(start, start + 1))
        at += 1
        result.toString

  /** Puts the values in for `${...}`. */
  private def resolved(root: Fields): Fields =
    val open = mutable.LinkedHashSet.empty[List[String]]

    def find(path: List[String], in: Value): Option[Value] = (path, in) match
      case (Nil, found)                  => Some(found)
      case (name :: rest, fields: Fields) => fields.get(name).flatMap(find(rest, _))
      case _                              => None

    def resolve(value: Value): Option[Value] = value match
      case Fields(fields, span) => Some(Fields(fields.flatMap(field => resolve(field.value).map(value => field.copy(value = value))), span))
      case Items(values, span)  => Some(Items(values.flatMap(resolve), span))
      case Reference(path, isOptional, span) =>
        val shown = path.mkString(".")
        if !open.add(path) then fail(s"'$shown' needs itself", span)
        val found = find(path, root).flatMap(resolve).map(moved(_, span))
        open -= path
        if found.isEmpty && !isOptional then fail(s"there is no '$shown' in this file", span)
        found
      case Joined(List(one), _) => resolve(one)
      case Joined(parts, span) =>
        Some(Text(parts.flatMap(resolve).map {
          case Text(text, _) => text
          case other         => fail("only texts can be joined", other.span)
        }.mkString, span))
      case text: Text => Some(text)

    /** An error in the value belongs to the place that uses it. */
    def moved(value: Value, span: Span): Value = value match
      case text: Text => text.copy(span = span)
      case other      => other

    resolve(root).get.asInstanceOf[Fields]
