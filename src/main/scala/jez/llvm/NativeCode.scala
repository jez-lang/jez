package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8

import jez.typed.{CFunction, NativePackage}

/** The files in C of native packages, and of other projects with C. */
object NativeCode:
  private val headers = List("jez.h", "jez-json.h", "jez-sql.h")

  /** The folder with headers that the system doesn't have. No package can have this name. */
  private[llvm] val ofSystem = "jez-system"

  /** The files by name, for `Clang.link`. Each package has a folder of its own, which also has the headers of the runtime. */
  def of(packages: List[NativePackage], functions: List[CFunction]): Map[String, Array[Byte]] =
    // Windows has no `dlfcn.h`. Each file in C includes it here, so that its compiled form depends on it.
    val start = if jez.Platform.isWindows then s"#include \"$ofSystem/dlfcn.h\"\n" else ""
    val own = if jez.Platform.isWindows then List(s"$ofSystem/dlfcn.h" -> Clang.read("native/dlfcn.h")) else Nil
    (own ++ functions.groupMap(_.from.name)(identity).toList.flatMap((_, functions) => ofProject(functions, start)) ++ packages.flatMap { one =>
      val units = unitsOf(one)
      if units.isEmpty then Nil
      else
        headers.map(name => s"${one.name}/$name" -> Clang.read(s"native/$name"))
          ++ one.code.map((file, bytes) => s"${one.name}/$file" -> bytes)
          ++ units.map(file => s"${one.name}-$file" -> s"$start#include \"${one.name}/$file\"\n".getBytes(UTF_8))
    }).toMap

  /** The files of a project that isn't a part of the library. These know only `jez-c.h`. A file that seems to have one of
    * the `functions` also gets its declaration, so that clang finds out if its types aren't those in jez.
    */
  private def ofProject(functions: List[CFunction], start: String): List[(String, Array[Byte])] =
    val from = functions.head.from
    val name = s"c-${from.name}"
    val code = from.code
    val texts = code.map((file, bytes) => file -> String(bytes, UTF_8))
    val missing = functions.filter(one => !texts.values.exists(_.contains(one.name))).map(one => s"#error no file in C of '${from.name}' has this function: ${one.declaration}").distinct
    (s"$name/$header" -> Clang.read(s"native/$header")) :: code.toList.map((file, bytes) => s"$name/$file" -> bytes) ++ unitsOf(from).map { file =>
      val declared = functions.filter(one => texts(file).contains(one.name)).map(_.declaration).distinct.sorted
      val lines = if declared.isEmpty then Nil else s"#include \"$name/$header\"" :: declared
      s"$name-$file" -> (start + (lines :+ s"#include \"$name/$file\"").mkString("", "\n", "\n")).getBytes(UTF_8)
    } ++ Option.when(missing.nonEmpty)(s"$name-missing.c" -> missing.mkString("", "\n", "\n").getBytes(UTF_8))

  /** The header for projects that aren't a part of the library. */
  private val header = "jez-c.h"

  private def unitsOf(one: NativePackage): List[String] = one.files.map(_.name).filter(file => !file.contains('/') && file.endsWith(".c"))
