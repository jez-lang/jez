package jez.repl

import java.io.{FileDescriptor, FileInputStream, IOException}
import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable

/** Reads lines, one byte at a time, because what follows a line can be for the program that the line starts. */
private[jez] trait Input:
  /** The next line, or `None` at the end. */
  def line(prompt: String): Input.Line

private[jez] object Input:
  enum Line:
    case Text(text: String)

    /** Someone has pressed Ctrl-C. */
    case Cancelled
    case End

  private[repl] val bytes = FileInputStream(FileDescriptor.in)

  /** For a terminal, unless the system itself edits lines as Windows does, and for everything else. */
  def apply(isTerminal: Boolean): Input = if isTerminal && !jez.Platform.isWindows then LineEditor() else Plain(isTerminal)

  /** Whether someone types the input and reads the output. */
  def isTerminal: Boolean =
    if jez.Platform.isWindows then System.console() != null && isReal(System.console())
    else LineEditor.shell("test -t 0 && test -t 1").isDefined

  /** Newer versions of Java have a console without a terminal too. */
  private def isReal(console: java.io.Console): Boolean =
    try classOf[java.io.Console].getMethod("isTerminal").invoke(console) == true
    catch case _: NoSuchMethodException => true

  private final class Plain(showsPrompt: Boolean) extends Input:
    def line(prompt: String): Line =
      if showsPrompt then
        print(prompt)
        System.out.flush()
      val found = java.io.ByteArrayOutputStream()
      var next = bytes.read()
      if next < 0 then Line.End
      else
        while next >= 0 && next != '\n' do
          found.write(next)
          next = bytes.read()
        Line.Text(found.toString(UTF_8).stripSuffix("\r"))

/** Lets someone edit a line in a terminal, and go back to earlier ones. */
private final class LineEditor extends Input:
  import Input.Line
  import LineEditor.*

  private val history = mutable.ArrayBuffer.empty[String]

  def line(prompt: String): Line =
    shell("stty -g").filter(_.nonEmpty) match
      case None => Line.End
      case Some(before) =>
        shell("stty -icanon -echo -isig -ixon min 1 time 0")
        try edit(prompt)
        finally
          shell(s"stty $before")
          println()

  private def edit(prompt: String): Line =
    val width = shell("stty size").flatMap(_.split(" ").lift(1)).flatMap(_.toIntOption).filter(_ > 10).getOrElse(80)
    // Code points, so that none gets cut in half.
    val text = mutable.ArrayBuffer.empty[Int]
    var at = 0
    var place = history.length
    var draft = ""
    var result = Option.empty[Line]

    def show(): Unit =
      // A long line moves to the left, so that the cursor stays in sight.
      val room = width - prompt.length - 1
      val from = (at - room).max(0)
      val seen = text.slice(from, from + room)
      print(s"\r$prompt${textOf(seen)}\u001b[K\r\u001b[${prompt.length + at - from}C")
      System.out.flush()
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
    def remove(from: Int, to: Int): Unit =
      text.remove(from, to - from)
      at = from

    show()
    while result.isEmpty do
      read() match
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
        case Key.Control('I') =>
          text.insertAll(at, List(' '.toInt, ' '.toInt))
          at += 2
        case Key.WordLeft  => at = startOfWord
        case Key.WordRight => at = endOfWord
        case Key.Letter(codePoint) =>
          text.insert(at, codePoint)
          at += 1
        case _ => ()
      show()
    for case Line.Text(line) <- result if line.trim.nonEmpty && !history.lastOption.contains(line) do history += line
    result.get

  private def isWord(codePoint: Int): Boolean = Character.isLetterOrDigit(codePoint) || codePoint == '_'
  private def textOf(codePoints: collection.Seq[Int]): String = String(codePoints.toArray, 0, codePoints.length)

private object LineEditor:
  enum Key:
    case Letter(codePoint: Int)
    case Control(letter: Char)
    case Back, Delete, Home, ToEnd, Left, Right, Up, Down, WordLeft, WordRight, Other, End

  /** What a command prints if it works. It has the terminal of this program. */
  def shell(command: String): Option[String] =
    try
      // The output goes into a pipe, so `test -t 1` has to ask for that of this program.
      val out = if command.contains("-t 1") then ProcessBuilder.Redirect.INHERIT else ProcessBuilder.Redirect.PIPE
      val process = ProcessBuilder("sh", "-c", command).redirectInput(ProcessBuilder.Redirect.INHERIT).redirectOutput(out).start()
      val text = String(process.getInputStream.readAllBytes(), UTF_8).trim
      Option.when(process.waitFor() == 0)(text)
    catch case _: IOException => None

  private def read(): Key = Input.bytes.read() match
    case -1                 => Key.End
    case 27                 => escape()
    case 127                => Key.Back
    case byte if byte < 32  => Key.Control((byte + 64).toChar)
    case byte if byte < 128 => Key.Letter(byte)
    case byte =>
      val count = if byte >= 0xf0 then 3 else if byte >= 0xe0 then 2 else 1
      val all = byte.toByte +: Array.fill(count)(Input.bytes.read().toByte)
      String(all, UTF_8).codePointAt(0) match
        case 0xfffd => Key.Other
        case found  => Key.Letter(found)

  /** The terminal sends several characters for one key, such as `ESC [ A`. */
  private def escape(): Key = Input.bytes.read() match
    case 'b' => Key.WordLeft
    case 'f' => Key.WordRight
    case '[' | 'O' =>
      val numbers = StringBuilder()
      var last = Input.bytes.read()
      while last >= '0' && last <= '9' || last == ';' do
        numbers += last.toChar
        last = Input.bytes.read()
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
