package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8

import jez.core.{Program, Type}
import jez.lower.Lowering

/** The C files for the functions of `jez.math` and the products of matrices that a program uses. */
object MathCode:

  /** A function of CORE-MATH for `double` or `float`. */
  private final case class Exact(name: String, isFloat: Boolean):
    /** Its name in C, without `cr_`. */
    def full: String = if isFloat then s"${name}f" else name

  /** What the files for `double` include. */
  private val headers = Map("atan2" -> List("tint.h"), "log" -> List("dint.h"), "log10" -> List("dint.h"), "pow" -> List("pow.h", "dint.h", "qint.h"))

  /** The functions that are at least 1.3 times as fast with FMA. Some others are
    * slower with it. `benchmarks/math` measures this.
    */
  private val fasterWithFma = Set(
    "sin", "cos", "tan", "exp2", "exp10", "expm1", "log", "log10", "cbrt", "pow", "hypot",
    "sinh", "cosh", "asinh", "erf", "erfc",
    "sinf", "cosf", "acosf", "exp2f", "exp10f", "logf", "powf", "atan2f", "tanpif",
    "sinhf", "coshf", "tanhf", "erff", "erfcf"
  )

  private val withTwoParameters = Set("pow", "atan2", "hypot")

  /** The files by name, for `Clang.link`. */
  def of(program: Program): Map[String, Array[Byte]] =
    val exact = program.externals.filter(_.name.startsWith(Lowering.exact)).map { external =>
      val isFloat = external.result == Type.Float32
      Exact(external.name.stripPrefix(Lowering.exact).stripSuffix(if isFloat then "f" else ""), isFloat)
    }
    // Only names with the suffix for `float` end in `f`.
    val vector = program.externals.map(_.name).filter(_.startsWith(Lowering.vector)).map(_.stripPrefix(Lowering.vector).stripSuffix("f")).distinct
    // `vector.c` leaves difficult numbers to the exact functions.
    val behind = vector.filter(_ != "sqrt").flatMap(name => List(Exact(name, false), Exact(name, true)))
    val vectorFiles =
      if vector.isEmpty then Nil
      else ("source/vector.c" -> Clang.read("vector.c")) :: vector.map(name => s"vector-$name.c" -> text(s"#define FUNCTION $name\n#include \"source/vector.c\"\n"))
    val matrix = if program.externals.exists(_.name.startsWith("jez_matrix_")) then List("matrix.c" -> Clang.read("matrix.c")) else Nil
    val all = (exact ++ behind).distinct.flatMap(files) ++ vectorFiles ++ matrix
    (if all.nonEmpty && jez.Platform.isWindows then ("roundeven.c" -> text(roundeven)) :: all else all).toMap

  /** What CORE-MATH needs and the C library of MinGW doesn't have. From 2^52 on, a `double` has no fraction, so adding
    * that rounds, and to an even number when two are equally close.
    */
  private val roundeven =
    """double roundeven(double x) {
      |  double size = __builtin_fabs(x);
      |  return size < 0x1p52 ? __builtin_copysign(size + 0x1p52 - 0x1p52, x) : x;
      |}
      |float roundevenf(float x) {
      |  float size = __builtin_fabsf(x);
      |  return size < 0x1p23f ? __builtin_copysignf(size + 0x1p23f - 0x1p23f, x) : x;
      |}
      |""".stripMargin

  private def files(function: Exact): List[(String, Array[Byte])] =
    val name = function.full
    val folder = function.name
    val used = s"$name.c" :: (if function.isFloat then Nil else headers.getOrElse(folder, Nil))
    val copied = used.map(file => s"source/$folder/$file" -> Clang.read(s"core-math/$folder/$file"))
    val include = s"#include \"source/$folder/$name.c\"\n"
    if !fasterWithFma(name) then (s"$name.c" -> text(include)) :: copied
    else
      val hasTwoVersions = "#if defined(__x86_64__) && !defined(JEZ_NO_FMA)\n"
      val tpe = if function.isFloat then "float" else "double"
      val (params, args) = if withTwoParameters(folder) then (s"$tpe x, $tpe y", "x, y") else (s"$tpe x", "x")
      val everywhere = s"$hasTwoVersions#define cr_$name base_$name\n#endif\n$include"
      val withFma =
        s"""$hasTwoVersions#include "source/fma.h"
           |#define cr_$name fma_$name
           |$include#undef cr_$name
           |#pragma clang attribute pop
           |$tpe base_$name($params);
           |$tpe cr_$name($params) { return JEZ_HAS_FMA ? fma_$name($args) : base_$name($args); }
           |#endif
           |""".stripMargin
      ("source/fma.h" -> Clang.read("fma.h")) :: (s"$name.c" -> text(everywhere)) :: (s"$name-fma.c" -> text(withFma)) :: copied

  private def text(code: String): Array[Byte] = code.getBytes(UTF_8)
