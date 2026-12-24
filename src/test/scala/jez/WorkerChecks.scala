package jez

import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

import jez.lower.BuildMode

/** Runs programs with different numbers of threads. A program that never ends counts as wrong. */
trait WorkerChecks extends ProgramChecks:

  protected def inFolder[A](use: Path => A): A =
    val folder = Files.createTempDirectory("jez-futures")
    try use(folder)
    finally
      Files.list(folder).forEach(Files.delete(_))
      Files.delete(folder)

  /** Compiles a program, and runs it once for each number of workers. */
  protected def runWith(source: String, mode: BuildMode, workers: List[Int], options: List[String] = Nil, input: String = "", environments: List[Map[String, String]] = List(Map.empty)): List[Outcome] =
    inFolder { folder =>
      val executable = folder.resolve("program")
      Compiler(checkMemory = mode == BuildMode.Development, options = options)
        .compile("test.jez", source, mode, executable, Packages.none).left.foreach(problems => fail("\n" + problems))
      val inputFile = Files.writeString(folder.resolve("input"), input)
      for count <- workers; environment <- environments yield
        val (output, errors) = (folder.resolve("output"), folder.resolve("errors"))
        val builder = ProcessBuilder(executable.toString).directory(folder.toFile).redirectInput(inputFile.toFile).redirectOutput(output.toFile).redirectError(errors.toFile)
        builder.environment().put("JEZ_WORKERS", count.toString)
        environment.foreach(builder.environment().put(_, _))
        val process = builder.start()
        if !process.waitFor(60, TimeUnit.SECONDS) then
          process.destroyForcibly().waitFor()
          fail(s"the program doesn't end with $count workers")
        Outcome(process.exitValue(), Files.readString(output), Files.readString(errors))
    }
