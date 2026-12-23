package jez.llvm

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.util.Using

/** Runs `clang`, which optimizes LLVM text and links it into an executable
  * together with the C files of jez.
  */
final class Clang(command: String = "clang"):

  /** Returns clang's error output if it fails. `options` are added to the call. */
  def link(llvmText: String, executable: Path, options: List[String] = Nil): Either[String, Unit] =
    val source = Files.createTempFile("jez", ".ll")
    val runtime = Files.createTempFile("jez", ".c")
    val log = Files.createTempFile("jez", ".log")
    try
      Files.writeString(source, llvmText)
      Files.write(runtime, Clang.runtime)
      val arguments = List(
        "-O2",
        "-Wno-override-module", // the text names no target, so clang uses the host's
        "-o",
        executable.toString,
        source.toString,
        runtime.toString,
        "-lm" // the remainder of decimal numbers is a function in C's math library
      )
      val process = ProcessBuilder((command :: options ::: arguments)*).redirectErrorStream(true).redirectOutput(log.toFile).start()
      val status = process.waitFor()
      if status == 0 then Right(())
      else Left(s"$command failed with status $status:\n${String(Files.readAllBytes(log), UTF_8)}")
    catch case e: IOException => Left(s"could not run $command: ${e.getMessage}")
    finally
      Files.deleteIfExists(source)
      Files.deleteIfExists(runtime)
      Files.deleteIfExists(log): Unit

object Clang:
  /** The part of every program that is written in C, as one file. */
  private lazy val runtime: Array[Byte] =
    List("characters.c", "rapidhash.c", "runtime.c", "io.c", "csv.c").map(name => Using.resource(getClass.getResourceAsStream(s"/jez/$name"))(_.readAllBytes())).reduce(_ ++ _)
