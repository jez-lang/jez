package jez

import java.io.{BufferedInputStream, BufferedOutputStream, InputStream, OutputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path

import scala.language.implicitConversions

import jez.lsp.{Json, Messages}
import jez.lsp.Json.{given, *}

/** Lets editors debug programs of jez with the Debug Adapter Protocol. `lldb-dap` does the work. This compiles the program
  * when the editor wants to launch it, and passes all other messages on as they are.
  */
final class DebugAdapter(input: InputStream, output: OutputStream, build: DebugAdapter.Wanted => Either[String, DebugAdapter.Ready]):
  // Numbers of messages that don't come from `lldb-dap`. It doesn't get to see them.
  private var own = 1_000_000

  /** `debugger` is the command for `lldb-dap`, or why there is none. */
  def run(debugger: Either[String, List[String]]): Int =
    val from = BufferedInputStream(input)
    val process = debugger.map(command => ProcessBuilder(command*).redirectError(ProcessBuilder.Redirect.INHERIT).start())
    val to = process.map(one => BufferedOutputStream(one.getOutputStream))
    val back = process.map { one =>
      val thread = Thread(() => passBack(BufferedInputStream(one.getInputStream)))
      thread.start()
      thread
    }
    var message = Messages.read(from)
    while message.isDefined do
      val request = message.get
      def passOn(one: Json): Unit = to match
        case Right(stream) => try Messages.write(stream, one) catch case _: java.io.IOException => ()
        case Left(_)       => ()
      (request("command").text, to) match
        case (Some("launch"), Right(_)) => launched(request).foreach(passOn)
        case (Some("initialize"), Left(why)) => refuse(request, why)
        case (Some("disconnect"), Left(_)) => answer(request)
        case _ => passOn(request)
      message = Messages.read(from)
    to.foreach(stream => try stream.close() catch case _: java.io.IOException => ())
    process.foreach { one =>
      if !one.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) then one.destroy()
    }
    back.foreach(_.join(3000))
    0

  private def passBack(from: InputStream): Unit =
    var message = Messages.read(from)
    while message.isDefined do
      send(message.get)
      message = Messages.read(from)

  private def launched(request: Json): Option[Json] =
    val arguments = request("arguments")
    val wanted = DebugAdapter.Wanted(
      program = arguments("program").text.filter(_.nonEmpty),
      test = arguments("test").text.filter(_.nonEmpty),
      folder = arguments("cwd").text.filter(_.nonEmpty).map(Path.of(_)),
    )
    // Editors only show one line of an error, so all of it also goes to the console.
    build(wanted) match
      case Left(errors) =>
        event("output", obj("category" -> "stderr", "output" -> s"${errors.stripTrailing}\n"))
        refuse(request, errors.linesIterator.nextOption().getOrElse("the program doesn't compile"))
        event("terminated", obj())
        None
      case Right(ready) =>
        val changed = Vector[(String, Json)](
          "program" -> ready.executable.toString,
          "args" -> Items((ready.arguments.map(Text(_)) ++ arguments("args").items).toVector),
          "initCommands" -> Items(Text(s"""command script import "${ready.helper}"""") +: arguments("initCommands").items),
        ) ++ Option.when(wanted.folder.isEmpty)("cwd" -> Text(ready.folder.toString))
        Some(request.updated("arguments" -> changed.foldLeft(arguments)(_.updated(_))))

  private def refuse(request: Json, why: String): Unit =
    own += 1
    send(obj(
      "seq" -> own, "type" -> "response", "request_seq" -> request("seq"), "success" -> false, "command" -> request("command"), "message" -> why,
      "body" -> obj("error" -> obj("id" -> 1, "format" -> why.replace("{", "{{"), "showUser" -> true)),
    ))
  private def answer(request: Json): Unit =
    own += 1
    send(obj("seq" -> own, "type" -> "response", "request_seq" -> request("seq"), "success" -> true, "command" -> request("command")))
  private def event(name: String, body: Json): Unit =
    own += 1
    send(obj("seq" -> own, "type" -> "event", "event" -> name, "body" -> body))

  private def send(message: Json): Unit = synchronized(Messages.write(output, message))

object DebugAdapter:
  /** What the editor wants to debug: a file, a test by its name, or else the program of the project. */
  final case class Wanted(program: Option[String], test: Option[String], folder: Option[Path])
  /** `arguments` come before those of the editor, and `helper` shows lldb the values. */
  final case class Ready(executable: Path, arguments: List[String], folder: Path, helper: Path)

  /** Versions of Linux put a number behind the name, and older ones have another name. */
  private val names = "lldb-dap" :: (30 to 17 by -1).map(number => s"lldb-dap-$number").toList

  def debugger: Either[String, List[String]] =
    val folders = sys.env.getOrElse("PATH", "").split(java.io.File.pathSeparator).filter(_.nonEmpty).map(Path.of(_))
    def onPath = names.iterator.flatMap(name => folders.iterator.map(_.resolve(name + Platform.programEnd))).find(java.nio.file.Files.isExecutable(_)).map(_.toString)
    def ofXcode = Option.when(Platform.isMac) {
      val process = ProcessBuilder("xcrun", "-f", "lldb-dap").redirectError(ProcessBuilder.Redirect.DISCARD).start()
      val found = String(process.getInputStream.readAllBytes(), UTF_8).trim
      Option.when(process.waitFor() == 0 && found.nonEmpty)(found)
    }.flatten
    sys.env.get("JEZ_LLDB_DAP").filter(_.nonEmpty).orElse(onPath).orElse(ofXcode).map(List(_)).toRight(
      if Platform.isMac then "debugging needs lldb-dap, which comes with 'xcode-select --install'"
      else "debugging needs lldb-dap, a part of the package 'lldb', version 17 or newer"
    )
