package jez.llvm

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.attribute.FileTime
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.{DirectoryIteratorException, FileAlreadyExistsException, Files, Path}
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit.DAYS
import java.util.HexFormat

import scala.util.Using

/** Compiled C files, which most programs share. Each file in `folder` starts
  * with a checksum of the rest, so a damaged one counts as missing. Several
  * builds can use the folder at once. A folder that doesn't work only makes
  * builds slower. What nothing used for some `days` goes away. Looking for that
  * takes longer the more files there are, so it happens once a day at most.
  */
final class ObjectCache(folder: Path, days: Int = 30, now: () => Instant = () => Instant.now()):

  /** For whole programs. Each change makes another one, so they stay only for a short time. */
  lazy val ofPrograms: ObjectCache = ObjectCache(folder.resolve("programs"), days = 3, now)

  def get(key: String): Option[Array[Byte]] =
    try
      val file = fileOf(key)
      if !Files.exists(file) then None
      else
        val (checksum, content) = Files.readAllBytes(file).splitAt(ObjectCache.checksumSize)
        if !checksum.sameElements(ObjectCache.checksum(content)) then None
        else
          // `removeOld` goes by this time. Only the owner of a file can change it, but others can use the file.
          try Files.setLastModifiedTime(file, FileTime.from(now())): Unit
          catch case _: IOException => ()
          Some(content)
    catch case _: IOException => None

  def put(key: String, content: Array[Byte]): Unit =
    try
      Files.createDirectories(folder)
      // Others see the whole file or none.
      val written = Files.createTempFile(folder, "new", ".tmp")
      try
        Files.write(written, ObjectCache.checksum(content) ++ content)
        Files.move(written, fileOf(key), ATOMIC_MOVE)
      finally Files.deleteIfExists(written): Unit
      if isTimeToClean() then removeOld()
    catch case _: (IOException | DirectoryIteratorException) => ()

  private def fileOf(key: String): Path = folder.resolve(s"$key.o")

  /** Whether nobody has cleaned the folder for a day. An empty file remembers when that was, for all builds. */
  private def isTimeToClean(): Boolean =
    val marker = folder.resolve("cleaned")
    val time = now()
    val last = try Some(Files.getLastModifiedTime(marker).toInstant) catch case _: IOException => None
    // A time in the future comes from a clock that was wrong.
    val isTime = last.forall(last => last.isBefore(time.minus(1, DAYS)) || last.isAfter(time.plus(1, DAYS)))
    if isTime then
      // The time is there before the work begins, so that other builds don't do the same.
      if last.isEmpty then
        try Files.createFile(marker): Unit
        catch case _: FileAlreadyExistsException => ()
      Files.setLastModifiedTime(marker, FileTime.from(time)): Unit
    isTime

  /** Removes what nothing used for a long time, such as the files of older versions. */
  private def removeOld(): Unit =
    val limit = FileTime.from(now().minus(days, DAYS))
    def removeIfOld(file: Path): Unit =
      // Another build can remove it first.
      try if Files.getLastModifiedTime(file).compareTo(limit) < 0 then Files.deleteIfExists(file): Unit
      catch case _: IOException => ()
    Using.resource(Files.newDirectoryStream(folder)) { files =>
      files.forEach(file => if ObjectCache.ours.matcher(file.getFileName.toString).matches then removeIfOld(file))
    }

object ObjectCache:
  private val checksumSize = 32
  private val ours = "[0-9a-f]{64}\\.o|new[0-9]+\\.tmp".r.pattern

  private def checksum(content: Array[Byte]): Array[Byte] = MessageDigest.getInstance("SHA-256").digest(content)

  /** A name for the result of compiling these parts. The length of each one counts too, so that they can't run into each other. */
  def key(parts: Iterable[Array[Byte]]): String =
    val digest = MessageDigest.getInstance("SHA-256")
    for part <- parts do
      digest.update(s"${part.length}:".getBytes(UTF_8))
      digest.update(part)
    HexFormat.of.formatHex(digest.digest())

  /** The folder in `JEZ_CACHE`, or the usual one of the system. */
  lazy val folder: Option[Path] =
    def variable(name: String) = sys.env.get(name).filter(_.nonEmpty).map(Path.of(_)).filter(_.isAbsolute)
    val home = sys.props.get("user.home").map(Path.of(_)).filter(_.isAbsolute)
    val usual =
      if jez.Platform.isMac then home.map(_.resolve("Library/Caches"))
      else if jez.Platform.isWindows then variable("LOCALAPPDATA").orElse(home.map(_.resolve("AppData/Local")))
      else variable("XDG_CACHE_HOME").orElse(home.map(_.resolve(".cache")))
    variable("JEZ_CACHE").orElse(usual.map(_.resolve("jez")))

  lazy val default: Option[ObjectCache] = folder.map(ObjectCache(_))
