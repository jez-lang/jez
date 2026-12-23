package jez

import java.nio.file.Path

import jez.core.{Checker, Counting, Exits, Loops, Program}
import jez.llvm.{Clang, Emitter}
import jez.lower.{BuildMode, Lowering}
import jez.typed.Typer

/** The path from source text to a native executable. With `checkMemory`, the
  * program reports data that it didn't free when it ends.
  */
final class Compiler(clang: Clang = Clang(), checkMemory: Boolean = false):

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
        val options = if checkMemory then List("-DJEZ_CHECK_MEMORY") else Nil
        val exact = program.externals.map(_.name).filter(_.startsWith(Lowering.exact)).map(_.stripPrefix(Lowering.exact))
        clang.link(Emitter.emit(Counting.insert(Exits.remove(Loops.simplify(program))), checkMemory), executable, options, exact)
      case problems => Left(problems.mkString("\n"))
