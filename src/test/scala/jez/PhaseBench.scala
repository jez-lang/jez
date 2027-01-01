package jez

import java.nio.file.{Files, Path}

import scala.collection.mutable

import jez.core.Checker
import jez.llvm.{Emitter, MathCode, Clang, Threads, ZoneCode}
import jez.lower.{BuildMode, Lowering}
import jez.typed.Typer

/** How long each part of a development build takes, the first times and later. Each round changes the program a bit.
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
    for round <- 1 to rounds.last do timed("all") {
      val source = text.replace("fn main(): Unit = {", s"fn main(): Unit = {\n  print(\"round $round ${System.nanoTime()}\")")
      val loaded = timed("load")(Loader.load(file, source, Packages.around(Path.of(file).toAbsolutePath)))
      val typed = timed("types")(loaded.files.flatMap(Typer.checkAll(_, None))).fold(error => sys.error(error.toString), identity)
      val lowered = timed("lowering")(Lowering.lower(typed, BuildMode.Development, loaded.sources)).fold(sys.error, identity)
      timed("checker")(Checker.check(lowered))
      val done = Compiler.steps().foldLeft(lowered)((program, step) => timed(step.name)(step.change(program)))
      val threads = if done.taskRunner.isDefined then Threads.Several else Threads.default
      val llvm = timed("emitter")(Emitter.emit(done, false, threads, sanitizer = None, reuses = true, verifies = false, locates = false, debugs = false))
      timed("clang")(Clang().link(llvm, executable, threads.options, MathCode.of(done) ++ ZoneCode.of(done) ++ done.parts(), splits = true)).fold(sys.error, identity)
    }
    println(f"${file}%-14s" + rounds.map(round => f"$round%8d").mkString)
    for (name, all) <- times do println(f"$name%-14s" + rounds.map(round => f"${all(round - 1)}%8.1f").mkString)
    Files.deleteIfExists(executable)
  }
