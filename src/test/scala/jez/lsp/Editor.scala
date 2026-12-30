package jez.lsp

import java.io.{PipedInputStream, PipedOutputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.collection.mutable
import scala.language.implicitConversions

import jez.lsp.Json.{obj, of, given}

/** Plays the part of an editor with a server of its own. In texts, `|` marks a position. */
final class Editor(val folder: Path):
  private val toServer = PipedOutputStream()
  private val fromServer = PipedInputStream(1 << 20)
  private val serverInput = PipedInputStream(toServer, 1 << 20)
  private val serverOutput = PipedOutputStream(fromServer)
  private var status = -1
  private val server = Thread(null, () => status = LanguageServer(serverInput, serverOutput, pause = 10).run(), "server", 1L << 28)
  server.start()
  private var count = 0

  /** The errors that the server has shown last, by the names of the files. */
  val errors: mutable.Map[String, List[Json]] = mutable.LinkedHashMap.empty
  val logs: mutable.ListBuffer[String] = mutable.ListBuffer.empty

  request("initialize", obj())
  notify("initialized", obj())

  private def send(message: Json): Unit =
    val bytes = message.show.getBytes(UTF_8)
    toServer.write(s"Content-Length: ${bytes.length}\r\n\r\n".getBytes(UTF_8))
    toServer.write(bytes)
    toServer.flush()

  def notify(method: String, params: Json): Unit = send(obj("jsonrpc" -> "2.0", "method" -> method, "params" -> params))

  private def receive(): Json =
    val header = StringBuilder()
    while !header.endsWith("\r\n\r\n") do header += fromServer.read().toChar
    val length = header.result().linesIterator.next().split(": ")(1).trim.toInt
    val message = Json.parse(String(fromServer.readNBytes(length), UTF_8))
    message("method").text match
      case Some("textDocument/publishDiagnostics") =>
        val name = jez.Platform.written(folder.toRealPath().relativize(Path.of(java.net.URI(message("params")("uri").text.get)).toRealPath()))
        errors(name) = message("params")("diagnostics").items.toList
      case Some("window/logMessage") => logs += message("params")("message").text.get
      case _                         => ()
    message

  /** Returns the answer, or the message of the error. */
  def request(method: String, params: Json): Either[String, Json] =
    count += 1
    send(obj("jsonrpc" -> "2.0", "id" -> count, "method" -> method, "params" -> params))
    var message = receive()
    while message("id").int != Some(count) do message = receive()
    if logs.nonEmpty then throw AssertionError(logs.mkString("\n"))
    message("error")("message").text.toLeft(message("result"))

  /** Waits until the server has checked `file` again. */
  def errorsIn(file: String): List[String] =
    errors.remove(file)
    while !errors.contains(file) do receive(): Unit
    request("textDocument/documentSymbol", document(file)): Unit
    shown(file)

  def shown(file: String): List[String] =
    errors.getOrElse(file, Nil).map(error => s"${place(error("range"))}: ${error("message").text.get}")

  /** A position with lines and columns from 1. */
  def place(range: Json): String = s"${range("start")("line").int.get + 1}:${range("start")("character").int.get + 1}"

  private def uri(file: String): Json = folder.resolve(file).toUri.toString

  def write(file: String, text: String): Unit =
    Files.createDirectories(folder.resolve(file).getParent)
    Files.writeString(folder.resolve(file), text.replace("|", "")): Unit

  def open(file: String, text: String): Unit =
    write(file, text)
    notify("textDocument/didOpen", obj("textDocument" -> obj("uri" -> uri(file), "languageId" -> "jez", "version" -> 1, "text" -> text.replace("|", ""))))

  def change(file: String, text: String): Unit =
    // What the server says about older texts must not come later.
    request("textDocument/documentSymbol", document(file)): Unit
    notify("textDocument/didChange", obj("textDocument" -> obj("uri" -> uri(file), "version" -> 2), "contentChanges" -> of(List(obj("text" -> text.replace("|", ""))))))

  def document(file: String): Json = obj("textDocument" -> obj("uri" -> uri(file)))

  /** Asks about the position of `|` in `text`, which has the content of the file. */
  def ask(method: String, file: String, text: String, more: (String, Json)*): Either[String, Json] =
    request(s"textDocument/$method", obj(Seq("textDocument" -> obj("uri" -> uri(file)), "position" -> positionIn(text)) ++ more*))

  def positionIn(text: String): Json =
    val before = text.takeWhile(_ != '|')
    obj("line" -> before.count(_ == '\n'), "character" -> (before.length - before.lastIndexOf('\n') - 1))

  /** The new texts of the files after some edits. */
  def applied(edit: Json, texts: Map[String, String]): Map[String, String] = edit("changes") match
    case Json.Object(files) =>
      files.map { (uri, edits) =>
        val name = jez.Platform.written(folder.toRealPath().relativize(Path.of(java.net.URI(uri)).toRealPath()))
        def offset(position: Json) = LanguageServer.offsetIn(texts(name), position("line").int.get, position("character").int.get)
        name -> edits.items.sortBy(one => -offset(one("range")("start"))).foldLeft(texts(name)) { (text, one) =>
          text.substring(0, offset(one("range")("start"))) + one("newText").text.get + text.substring(offset(one("range")("end")))
        }
      }.toMap
    case _ => Map.empty

  def close(): Int =
    request("shutdown", Json.Null)
    notify("exit", Json.Null)
    server.join(5000)
    status
