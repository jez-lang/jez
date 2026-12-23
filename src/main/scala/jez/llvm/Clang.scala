package jez.llvm

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.util.Using

/** Runs `clang`, which optimizes LLVM text and links it into an executable
  * together with the C files of jez.
  */
final class Clang(command: String = "clang"):

  /** Returns clang's error output if it fails. `options` are added to the call.
    * `exact` names the functions of CORE-MATH that the program uses.
    */
  def link(llvmText: String, executable: Path, options: List[String] = Nil, exact: List[String] = Nil): Either[String, Unit] =
    val source = Files.createTempFile("jez", ".ll")
    val runtime = Files.createTempFile("jez", ".c")
    val log = Files.createTempFile("jez", ".log")
    val folder = Files.createTempDirectory("jez")
    val parts = exact.map(name => s"$name.c")
    try
      Files.writeString(source, llvmText)
      Files.write(runtime, Clang.runtime)
      for name <- parts ++ exact.flatMap(Clang.headers.get) do Files.write(folder.resolve(name), Clang.read(s"core-math/$name"))
      val arguments = List(
        "-O2",
        "-ffp-contract=on", // what CORE-MATH recommends
        "-Wno-override-module", // the text names no target, so clang uses the host's
        "-o",
        executable.toString,
        source.toString,
        runtime.toString
      ) ++ parts.map(folder.resolve(_).toString) :+ "-lm" // C's math library
      val process = ProcessBuilder((command :: options ::: arguments)*).redirectErrorStream(true).redirectOutput(log.toFile).start()
      val status = process.waitFor()
      if status == 0 then Right(())
      else Left(s"$command failed with status $status:\n${String(Files.readAllBytes(log), UTF_8)}")
    catch case e: IOException => Left(s"could not run $command: ${e.getMessage}")
    finally
      Files.deleteIfExists(source)
      Files.deleteIfExists(runtime)
      Using.resource(Files.list(folder))(_.forEach(Files.delete(_)))
      Files.delete(folder)
      Files.deleteIfExists(log): Unit

object Clang:
  /** The part of every program that is written in C, as one file. */
  private lazy val runtime: Array[Byte] =
    List("characters.c", "rapidhash.c", "runtime.c", "io.c", "csv.c", "math.c").map(read).reduce(_ ++ _)

  /** What the files of CORE-MATH include, by function. */
  private val headers = Map("atan2" -> "tint.h")

  private def read(name: String): Array[Byte] = Using.resource(getClass.getResourceAsStream(s"/jez/$name"))(_.readAllBytes())
