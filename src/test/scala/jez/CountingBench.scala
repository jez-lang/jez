package jez

import java.nio.file.{Files, Path}

import scala.collection.mutable

import jez.core.{Phase, Step}
import jez.lower.{BuildMode, Lowering}
import jez.typed.Typer

/** How long `Counting` takes once the JVM knows it, how much memory it uses, and where the time goes.
  * Run with Test / runMain jez.CountingBench benchmarks/datasets.jez */
object CountingBench:
  def main(files: Array[String]): Unit = files.foreach { file =>
    val loaded = Loader.load(file, Files.readString(Path.of(file)), Packages.around(Path.of(file).toAbsolutePath))
    val typed = loaded.files.flatMap(Typer.checkAll(_, None)).fold(error => sys.error(error.toString), identity)
    val lowered = Lowering.lower(typed, BuildMode.Development, loaded.sources).fold(sys.error, identity)
    val step = Step.all().find(_.phase == Phase.Counting).get
    val before = Step.all().takeWhile(_.phase != Phase.Counting).foldLeft(lowered)((program, step) => step.change(program))
    for _ <- 1 to 150 do step.change(before)
    val threads = java.lang.management.ManagementFactory.getThreadMXBean.asInstanceOf[com.sun.management.ThreadMXBean]
    val allocated = threads.getCurrentThreadAllocatedBytes
    val times = List.fill(60) { val start = System.nanoTime(); step.change(before); (System.nanoTime() - start) / 1e6 }.sorted
    val bytes = (threads.getCurrentThreadAllocatedBytes - allocated) / 60 / 1e6
    val hash = step.change(before).functions.toString.hashCode
    println(f"$file: ${before.functions.size} functions, median ${times(30)}%.2f ms, best ${times.head}%.2f ms, $bytes%.1f MB, result $hash%08x")
    // Which functions are on the stack, and which one is on top.
    val worker = Thread.currentThread
    val inside = mutable.Map.empty[String, Int].withDefaultValue(0)
    val top = mutable.Map.empty[String, Int].withDefaultValue(0)
    @volatile var isDone = false
    var samples = 0
    val watcher = Thread(() =>
      while !isDone do
        Thread.sleep(1)
        val stack = worker.getStackTrace.toList.map(frame => s"${frame.getClassName.split('.').last}.${frame.getMethodName}")
        if stack.nonEmpty then
          samples += 1
          stack.distinct.foreach(inside(_) += 1)
          stack.find(_.matches("(Function|Own|Quick|Part|Count|Expr|Program).*")).foreach(top(_) += 1)
    )
    watcher.start()
    for _ <- 1 to 150 do step.change(before)
    isDone = true
    watcher.join()
    for (title, counts) <- List("inside" -> inside, "on top" -> top) do
      println(title + counts.toList.sortBy(-_._2).take(26).map((name, count) => f"\n  ${count * 100.0 / samples}%5.1f%% $name").mkString)
  }
