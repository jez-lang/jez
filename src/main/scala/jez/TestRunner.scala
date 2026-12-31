package jez

import java.nio.{ByteBuffer, ByteOrder}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.concurrent.{Executors, TimeUnit}

import jez.Shrinking.Choice
import jez.typed.Test

/** Runs each test in a process of its own, so that one that stops the program doesn't end the others. */
object TestRunner:
  private val secondsForOne = 60L

  /** `isSequential` is for tests that need the same file or port. The others are for tests with random inputs or
    * orders of tasks: how often each one runs, and the first seed, if it isn't random too.
    */
  final case class Settings(isSequential: Boolean = false, runs: Int = 100, seed: Option[Long] = None)

  /** `output` is what the test printed, with its failed checks. `runs` is empty for a test that runs once. */
  final case class Outcome(test: Test, isPassed: Boolean, output: String, runs: Option[Long] = None)

  /** Calls `finished` for each test, in the order of the list and as soon as possible. */
  def run(executable: Path, tests: List[(Test, Int)], folder: Path, settings: Settings)(finished: Outcome => Unit): Unit =
    val threads = if settings.isSequential then 1 else Runtime.getRuntime.availableProcessors.min(tests.length).max(1)
    val pool = Executors.newFixedThreadPool(threads)
    try
      val waiting = tests.map((test, index) => pool.submit { () =>
        val process = TestProcess(executable, index, folder)
        if test.isRepeated then repeated(test, process, settings)
        else
          val end = process.run(Nil)
          Outcome(test, end.isPassed, end.output)
      })
      waiting.foreach(one => finished(one.get))
    finally pool.shutdownNow(): Unit

  /** `status` is empty if the test took too long. */
  private final case class End(status: Option[Int], printed: String):
    def isPassed: Boolean = status.contains(0)

    /** What it printed, and why it ended if that doesn't say it. */
    def output: String =
      val why = status match
        case None                  => s"the test took longer than $secondsForOne seconds\n"
        case Some(code) if code > 1 => s"the test stopped with the exit status $code\n"
        case _                     => ""
      if printed.isEmpty || printed.endsWith("\n") then printed + why else s"$printed\n$why"

    /** The first place in the program that a message names. Another one means another mistake. */
    def place: Option[String] = "(?m)^\\S*\\.jez:\\d+:\\d+(?=: )".r.findFirstIn(printed)

  private final class TestProcess(executable: Path, index: Int, folder: Path):
    def run(args: List[String], seconds: Long = secondsForOne): End =
      val process = ProcessBuilder((executable.toString :: index.toString :: args)*).directory(folder.toAbsolutePath.toFile).redirectErrorStream(true).start()
      process.getOutputStream.close()
      @volatile var isLate = false
      val watch = Thread(() =>
        try
          if !process.waitFor(seconds, TimeUnit.SECONDS) then
            isLate = true
            process.destroyForcibly(): Unit
        catch case _: InterruptedException => process.destroyForcibly(): Unit
      )
      watch.start()
      val output = String(process.getInputStream.readAllBytes(), UTF_8)
      val status = process.waitFor()
      watch.join()
      End(Option.when(!isLate)(status), output)

  /** Runs a test many times. If it fails, this looks for the simplest run that fails at the same place. */
  private def repeated(test: Test, process: TestProcess, settings: Settings): Outcome =
    val List(record, given_) = List("made", "given").map(name => Files.createTempFile(s"jez-test-$name", "")): @unchecked
    try
      val seed = settings.seed.getOrElse(scala.util.Random.nextInt(1000000).toLong)
      val all = process.run(List(seed.toString, settings.runs.toString, record.toString))
      val (last, _) = read(record)
      if all.isPassed then Outcome(test, isPassed = true, "", Some(last))
      else
        val again = s"the same again with '--seed ${seed + last}'\n"
        def failed(output: String) = Outcome(test, isPassed = false, output + again, Some(last + 1))
        val first = if all.status.isEmpty then all else process.run(List((seed + last).toString, "1", record.toString))
        if all.status.isEmpty then failed(all.output)
        else if first.isPassed then
          Outcome(test, isPassed = false, all.output + s"it only fails after the ${last} runs before, so the program keeps something between them\nthe same again with '--seed $seed'\n", Some(last + 1))
        else if first.status.isEmpty then failed(first.output)
        else
          val end = System.nanoTime + nanosForShrinking
          def replay(run: Shrinking.Run, more: List[String]): End =
            write(given_, run)
            process.run(List("=", given_.toString, record.toString) ++ more, secondsForAttempt)
          val simplest = Shrinking.simplest(read(record)._2, () => System.nanoTime < end) { run =>
            val found = replay(run, Nil)
            Option.when(found.status == first.status && found.place == first.place)(read(record)._2)
          }
          failed(replay(simplest, List("show")).output)
    finally List(record, given_).foreach(Files.deleteIfExists(_): Unit)

  private val secondsForAttempt = 5L
  private val nanosForShrinking = 10_000_000_000L

  /** What the program wrote: the number of the run or of all runs, and the choices of a single one. */
  private def read(file: Path): (Long, Shrinking.Run) =
    val bytes = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN)
    val run = if bytes.remaining >= 8 then bytes.getLong() else 0L
    (run, Vector.fill(bytes.remaining / 16)(Choice(bytes.getLong(), bytes.getLong())))

  private def write(file: Path, run: Shrinking.Run): Unit =
    val bytes = ByteBuffer.allocate(run.length * 16).order(ByteOrder.LITTLE_ENDIAN)
    for one <- run do bytes.putLong(one.value).putLong(one.bound)
    Files.write(file, bytes.array): Unit

  def show(outcome: Outcome): String =
    val name = outcome.test.fullName + (if outcome.test.text.isEmpty then "" else s": ${outcome.test.text}")
    if outcome.isPassed then s"ok      $name${outcome.runs.fold("")(runs => s" ($runs runs)")}"
    else (s"FAILED  $name" :: outcome.output.linesIterator.map("  " + _).toList).mkString("\n")
