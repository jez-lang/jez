package jez.repl

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path

import scala.collection.mutable

/** Reads lines, one byte at a time, because what follows a line can be for the program that the line starts. */
private[jez] trait Input:
  /** The next line, or `None` at the end. `complete` finds the names that could stand before the cursor, which is at this
    * index of a line. The first number says how much of each name is there already.
    */
  def line(prompt: String, complete: (String, Int) => (Int, List[String]) = (_, _) => (0, Nil)): Input.Line

  def close(): Unit = ()

private[jez] object Input:
  enum Line:
    case Text(text: String)

    /** Someone has pressed Ctrl-C. */
    case Cancelled
    case End

  /** For a terminal, and for everything else. `folder` is for files. */
  def apply(isTerminal: Boolean, folder: Path): Input =
    if !isTerminal then Plain(showsPrompt = false)
    else Terminal.usual(folder).fold(Plain(showsPrompt = true))(LineEditor(_, History(History.usual()), Colors.areWanted()))

  /** Whether someone types the input and reads the output. */
  def isTerminal: Boolean =
    if jez.Platform.isWindows then System.console() != null && isReal(System.console())
    else Terminal.shell("test -t 0 && test -t 1").isDefined

  /** Newer versions of Java have a console without a terminal too. */
  private def isReal(console: java.io.Console): Boolean =
    try classOf[java.io.Console].getMethod("isTerminal").invoke(console) == true
    catch case _: NoSuchMethodException => true

  private final class Plain(showsPrompt: Boolean) extends Input:
    def line(prompt: String, complete: (String, Int) => (Int, List[String])): Line =
      if showsPrompt then
        print(prompt)
        System.out.flush()
      val found = java.io.ByteArrayOutputStream()
      var next = Terminal.bytes.read()
      if next < 0 then Line.End
      else
        while next >= 0 && next != '\n' do
          found.write(next)
          next = Terminal.bytes.read()
        Line.Text(found.toString(UTF_8).stripSuffix("\r"))

