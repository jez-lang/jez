package jez.repl

import java.io.{FileDescriptor, FileInputStream, IOException, InputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path

import scala.util.Using

import jez.llvm.Clang

/** Where someone types. Between `begin` and `end`, each key comes at once and isn't shown. */
private[jez] trait Terminal:
  /** Returns the width, or `None` if it doesn't work. */
  def begin(): Option[Int]
  def end(): Unit

  /** The next byte of what someone types, or -1 at the end. */
  def read(): Int

  /** Gives back the terminal at the end of the program. */
  def close(): Unit = ()

private[jez] object Terminal:
  /** Reads one byte at a time, because what follows a line can be for the program that the line starts. */
  val bytes: InputStream = FileInputStream(FileDescriptor.in)

  private val usualWidth = 80

  /** The terminal of macOS and Linux. `stty` changes how it works. */
  object Unix extends Terminal:
    private var before = Option.empty[String]

    def begin(): Option[Int] =
      before = shell("stty -g").filter(_.nonEmpty)
      before.map { _ =>
        shell("stty -icanon -echo -isig -ixon min 1 time 0"): Unit
        shell("stty size").flatMap(_.split(" ").lift(1)).flatMap(_.toIntOption).filter(_ > 10).getOrElse(usualWidth)
      }

    def end(): Unit =
      for text <- before do shell(s"stty $text"): Unit
      before = None

    def read(): Int = bytes.read()

  /** The console of Windows. Java can't change how it works, so `program`, which is `repl/console.c`, does it. */
  final class Windows(program: Path) extends Terminal:
    private lazy val process = ProcessBuilder(program.toString).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    private var rest = List.empty[Int]

    private def ask(letter: Char): InputStream =
      process.getOutputStream.write(letter)
      process.getOutputStream.flush()
      process.getInputStream

    def begin(): Option[Int] =
      try
        val found = ask('b').readNBytes(4)
        Option.when(found.length == 4)(found.zipWithIndex.map((byte, index) => (byte & 255) << (8 * index)).sum).map(width => if width > 10 then width else usualWidth)
      catch case _: IOException => None

    def end(): Unit =
      try ask('e').read(): Unit
      catch case _: IOException => ()

    def read(): Int =
      if rest.isEmpty then
        try
          val from = ask('k')
          val count = from.read()
          if count > 0 then rest = from.readNBytes(count).map(_ & 255).toList
        catch case _: IOException => ()
      rest match
        case first :: others =>
          rest = others
          first
        case Nil => -1

    // Until then, Windows doesn't delete the program.
    override def close(): Unit =
      try
        process.getOutputStream.close()
        if !process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) then process.destroyForcibly().waitFor(): Unit
      catch case _: IOException => ()

  /** The terminal of this system, or `None` if only the system itself can edit lines. `folder` is for files. */
  def usual(folder: Path): Option[Terminal] =
    if !jez.Platform.isWindows then Some(Unix)
    else
      val program = folder.resolve("console.exe")
      val source = Using.resource(getClass.getResourceAsStream("/jez/repl/console.c"))(_.readAllBytes())
      Clang().tool("console.c", source, program).toOption.map(_ => Windows(program)).filter { terminal =>
        val works = terminal.begin().isDefined
        if works then terminal.end() else terminal.close()
        works
      }

  /** What a command prints if it works. It has the terminal of this program. */
  def shell(command: String): Option[String] =
    try
      // The output goes into a pipe, so `test -t 1` has to ask for that of this program.
      val out = if command.contains("-t 1") then ProcessBuilder.Redirect.INHERIT else ProcessBuilder.Redirect.PIPE
      val process = ProcessBuilder("sh", "-c", command).redirectInput(ProcessBuilder.Redirect.INHERIT).redirectOutput(out).start()
      val text = String(process.getInputStream.readAllBytes(), UTF_8).trim
      Option.when(process.waitFor() == 0)(text)
    catch case _: IOException => None
