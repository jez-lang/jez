package jez

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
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

  // Files for `embedText` and the like in `jez.io`

  /** A text that stands next to a source file or in a folder there. On the left is why it can't be used. */
  def textBeside(source: String, path: String, limit: Long): Either[String, String] =
    fileBeside(source, path, limit).flatMap { file =>
      try Right(UTF_8.newDecoder.decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString)
      catch case _: CharacterCodingException => Left(s"'$path' isn't text in UTF-8. Use 'embedBytes' for it")
    }

  /** The same for any bytes. Each character of the result is one of them. */
  def bytesBeside(source: String, path: String, limit: Long): Either[String, String] =
    fileBeside(source, path, limit).map(file => String(Files.readAllBytes(file), ISO_8859_1))

  /** All files in a folder and those below it, with their names from there. */
  def folderBeside(source: String, path: String, limit: Long): Either[String, List[(String, String)]] =
    beside(source, path).flatMap { folder =>
      if !Files.isDirectory(folder) then Left(if Files.exists(folder) then s"'$path' isn't a folder" else s"there is no folder '$path' next to this file")
      else
        // As in most tools, names with a point in front are for the system or for other tools.
        def isShown(file: Path) = folder.relativize(file).iterator.asScala.forall(!_.toString.startsWith("."))
        val all = Using.resource(Files.walk(folder))(_.iterator.asScala.filter(file => isShown(file) && Files.isRegularFile(file, NOFOLLOW_LINKS)).toList)
        val size = all.map(Files.size(_)).sum
        if size > limit then Left(tooBig(path, size, limit))
        else Right(all.map(file => folder.relativize(file).iterator.asScala.mkString("/") -> String(Files.readAllBytes(file), ISO_8859_1)).sortBy(_._1))
    }

  private def fileBeside(source: String, path: String, limit: Long): Either[String, Path] =
    beside(source, path).flatMap { file =>
      if Files.isDirectory(file) then Left(s"'$path' is a folder. Use 'embedFolder' for it")
      else if !Files.isRegularFile(file) then Left(s"there is no file '$path' next to this one")
      else if Files.size(file) > limit then Left(tooBig(path, Files.size(file), limit))
      else Right(file)
    }

  private def tooBig(path: String, size: Long, limit: Long): String =
    s"'$path' has ${size / (1024 * 1024)} MB, and a program can have at most ${limit / (1024 * 1024)} MB from one call"

  /** A package comes with the files in its own folders, so nothing else can become part of a program. */
  private def beside(source: String, path: String): Either[String, Path] =
    val outside = s"'$path' has to be next to this file, or in a folder there"
    val folder = Option(Path.of(source).toAbsolutePath.getParent).getOrElse(Path.of("").toAbsolutePath)
    try
      if path.isEmpty || path.contains('\\') || path.split("/", -1).exists(part => part.isEmpty || part == "..") then Left(outside)
      else
        val found = folder.resolve(path)
        if Files.exists(found) && !found.toRealPath().startsWith(folder.toRealPath()) then Left(outside) else Right(found)
    catch
      case _: InvalidPathException => Left(s"there is no '$path' next to this file")
      case e: IOException          => Left(s"can't read '$path': ${e.getMessage}")

  /** What isn't valid UTF-8 becomes a character that the lexer rejects, so such a file only matters if it is needed. */
  def read(file: Path): String = String(Files.readAllBytes(file), UTF_8)
