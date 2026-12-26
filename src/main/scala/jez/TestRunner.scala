package jez

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path
import java.util.concurrent.{Executors, TimeUnit}

import jez.typed.Test

/** Runs each test in a process of its own, so that one that stops the program doesn't end the others. */
object TestRunner:
  private val secondsForOne = 60L

  /** `output` is what the test printed, with its failed checks. */
  final case class Outcome(test: Test, isPassed: Boolean, output: String)

  /** Calls `finished` for each test, in the order of the list and as soon as possible. */
  def run(executable: Path, tests: List[(Test, Int)], folder: Path, isSequential: Boolean)(finished: Outcome => Unit): Unit =
    val threads = if isSequential then 1 else Runtime.getRuntime.availableProcessors.min(tests.length).max(1)
    val pool = Executors.newFixedThreadPool(threads)
    try
      val waiting = tests.map((test, index) => pool.submit(() => outcome(executable, test, index, folder)))
      waiting.foreach(one => finished(one.get))
    finally pool.shutdownNow(): Unit

  private def outcome(executable: Path, test: Test, index: Int, folder: Path): Outcome =
    val process = ProcessBuilder(executable.toString, index.toString).directory(folder.toAbsolutePath.toFile).redirectErrorStream(true).start()
    process.getOutputStream.close()
    var isLate = false
    val watch = Thread(() =>
      try
        if !process.waitFor(secondsForOne, TimeUnit.SECONDS) then
          isLate = true
          process.destroyForcibly(): Unit
      catch case _: InterruptedException => process.destroyForcibly(): Unit
    )
    watch.start()
    val output = String(process.getInputStream.readAllBytes(), UTF_8)
    val status = process.waitFor()
    watch.join()
    val end =
      if isLate then s"the test took longer than $secondsForOne seconds\n"
      else if status > 1 then s"the test stopped with the exit status $status\n"
      else ""
    Outcome(test, status == 0 && !isLate, if output.isEmpty || output.endsWith("\n") then output + end else s"$output\n$end")

  def show(outcome: Outcome): String =
    val name = outcome.test.fullName + (if outcome.test.text.isEmpty then "" else s": ${outcome.test.text}")
    if outcome.isPassed then s"ok      $name" else (s"FAILED  $name" :: outcome.output.linesIterator.map("  " + _).toList).mkString("\n")
