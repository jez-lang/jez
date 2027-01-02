package jez

import java.nio.file.{Files, Path}

import scala.collection.mutable

import jez.core.Checker
import jez.llvm.{Clang, Emitter, Threads}
import jez.lower.{BuildMode, Lowering}
import jez.typed.Typer

/** How long each part of a development build takes, the first times and later. Each round changes the program a bit, and
  * the last one is the same as the round before it.
  * Run with Test / runMain jez.PhaseBench benchmarks/datasets.jez */
object PhaseBench:
  def main(files: Array[String]): Unit = files.foreach { file =>
    val text = Files.readString(Path.of(file))
    val executable = Files.createTempFile("jez-phases", "")
    val rounds = List(1, 2, 3, 5, 10, 20)
    val times = mutable.LinkedHashMap.empty[String, mutable.ListBuffer[Double]]
    def timed[A](name: String)(work: => A): A =
      val start = System.nanoTime()
      val result = work
      times.getOrElseUpdate(name, mutable.ListBuffer.empty) += (System.nanoTime() - start) / 1e6
      result
    def edited(round: Int): String =
      val changed = text.linesIterator.map {
        case s"fn main(): Unit = $rest" =>
          val added = s"print(\"round $round of $file\")"
          if rest == "{" then s"fn main(): Unit = {\n  $added" else s"fn main(): Unit = {\n  $added\n  $rest\n}"
        case line => line
      }.mkString("", "\n", "\n")
      if changed.linesIterator.size == text.linesIterator.size then sys.error(s"$file has no 'fn main(): Unit = ' to change")
      changed
    var before = ""
    for round <- 1 to rounds.last + 1 do timed("all") {
      val isSame = round > rounds.last
      val source = edited(round.min(rounds.last))
      val loaded = timed("load")(Loader.load(file, source, Packages.around(Path.of(file).toAbsolutePath)))
      val typed = timed("types")(loaded.files.flatMap(Typer.checkAll(_, None))).fold(error => sys.error(error.toString), identity)
      val lowered = timed("lowering")(Lowering.lower(typed, BuildMode.Development, loaded.sources)).fold(sys.error, identity)
      timed("checker")(Checker.check(lowered)) match
        case Nil      => ()
        case problems => sys.error(problems.mkString("\n"))
      val done = Compiler.steps().foldLeft(lowered)((program, step) => timed(step.name)(step.change(program)))
      val threads = if done.taskRunner.isDefined then Threads.Several else Threads.default
      val llvm = timed("emitter")(Emitter.emit(done, false, threads, sanitizer = None, reuses = true, verifies = false, locates = false, debugs = false))
      if (llvm == before) != isSame then sys.error(s"round $round has ${if isSame then "another" else "the same"} program")
      before = llvm
      timed("clang")(Clang().link(llvm, executable, threads.options, Compiler.sourcesInC(lowered), splits = true)).fold(sys.error, identity)
    }
    // The program has to be the one of the last round.
    val output = Files.createTempFile("jez-phases", ".txt")
    val status = ProcessBuilder(executable.toString).redirectErrorStream(true).redirectOutput(output.toFile).start().waitFor()
    val printed = Files.readString(output)
    Files.delete(output)
    if status != 0 || !printed.startsWith(s"round ${rounds.last} of $file") then sys.error(s"$file ended with $status:\n$printed")
    println(f"${file}%-14s" + rounds.map(round => f"$round%8d").mkString + "    same")
    for (name, all) <- times do println(f"$name%-14s" + (rounds :+ rounds.last + 1).map(round => f"${all(round - 1)}%8.1f").mkString)
    Files.deleteIfExists(executable)
  }
