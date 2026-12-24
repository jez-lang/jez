package jez.llvm

import jez.core.Program

/** The rules of time zones, in C. They are large, so only programs that use zones get them. */
object ZoneCode:

  /** The files by name, for `Clang.link`. */
  def of(program: Program): Map[String, Array[Byte]] =
    if !program.externals.exists(_.name.startsWith("jez_zone_")) then Map.empty
    else Map("zones.c" -> Clang.read("time/zones.c"), "source/zones.bin" -> Clang.read("time/zones.bin"))
