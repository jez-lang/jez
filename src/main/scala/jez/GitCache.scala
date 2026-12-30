package jez

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import jez.llvm.ObjectCache

/** Copies of the packages in Git repositories. It calls the `git` of the system, so the keys that are set up there work. */
final class GitCache(folder: Path, isOffline: Boolean):
  import GitCache.*

  /** The versions that a repository has a tag for, with the names of the tags. Offline, only those that are here. */
  def versions(url: String): Either[String, Map[Version, String]] =
    val tags =
      if isOffline then if Files.isDirectory(repository(url)) then git(url, "tag").map(_.linesIterator.toList) else Right(Nil)
      else
        git(url, "ls-remote", "--tags", "--refs", "--", url).left.map(why => s"could not read $url:\n$why")
          .map(_.linesIterator.map(_.split("refs/tags/", 2).last).toList)
    // Of `1.2.0` and `v1.2.0`, the second one counts, wherever Git lists it.
    tags.map(_.sortBy(_.startsWith("v")).flatMap(tag => Version.parse(tag.stripPrefix("v")).map(_ -> tag)).toMap)

  /** The commit of a tag, and a folder with its files. */
  def copy(url: String, tag: String): Either[String, (String, Path)] =
    for
      _ <- if isOffline then Right("") else fetch(url, s"refs/tags/$tag")
      commit <- git(url, "rev-parse", "--verify", "--end-of-options", s"refs/tags/$tag^{commit}").map(_.trim)
        .left.map(_ => s"there is no copy of $url with the tag '$tag' yet, and '--offline' doesn't get one")
      files <- checkedOut(url, commit)
    yield (commit, files)

  /** The files of a commit, if they are here already. */
  def existing(commit: String): Option[Path] = Some(copyOf(commit)).filter(Files.isDirectory(_))

  /** The text of a file on the main branch. `isNew` first gets what has changed. */
  def file(url: String, path: String, isNew: Boolean): Either[String, Option[String]] =
    val fetched = if isNew && !isOffline then fetch(url, "HEAD", "refs/heads/newest") else Right("")
    fetched.map { _ =>
      if !Files.isDirectory(repository(url)) then None else git(url, "show", "--end-of-options", s"refs/heads/newest:$path").toOption
    }

  private def fetch(url: String, from: String): Either[String, String] = fetch(url, from, from)

  private def fetch(url: String, from: String, to: String): Either[String, String] =
    git(url, "fetch", "--quiet", "--depth=1", "--no-tags", "--", url, s"+$from:$to").left.map(why => s"could not read $url:\n$why")

  private def copyOf(commit: String): Path = folder.resolve("packages").resolve(commit)

  private def checkedOut(url: String, commit: String): Either[String, Path] =
    val target = copyOf(commit)
    if Files.isDirectory(target) then Right(target)
    else
      Files.createDirectories(target.getParent)
      // Others see all files or none.
      val made = Files.createTempDirectory(target.getParent, "new")
      val index = Files.createTempFile(target.getParent, "new", ".index")
      Files.delete(index)
      try
        git(url, List("--work-tree", made.toString), Map("GIT_INDEX_FILE" -> index.toString), "checkout", "--quiet", "--force", commit, "--", ".").map { _ =>
          try Files.move(made, target, ATOMIC_MOVE): Unit
          catch case failure: IOException => if !Files.isDirectory(target) then throw failure
          target
        }
      finally
        Files.deleteIfExists(index)
        delete(made)

  private def repository(url: String): Path = folder.resolve("git").resolve(ObjectCache.key(List(url.getBytes(UTF_8))).take(32))

  private def git(url: String, command: String*): Either[String, String] = git(url, Nil, Map.empty, command*)

  /** Returns what Git writes, or its error messages. */
  private def git(url: String, options: List[String], variables: Map[String, String], command: String*): Either[String, String] =
    val here = repository(url)
    if command.head != "ls-remote" && !Files.isDirectory(here) then
      Files.createDirectories(here.getParent)
      call(List("init", "--quiet", "--bare", "--", here.toString), Map.empty).flatMap(_ => git(url, options, variables, command*))
    else
      val place = if command.head == "ls-remote" then Nil else List("--git-dir", here.toString)
      // A repository can't run anything here, or make links to other places.
      call(place ++ options ++ List("-c", "core.hooksPath=/dev/null", "-c", "core.symlinks=false", "-c", "core.autocrlf=false") ++ command, variables)

object GitCache:
  private def call(arguments: List[String], variables: Map[String, String]): Either[String, String] =
    val builder = ProcessBuilder(("git" :: arguments)*)
    // These are there if a hook of another repository calls jez.
    val environment = builder.environment
    environment.keySet.asScala.toList.filter(Set("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_PREFIX", "GIT_OBJECT_DIRECTORY")).foreach(environment.remove)
    environment.put("GIT_TERMINAL_PROMPT", "0")
    variables.foreach(environment.put(_, _))
    try
      val process = builder.start()
      process.getOutputStream.close()
      var errors = ""
      val reader = Thread(() => errors = String(process.getErrorStream.readAllBytes(), UTF_8))
      reader.start()
      val output = String(process.getInputStream.readAllBytes(), UTF_8)
      val status = process.waitFor()
      reader.join()
      if status == 0 then Right(output) else Left(errors.trim)
    catch case _: IOException => Left("this needs the program 'git', and it isn't there")

  private def delete(folder: Path): Unit =
    if Files.isDirectory(folder) then
      Using.resource(Files.walk(folder))(_.iterator.asScala.toList).reverse.foreach(Files.deleteIfExists(_))
