package jez

import java.nio.file.Files

import jez.llvm.Clang
import jez.lower.BuildMode

/** Compiles jez programs to native executables and compares what they print. */
trait ProgramChecks extends munit.FunSuite:

  protected final case class Outcome(status: Int, output: String, errors: String)

  /** Development builds also check that the program frees all its data, and
    * report on the standard error if it doesn't.
    */
  private def compiler(mode: BuildMode): Compiler =
    Compiler(Clang(options = if mode == BuildMode.Development then List("-DJEZ_CHECK_MEMORY") else Nil))

  protected def run(source: String, mode: BuildMode)(using munit.Location): Outcome =
    val folder = Files.createTempDirectory("jez-test")
    val executable = folder.resolve("program")
    val output = folder.resolve("output")
    val errors = folder.resolve("errors")
    try
      compiler(mode).compile("test.jez", source, mode, executable).left.foreach(problems => fail("\n" + problems))
      val process = ProcessBuilder(executable.toString).redirectOutput(output.toFile).redirectError(errors.toFile).start()
      val status = process.waitFor()
      Outcome(status, Files.readString(output), Files.readString(errors))
    finally
      for file <- List(executable, output, errors) do Files.deleteIfExists(file)
      Files.delete(folder)

  protected def lines(expected: Seq[String]): String = expected.map(_ + "\n").mkString

  /** Runs both kinds of build, which must print the same. */
  protected def testProgram(name: String, source: String)(expected: String*)(using munit.Location): Unit =
    test(name) {
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
    }
