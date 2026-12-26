package jez

import java.nio.file.Path

import jez.core.{Cancelling, Checker, Counting, Exits, Inlining, Loops, Program}
import jez.llvm.{Clang, Emitter, MathCode, Threads, ZoneCode}
import jez.lower.{BuildMode, Lowering}
import jez.syntax.SourceError
import jez.typed.{DatabaseQuery, Test, Typer}

/** The path from source text to a native executable. With `checkMemory`, the
  * program reports data that it didn't free when it ends. `options` are for clang.
  */
final class Compiler(clang: Clang = Clang(), checkMemory: Boolean = false, options: List[String] = Nil, threads: Threads = Threads.default):

  /** Compiles a source file, and what it uses from `packages`. `file` is its name in messages, and `path` its package. Returns the errors as text if there are any. */
  def compile(file: String, source: String, mode: BuildMode, executable: Path, packages: Packages = Packages.none, path: List[String] = Nil): Either[String, Unit] =
    lowered(file, source, mode, packages, path).flatMap(compile(_, executable))

  /** Finds the errors of a program without making an executable. */
  def check(file: String, source: String, packages: Packages, path: List[String]): Either[String, Unit] =
    lowered(file, source, BuildMode.Development, packages, path).map(_ => ())

  /** Finds the errors in all files of these packages. */
  def checkFiles(packages: Packages, paths: List[List[String]]): Either[String, Unit] =
    val loaded = Loader.loadAll(packages, paths)
    loaded.files.flatMap(Typer.checkFiles).left.map(shown(_, loaded))

  /** Finds the queries for a database in these files. */
  def queriesIn(loaded: Loaded): Either[String, List[DatabaseQuery]] = loaded.files.flatMap(Typer.queriesIn).left.map(shown(_, loaded))

  /** Makes an executable out of all tests in these files. With an index as its argument, it runs that one. */
  def compileTests(loaded: Loaded, executable: Path): Either[String, List[Test]] =
    for
      (program, tests) <- loaded.files.flatMap(Typer.checkTests).left.map(shown(_, loaded))
      lowered <- if tests.isEmpty then Right(None) else Lowering.lower(program, BuildMode.Development, loaded.sources).map(Some(_))
      _ <- lowered.fold(Right(()))(compile(_, executable))
    yield tests

  private def shown(errors: List[SourceError], loaded: Loaded): String = errors.map(loaded.sources.render).mkString("\n\n")

  private def lowered(file: String, source: String, mode: BuildMode, packages: Packages, path: List[String]): Either[String, Program] =
    val loaded = Loader.load(file, source, packages, path)
    loaded.files.flatMap(Typer.checkAll) match
      case Left(errors)   => Left(shown(errors, loaded))
      case Right(program) => Lowering.lower(program, mode, loaded.sources)

  /** Compiles the internal tree. */
  def compile(program: Program, executable: Path): Either[String, Unit] =
    Checker.check(program) match
      case Nil =>
        // Only a program with a `Future` or a `Dataset` has to pay for several threads.
        val threads = if program.taskRunner.isDefined && this.threads.isOne then Threads.Several else this.threads
        val all = threads.options ++ Option.when(checkMemory)("-DJEZ_CHECK_MEMORY") ++ options
        val counted = Counting.insert(Exits.remove(Cancelling.insert(Loops.simplify(Inlining.inline(program)))))
        clang.link(Emitter.emit(counted, checkMemory, threads, sanitizer = options.collectFirst { case s"-fsanitize=$name" => name }), executable, all, MathCode.of(program) ++ ZoneCode.of(program))
      case problems => Left(problems.mkString("\n"))
