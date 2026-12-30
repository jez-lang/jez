package jez

import java.nio.file.{Files, Path}

import jez.ProjectFile.Fields

/** Changes the dependencies in `project.jp`, and leaves the rest of the file as it is. */
object ProjectEditor:

  /** Finds out what a new entry has to say. Returns its name and its value. */
  def entry(what: String, project: Project, cache: GitCache, index: String): Either[String, (String, String)] =
    // An address isn't a path on Windows.
    lazy val folder = Path.of(what).toAbsolutePath.normalize
    if Project.problemWith(what).isEmpty then
      // The '@' in 'git@github.com' isn't before a version.
      val (url, wanted) = what.lastIndexOf('@') match
        case at if at > what.lastIndexOf('/') && at > 0 => (what.take(at), Some(what.drop(at + 1)))
        case _                                          => (what, None)
      for
        version <- versionOf(url, wanted, cache)
        versions <- cache.versions(Project.address(url))
        (_, files) <- cache.copy(Project.address(url), versions(version._1))
        other <- if Files.isRegularFile(files.resolve(Project.fileName)) then Project.read(files) else Left(s"$url isn't a package of jez, because it has no ${Project.fileName}")
      yield (other.name, s"{ git = \"${Project.address(url)}\", version = \"${version._2}\" }")
    else if Files.isRegularFile(folder.resolve(Project.fileName)) then
      val written = if Path.of(what).isAbsolute then folder else project.folder.toAbsolutePath.normalize.relativize(folder)
      if folder == project.folder.toAbsolutePath.normalize then Left("a project can't depend on itself") else Project.read(folder).map(other => (other.name, s"{ folder = \"${Platform.written(written)}\" }"))
    else
      val (name, wanted) = what.split("@", 2) match
        case Array(name, version) => (name, Some(version))
        case _                    => (what, None)
      if !Project.isName(name) then Left(s"'$what' is neither a folder with a ${Project.fileName}, nor an address, nor a name in the index")
      else
        for
          found <- PackageIndex(cache, Project.address(index)).find(name)
          version <- versionOf(found.url, wanted, cache)
        yield (name, s"\"${version._2}\"")

  /** The version to use, and how to write what fits. */
  private def versionOf(url: String, wanted: Option[String], cache: GitCache): Either[String, (Version, String)] =
    cache.versions(Project.address(url)).flatMap { versions =>
      wanted match
        case Some(text) =>
          for
            requirement <- Requirement.parse(text).toRight(s"'$text' isn't a version. '2.1' means at least 2.1 and below 3, and '=2.1.3' only that one")
            newest <- versions.keys.filter(requirement.fits).maxOption.toRight(s"$url has no version that fits '$text'")
          yield (newest, text)
        case None =>
          versions.keys.filter(_.before.isEmpty).maxOption.toRight(s"$url has no versions. They are tags such as 'v1.2.0'")
            .map(newest => (newest, s"${newest.major}.${newest.minor}"))
    }

  /** Returns the new text of the file. */
  def add(project: Project, name: String, value: String): Either[String, String] =
    val text = project.text
    val entry = if value.startsWith("{") then s"$name $value" else s"$name = $value"
    if project.dependencies.exists(_.name == name) then remove(project, name).flatMap(shorter => Project.parse(project.folder, shorter).left.map(_.message)).flatMap(add(_, name, value))
    else
      val all = ProjectFile.parse(text).toOption.flatMap(_.get("dependencies")).collect { case fields: Fields => fields }
      val end = all.fold(-1)(_.span.end - 1)
      if end < 0 || end >= text.length || text.charAt(end) != '}' || text.charAt(all.get.span.start) != '{' then
        val before = if text.isEmpty || text.endsWith("\n") then text else text + "\n"
        // Fields such as `dependencies.money` have no braces.
        Right(if all.isDefined then s"${before}dependencies.$entry\n" else s"$before\ndependencies {\n  $entry\n}\n")
      else
        val inside = text.substring(all.get.span.start + 1, end)
        if inside.contains("\n") then
          val margin = all.get.fields.headOption.map(field => text.substring(text.lastIndexOf('\n', field.span.start) + 1, field.span.start)).filter(_.forall(_.isWhitespace)).getOrElse("  ")
          val lineStart = text.lastIndexOf('\n', end) + 1
          // The brace is on a line of its own, or behind the last entry.
          if text.substring(lineStart, end).forall(_.isWhitespace) then Right(s"${text.take(lineStart)}$margin$entry\n${text.drop(lineStart)}")
          else Right(s"${text.take(end).stripTrailing}\n$margin$entry\n${text.drop(end)}")
        else
          val old = inside.trim
          Right(s"${text.take(all.get.span.start)}{\n${if old.isEmpty then "" else s"  $old\n"}  $entry\n${text.drop(end)}")

  def remove(project: Project, name: String): Either[String, String] =
    val text = project.text
    val field = ProjectFile.parse(text).toOption.flatMap(_.get("dependencies")).collect { case fields: Fields => fields }.flatMap(_.fields.find(_.name == name))
    field match
      case None => Left(s"the project '${project.name}' has no dependency '$name'")
      case Some(field) =>
        val start = field.span.start
        val end = field.value.span.end
        val lineStart = text.lastIndexOf('\n', start - 1) + 1
        val lineEnd = text.indexOf('\n', end) match
          case -1 => text.length
          case at => at + 1
        val after = text.substring(end, lineEnd).trim
        val isAlone = text.substring(lineStart, start).forall(_.isWhitespace) && (after.isEmpty || after == "," || after.startsWith("#") || after.startsWith("//"))
        if isAlone then Right(text.take(lineStart) + text.drop(lineEnd))
        else
          // The comma behind it goes too, or else the one before it.
          val rest = text.drop(end)
          val next = rest.stripLeading
          if next.startsWith(",") then Right(text.take(start) + next.drop(1).stripLeading)
          else Right(text.take(start).stripTrailing.stripSuffix(",") + rest)
