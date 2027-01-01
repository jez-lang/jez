package jez.lsp

import java.io.{InputStream, OutputStream}
import java.nio.charset.StandardCharsets.UTF_8

/** The form that the protocols for language servers and for debuggers share. */
object Messages:
  def read(input: InputStream): Option[Json] =
    def line(): Option[String] =
      val text = StringBuilder()
      var next = input.read()
      while next >= 0 && next != '\n' do
        if next != '\r' then text += next.toChar
        next = input.read()
      Option.when(next >= 0)(text.result())
    try
      var length = -1
      var header = line()
      while header.exists(_.nonEmpty) do
        val Array(name, value) = header.get.split(":", 2).padTo(2, ""): @unchecked
        if name.equalsIgnoreCase("Content-Length") then length = value.trim.toInt
        header = line()
      if header.isEmpty || length < 0 then None
      else
        val bytes = input.readNBytes(length)
        Option.when(bytes.length == length)(Json.parse(String(bytes, UTF_8)))
    catch case _: java.io.IOException => None

  def write(output: OutputStream, message: Json): Unit =
    val bytes = message.show.getBytes(UTF_8)
    output.write(s"Content-Length: ${bytes.length}\r\n\r\n".getBytes(UTF_8))
    output.write(bytes)
    output.flush()
