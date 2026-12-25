package jez.llvm

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.Comparator

import scala.util.Using

/** Runs `clang`, which optimizes LLVM text and links it into an executable
  * together with the C files of jez.
  */
final class Clang(command: String = "clang"):

  /** Returns clang's error output if it fails. `options` are added to the call.
    * `sources` are more C files by name. Those in a folder are only for the others to include.
    */
  def link(llvmText: String, executable: Path, options: List[String] = Nil, sources: Map[String, Array[Byte]] = Map.empty): Either[String, Unit] =
    val folder = Files.createTempDirectory("jez")
    try
      Files.writeString(folder.resolve("program.ll"), llvmText)
      Files.write(folder.resolve("runtime.c"), Clang.runtime)
      for (name, bytes) <- sources do
        Files.createDirectories(folder.resolve(name).getParent)
        Files.write(folder.resolve(name), bytes)
      val shared = options ++ List(
        "-O2",
        "-ffp-contract=on", // what CORE-MATH recommends
        "-fno-math-errno", // so that a square root is only an instruction
        "-ffunction-sections", // each function on its own, so that the linker can leave it out
        "-fdata-sections"
      )
      val parts = sources.keys.filter(!_.contains("/")).toList.sorted
      // One call compiles its files one after another, so there is a call for each processor core.
      val cores = Runtime.getRuntime.availableProcessors
      val calls = parts.zipWithIndex.groupMap(_._2 % cores)(_._1).toList.map((index, files) => start(folder, s"log$index", shared ++ ("-c" :: files)))
      val failed = calls.map(finish).collectFirst { case Left(problem) => problem }
      failed.toLeft(()).flatMap { _ =>
        val linking = List(
          "-Wno-override-module", // the text names no target, so clang uses the host's
          "-o",
          executable.toAbsolutePath.toString,
          "program.ll",
          "runtime.c",
          Clang.onlyUsed
        ) ++ parts.map(_.stripSuffix(".c") + ".o") :+ "-lm" // C's math library
        finish(start(folder, "log", shared ++ linking))
      }
    catch case e: IOException => Left(s"could not run $command: ${e.getMessage}")
    finally
      // What is in a folder comes before the folder.
      Using.resource(Files.walk(folder))(_.sorted(Comparator.reverseOrder).forEach(Files.delete(_)))

  private def start(folder: Path, log: String, arguments: List[String]): (Process, Path) =
    val output = folder.resolve(log)
    val process = ProcessBuilder((command :: arguments)*).directory(folder.toFile).redirectErrorStream(true).redirectOutput(output.toFile).start()
    (process, output)

  private def finish(call: (Process, Path)): Either[String, Unit] =
    val (process, output) = call
    val status = process.waitFor()
    if status == 0 then Right(()) else Left(s"$command failed with status $status:\n${String(Files.readAllBytes(output), UTF_8)}")

object Clang:
  /** The part of every program that is written in C, as one file. */
  private lazy val runtime: Array[Byte] =
    List("characters.c", "rapidhash.c", "decimals.c", "runtime.c", "exact.c", "futures.c", "io.c", "bytes.c", "json.c", "json/tools.c", "deflate.c", "avro/codecs.c", "avro/schema.c", "avro/read.c", "avro/write.c", "avro/avro.c", "yaml/parser.c", "yaml/convert.c", "yaml/write.c", "yaml/yaml.c", "hocon/parser.c", "hocon/resolver.c", "hocon/write.c", "hocon/hocon.c", "input.c", "csv.c", "math.c", "random.c", "time/clock.c").map(read).reduce(_ ++ _)

  /** Tells the linker to leave out the functions in C that a program doesn't use. */
  private val onlyUsed: String = if sys.props("os.name").startsWith("Mac") then "-Wl,-dead_strip" else "-Wl,--gc-sections"

  private[llvm] def read(name: String): Array[Byte] = Using.resource(getClass.getResourceAsStream(s"/jez/$name"))(_.readAllBytes())
