package jez

import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

import scala.concurrent.duration.*
import scala.util.Try

import jez.core.Pass
import jez.lower.BuildMode

/** Compiles jez programs to native executables and compares what they print. */
trait ProgramChecks extends munit.FunSuite:

  /** Some tests compile dozens of programs, which takes slow computers longer than the usual 30 seconds. */
  override val munitTimeout: Duration = 5.minutes

  protected final case class Outcome(status: Int, output: String, errors: String)

  /** Development builds also check that the program frees all its data, and
    * report on the standard error if it doesn't.
    */
  private def compiler(mode: BuildMode, options: List[String], without: Set[Pass], debugs: Boolean): Compiler =
    Compiler(checkMemory = mode == BuildMode.Development, options = options, without = without, verifies = true, debugs = debugs)

  protected def run(source: String, mode: BuildMode, packages: Packages = NativePackages.all, options: List[String] = Nil, environment: Map[String, String] = Map.empty, arguments: List[String] = Nil, input: Array[Byte] = Array.empty, without: Set[Pass] = Pass.leftOut, debugs: Boolean = ProgramChecks.debugs, name: String = "test.jez")(
      using munit.Location
  ): Outcome =
    val folder = Files.createTempDirectory("jez-test")
    val executable = folder.resolve("program")
    val output = folder.resolve("output")
    val errors = folder.resolve("errors")
    val inputFile = Files.write(folder.resolve("input"), input)
    try
      compiler(mode, options, without, debugs).compile(name, source, mode, executable, packages).left.foreach(problems => fail("\n" + problems))
      val builder = ProcessBuilder((executable.toString :: arguments)*).directory(folder.toFile).redirectInput(inputFile.toFile).redirectOutput(output.toFile).redirectError(errors.toFile)
      environment.foreach(builder.environment.put(_, _))
      val status = statusOf(builder, List(output, errors))
      Outcome(status, Files.readString(output), Files.readString(errors))
    finally
      // The program can have written files too.
      scala.util.Using.resource(Files.walk(folder))(_.sorted(java.util.Comparator.reverseOrder).forEach(Files.delete(_)))

  /** Waits for a program and returns its status. One that doesn't end counts as wrong, and ends with all that it has started. */
  protected def statusOf(builder: ProcessBuilder, outputs: List[Path] = Nil, seconds: Int = 200, name: String = "the program")(using munit.Location): Int =
    val process = builder.start()
    if !process.waitFor(seconds, TimeUnit.SECONDS) then
      val state = stateOf(process)
      val started = process.descendants.toList
      process.destroyForcibly().waitFor()
      started.forEach(one => one.destroyForcibly(): Unit)
      fail(s"$name doesn't end after $seconds seconds. $state\n" + outputs.map(file => s"The end of '${file.getFileName}':\n${endOf(file)}").mkString("\n"))
    process.exitValue()

  private def endOf(file: Path): String = String(Files.readAllBytes(file).takeRight(2000), java.nio.charset.StandardCharsets.UTF_8)

  /** What a program does that should have ended: whether the computer is busy, and where its threads are. */
  protected def stateOf(process: Process): String =
    val computer = java.lang.management.ManagementFactory.getOperatingSystemMXBean
    val pid = process.pid.toString
    val used = process.toHandle.info.totalCpuDuration.map(_.toString).orElse("?")
    // Both can be missing, and `gdb` may not be allowed to look.
    val command = if sys.props("os.name").startsWith("Mac") then List("sample", pid, "1", "-mayDie") else List("gdb", "-p", pid, "-batch", "-ex", "thread apply all bt 30")
    val stacks = Try {
      val file = Files.createTempFile("jez-stacks", ".txt")
      try
        val reader = ProcessBuilder(command*).redirectErrorStream(true).redirectOutput(file.toFile).start()
        if !reader.waitFor(20, TimeUnit.SECONDS) then reader.destroyForcibly().waitFor(): Unit
        String(Files.readAllBytes(file).take(20000), java.nio.charset.StandardCharsets.UTF_8)
      finally Files.delete(file)
    }.getOrElse(s"'${command.head}' is missing")
    s"It has used $used of the processor. Load: ${computer.getSystemLoadAverage} for ${computer.getAvailableProcessors} processors.\n$stacks"

  protected def lines(expected: Seq[String]): String = expected.map(_ + "\n").mkString

  /** Compares the first line of every error. */
  protected def testMistakes(name: String, source: String)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") {
      val executable = Files.createTempFile("jez-test", "")
      val errors =
        try Compiler().compile("test.jez", source, BuildMode.Development, executable, NativePackages.all).left.getOrElse("")
        finally Files.deleteIfExists(executable): Unit
      assertEquals(errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
    }

  /** Runs both kinds of build, which must print the same. If `expected` has an `@#`, the hashes of objects become that. */
  protected def testProgram(name: String, source: String)(expected: String*)(using munit.Location): Unit =
    test(name) {
      val hasHashes = expected.exists(_.contains("@#"))
      for mode <- BuildMode.values do
        val outcome = run(source, mode)
        assertEquals(if hasHashes then outcome.copy(output = ProgramChecks.withoutHashes(outcome.output)) else outcome, Outcome(0, lines(expected), ""), mode)
    }

private object ProgramChecks:
  /** An object without a text of its own shows as its type and a hash, which differs each time. */
  def withoutHashes(text: String): String = text.replaceAll("(?<=\\w)@[0-9a-f]{8}\\b", "@#")

  /** With `JEZ_TEST_DEBUG=on`, all suites test builds for debuggers. */
  val debugs: Boolean = sys.env.get("JEZ_TEST_DEBUG").contains("on")
