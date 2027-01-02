package jez.typed

import java.nio.file.attribute.FileTime
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

/** A part of the library that doesn't come with the compiler, such as the driver for PostgreSQL. It can use what is
  * private in the library, and C. `sources` are its jez files by their paths, and `files` those in C.
  * `isOwn` is for the project that somebody works on, and not one that it uses.
  */
final case class NativePackage(name: String, sources: List[(String, String)], files: List[NativePackage.CodeFile], isOwn: Boolean = false):

  /** The files in C, as the package names them. Those in a folder are only for others to include. Only a program that
    * uses the package needs them, and they can be large, so this reads them each time.
    */
  def code: Map[String, Array[Byte]] = files.map(file => file.name -> Files.readAllBytes(file.path)).toMap

object NativePackage:

  /** A file in C. Its size and time tell whether it is still the same. */
  final case class CodeFile(name: String, path: Path, size: Long, changed: FileTime)

  /** The versions of the native interface that this compiler has: the headers in `native/`, and the private names of the
    * library that `packages/interface-1.txt` lists. Version 2 only adds to version 1.
    */
  val versions: Set[Int] = Set(1, 2)

  /** The versions of `jez-c.h`, for projects that aren't a part of the library. A program that fits one of them has to keep working, so they never lose anything. */
  val versionsForAll: Set[Int] = Set(1)

  /** Only the files in C in the folder of a project that isn't a part of the library. */
  def codeOf(name: String, folder: Path): NativePackage = NativePackage(name, Nil, codeIn(folder).map(codeFile(folder, _)))

  /** Reads the files in a folder. An editor can have newer texts of them. */
  def in(name: String, folder: Path, read: Path => String, isOwn: Boolean = false): NativePackage =
    val (code, others) = files(folder).partition(isCode)
    val sources = others.map(file => jez.Platform.written(file.toAbsolutePath.normalize) -> read(file))
    NativePackage(name, sources, code.map(codeFile(folder, _)), isOwn)

  private def codeFile(folder: Path, file: Path) =
    CodeFile(folder.relativize(file).iterator.asScala.mkString("/"), file.toAbsolutePath.normalize, Files.size(file), Files.getLastModifiedTime(file))

  /** The files of a native package in C. */
  def codeIn(folder: Path): List[Path] = files(folder).filter(isCode)

  private def isCode(file: Path) = file.toString.endsWith(".c") || file.toString.endsWith(".h")

  private def files(folder: Path): List[Path] =
    if !Files.isDirectory(folder) then Nil
    else
      Using.resource(Files.walk(folder))(_.iterator.asScala.toList)
        .filter(file => Files.isRegularFile(file) && (isCode(file) || file.toString.endsWith(".jez"))).sorted

/** Says what is wrong in the code of a native package. */
final class BrokenPackage(message: String) extends RuntimeException(message, null, false, false)
