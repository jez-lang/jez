package jez

import java.nio.file.Path

import jez.core.{Cancelling, Checker, Counting, Exits, Inlining, Loops, Program}
import jez.llvm.{Clang, Emitter, MathCode, Threads, ZoneCode}
import jez.lower.{BuildMode, Lowering}
import jez.typed.Typer

/** The path from source text to a native executable. With `checkMemory`, the
  * program reports data that it didn't free when it ends. `options` are for clang.
  */
final class Compiler(clang: Clang = Clang(), checkMemory: Boolean = false, options: List[String] = Nil, threads: Threads = Threads.default):

  /** Compiles a source file, and what it uses from `packages`. `file` is its name in messages. Returns the errors as text if there are any. */
  def compile(file: String, source: String, mode: BuildMode, executable: Path, packages: Packages = Packages.none): Either[String, Unit] =
    val loaded = Loader.load(file, source, packages)
    loaded.files.flatMap(Typer.checkAll) match
      case Left(errors)   => Left(errors.map(loaded.sources.render).mkString("\n\n"))
      case Right(program) => Lowering.lower(program, mode, loaded.sources).flatMap(compile(_, executable))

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
