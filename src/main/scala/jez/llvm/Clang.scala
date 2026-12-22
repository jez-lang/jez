package jez.llvm

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

/** Runs `clang`, which optimizes LLVM text and links it into an executable. */
final class Clang(command: String = "clang"):

  /** Returns clang's error output if it fails. */
  def link(llvmText: String, executable: Path): Either[String, Unit] =
    val source = Files.createTempFile("jez", ".ll")
    val log = Files.createTempFile("jez", ".log")
    try
      Files.writeString(source, llvmText)
      val process = ProcessBuilder(
        command,
        "-O2",
        "-Wno-override-module", // the text names no target, so clang uses the host's
        "-o",
        executable.toString,
        source.toString
      ).redirectErrorStream(true).redirectOutput(log.toFile).start()
      val status = process.waitFor()
      if status == 0 then Right(())
      else Left(s"$command failed with status $status:\n${String(Files.readAllBytes(log), UTF_8)}")
    catch case e: IOException => Left(s"could not run $command: ${e.getMessage}")
    finally
      Files.deleteIfExists(source)
      Files.deleteIfExists(log): Unit