/** Lets someone edit a line in a terminal, and go back to earlier ones. */
private[jez] final class LineEditor(terminal: Terminal, history: History, hasColors: Boolean) extends Input:
  import Input.Line
  import LineEditor.*

  def line(prompt: String, complete: (String, Int) => (Int, List[String])): Line = terminal.begin() match
    case None        => Line.End
    case Some(width) =>
      try edit(prompt, width, complete)
      finally
        terminal.end()
        println()

  override def close(): Unit = terminal.close()

  private def edit(prompt: String, width: Int, complete: (String, Int) => (Int, List[String])): Line =
    // Code points, so that none gets cut in half.
    val text = mutable.ArrayBuffer.empty[Int]
    var at = 0
    var place = history.length
    var draft = ""
    var search = Option.empty[Search]
    var result = Option.empty[Line]

    def show(): Unit =
      val start = search.fold(prompt)(one => if one.place.isEmpty && one.words.nonEmpty then s"nothing with '${one.words}': " else s"search '${one.words}': ").takeRight(width - 10)
      // A long line moves to the left, so that the cursor stays in sight.
      val room = width - start.length - 1
      val from = (at - room).max(0)
      val code = textOf(text)
      val (first, last) = (code.offsetByCodePoints(0, from), code.offsetByCodePoints(0, (from + room).min(text.length)))
      val seen = if hasColors then Colors.highlighted(code, first, last) else code.substring(first, last)
      print(s"\r${if hasColors then Colors.colored(start, Colors.Style.Quiet) else start}$seen\u001b[K\r\u001b[${start.length + at - from}C")
      Console.flush()
    def replace(other: String): Unit =
      text.clear()
      text ++= other.codePoints.toArray
      at = text.length
    def browse(to: Int): Unit = if to >= 0 && to <= history.length then
      if place == history.length then draft = textOf(text)
      place = to
      replace(if place == history.length then draft else history(place))
    def startOfWord: Int =
      var start = at
      while start > 0 && !isWord(text(start - 1)) do start -= 1
      while start > 0 && isWord(text(start - 1)) do start -= 1
      start
    def endOfWord: Int =
      var end = at
      while end < text.length && !isWord(text(end)) do end += 1
      while end < text.length && isWord(text(end)) do end += 1
      end
    def insert(more: String): Unit =
      val added = more.codePoints.toArray
      text.insertAll(at, added)
      at += added.length
    def remove(from: Int, to: Int): Unit =
      text.remove(from, to - from)
      at = from

    /** Shows the newest line with these words that is older than `before`. */
    def find(one: Search, words: String, before: Int): Unit =
      val found = if words.isEmpty then None else (before.min(history.length) - 1 to 0 by -1).find(history(_).contains(words))
      search = Some(one.copy(words = words, place = found))
      if found.isEmpty then replace(one.before)
      for index <- found do
        val line = history(index)
        replace(line)
        at = line.codePointCount(0, line.indexOf(words))

    /** What a key does during a search. Returns whether that was all. */
    def searches(one: Search, key: Key): Boolean = key match
      case Key.Letter(codePoint) =>
        // The line that is there can also fit the longer text.
        find(one, one.words + Character.toString(codePoint), one.place.fold(history.length)(_ + 1))
        true
      case Key.Control('H') | Key.Back =>
        find(one, one.words.substring(0, one.words.offsetByCodePoints(one.words.length, if one.words.isEmpty then 0 else -1)), history.length)
        true
      case Key.Control('R') =>
        val older = one.place.flatMap(place => (place - 1 to 0 by -1).find(index => history(index).contains(one.words) && history(index) != history(place)))
        for index <- older do find(one, one.words, index + 1)
        true
      case Key.Control('C' | 'G') =>
        search = None
        replace(one.before)
        true
      // Everything else works on the line that was found.
      case _ =>
        search = None
        for index <- one.place do
          draft = one.before
          place = index
        false

    show()
    while result.isEmpty do
      val key = read()
      if !search.exists(searches(_, key)) then key match
        case Key.End                          => result = Some(Line.End)
        case Key.Control('D') if text.isEmpty => result = Some(Line.End)
        case Key.Control('C')                 => result = Some(Line.Cancelled)
        case Key.Control('M' | 'J')           => result = Some(Line.Text(textOf(text)))
        case Key.Control('D') | Key.Delete    => if at < text.length then remove(at, at + 1)
        case Key.Control('H') | Key.Back      => if at > 0 then remove(at - 1, at)
        case Key.Control('A') | Key.Home      => at = 0
        case Key.Control('E') | Key.ToEnd     => at = text.length
        case Key.Control('B') | Key.Left      => at = (at - 1).max(0)
        case Key.Control('F') | Key.Right     => at = (at + 1).min(text.length)
        case Key.Control('P') | Key.Up        => browse(place - 1)
        case Key.Control('N') | Key.Down      => browse(place + 1)
        case Key.Control('U')                 => remove(0, at)
        case Key.Control('K')                 => text.takeInPlace(at): Unit
        case Key.Control('W')                 => remove(startOfWord, at)
        case Key.Control('L')                 => print("\u001b[H\u001b[2J")
        case Key.Control('R')                 => search = Some(Search("", None, textOf(text)))
        // At the start of a line, there is no name yet.
        case Key.Control('I') if text.take(at).forall(Character.isWhitespace) => insert("  ")
        case Key.Control('I') =>
          val (known, names) = complete(textOf(text), textOf(text.take(at)).length)
          val more = commonStart(names).drop(known)
          if more.nonEmpty then insert(more)
          else if names.length > 1 then
            println()
            inColumns(names, width).foreach(println)
        case Key.WordLeft  => at = startOfWord
        case Key.WordRight => at = endOfWord
        case Key.Letter(codePoint) =>
          text.insert(at, codePoint)
          at += 1
        case _ => ()
      // A line that is done stays as it is, without the words of a search.
      show()
    for case Line.Text(line) <- result do history.add(line)
    result.get

  private def read(): Key = terminal.read() match
    case -1                 => Key.End
    case 27                 => escape()
    case 127                => Key.Back
    case byte if byte < 32  => Key.Control((byte + 64).toChar)
    case byte if byte < 128 => Key.Letter(byte)
    case byte =>
      val count = if byte >= 0xf0 then 3 else if byte >= 0xe0 then 2 else 1
      val all = byte.toByte +: Array.fill(count)(terminal.read().toByte)
      String(all, UTF_8).codePointAt(0) match
        case 0xfffd => Key.Other
        case found  => Key.Letter(found)

  /** The terminal sends several characters for one key, such as `ESC [ A`. */
  private def escape(): Key = terminal.read() match
    case 'b' => Key.WordLeft
    case 'f' => Key.WordRight
    case '[' | 'O' =>
      val numbers = StringBuilder()
      var last = terminal.read()
      while last >= '0' && last <= '9' || last == ';' do
        numbers += last.toChar
        last = terminal.read()
      (last, numbers.toString) match
        case ('A', _)                        => Key.Up
        case ('B', _)                        => Key.Down
        case ('C', "")                       => Key.Right
        case ('D', "")                       => Key.Left
        case ('C', _)                        => Key.WordRight
        case ('D', _)                        => Key.WordLeft
        case ('H', _) | ('~', "1" | "7")     => Key.Home
        case ('F', _) | ('~', "4" | "8")     => Key.ToEnd
        case ('~', "3")                      => Key.Delete
        case _                               => Key.Other
    case _ => Key.Other

  private def isWord(codePoint: Int): Boolean = Character.isLetterOrDigit(codePoint) || codePoint == '_'
  private def textOf(codePoints: collection.Seq[Int]): String = String(codePoints.toArray, 0, codePoints.length)

private[jez] object LineEditor:
  /** A search in the history: what someone has typed for it, where that is, and the line from before. */
  private final case class Search(words: String, place: Option[Int], before: String)

  def commonStart(names: List[String]): String =
    names.reduceOption((first, second) => first.zip(second).takeWhile(_ == _).map(_._1).mkString).getOrElse("")

  /** As `ls` does it: the order goes down each column. */
  def inColumns(names: List[String], width: Int): List[String] =
    val most = 200
    val shown = names.take(most)
    val column = shown.map(_.length).maxOption.getOrElse(0) + 2
    val rows = (shown.length + (width / column).max(1) - 1) / (width / column).max(1)
    val lines = (0 until rows).toList.map(row => (row until shown.length by rows).map(at => shown(at).padTo(column, ' ')).mkString.stripTrailing)
    lines ++ Option.when(names.length > most)(s"and ${names.length - most} more")

  enum Key:
    case Letter(codePoint: Int)
    case Control(letter: Char)
    case Back, Delete, Home, ToEnd, Left, Right, Up, Down, WordLeft, WordRight, Other, End
