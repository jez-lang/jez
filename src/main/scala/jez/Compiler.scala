package jez

import java.nio.file.Path

import jez.core.{Checker, Program}
import jez.llvm.{Clang, Emitter}

/** The path from a program tree to a native executable. */
final class Compiler(clang: Clang = Clang()):

  /** Writes the executable, or returns why it could not. */
  def compile(program: Program, executable: Path): Either[String, Unit] =
    Checker.check(program) match
      case Nil      => clang.link(Emitter.emit(program), executable)
      case problems => Left(problems.mkString("\n"))
