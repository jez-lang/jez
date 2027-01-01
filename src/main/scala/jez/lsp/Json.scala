package jez.lsp

import scala.collection.mutable

/** The JSON of the messages between an editor and the server. */
enum Json:
  case Null
  case Bool(value: Boolean)
  case Number(value: Double)
  case Text(value: String)
  case Items(values: Vector[Json])
  case Object(fields: Vector[(String, Json)])

  /** A field, or `Null` if there is none. */
  def apply(name: String): Json = this match
    case Object(fields) => fields.find(_._1 == name).fold(Null)(_._2)
    case _              => Null

  /** With another value for a field, or with one more field. */
  def updated(field: (String, Json)): Json = this match
    case Object(fields) if fields.exists(_._1 == field._1) => Object(fields.map(one => if one._1 == field._1 then field else one))
    case Object(fields)                                    => Object(fields :+ field)
    case _                                                 => Object(Vector(field))

  def text: Option[String] = this match
    case Text(value) => Some(value)
    case _           => None
  def int: Option[Int] = this match
    case Number(value) => Some(value.toInt)
    case _             => None
  def bool: Option[Boolean] = this match
    case Bool(value) => Some(value)
    case _           => None
  def items: Vector[Json] = this match
    case Items(values) => values
    case _             => Vector.empty

  def show: String =
    val out = StringBuilder()
    def write(value: Json): Unit = value match
      case Null          => out ++= "null"
      case Bool(value)   => out ++= value.toString
      case Number(value) => out ++= (if value == Math.rint(value) && value.abs < 1e15 then value.toLong.toString else value.toString)
      case Text(value)   => quote(value)
      case Items(values) =>
        out += '['
        for (value, index) <- values.zipWithIndex do
          if index > 0 then out += ','
          write(value)
        out += ']'
      case Object(fields) =>
        out += '{'
        for ((name, value), index) <- fields.zipWithIndex do
          if index > 0 then out += ','
          quote(name)
          out += ':'
          write(value)
        out += '}'
    def quote(text: String): Unit =
      out += '"'
      text.foreach {
        case '"'          => out ++= "\\\""
        case '\\'         => out ++= "\\\\"
        case '\n'         => out ++= "\\n"
        case c if c < ' ' => out ++= f"\\u${c.toInt}%04x"
        case c            => out += c
      }
      out += '"'
    write(this)
    out.result()

object Json:
  def obj(fields: (String, Json)*): Json = Object(fields.toVector)
  def of(values: Iterable[Json]): Json = Items(values.toVector)
  given Conversion[String, Json] = Text(_)
  given Conversion[Int, Json] = value => Number(value.toDouble)
  given Conversion[Boolean, Json] = Bool(_)

  final class Problem(message: String) extends Exception(message)

  def parse(text: String): Json =
    var at = 0
    def fail(what: String) = throw Problem(s"$what at $at")
    def skip(): Unit = while at < text.length && text.charAt(at).isWhitespace do at += 1
    def expect(c: Char): Unit =
      skip()
      if at >= text.length || text.charAt(at) != c then fail(s"expected '$c'")
      at += 1
    def isNext(c: Char): Boolean =
      skip()
      val found = at < text.length && text.charAt(at) == c
      if found then at += 1
      found
    def string(): String =
      expect('"')
      val out = StringBuilder()
      while at < text.length && text.charAt(at) != '"' do
        if text.charAt(at) == '\\' then
          if at + 1 >= text.length then fail("a text without an end")
          text.charAt(at + 1) match
            case 'n' => out += '\n'
            case 't' => out += '\t'
            case 'r' => out += '\r'
            case 'b' => out += '\b'
            case 'f' => out += '\f'
            case 'u' =>
              out += Integer.parseInt(text.slice(at + 2, at + 6), 16).toChar
              at += 4
            case c => out += c
          at += 2
        else
          out += text.charAt(at)
          at += 1
      expect('"')
      out.result()
    def list[T](close: Char)(item: => T): Vector[T] =
      val result = mutable.ArrayBuffer.empty[T]
      if !isNext(close) then
        result += item
        while isNext(',') do result += item
        expect(close)
      result.toVector
    def value(): Json =
      skip()
      if at >= text.length then fail("expected a value")
      text.charAt(at) match
        case '{' =>
          at += 1
          Object(list('}') {
            skip()
            val name = string()
            expect(':')
            name -> value()
          })
        case '[' =>
          at += 1
          Items(list(']')(value()))
        case '"' => Text(string())
        case _ =>
          val start = at
          while at < text.length && (text.charAt(at).isLetterOrDigit || "+-.".contains(text.charAt(at))) do at += 1
          text.substring(start, at) match
            case "null"  => Null
            case "true"  => Bool(true)
            case "false" => Bool(false)
            case number  => number.toDoubleOption.fold(fail("expected a value"))(Number(_))
    val result = value()
    skip()
    if at < text.length then fail("expected the end")
    result
