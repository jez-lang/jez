package jez.llvm

import java.io.IOException
import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.{Files, Path}
import java.util.Comparator

import scala.collection.mutable
import scala.util.Using

/** Runs `clang`, which optimizes LLVM text and links it into an executable
  * together with the C files of jez. Their compiled form comes from `cache` if it's there.
  * If `wanted` is missing or too old, the first one of `others` that works takes its place.
  * Programs with at least `splitsFrom` characters of LLVM text can be compiled in parts.
  */
final class Clang(wanted: String = Clang.usual, cache: Option[ObjectCache] = ObjectCache.default, others: Option[List[String]] = None, splitsFrom: Int = Clang.largeProgram):

  /** The command, and what it says about its version and system. */
  private lazy val (command: String, version: Option[String]) =
    val first = Clang.versionOf(wanted)
    if first.exists(!Clang.isTooOld(_)) then (wanted, first)
    else
      others.getOrElse(if wanted == "clang" then Clang.numbered else Nil).iterator
        .flatMap(name => Clang.versionOf(name).filterNot(Clang.isTooOld).map(text => (name, Some(text))))
        .nextOption().getOrElse((wanted, first))

  /** Asks clang for its version, while the caller does something else. */
  def prepare(): Unit =
    val thread = Thread(() => version: Unit)
    thread.setDaemon(true)
    thread.start()

  /** Returns clang's error output if it fails. `options` are added to the call,
    * and can also name more files. `sources` are more C files by name. Those in
    * a folder are only for the others to include. `record` gets what LLVM says about the loops of the program.
    * With `splits`, a large program is compiled in parts, which takes much less time but makes it a bit slower.
    * With `debugs`, the program itself stays as it is written, and a debugger finds what `llvmText` says about it.
    */
  def link(llvmText: String, executable: Path, options: List[String] = Nil, sources: Map[String, Array[Byte]] = Map.empty, record: Option[String => Unit] = None, debugs: Boolean = false, splits: Boolean = false): Either[String, Unit] =
    if version.exists(Clang.isTooOld) then Left(s"jez needs clang ${Clang.oldest} or newer, but this is ${version.get.linesIterator.next()}. Install a newer one, such as clang-${Clang.oldest}")
    else if jez.Platform.isWindows && wanted == "clang" && !version.exists(_.contains("windows-gnu")) then Left(Clang.neededOnWindows(version))
    else build(llvmText, executable, options, sources, record, debugs, splits)

  /** Makes a small program of its own from one C file, or takes the one from an earlier time. Returns clang's error output if it fails. */
  def tool(name: String, source: Array[Byte], executable: Path): Either[String, Unit] =
    val options = List("-O2") ++ Option.when(jez.Platform.isWindows)("-static")
    val key = version.map(version => ObjectCache.key((circumstances(version, options) :+ name).map(_.getBytes(UTF_8)) :+ source))
    key.flatMap(key => cache.flatMap(_.get(key))) match
      case Some(found) =>
        Files.write(executable, found)
        executable.toFile.setExecutable(true): Unit
        Right(())
      case None =>
        val folder = Files.createTempDirectory("jez")
        try
          Files.write(folder.resolve(name), source)
          finish(start(folder, "log", options ++ List("-o", executable.toAbsolutePath.toString, name))).map { _ =>
            for key <- key; cache <- cache do cache.put(key, Files.readAllBytes(executable))
          }
        catch case e: IOException => Left(s"could not run $command: ${e.getMessage}")
        finally Using.resource(Files.walk(folder))(_.sorted(Comparator.reverseOrder).forEach(Files.delete(_)))

  private def build(llvmText: String, executable: Path, options: List[String], sources: Map[String, Array[Byte]], record: Option[String => Unit], debugs: Boolean, splits: Boolean): Either[String, Unit] =
    val folder = Files.createTempDirectory("jez")
    try
      val isSplit = splits && record.isEmpty && !debugs && llvmText.length >= splitsFrom
      if !isSplit then Files.writeString(folder.resolve("program.ll"), llvmText): Unit
      val shared = options ++ List(
        "-O2",
        "-ffp-contract=on", // what CORE-MATH recommends
        "-fno-math-errno", // so that a square root is only an instruction
        "-ffunction-sections", // each function on its own, so that the linker can leave it out
        "-fdata-sections"
      ) ++ Option.when(jez.Platform.isWindows)(s"-I${NativeCode.ofSystem}")
      val (included, parts) = sources.partition(_._1.contains("/"))
      compile(folder, shared.filter(_.startsWith("-")), parts + (Clang.runtimeName -> Clang.runtime), included).flatMap { objects =>
        val target = "-Wno-override-module" // the text names no target, so clang uses the host's
        def linking(program: List[String]) = List(target, "-o", executable.toAbsolutePath.toString) ++ program ++ List(Clang.onlyUsed) ++ objects ++ Clang.libraries ++ (if debugs then Clang.largeStack else Nil)
        val recording = if record.isEmpty then Nil else List("-fsave-optimization-record", s"-foptimization-record-file=${Clang.recordName}", "-foptimization-record-passes=loop-vectorize")
        // Most of the time for a large program goes into its own code, which is often the same as last time, such as in tests.
        val known = if record.isEmpty && llvmText.length >= Clang.largeProgram then version.flatMap(version => cache.map(_.ofPrograms -> keyOf(version, shared, llvmText))) else None
        val program: Either[String, List[String]] =
          if isSplit then compileParts(folder, shared.filter(_.startsWith("-")) :+ target, llvmText)
          else if debugs then finish(start(folder, "log", shared.filter(option => option.startsWith("-") && option != "-O2") ++ List(target, "-O0", "-c", "program.ll"))).map(_ => List("program.o")) else known.fold(Right(List("program.ll"))) { (cache, key) =>
          val file = folder.resolve("program.o")
          cache.get(key) match
            case Some(found) => Right(List(Files.write(file, found).getFileName.toString))
            case None =>
              finish(start(folder, "log", shared.filter(_.startsWith("-")) ++ List(target, "-c", "program.ll"))).map { _ =>
                cache.put(key, Files.readAllBytes(file))
                List(file.getFileName.toString)
              }
        }
        program.flatMap(program => finish(start(folder, "log", shared ++ recording ++ linking(program)))).flatMap { _ =>
          // On macOS, the information stays in the compiled files, which are gone soon.
          if debugs && jez.Platform.isMac then collect(folder, executable) else Right(())
        }.map { _ =>
          // On Windows, clang adds an ending to a name that has none.
          val named = executable.resolveSibling(s"${executable.getFileName}${jez.Platform.programEnd}")
          if jez.Platform.isWindows && !executable.getFileName.toString.contains('.') then Files.move(named, executable, REPLACE_EXISTING): Unit
          val file = folder.resolve(Clang.recordName)
          // Without any loop, there is no file.
          for use <- record if Files.exists(file) do use(Files.readString(file))
        }
      }
    catch case e: IOException => Left(s"could not run $command: ${e.getMessage}")
    finally
      // What is in a folder comes before the folder.
      Using.resource(Files.walk(folder))(_.sorted(Comparator.reverseOrder).forEach(Files.delete(_)))

  /** Puts what a debugger reads next to the program, where it looks for it. */
  private def collect(folder: Path, executable: Path): Either[String, Unit] =
    val output = folder.resolve("log")
    val process = ProcessBuilder("dsymutil", executable.toAbsolutePath.toString, "-o", s"${executable.toAbsolutePath}.dSYM").redirectErrorStream(true).redirectOutput(output.toFile).start()
    if process.waitFor() == 0 then Right(()) else Left(s"dsymutil failed:\n${Files.readString(output)}")

  /** Puts the compiled form of all `parts` into `folder`, and returns the names of the files. */
  private def compile(folder: Path, options: List[String], parts: Map[String, Array[Byte]], included: Map[String, Array[Byte]]): Either[String, List[String]] =
    val names = Clang.runtimeName :: (parts - Clang.runtimeName).keys.toList.sorted
    def objectOf(name: String) = name.stripSuffix(".c") + ".o"
    val keys = version.filter(_ => cache.nonEmpty).fold(Map.empty)(version => names.map(name => name -> keyOf(name, version, options, parts, included)).toMap)
    val missing = names.filter { name =>
      val found = keys.get(name).flatMap(key => cache.flatMap(_.get(key)))
      found.foreach(Files.write(folder.resolve(objectOf(name)), _))
      found.isEmpty
    }
    if missing.nonEmpty then
      for (name, bytes) <- included ++ missing.map(name => name -> parts(name)) do
        Files.createDirectories(folder.resolve(name).getParent)
        Files.write(folder.resolve(name), bytes)
    compileAll(folder, options, missing).map { _ =>
      for name <- missing; key <- keys.get(name); cache <- cache do cache.put(key, Files.readAllBytes(folder.resolve(objectOf(name))))
      names.map(objectOf)
    }

  /** Compiles files at the same time. One call does it one after another, so there is a call for each processor core. */
  private def compileAll(folder: Path, options: List[String], files: List[String]): Either[String, Unit] =
    val cores = Runtime.getRuntime.availableProcessors
    val calls = files.zipWithIndex.groupMap(_._2 % cores)(_._1).toList.map((index, files) => start(folder, s"log$index", options ++ ("-c" :: files)))
    calls.map(finish).collectFirst { case Left(problem) => problem }.toLeft(())

  /** Compiles a large program in parts, except for those that are the same as in an earlier one. Returns the names of the files. */
  private def compileParts(folder: Path, options: List[String], llvmText: String): Either[String, List[String]] =
    val known = version.flatMap(version => cache.map(cache => (cache.ofPrograms, (text: String) => keyOf(version, options, text))))
    // Finding the key takes as long as the rest, so each thread does it for its part too.
    val parts = Parts.split(llvmText, Parts.countFor(llvmText.length))(text => (text, known.map(_._2(text)))).zipWithIndex.map { case ((text, key), index) => (s"part$index", text, key) }
    val missing = parts.flatMap { (name, text, key) =>
      val found = for (cache, _) <- known; key <- key; bytes <- cache.get(key) yield bytes
      found.foreach(Files.write(folder.resolve(s"$name.o"), _))
      Option.when(found.isEmpty) {
        Files.writeString(folder.resolve(s"$name.ll"), text)
        (name, key)
      }
    }
    compileAll(folder, options, missing.map((name, _) => s"$name.ll")).map { _ =>
      for (cache, _) <- known; (name, key) <- missing; key <- key do cache.put(key, Files.readAllBytes(folder.resolve(s"$name.o")))
      parts.map((name, _, _) => s"$name.o")
    }

  /** Everything that the compiled form of a part depends on. */
  private def keyOf(name: String, version: String, options: List[String], parts: Map[String, Array[Byte]], included: Map[String, Array[Byte]]): String =
    val used = if name == Clang.runtimeName then Nil else Clang.usedBy(parts(name), included) // the runtime includes only files of the system
    // The runtime is large and always the same, so a compiler that stays in the background reads it only once for this.
    val content = if name == Clang.runtimeName then Clang.runtimeKey else parts(name)
    ObjectCache.key((circumstances(version, options) :+ name).map(_.getBytes(UTF_8)) ++ (content :: used.flatMap((name, bytes) => List(name.getBytes(UTF_8), bytes))))

  /** The same for the program's own code. */
  private def keyOf(version: String, options: List[String], llvmText: String): String =
    ObjectCache.key((circumstances(version, options) ++ List("program.ll", llvmText)).map(_.getBytes(UTF_8)))

  private def circumstances(version: String, options: List[String]): List[String] =
    List(version, sys.props("os.version"), options.length.toString) ++ options ++ Clang.variables.map(name => sys.env.getOrElse(name, ""))

  private def start(folder: Path, log: String, arguments: List[String]): (Process, Path) =
    val output = folder.resolve(log)
    val process = ProcessBuilder((command :: arguments)*).directory(folder.toFile).redirectErrorStream(true).redirectOutput(output.toFile).start()
    (process, output)

  private def finish(call: (Process, Path)): Either[String, Unit] =
    val (process, output) = call
    val status = process.waitFor()
    if status == 0 then Right(()) else Left(s"$command failed with status $status:\n${String(Files.readAllBytes(output), UTF_8)}")

