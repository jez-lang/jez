package jez

import java.nio.file.{FileSystemException, Files, NoSuchFileException, Path}
import java.util.Comparator

import scala.util.Using

object TestFolders:

  /** Deletes a folder with all that is in it. Windows can hold a program for a moment after its end, so this tries again. */
  def delete(folder: Path): Unit =
    Using.resource(Files.walk(folder))(_.sorted(Comparator.reverseOrder).toList).forEach(deleteOne(_, 50))

  @annotation.tailrec
  private def deleteOne(path: Path, tries: Int): Unit =
    val isDone =
      try
        Files.delete(path)
        true
      catch
        case _: NoSuchFileException                                     => true
        case _: FileSystemException if Platform.isWindows && tries > 1 => false
    if !isDone then
      Thread.sleep(100)
      deleteOne(path, tries - 1)
