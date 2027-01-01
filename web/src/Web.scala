package jez

import scala.scalajs.js
import scala.scalajs.js.annotation.JSExportTopLevel

import jez.core.{Cancelling, Counting, Exits, Inlining, Pass, Program, Views}
import jez.lower.{BuildMode, Lowering}
import jez.syntax.SourceError
import jez.typed.{LibraryFiles, Notes, Typer}

/** What the playground calls. */
object Web:
  /** Gets the files of the library by their names. */
  @JSExportTopLevel("start")
  def start(files: js.Dictionary[String]): Unit = LibraryFiles.all = files

  /** Returns a program in JavaScript as `code`, which `web/page/runtime.js` runs, or what is wrong in the source as `problem`. */
  @JSExportTopLevel("compile")
  def compile(source: String): js.Dynamic =
    translate(source).fold(problem => js.Dynamic.literal(problem = problem), code => js.Dynamic.literal(code = code))

  // This is for machine code, or takes longer than it saves here.
  private[jez] val leftOut = Set(Pass.Unpacking, Pass.Loops, Pass.Reuse)

  /** The steps of `Compiler`, without those that only help machine code. */
  private[jez] def steps(program: Program): Program =
    List(Inlining.inline, Views.insert, Cancelling.insert, Exits.remove, Counting.insert).foldLeft(program)((program, step) => step(program))

  private def translate(source: String): Either[String, String] =
    val loaded = Loader.load("main.jez", source, Packages.none)
    def shown(errors: List[SourceError]): String = errors.map(loaded.sources.render).mkString("\n\n")
    for
      files <- loaded.files.left.map(shown)
      program <- Typer.checkAll(files, None).left.map(shown)
      _ <-
        if program.promising.isEmpty then Right(())
        else
          val notes = Notes(locates = true)
          Typer.checkAll(files, Some(notes)).left.map(shown).flatMap(Lowering.brokenPromises(_, loaded.sources, notes))
      lowered <- Lowering.lower(program, BuildMode.Development, loaded.sources, leftOut)
    yield JavaScript.emit(steps(lowered))