object Clang:
  /** Functions that call themselves at their end need no more stack in other builds, but in those for a debugger they do.
    * On Linux, the shell decides about the size.
    */
  private val largeStack: List[String] =
    if jez.Platform.isMac then List("-Wl,-stack_size,0x20000000")
    else if jez.Platform.isWindows then List("-Wl,--stack,536870912")
    else Nil

  /** The clang that came with jez, or else the one on the path. */
  private lazy val usual: String =
    val beside =
      for
        source <- Option(getClass.getProtectionDomain.getCodeSource)
        library <- Option(Path.of(source.getLocation.toURI).getParent)
        home <- Option(library.getParent)
      yield home.resolve("clang").resolve("bin").resolve(s"clang${jez.Platform.programEnd}")
    beside.filter(Files.isRegularFile(_)).fold("clang")(_.toString)

  private val runtimeName = "runtime.c"

  /** From this many characters of LLVM text on, it is worth to keep the compiled form of a program. */
  private val largeProgram = 300000
  private val recordName = "loops.yaml"

  /** The first version that has `_Float16` on x86-64, and that reads pointers without a type, as in `load i32, ptr %data`. */
  private val oldest = 15

  /** Only clang with MinGW-w64 has the files that a program on Windows needs. The one of Visual Studio works in another way. */
  private def neededOnWindows(version: Option[String]): String =
    val found = version.fold("there is no 'clang' on the PATH")(text => s"this is ${text.linesIterator.next()} for another kind of programs")
    s"jez needs clang with MinGW-w64, but $found. Unpack llvm-mingw-...-ucrt-x86_64.zip from https://github.com/mstorsjo/llvm-mingw/releases, and put its folder 'bin' on the PATH, before others"

  /** The names that Linux gives to versions next to the usual one, newest first. */
  private lazy val numbered: List[String] = (40 to oldest by -1).map(number => s"clang-$number").toList

  private def versionOf(command: String): Option[String] =
    try
      val process = ProcessBuilder(command, "--version").redirectErrorStream(true).start()
      val text = String(process.getInputStream.readAllBytes(), UTF_8)
      Option.when(process.waitFor() == 0 && text.nonEmpty)(text)
    catch case _: IOException => None

  /** Apple counts in another way, so its versions are taken as they are. */
  private def isTooOld(version: String): Boolean =
    !version.startsWith("Apple") && "clang version (\\d{1,4})".r.unanchored.findFirstMatchIn(version).exists(_.group(1).toInt < oldest)

  /** Variables that change what clang does. */
  private val variables = List("SDKROOT", "DEVELOPER_DIR", "MACOSX_DEPLOYMENT_TARGET", "CPATH", "C_INCLUDE_PATH", "CCC_OVERRIDE_OPTIONS")

  /** The part of every program that is written in C, as one file. The headers are the ones that native packages include. */
  private lazy val runtime: Array[Byte] =
    val headers = List("jez.h", "jez-json.h", "jez-sql.h", "jez-c.h").map(name => String(read(s"native/$name"), UTF_8).replaceAll("#include \"jez[a-z-]*\\.h\"\n", "").getBytes(UTF_8))
    val ofSystem = if jez.Platform.isWindows then List("windows.c") else Nil
    (headers ++ (ofSystem ++ List("characters.c", "rapidhash.c", "decimals.c", "runtime.c", "exact.c", "tests.c", "futures.c", "io.c", "bytes.c", "json.c", "json/tools.c", "deflate.c", "yaml/parser.c", "yaml/convert.c", "yaml/write.c", "yaml/yaml.c", "hocon/parser.c", "hocon/resolver.c", "hocon/write.c", "hocon/hocon.c", "input.c", "terminal.c", "csv.c", "foreign.c", "math.c", "random.c", "time/clock.c", "tls.c", "net.c", "process/child.c", if jez.Platform.isWindows then "process/windows.c" else "process/unix.c", "process.c", "keep.c", "http/messages.c", "http/two.c", "http/sockets.c", "sql/rows.c", "sql/others.c")).map(read)).toArray.flatten

  private lazy val runtimeKey: Array[Byte] = ObjectCache.key(List(runtime)).getBytes(UTF_8)

  /** C's math library, and on older systems with Linux also how a program loads others while it runs. */
  private val libraries: List[String] =
    if jez.Platform.isMac then List("-lm")
    // Programs for Windows have all of them inside, so that they run without the files of clang.
    else if jez.Platform.isWindows then List("-static", "-lm", "-lpthread", "-lbcrypt", "-lshell32", "-lwinmm", "-lws2_32", "-lcrypt32", "-lntdll", "-Wl,--stack,8388608", "-Wl,--strip-debug") // as much stack as on the other systems, and nothing about the code of MinGW
    else List("-lm", "-ldl")

  /** Tells the linker to leave out the functions in C that a program doesn't use. */
  private val onlyUsed: String = if jez.Platform.isMac then "-Wl,-dead_strip" else "-Wl,--gc-sections"

  /** The files that a part can include: all in the folders that it names, and in those that these name. So a change of
    * one native package compiles nothing of the others again. A file that leaves its folder can reach any other.
    */
  private[jez] def usedBy(part: Array[Byte], included: Map[String, Array[Byte]]): List[(String, Array[Byte])] =
    val folders = included.toList.groupBy(_._1.takeWhile(_ != '/'))
    val found = mutable.LinkedHashSet.empty[String]
    val waiting = mutable.Queue(part)
    var isOpen = false
    while waiting.nonEmpty do
      for line <- String(waiting.dequeue(), ISO_8859_1).linesIterator if line.contains('"'); one <- includes.findFirstMatchIn(line) do
        val path = one.group(1)
        if path.contains("..") then isOpen = true
        val folder = path.takeWhile(_ != '/')
        if folders.contains(folder) && found.add(folder) then waiting ++= folders(folder).map(_._2)
    (if isOpen then included.toList else found.toList.flatMap(folders)).sortBy(_._1)

  /** An `#include` can also name a macro, so the text of one counts too. */
  private val includes = """^\s*#\s*(?:include|include_next|define\s+\w+)\s*"([^"]*)"""".r

  private[llvm] def read(name: String): Array[Byte] = Using.resource(getClass.getResourceAsStream(s"/jez/$name"))(_.readAllBytes())
