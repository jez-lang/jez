package jez.repl

import jez.syntax.Names

/** Colors for a terminal. */
private[jez] object Colors:
  enum Style(val code: String):
    case Plain extends Style("")
    case Word extends Style("35")
    case Text extends Style("32")
    case Number extends Style("36")
    case TypeName extends Style("33")
    case Quiet extends Style("2")
    case Problem extends Style("31")

  /** Whether the user wants them. See https://no-color.org. */
  def areWanted(environment: Map[String, String] = sys.env): Boolean =
    !environment.get("NO_COLOR").exists(_.nonEmpty) && !environment.get("TERM").contains("dumb")

  def colored(text: String, style: Style): String = if style == Style.Plain || text.isEmpty then text else s"\u001b[${style.code}m$text\u001b[0m"

  // Someone still writes the text, so a string or a comment can go on to its end.
  private val parts = ("""(?<comment>//.*|/\*(?s:.*?)(?:\*/|$))""" +
    "|(?<text>\"\"\"(?s:.*?)(?:\"\"\"|$)|\"(?:\\\\.|[^\"\\\\])*(?:\"|$)|'(?:\\\\.|[^'\\\\])')" +
    """|(?<number>(?<![\p{L}\p{Nd}_])\p{Nd}[\p{L}\p{Nd}_]*(?:\.\p{Nd}[\p{L}\p{Nd}_]*)?)""" +
    """|(?<name>[\p{L}_][\p{L}\p{Nd}_]*)""").r

  /** The style of each character of some code. */
  def stylesOf(code: String): Array[Style] =
    val result = Array.fill(code.length)(Style.Plain)
    for found <- parts.findAllMatchIn(code) do
      val style =
        if found.group("comment") != null then Style.Quiet
        else if found.group("text") != null then Style.Text
        else if found.group("number") != null then Style.Number
        else if Names.isKeyword(found.matched) then Style.Word
        else if found.matched.head.isUpper then Style.TypeName
        else Style.Plain
      for at <- found.start until found.end do result(at) = style
    result

  /** The part of some code from one index to another, in colors. */
  def highlighted(code: String, from: Int, to: Int): String =
    val styles = stylesOf(code)
    val result = StringBuilder()
    var at = from
    while at < to do
      val end = (at until to).find(styles(_) != styles(at)).getOrElse(to)
      result ++= colored(code.substring(at, end), styles(at))
      at = end
    result.toString
