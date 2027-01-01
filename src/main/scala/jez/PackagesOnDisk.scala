package jez

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.{Files, InvalidPathException, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Packages in folders. The compiler in a browser has none, see `web/`. */
trait PackagesOnDisk:
  /** The folder of the main file, and those below it. */
  def around(main: Path, read: Path => String = read): Packages = new Packages:
    private val root = Option(main.getParent).getOrElse(Path.of(""))
    def files(path: List[String]): List[(String, String)] = filesIn(root, path).filter(!Files.isSameFile(_, main)).map(file => Platform.written(file) -> read(file))
    override def folders: List[List[String]] = below(root, Nil)

  /** The folders that can be packages. Another project is none, and neither is a folder that nobody may read. */
  private def below(folder: Path, path: List[String]): List[List[String]] =
    val folders = try Using.resource(Files.list(folder))(_.iterator.asScala.toList) catch case _: IOException => Nil
    path :: folders.sorted.flatMap { one =>
      val name = one.getFileName.toString
      val isPackage = name.matches("[\\p{L}_][\\p{L}\\p{Nd}_]*") && Files.isDirectory(one, NOFOLLOW_LINKS) && !Files.exists(one.resolve(Project.fileName))
      if isPackage then below(one, path :+ name) else Nil
    }

  /** Several folders, whose files belong together if they have the same path. An editor can have newer texts of them. */
  def in(roots: List[Path], read: Path => String = read): Packages = path =>
    roots.flatMap(filesIn(_, path)).map(file => Project.shown(file) -> read(file))

  private def filesIn(root: Path, path: List[String]): List[Path] =
    // Linux without UTF-8 has no file names with some letters, and so no folder for them either.
    val folder = try Some(path.foldLeft(root)(_.resolve(_))) catch case _: InvalidPathException => None
    folder.filter(Files.isDirectory(_)).fold(Nil) { folder =>
      val found = Using.resource(Files.list(folder))(_.iterator.asScala.toList)
      found.filter(file => file.toString.endsWith(".jez") && Files.isRegularFile(file)).sorted
    }

  /** What isn't valid UTF-8 becomes a character that the lexer rejects, so such a file only matters if it is needed. */
  def read(file: Path): String = String(Files.readAllBytes(file), UTF_8)
