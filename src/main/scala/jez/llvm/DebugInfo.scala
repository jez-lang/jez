package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path

import scala.collection.mutable

import jez.core.*
import jez.core.SourceType.Kind

/** Writes what debuggers read: DWARF for the lines, the functions and the variables, and a description of all types for
  * `debugger/jez_lldb.py`, which shows their values as jez would. DWARF has no good way to tell which case data has.
  */
private final class DebugInfo(program: Program, layouts: Layouts):
  import DebugInfo.*

  private val lines = List.newBuilder[String]
  private var last = 100

  private def next(): Int =
    last += 1
    last

  private def add(text: String): Int =
    val id = next()
    lines += s"!$id = $text"
    id

  private def quoted(text: String): String = s"\"${Emitter.escapedName(text)}\""

  private val files = mutable.Map.empty[String, Int]
  private def file(name: String): Int = files.getOrElseUpdate(name, {
    val here = if Path.of(name).isAbsolute then "" else Path.of("").toAbsolutePath.toString
    add(s"!DIFile(filename: ${quoted(name)}, directory: ${quoted(here)})")
  })

  private val unit: Int = next()

  private def unitText(retained: Int): String =
    val main = program.functions.flatMap(_.origin).headOption.fold("main.jez")(_.place.file)
    // The debuggers don't know jez. They take expressions in C, which is good enough for numbers.
    s"distinct !DICompileUnit(language: DW_LANG_C99, file: !${file(main)}, producer: \"jez\", isOptimized: false, runtimeVersion: 0, emissionKind: FullDebug, retainedTypes: !$retained)"

  private lazy val noTypes: Int = add("!DISubroutineType(types: !{null})")

  /** The scope for the code of a function. */
  def function(function: Function, origin: Origin): Int =
    val in = file(origin.place.file)
    add(s"distinct !DISubprogram(name: ${quoted(function.name)}, linkageName: ${quoted(s"jez.${function.name}")}, scope: !$in, file: !$in, line: ${origin.place.line}, type: !$noTypes, scopeLine: ${origin.place.line}, unit: !$unit, spFlags: DISPFlagLocalToUnit | DISPFlagDefinition)")

  /** The scope for what follows a definition. */
  def block(scope: Int, place: Place): Int =
    add(s"distinct !DILexicalBlock(scope: !$scope, file: !${file(place.file)}, line: ${place.line}, column: ${place.column})")

  private val locations = mutable.Map.empty[(Int, Place), Int]
  def location(scope: Int, place: Place): Int =
    // A function made from several files has its first one as its scope.
    locations.getOrElseUpdate((scope, place), add(s"!DILocation(line: ${place.line}, column: ${place.column.min(65535)}, scope: !$scope)"))

  /** `parameter` counts from 1, and is 0 for a local. */
  def variable(scope: Int, variable: SourceVariable, place: Place, parameter: Int): Int =
    val number = if parameter > 0 then s", arg: $parameter" else ""
    add(s"!DILocalVariable(name: ${quoted(variable.name)}$number, scope: !$scope, file: !${file(place.file)}, line: ${place.line}, type: !${typeOf(variable.tpe)})")

  // Types

  /** Two types of different files can have the same name. */
  private val names: Map[String, String] =
    val shared = program.sourceTypes.toList.groupBy(_._2.name).filter(_._2.length > 1).keySet
    program.sourceTypes.map((key, tpe) => key -> (if shared(tpe.name) then key else tpe.name))

  private val types = mutable.Map.empty[String, Int]

  private def typeOf(key: String): Int = types.getOrElse(key, {
    val id = next()
    types(key) = id
    lines += s"!$id = ${described(quoted(names(key)), program.sourceTypes(key))}"
    id
  })

  private def bits(tpe: Type): Int = layouts.sizeOf(tpe)._1 * 8

  private def basic(name: String, size: Int, encoding: String): String = s"!DIBasicType(name: $name, size: $size, encoding: $encoding)"
  private lazy val number: Int = add(basic("\"int\"", 32, "DW_ATE_signed"))
  private lazy val byte: Int = add(basic("\"char\"", 8, "DW_ATE_UTF"))

  private def described(name: String, tpe: SourceType): String = tpe match
    case SourceType.Number(shown, tpe) =>
      val encoding =
        if tpe == Type.Bool then "DW_ATE_boolean"
        else if tpe.isDecimal then "DW_ATE_float"
        else if shown == "Char" then "DW_ATE_UTF"
        else if isUnsigned(shown) then "DW_ATE_unsigned"
        else "DW_ATE_signed"
      // Debuggers would give a number of this size the name that it has in C.
      s"!DIDerivedType(tag: DW_TAG_typedef, name: $name, baseType: !${add(basic(name, bits(tpe), encoding))})"
    case SourceType.Text(_)           => reference(name, 128, List(("size", number, 32, 96), ("bytes", emptyArray(byte), 0, 128)))
    case SourceType.Array(_, element) => reference(name, 128, List(("size", number, 32, 64), ("elements", emptyArray(typeOf(element)), 0, 128)))
    case SourceType.Other(_, tpe)     => structure(name, bits(tpe), Nil)
    case SourceType.Wrapper(_, field, tpe) => structure(name, bits(sizeType(tpe)), List((field, typeOf(tpe), bits(sizeType(tpe)), 0)))
    case SourceType.Data(_, layout, kind, cases) =>
      val shape = layouts.layout(Type.Data(layout))
      val members =
        for
          (one, index) <- cases.zipWithIndex if index < shape.cases.length && kind != Kind.Trait
          ((field, key), offset) <- one.fields.zip(layouts.offsets(shape, index)) if bits(sizeType(key)) > 0
        yield (if one.name.isEmpty then field else s"${one.name}.$field", typeOf(key), bits(sizeType(key)), offset * 8)
      if shape.boxed then reference(name, members.map((_, _, size, offset) => size + offset).maxOption.getOrElse(64), members)
      else structure(name, bits(Type.Data(layout)), members)

  /** The type in the tree. */
  private def sizeType(key: String): Type = program.sourceTypes(key) match
    case SourceType.Number(_, tpe)        => tpe
    case SourceType.Text(_)               => Type.Text
    case SourceType.Array(_, element)     => Type.Array(sizeType(element))
    case SourceType.Data(_, layout, _, _) => Type.Data(layout)
    case SourceType.Other(_, tpe)         => tpe
    case SourceType.Wrapper(_, _, tpe)    => sizeType(tpe)

  private def emptyArray(element: Int): Int = add(s"!DICompositeType(tag: DW_TAG_array_type, baseType: !$element, elements: !{!DISubrange(count: 0)})")

  private def structure(name: String, size: Int, members: List[(String, Int, Int, Int)]): String =
    val found = members.map((name, tpe, size, offset) => add(s"!DIDerivedType(tag: DW_TAG_member, name: ${quoted(name)}, baseType: !$tpe, size: $size, offset: $offset)"))
    s"!DICompositeType(tag: DW_TAG_structure_type, name: $name, size: $size, elements: !{${found.map(id => s"!$id").mkString(", ")}})"

  /** Data on the heap has the name of its type too, so that nobody has to think of an address. */
  private def reference(name: String, size: Int, members: List[(String, Int, Int, Int)]): String =
    val data = add(structure(s"\"${name.stripPrefix("\"").stripSuffix("\"")} (data)\"", size, members))
    val pointer = add(s"!DIDerivedType(tag: DW_TAG_pointer_type, baseType: !$data, size: 64)")
    s"!DIDerivedType(tag: DW_TAG_typedef, name: $name, baseType: !$pointer)"

  /** What `debugger/jez_lldb.py` reads. */
  private def description: String =
    val keys = program.sourceTypes.keys.toList.sorted
    val numbers = keys.zipWithIndex.toMap
    def text(value: String) = value.map {
      case '"'          => "\\\""
      case '\\'         => "\\\\"
      case c if c < ' ' => f"\\u${c.toInt}%04x"
      case c            => c.toString
    }.mkString("\"", "", "\"")
    keys.map { key =>
      val parts = program.sourceTypes(key) match
        case SourceType.Number(name, tpe) =>
          val kind = if tpe == Type.Bool then "bool" else if tpe.isDecimal then "decimal" else if name == "Char" then "char" else if isUnsigned(name) then "unsigned" else "whole"
          s""""kind":"$kind""""
        case SourceType.Text(_)           => """"kind":"text""""
        case SourceType.Array(_, element) => s""""kind":"array","element":${numbers(element)}"""
        case SourceType.Wrapper(_, field, tpe) => s""""kind":"wrapper","choice":["one"],"cases":[{"name":"","fields":[[${text(field)},${numbers(tpe)},0]]}]"""
        case SourceType.Other(_, _)       => """"kind":"other""""
        case SourceType.Data(_, layout, kind, cases) =>
          val shape = layouts.layout(Type.Data(layout))
          val shown = cases.zipWithIndex.map { (one, index) =>
            val fields = if index >= shape.cases.length then Nil else one.fields.zip(layouts.offsets(shape, index)).map { case ((name, key), offset) => s"[${text(name)},${numbers(key)},$offset]" }
            s"""{"name":${text(one.name)},"fields":[${fields.mkString(",")}]}"""
          }
          s""""kind":"${kind.toString.toLowerCase}","choice":${layouts.choiceOf(shape)},"cases":[${shown.mkString(",")}]"""
      s"""{"name":${text(names(key))},"size":${layouts.sizeOf(sizeType(key))._1},$parts}"""
    }.mkString("[", ",", "]")

  def definitions: String =
    // Also those that no variable has, because they can be behind a trait.
    val retained = add(program.sourceTypes.keys.toList.sorted.map(key => s"!${typeOf(key)}").mkString("!{", ", ", "}"))
    val written = unitText(retained)
    lines += s"!$unit = $written"
    val bytes = (description + "\u0000").getBytes(UTF_8)
    val flags = List(add("!{i32 2, !\"Debug Info Version\", i32 3}"), add("!{i32 7, !\"Dwarf Version\", i32 4}"))
    val all = List(
      s"@$typesName = constant [${bytes.length} x i8] c\"${Emitter.escaped(String(bytes, UTF_8))}\"",
      s"@llvm.used = appending global [1 x ptr] [ptr @$typesName], section \"llvm.metadata\"",
      "declare void @llvm.dbg.declare(metadata, metadata, metadata)",
      s"!llvm.dbg.cu = !{!$unit}",
      s"!llvm.module.flags = !{${flags.map(id => s"!$id").mkString(", ")}}"
    )
    (all ++ lines.result()).mkString("", "\n", "\n")

private object DebugInfo:
  /** `debugger/jez_lldb.py` looks for this name. */
  val typesName = "jez_debug_types"

  private def isUnsigned(number: String): Boolean = Set("Byte", "UShort", "UInt", "ULong")(number)
