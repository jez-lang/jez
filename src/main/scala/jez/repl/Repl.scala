package jez.repl

import java.nio.file.{Files, Path}
import java.util.Comparator

import scala.util.Using

import jez.lsp.Workspace
import jez.{Compiler, Packages, Project}

/** `jez repl`, which runs one entry after another and keeps what they define. */
private[jez] object Repl:
  private val commands = List(":type", ":names", ":reset", ":help", ":quit")

  private val help =
    """An entry is an expression, a 'vl' or 'mt', a definition or an import. An entry that
      |isn't complete goes on in the next line, and an empty line ends it. 'it' is the last
      |result. An entry that stops changes nothing. The tab key completes names, and Ctrl-R
      |searches in earlier lines.
      |
      |  :type 1 + 2    print the type of an expression, without running it
      |  :names         print what the entries have defined
      |  :reset         forget all of it
      |  :help          print this
      |  :quit          end the REPL, like Ctrl-D""".stripMargin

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
      val session = Session(Compiler(), packages, folder, println(_), { message =>
        failures += 1
        System.out.flush()
        // The code below the first line stays as it was typed.
        val (first, rest) = message.span(_ != '\n')
        System.err.println(if hasColors then Colors.colored(first, Colors.Style.Problem) + rest else message)
      }, hasColors = hasColors)
      loop(session, input, isTerminal)
      // In a script, someone may want to know.
      if isTerminal || failures == 0 then 0 else 1
    finally
      sun.misc.Signal.handle(sun.misc.Signal("INT"), before): Unit
      input.close()
      clear()

  /** What could stand before the cursor, which is at this index of a line. `before` are the lines above it. */
  private def completed(session: Session, before: String)(line: String, at: Int): (Int, List[String]) =
    val start = line.length - line.stripLeading.length
    if before.nonEmpty || !line.startsWith(":", start) then session.completed(before + line, before.length + at, exports)
    else
      val word = line.substring(start, at)
      if !word.exists(_.isWhitespace) then (word.length, commands.filter(_.startsWith(word)))
      else if word.startsWith(":t") then
        val from = start + word.indexWhere(_.isWhitespace)
        session.completed(line.substring(from), at - from, exports)
      else (0, Nil)

  /** What an import can name. */
  private lazy val exports: Map[List[String], List[String]] =
    val folder = Project.around(Path.of("")).flatMap(Project.read(_).toOption).fold(Path.of("").toAbsolutePath)(_.source)
    Workspace().exports(folder.resolve("repl.jez")).view.mapValues(_.map(_.name)).toMap

  private def loop(session: Session, input: Input, isTerminal: Boolean): Unit =
    import Input.Line
    var goesOn = true
    while goesOn do
      val prompt = s"${session.next}> "
      input.line(prompt, completed(session, "")) match
        case Line.End        => goesOn = false
        case Line.Cancelled  => ()
        case Line.Text(line) if line.trim.startsWith(":") =>
          line.trim.span(!_.isWhitespace) match
            case (":quit" | ":q" | ":exit", _)        => goesOn = false
            case (":help" | ":h", _)                  => println(help)
            case (":reset", _)                        => session.reset()
            case (":type" | ":t", text) if text.trim.nonEmpty => session.typeOf(text.trim)
            case (":names", _) =>
              for one <- session.definitions do println(one)
              for (name, tpe) <- session.variables.sorted do println(s"$name: $tpe")
            case (other, _) => System.err.println(s"there is no command '$other'. ':help' prints all of them")
        case Line.Text(line) =>
          var text = line
          var isOpen = Session.isIncomplete(text)
          var isCancelled = false
          while isOpen do
            input.line(" " * (prompt.length - 2) + "| ", completed(session, text + "\n")) match
              case Line.Cancelled =>
                isOpen = false
                isCancelled = true
              // In a file, empty lines are only there for its readers.
              case Line.Text(more) =>
                text += "\n" + more
                isOpen = (more.trim.nonEmpty || !isTerminal) && Session.isIncomplete(text)
              case Line.End => isOpen = false
          if !isCancelled then session.enter(text)
