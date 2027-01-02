package jez

import java.nio.file.{Files, Path}

import scala.util.Try

import jez.lower.BuildMode

/** Runs programs with different numbers of threads. A program that never ends counts as wrong. */
trait WorkerChecks extends ProgramChecks:

  protected def inFolder[A](use: Path => A): A =
    val folder = Files.createTempDirectory("jez-futures")
    try use(folder)
    finally
      clear(folder)

  /** Deletes a folder with files. Windows only can when a program that has been killed is really gone. */
  protected def clear(folder: Path): Unit =
    def tryIt() =
      scala.util.Using.resource(Files.list(folder))(_.forEach(Files.delete(_)))
      Files.delete(folder)
    if !Platform.isWindows then tryIt()
    else if !(1 to 50).exists(_ => Try(tryIt()).isSuccess || { Thread.sleep(100); false }) then tryIt()

  /** Compiles a program, and runs it once for each number of workers. */
  protected def runWith(source: String, mode: BuildMode, workers: List[Int], options: List[String] = Nil, input: String = "", environments: List[Map[String, String]] = List(Map.empty), seconds: Int = 60): List[Outcome] =
    assume(!Platform.isWindows || !options.exists(_.startsWith("-fsanitize")), "MinGW has no sanitizers")
    inFolder { folder =>
      val executable = folder.resolve("program")
      Compiler(checkMemory = mode == BuildMode.Development, options = options, verifies = true)
        .compile("test.jez", source, mode, executable, NativePackages.all).left.foreach { problems =>
          fail("\n" + problems)
        }
      val inputFile = Files.writeString(folder.resolve("input"), input)
      for count <- workers; environment <- environments yield
        val (output, errors) = (folder.resolve("output"), folder.resolve("errors"))
        val builder = ProcessBuilder(executable.toString).directory(folder.toFile).redirectInput(inputFile.toFile).redirectOutput(output.toFile).redirectError(errors.toFile)
        builder.environment().put("JEZ_WORKERS", count.toString)
        environment.foreach(builder.environment().put(_, _))
        val status = statusOf(builder, List(output, errors), seconds, s"the program with $count workers")
        Outcome(status, Files.readString(output), Files.readString(errors))
    }
