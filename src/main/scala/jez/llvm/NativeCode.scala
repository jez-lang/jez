package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8

import jez.typed.NativePackage

/** The files in C of native packages. */
object NativeCode:
  private val headers = List("jez.h", "jez-json.h", "jez-sql.h")

  /** The folder with headers that the system doesn't have. No package can have this name. */
  private[llvm] val ofSystem = "jez-system"

  /** The files by name, for `Clang.link`. Each package has a folder of its own, which also has the headers of the runtime. */
  def of(packages: List[NativePackage]): Map[String, Array[Byte]] =
    // Windows has no `dlfcn.h`. Each file in C includes it here, so that its compiled form depends on it.
    val start = if jez.Platform.isWindows then s"#include \"$ofSystem/dlfcn.h\"\n" else ""
    val own = if jez.Platform.isWindows then List(s"$ofSystem/dlfcn.h" -> Clang.read("native/dlfcn.h")) else Nil
    (own ++ packages.flatMap { one =>
      val units = one.files.map(_.name).filter(file => !file.contains('/') && file.endsWith(".c"))
      if units.isEmpty then Nil
      else
        headers.map(name => s"${one.name}/$name" -> Clang.read(s"native/$name"))
          ++ one.code.map((file, bytes) => s"${one.name}/$file" -> bytes)
          ++ units.map(file => s"${one.name}-$file" -> s"$start#include \"${one.name}/$file\"\n".getBytes(UTF_8))
    }).toMap
