package jez

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import jez.ProjectFile.{Field, Fields, Text, Value, fail}
import jez.syntax.SourceError

/** What `project.jp` says. `folder` holds that file, and the others are inside `folder`. */
final case class Project(folder: Path, name: String, version: String, main: Option[Path], source: Path, test: Path):

  /** Where the executable goes. */
  def executable: Path = folder.resolve("build").resolve(name)

  /** The packages of the project. With `withTests`, the files in the test folder belong to them too. */
  def packages(withTests: Boolean = false): Packages = Packages.in(source :: Option.when(withTests)(test).toList)

object Project:
  val fileName = "project.jp"

  /** Looks for the file in a folder and in those above it. */
  def around(folder: Path): Option[Path] =
    Iterator.iterate(folder.toAbsolutePath.normalize)(_.getParent).takeWhile(_ != null).find(one => Files.isRegularFile(one.resolve(fileName)))

  /** Returns the errors as text if there are any. */
  def read(folder: Path): Either[String, Project] =
    val file = folder.resolve(fileName)
    val text = String(Files.readAllBytes(file), UTF_8)
    parse(folder, text).left.map(_.render(shown(file), text))

  def parse(folder: Path, text: String): Either[SourceError, Project] =
    ProjectFile.parse(text).flatMap { fields =>
      try Right(from(folder, fields))
      catch case failure: ProjectFile.Failure => Left(failure.error)
    }

  private def from(folder: Path, all: Fields): Project =
    onlyKnown(all, "a project", "name", "version", "description", "license", "main", "folders")
    for name <- List("description", "license") do all.get(name).foreach(textOf)
    val name = all.get("name").map(textOf).getOrElse(fail("a project needs a name, as in 'name = shop'", all.span.copy(end = all.span.start)))
    if !isName(name.text) then fail("a name has small letters, digits, '-' and '_', and starts with a letter", name.span)
    val version = all.get("version").map(textOf)
    for version <- version if !version.text.matches("\\d{1,9}\\.\\d{1,9}\\.\\d{1,9}(-[0-9A-Za-z.-]+)?") do fail("a version has three numbers, as in 1.2.0", version.span)
    val folders = all.get("folders").map {
      case fields: Fields => fields
      case other          => fail("'folders' needs '{ source = src, test = test }'", other.span)
    }
    folders.foreach(onlyKnown(_, "'folders'", "source", "test"))
    def folderOf(kind: String, usual: String): Path = folders.flatMap(_.get(kind)).map(inside(folder, _)).getOrElse(folder.resolve(usual))
    val source = folderOf("source", "src")
    val main = all.get("main").map { value =>
      val file = inside(folder, value)
      if !file.toString.endsWith(".jez") then fail("the name of a source file ends in .jez", value.span)
      if !file.startsWith(source) then fail(s"'main' has to be in the folder '${folder.relativize(source)}'", value.span)
      file
    }
    Project(folder, name.text, version.fold("0.1.0")(_.text), main.orElse(Some(source.resolve("main.jez")).filter(Files.isRegularFile(_))), source, folderOf("test", "test"))

  def isName(text: String): Boolean = text.matches("[a-z][a-z0-9_-]*")

  private def onlyKnown(fields: Fields, what: String, names: String*): Unit =
    for Field(name, _, span) <- fields.fields if !names.contains(name) do
      fail(s"$what has no '$name'. It can have ${names.init.mkString("'", "', '", "'")} and '${names.last}'", span)

  private def textOf(value: Value): Text = value match
    case text: Text => text
    case other      => fail("this needs a text", other.span)

  private def inside(folder: Path, value: Value): Path =
    val text = textOf(value)
    val path = folder.resolve(text.text).normalize
    if !path.startsWith(folder) || path == folder then fail("this has to be inside the folder of the project", text.span)
    path

  /** A path as the user can write it. */
  def shown(path: Path): String =
    val here = Path.of("").toAbsolutePath
    val full = path.toAbsolutePath.normalize
    if full.startsWith(here) then here.relativize(full).toString else full.toString

  /** All source files in a folder and those below it, with their packages. */
  def files(root: Path): List[(Path, List[String])] =
    if !Files.isDirectory(root) then Nil
    else
      Using.resource(Files.walk(root))(_.iterator.asScala.toList).filter(file => file.toString.endsWith(".jez") && Files.isRegularFile(file)).sorted
        .map(file => file -> packageOf(root, file))

  def packageOf(root: Path, file: Path): List[String] = root.relativize(file).iterator.asScala.map(_.toString).toList.init

  /** Writes the files of a new project. */
  def create(folder: Path): Either[String, Unit] =
    val name = folder.toAbsolutePath.normalize.getFileName.toString
    if !isName(name) then Left(s"'$name' can't be the name of a project. It has small letters, digits, '-' and '_', and starts with a letter")
    else if Files.exists(folder) && (!Files.isDirectory(folder) || Using.resource(Files.list(folder))(_.iterator.hasNext)) then Left(s"${shown(folder)} is already there")
    else
      def write(file: String, text: String): Unit =
        val path = folder.resolve(file)
        Files.createDirectories(path.getParent)
        Files.writeString(path, text): Unit
      write(fileName, s"name = $name\nversion = 0.1.0\nmain = src/main.jez\n")
      write("src/main.jez", "fn greeting(name: String): String = \"Hello, $name!\"\n\nfn main(): Unit = print(greeting(\"jez\"))\n")
      write(".gitignore", "build/\n")
      Right(())
