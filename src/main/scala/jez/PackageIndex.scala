package jez

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import jez.ProjectFile.{Text, fail}
import jez.syntax.SourceError

/** A Git repository with a file for each package, such as `packages/money.conf`, which tells the address of the package. */
final class PackageIndex(cache: GitCache, address: String):
  import PackageIndex.*

  /** Gets what has changed in the index if `isNew` is set, or if the copy here doesn't have the name. */
  def find(name: String, isNew: Boolean = false): Either[String, Entry] =
    val path = s"packages/$name.conf"
    def readable(isNew: Boolean) = cache.file(address, path, isNew)
    val text = readable(isNew).flatMap {
      case None if !isNew => readable(isNew = true)
      case found => Right(found)
    }
    text.flatMap(_.toRight(s"the index has no package '$name'. For one in Git, write '$name { git = \"https://...\", version = \"1.0\" }'"))
      .flatMap(text => parse(text).left.map(_.render(s"$address, $path", text)))

object PackageIndex:
  /** Finds what is wrong with the entries in a folder with the content of an index. Without `names`, it looks at all. */
  def check(folder: Path, names: List[String], cache: GitCache): List[String] =
    val packages = folder.resolve("packages")
    val all = if Files.isDirectory(packages) then Using.resource(Files.list(packages))(_.iterator.asScala.map(_.getFileName.toString).toList.sorted) else Nil
    val chosen = if names.isEmpty then all.filter(!_.startsWith(".")) else names.map(name => s"$name.conf")
    chosen.flatMap { file =>
      val name = file.stripSuffix(".conf")
      val problem =
        if !file.endsWith(".conf") || !Project.isName(name) || name == "jez" then Some("the name of the file isn't that of a package, as in 'money.conf'")
        else if !all.contains(file) then Some("there is no such file")
        else
          val text = Files.readString(packages.resolve(file))
          (for
            entry <- parse(text).left.map(_.render(file, text))
            versions <- cache.versions(entry.url)
            newest <- versions.keys.maxOption.toRight(s"${entry.url} has no versions. They are tags such as 'v1.2.0'")
            (_, files) <- cache.copy(entry.url, versions(newest))
            project <- if Files.isRegularFile(files.resolve(Project.fileName)) then Project.read(files) else Left(s"${entry.url} has no ${Project.fileName}")
            _ <- Either.cond(project.name == name, (), s"the package at ${entry.url} is called '${project.name}'")
          yield ()).left.toOption
      problem.map(text => s"packages/$file: $text")
    }

  final case class Entry(url: String, description: String)

  val usual = "https://github.com/jez-lang/index"

  def parse(text: String): Either[SourceError, Entry] =
    ProjectFile.parse(text).flatMap { fields =>
      try
        for field <- fields.fields if !Set("git", "description")(field.name) do fail(s"an entry of the index has no '${field.name}'. It can have 'git' and 'description'", field.span)
        def text(name: String) = fields.get(name).map {
          case text: Text => text
          case other      => fail("this needs a text", other.span)
        }
        val url = text("git").getOrElse(fail("an entry of the index needs an address, as in 'git = \"https://...\"'", fields.span.copy(end = fields.span.start)))
        for problem <- Project.problemWith(url.text) do fail(problem, url.span)
        Right(Entry(Project.address(url.text), text("description").fold("")(_.text)))
      catch case failure: ProjectFile.Failure => Left(failure.error)
    }
