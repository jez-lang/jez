package jez

import java.io.IOException
import java.nio.file.{Files, Path}
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

import scala.util.Using

import jez.llvm.ObjectCache

/** Starts lldb, or gdb if there is no lldb. */
object Debugger:
  private val helperName = "jez_lldb.py"

  /** Puts the file with which lldb shows values as jez does into `folder`. */
  private def write(folder: Path): Path =
    val file = folder.resolve(helperName)
    val bytes = Using.resource(getClass.getResourceAsStream(s"/jez/debugger/$helperName"))(_.readAllBytes())
    if !Files.exists(file) || !java.util.Arrays.equals(Files.readAllBytes(file), bytes) then
      Files.createDirectories(folder)
      // Another command can read it at the same time.
      val written = Files.createTempFile(folder, "new", ".tmp")
      Files.write(written, bytes)
      Files.move(written, file, REPLACE_EXISTING): Unit
    file

  /** Puts the file where the settings of an editor can name it. */
  def install(): Option[Path] =
    try ObjectCache.folder.map(folder => write(folder.resolve("debugger")))
    catch case _: IOException => None

  /** The same, or in `folder` if that isn't possible. */
  def helper(folder: Path): Path = install().getOrElse(write(folder))

  /** `folder` is for files that are gone afterwards. */
  def run(executable: Path, arguments: List[String], folder: Path): Either[String, Int] =
    val helper = this.helper(folder)
    val lldb = List("lldb", "-Q", "-o", s"""command script import "$helper"""", "--", executable.toString)
    val gdb = List("gdb", "-q", "-ex", "break jez_stopped", "--args", executable.toString)
    // Ctrl-C is for the debugger. Without this, it would end this command and leave the debugger alone.
    val before = sun.misc.Signal.handle(sun.misc.Signal("INT"), _ => ())
    try start(lldb ++ arguments).orElse(start(gdb ++ arguments)).map(_.waitFor()).toRight("jez needs lldb or gdb to debug a program, but found neither")
    finally sun.misc.Signal.handle(sun.misc.Signal("INT"), before): Unit

  private def start(command: List[String]): Option[Process] =
    try Some(ProcessBuilder(command*).inheritIO().start())
    catch case _: IOException => None
