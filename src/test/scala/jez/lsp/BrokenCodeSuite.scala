package jez.lsp

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Random
import scala.util.control.NonFatal

import jez.{Loader, Packages}
import jez.syntax.Names
import jez.typed.Notes

/** The programs of the benchmarks and the guide, also with parts missing, as while somebody types. */
class BrokenCodeSuite extends munit.FunSuite:

  // Computers of CI can be slow, and run several suites at once.
  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")

  private def filesIn(folder: String, ending: String): List[Path] =
    val files = Files.walk(Path.of(folder))
    try files.iterator.asScala.filter(_.toString.endsWith(ending)).toList.sorted
    finally files.close()

  private lazy val programs: List[(String, String)] =
    val benchmarks = filesIn("benchmarks", ".jez").map(file => file.toString -> Files.readString(file))
    val samples = filesIn("docs/src/content/docs", ".md").flatMap { page =>
      Files.readString(page).split("(?m)^```").toList.zipWithIndex
        .collect { case (code, index) if index % 2 == 1 && code.startsWith("jez") => s"$page#$index" -> code.drop(code.indexOf('\n') + 1) }
    }
    benchmarks ++ samples

  private val workspace = Workspace()

  /** Uses everything that a check finds out. Returns what went wrong. */
  private def problem(name: String, text: String, offset: Int): Option[String] =
    try
      val analysis = Analysis(Loader.recover(name, text, Packages.none))
      val source = analysis.sources.head
      for one <- analysis.references do
        analysis.definitionOf(one.what): Unit
        analysis.sortOf(one.what): Unit
        jez.typed.Descriptions.of(one.what, one.tpe): Unit
      analysis.withoutType(name): Unit
      Fixes(workspace, Path.of(name), analysis, source).all: Unit
      val marked = text.patch(offset, Exports.marker, 0)
      Analysis(Loader.recover(name, marked, Packages.none), Some(Notes.Marker(Exports.marker, offset))).notes.candidates: Unit
      analysis.references.find(one => one.isSame && !Names.isName(source.text.substring(one.place.start - source.start, one.place.end - source.start))).map(one => s"$name: no name at ${one.place}")
    catch
      case NonFatal(error)           => Some(s"$name: $error at ${error.getStackTrace.take(6).mkString(" ")}\n${text.take(1500)}")
      case error: StackOverflowError => Some(s"$name: $error at ${error.getStackTrace.take(6).mkString(" ")}")

  test("whole programs") {
    assert(programs.length > 200)
    val random = Random(1)
    assertEquals(programs.flatMap((name, text) => problem(name, text, random.nextInt(text.length + 1))).take(3), Nil)
  }

  test("programs with parts missing") {
    // A seed and a count, such as "2,40", for more of them.
    val Array(seed, count) = sys.env.getOrElse("JEZ_BROKEN", "7,1").split(",").map(_.toInt)
    val random = Random(seed)
    val found = for
      (name, text) <- programs
      _            <- List.range(0, count)
      start = random.nextInt(text.length + 1)
      end = (start + random.nextInt(12)).min(text.length)
      problem <- problem(name, text.substring(0, start) + text.substring(end), start)
    yield problem
    assertEquals(found.take(3), Nil)
  }
