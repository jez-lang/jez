package jez.repl

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.StandardOpenOption.{APPEND, CREATE}
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.{Files, Path}

import scala.collection.mutable

/** The lines that someone has typed, also in earlier runs if there is a file for them. Without the file, everything
  * still works, so nobody has to know what is wrong with it.
  */
private[jez] final class History(file: Option[Path] = None):
  private val lines = mutable.ArrayBuffer.from(file.fold(Nil)(read))

  def length: Int = lines.length
  def apply(index: Int): String = lines(index)

  /** A line that starts with a space stays only for this run, as in many shells. */
  def add(line: String): Unit = if line.trim.nonEmpty && !lines.lastOption.contains(line) then
    lines += line
    if !line.head.isWhitespace then
      for file <- file do
        try
          if !Files.exists(file) then create(file)
          // Another REPL can write to it at the same time.
          Files.writeString(file, line + "\n", CREATE, APPEND): Unit
        catch case _: IOException => ()

  private def read(file: Path): List[String] =
    try
      if !Files.exists(file) then Nil
      else
        val all = String(Files.readAllBytes(file), UTF_8).linesIterator.toList
        val last = all.takeRight(History.most)
        if all.length > 2 * History.most then Files.writeString(file, last.map(_ + "\n").mkString): Unit
        last
    catch case _: IOException => Nil

  /** Only its owner can read it, because a line can have a password in it. */
  private def create(file: Path): Unit =
    Files.createDirectories(file.toAbsolutePath.getParent)
    if jez.Platform.isWindows then Files.createFile(file): Unit
    else Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))): Unit

private[jez] object History:
  /** How many lines of earlier runs there are. */
  val most = 1000

  /** Where the lines are, unless `JEZ_HISTORY` names another file, or is `off`. */
  def usual(environment: Map[String, String] = sys.env): Option[Path] = environment.get("JEZ_HISTORY").filter(_.nonEmpty) match
    case Some("off") => None
    case Some(file)  => Some(Path.of(file))
    case None        =>
      val folder = environment.get("XDG_STATE_HOME").filter(_.startsWith("/")).map(Path.of(_))
      Some(folder.getOrElse(Path.of(sys.props("user.home"), ".local", "state")).resolve("jez").resolve("history"))
