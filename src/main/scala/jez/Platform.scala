package jez

import java.io.{FileDescriptor, FileOutputStream, FilterOutputStream, PrintStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path

/** What differs between the systems that the compiler runs on. */
object Platform:
  private val name = sys.props("os.name")

  val isMac: Boolean = name.startsWith("Mac")
  val isWindows: Boolean = name.startsWith("Windows")

  /** The end of the name of a program. */
  val programEnd: String = if isWindows then ".exe" else ""

  /** Writes as on the other systems: UTF-8, and only '\\n' at the end of a line. Java decides about that when it starts. */
  def plain(to: FileDescriptor): PrintStream =
    val lines = new FilterOutputStream(FileOutputStream(to)):
      override def write(byte: Int): Unit = if byte != '\r' then out.write(byte)
      override def write(bytes: Array[Byte], from: Int, count: Int): Unit = out.write(bytes.slice(from, from + count).filter(_ != '\r'))
    PrintStream(lines, true, UTF_8)

  /** A path as jez writes it, which is the same on all systems. Windows understands it too. */
  def written(path: Path): String = if isWindows then path.toString.replace('\\', '/') else path.toString
