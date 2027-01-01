package jez.repl

import java.nio.file.{Files, Path}
import java.util.Comparator

import scala.util.Using

import jez.lsp.Workspace
import jez.{Compiler, Packages, Project}

/** `jez repl`, which runs one entry after another and keeps what they define. */
private[jez] object Repl:
  def run(version: String, packages: Packages): Int =
    val isTerminal = Input.isTerminal
    val hasColors = isTerminal && Colors.areWanted()
    val folder = Files.createTempDirectory("jez-repl")
    val input = Input(isTerminal, folder)
    def clear(): Unit = if Files.exists(folder) then Using.resource(Files.walk(folder))(_.sorted(Comparator.reverseOrder).forEach(Files.deleteIfExists(_): Unit))
    val atEnd = Thread { () =>
      input.close()
      clear()
    }
    Runtime.getRuntime.addShutdownHook(atEnd)
    // Ctrl-C is for the program of an entry.
    val before = sun.misc.Signal.handle(sun.misc.Signal("INT"), _ => ())
    try
      if isTerminal then println(s"jez $version. ':help' tells more, and ':quit' ends this.")
      var failures = 0
      def failed(message: String): Unit =
        failures += 1
        System.out.flush()
        // The code below the first line stays as it was typed.
        val (first, rest) = message.span(_ != '\n')
        System.err.println(if hasColors then Colors.colored(first, Colors.Style.Problem) + rest else message)
      val session = Session(Computer(Compiler(), folder), packages, println(_), failed, hasColors)
      loop(session, Commands(session, println(_), System.err.println(_), Some("end the REPL, like Ctrl-D"), searches = true), input, isTerminal)
      // In a script, someone may want to know.
      if isTerminal || failures == 0 then 0 else 1
    finally
      sun.misc.Signal.handle(sun.misc.Signal("INT"), before): Unit
      input.close()
      clear()

  /** What an import can name. */
  private lazy val exports: Map[List[String], List[String]] =
    val folder = Project.around(Path.of("")).flatMap(Project.read(_).toOption).fold(Path.of("").toAbsolutePath)(_.source)
    Workspace().exports(folder.resolve("repl.jez")).view.mapValues(_.map(_.name)).toMap

  private def loop(session: Session, commands: Commands, input: Input, isTerminal: Boolean): Unit =
    import Input.Line
    var goesOn = true
    while goesOn do
      val prompt = s"${session.next}> "
      input.line(prompt, commands.completed("", _, _, exports)) match
        case Line.End        => goesOn = false
        case Line.Cancelled  => ()
        case Line.Text(line) if line.trim.startsWith(":") =>
          if Set(":quit", ":q", ":exit")(line.trim) then goesOn = false else commands.run(line)
        case Line.Text(line) =>
          var text = line
          var isOpen = Session.isIncomplete(session.continued(text))
          var isCancelled = false
          while isOpen do
            input.line(" " * (prompt.length - 2) + "| ", commands.completed(text + "\n", _, _, exports)) match
              case Line.Cancelled =>
                isOpen = false
                isCancelled = true
              // In a file, empty lines are only there for its readers.
              case Line.Text(more) =>
                text += "\n" + more
                isOpen = (more.trim.nonEmpty || !isTerminal) && Session.isIncomplete(session.continued(text))
              case Line.End => isOpen = false
          if !isCancelled then session.enter(text)
