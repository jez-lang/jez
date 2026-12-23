package jez

import java.nio.file.Path

import jez.core.{Checker, Counting, Exits, Loops, Program}
import jez.llvm.{Clang, Emitter}
import jez.lower.{BuildMode, Lowering}
import jez.syntax.Parser
import jez.typed.Typer

/** The path from source text to a native executable. With `checkMemory`, the
  * program reports data that it didn't free when it ends.
  */
final class Compiler(clang: Clang = Clang(), checkMemory: Boolean = false):

  /** Compiles a source file. `file` is its name in messages. Returns the errors as text if there are any. */
  def compile(file: String, source: String, mode: BuildMode, executable: Path): Either[String, Unit] =
    val checked = Parser.parse(source).left.map(List(_)).flatMap(Typer.check)
    checked match
      case Left(errors)   => Left(errors.map(_.render(file, source)).mkString("\n\n"))
      case Right(program) => Lowering.lower(program, mode, file, source).flatMap(compile(_, executable))

  /** Compiles the internal tree. */
  def compile(program: Program, executable: Path): Either[String, Unit] =
    Checker.check(program) match
      case Nil =>
        val options = if checkMemory then List("-DJEZ_CHECK_MEMORY") else Nil
        clang.link(Emitter.emit(Counting.insert(Exits.remove(Loops.simplify(program))), checkMemory), executable, options)
      case problems => Left(problems.mkString("\n"))
