package jez.llvm

import jez.core.Program

/** The C file with the rules of Unicode and its tables, for programs that use them. */
object UnicodeCode:

  /** The files by name, for `Clang.link`. */
  def of(program: Program): Map[String, Array[Byte]] =
    if !program.externals.exists(_.name.startsWith("jez_unicode_")) then Map.empty
    else Map("unicode.c" -> Clang.read("text/unicode.c"), "source/unicode.h" -> Clang.read("text/unicode.h"))
