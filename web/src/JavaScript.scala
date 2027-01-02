package jez

import scala.collection.mutable

import jez.core.*

/** Turns a program tree into JavaScript. This is what `Emitter` is for a computer, and follows it where it matters.
  *
  * The program works with the memory of the runtime, which is WebAssembly made of the same files in C as for a
  * computer. An address is a number. Data in place is an array of JavaScript with the index of its case and then its
  * fields, which never changes. A whole number of 64 bits is a `BigInt`.
  *
  * A page has only one thread, and can't wait in the middle of a function. So each function that can lead to a wait is a
  * generator, which `web/page/runtime.js` continues when it is time. A function that calls itself at its end is a loop.
  *
  * The source can come from anybody. Nothing of it gets into the code but numbers and texts in quotes: functions and
  * variables have numbers instead of their names.
  */
object JavaScript:
  /** The program as the body of a function that gets the runtime as `R` and returns what the runtime calls. */
  def emit(program: Program): String = JavaScript(program).all

  /** Places in an object, in bytes: the count of its references, the number that tells what it is, and for an array its
    * length and its capacity. The last one is the number of characters for a text. `runtime.c` relies on this.
    */
  private val (lengthPlace, capacityPlace, headerSize) = (8, 12, 16)

  /** What `Expr.Strong` gives if the data is freed. */
  private val nothing = "1"

  /** What the code uses of `R`. */
  private val fromRuntime = List(
    "text", "external", "allocate", "release", "newArray", "growArray", "stop", "stopAtIndex", "fround", "round", "asInt", "asUint", "roundToHalf", "toHalf", "ofHalf",
    "add32", "sub32", "mul32", "add64", "sub64", "mul64", "unsignedAdd32", "unsignedSub32", "unsignedMul32", "unsignedAdd64", "unsignedSub64", "unsignedMul64",
    "toInt", "toLong", "toUnsignedInt", "toUnsignedLong", "toSmall", "longToSingle", "unsignedToSingle", "bitsOf", "matchingBytes", "firstMatch"
  )

  private final case class Shape(layout: Layout, index: Int, firstNumber: Int, offsets: List[List[Int]], size: Int, alignment: Int, boxSizes: List[Int])

  /** How a value may be moved. */
  private enum Kind:
    /** It is the same everywhere. */
    case Steady

    /** Something can change it. */
    case Reading

    /** It does something, so it has to happen once and in order. */
    case Doing

private final class JavaScript(program: Program):
  import JavaScript.*

  private final case class Value(text: String, tpe: Type, kind: Kind)
  private type Locals = Map[String, Value]
  private val unit = Value("0", Type.Unit, Kind.Steady)

  // Types

  private val shapes = mutable.Map.empty[String, Shape]
  private val firstNumbers =
    val boxed = program.layouts.filter(_.boxed)
    boxed.map(_.name).zip(boxed.scanLeft(1)(_ + _.cases.length)).toMap
  private val indexes = program.layouts.map(_.name).zipWithIndex.toMap
  private val firstArray = program.layouts.filter(_.boxed).map(_.cases.length).sum + 1
  private def arrayNumber(element: Type) = firstArray + program.arrays.indexOf(element)
  private val linkNumber = firstArray + program.arrays.length

  private def roundUp(size: Int, alignment: Int) = (size + alignment - 1) / alignment * alignment

  private def shape(name: String): Shape = shapes.getOrElseUpdate(name, {
    val layout = program.layout(name).get
    // Before the fields of boxed data are its references and its number. The index of a case comes before the others.
    val start = if layout.boxed then 8 else if layout.cases.length > 1 then 4 else 0
    val places = layout.cases.map { fields =>
      fields.scanLeft((0, start)) { case ((_, end), field) =>
        val (size, alignment) = sizeOf(field)
        val at = roundUp(end, alignment)
        (at, at + size)
      }
    }
    val alignment = (start.min(4) :: layout.cases.flatten.map(sizeOf(_)._2)).max.max(1)
    val ends = places.map(_.last._2)
    val boxSizes = ends.map(end => (if layout.isObserved then roundUp(end, 4) + 4 else end).max(16))
    Shape(layout, indexes(name), firstNumbers.getOrElse(name, 0), places.map(_.tail.map(_._1)), roundUp(ends.maxOption.getOrElse(0), alignment), alignment, boxSizes)
  })

  private def dataOf(tpe: Type): Shape = tpe match
    case Type.Data(name) => shape(name)
    case other           => throw IllegalArgumentException(s"$other has no layout")

  /** The size and the alignment in bytes. Pointers are as in WebAssembly. */
  private def sizeOf(tpe: Type): (Int, Int) = tpe match
    case Type.Unit                 => (0, 1)
    case Type.Bool | Type.Int8     => (1, 1)
    case Type.Int16 | Type.Float16 => (2, 2)
    case Type.Int64 | Type.Float64 => (8, 8)
    case Type.Int32 | Type.Float32 | Type.Array(_) | Type.Text | Type.Weak(_) => (4, 4)
    // Boxed data can contain itself.
    case Type.Data(name) =>
      if program.layout(name).get.boxed then (4, 4)
      else
        val found = shape(name)
        (found.size, found.alignment)

  private def isInPlace(tpe: Type): Boolean = tpe match
    case Type.Data(name) => !program.layout(name).get.boxed
    case _               => false

  /** Reads what is at an address, whose text is in `at`, plus `offset`. */
  private def read(tpe: Type, at: String, offset: Int): String =
    val place = if offset == 0 then at else s"$at+$offset"
    tpe match
      case Type.Unit    => "0"
      case Type.Bool    => s"(U8[$place]!==0)"
      case Type.Int8    => s"I8[$place]"
      case Type.Int16   => s"I16[$place>>1]"
      case Type.Int64   => s"I64[$place>>3]"
      case Type.Float16 => s"ofHalf(U16[$place>>1])"
      case Type.Float32 => s"F32[$place>>2]"
      case Type.Float64 => s"F64[$place>>3]"
      case Type.Data(_) if isInPlace(tpe) => s"L${dataOf(tpe).index}($place)"
      case _ => s"I32[$place>>2]"

  private def write(tpe: Type, at: String, offset: Int, value: String): String =
    val place = if offset == 0 then at else s"$at+$offset"
    tpe match
      case Type.Unit    => ""
      case Type.Bool    => s"U8[$place]=$value?1:0;"
      case Type.Int8    => s"I8[$place]=$value;"
      case Type.Int16   => s"I16[$place>>1]=$value;"
      case Type.Int64   => s"I64[$place>>3]=$value;"
      case Type.Float16 => s"U16[$place>>1]=toHalf($value);"
      case Type.Float32 => s"F32[$place>>2]=$value;"
      case Type.Float64 => s"F64[$place>>3]=$value;"
      case Type.Data(_) if isInPlace(tpe) => s"S${dataOf(tpe).index}($place,$value);"
      case _ => s"I32[$place>>2]=$value;"

  /** Calls `keep`, `drop` or `giveUp` for everything that a value refers to. */
  private def counting(function: String, tpe: Type, value: String): String =
    if isInPlace(tpe) then s"$function${dataOf(tpe).index}($value)" else s"$function($value)"

  // Names

  private val functions = program.functions.zipWithIndex.map((function, index) => function.name -> (function, s"f$index")).toMap
  private val externals = program.externals.map(external => external.name -> external).toMap
  private val globals = program.globals.zipWithIndex.map((global, index) => global.name -> s"g$index").toMap
  private val texts = mutable.LinkedHashMap.empty[String, String]
  private val usedExternals = mutable.LinkedHashSet.empty[String]

  private def constant(text: String): String = texts.getOrElseUpdate(text, s"t${texts.size}")

  /** A text in quotes. */
  private def quoted(text: String): String =
    val out = StringBuilder("\"")
    for c <- text do
      if c >= ' ' && c <= '~' && c != '"' && c != '\\' && c != '<' then out += c
      else out ++= "\\u" ++= (0x10000 + c.toInt).toHexString.drop(1)
    (out += '"').toString

  private def external(name: String): String =
    if name.startsWith("llvm.") then instruction(name)
    else if !name.matches("[A-Za-z0-9_]+") then throw IllegalArgumentException(s"'$name' is no name of a function in C")
    else
      usedExternals += name
      s"x_$name"

  /** A function for which a processor has an instruction. */
  private def instruction(name: String): String = name match
    case s"llvm.$operation.f$size" =>
      val (found, params) = operation match
        case "fabs"                 => ("Math.abs", "x")
        case "maximum"              => ("Math.max", "x,y")
        case "minimum"              => ("Math.min", "x,y")
        case "round"                => ("round", "x")
        case "ceil" | "floor" | "sqrt" | "trunc" => (s"Math.$operation", "x")
        case _                      => throw IllegalArgumentException(s"'$name' has no form in JavaScript")
      if size == "64" then found else s"(($params)=>${if size == "32" then "fround" else "roundToHalf"}($found($params)))"
    case _ => throw IllegalArgumentException(s"'$name' has no form in JavaScript")

  /** The functions that lead to a call that can wait. */
  private val waiting: Set[String] =
    val callers = mutable.Map.empty[String, List[String]].withDefaultValue(Nil)
    for function <- program.functions do
      def look(expr: Expr): Unit =
        expr match
          case Expr.Call(name, _) => callers(name) = function.name :: callers(name)
          case _                  => ()
        expr.foreachPart(look)
      look(function.body)
    val found = mutable.Set.empty[String]
    val left = mutable.Queue.from(program.externals.filter(_.waits).map(_.name))
    while left.nonEmpty do for caller <- callers(left.dequeue()) if found.add(caller) do left += caller
    found.toSet

  // Expressions

  private final class Body(function: Function):
    private var out = StringBuilder()
    private var nextId = 0
    private var isLoop = false
    private val params = function.params.indices.map(index => s"p$index").toList

    def code: String =
      val locals = function.params.zip(params).map((param, name) => param.name -> Value(name, param.tpe, Kind.Steady)).toMap
      finish(function.body, locals)
      val star = if waiting(function.name) then "*" else ""
      val body = if isLoop then s"for(;;){\n$out}" else out.toString
      s"function$star ${functions(function.name)._2}(${params.mkString(",")}){\n$body}\n"

    private def fresh(): String =
      nextId += 1
      s"v$nextId"

    private def line(text: String): Unit = if text.nonEmpty then out ++= text += '\n'

    /** What `emit` writes, and what it returns. */
    private def apart[A](emit: => A): (String, A) =
      val before = out
      out = StringBuilder()
      val result = emit
      val written = out.toString
      out = before
      (written, result)

    /** A value with a name, which can be used several times. */
    private def named(value: Value): Value =
      if value.kind == Kind.Steady && value.text.forall(c => c.isLetterOrDigit || c == '_') then value
      else
        val name = fresh()
        line(s"const $name=${value.text};")
        Value(name, value.tpe, Kind.Steady)

    /** Evaluates from first to last. What is already read gets a name if something that follows needs lines of its own. */
    private def many(exprs: List[Expr], locals: Locals): List[Value] =
      val done = mutable.ListBuffer.empty[Value]
      for expr <- exprs do
        val (written, value) = apart(this.expr(expr, locals))
        if written.nonEmpty then
          for index <- done.indices if done(index).kind != Kind.Steady do done(index) = named(done(index))
          out ++= written
        done += value
      done.toList

    /** Values for an address. They get names if they do something, because JavaScript looks at the view of the memory
      * before it evaluates the address, and a memory that grows has new views.
      */
    private def addresses(exprs: List[Expr], locals: Locals): List[Value] =
      val values = many(exprs, locals)
      if values.exists(_.kind == Kind.Doing) then values.map(named) else values

    private def address(place: Expr, locals: Locals): Value = addresses(List(place), locals).head

    /** Does what a value does, and forgets the result. */
    private def ignore(value: Value): Unit = if value.kind == Kind.Doing then line(s"${value.text};")

    /** Writes the lines that return the value of `tree`. */
    private def finish(tree: Expr, locals: Locals): Unit = tree match
      case Expr.At(_, value) => finish(value, locals)
      case Expr.Then(first, second) =>
        ignore(expr(first, locals))
        finish(second, locals)
      case Expr.Let(name, value, body) =>
        finish(body, locals.updated(name, bound(expr(value, locals))))
      case Expr.LetMutable(name, value, body) =>
        finish(body, locals.updated(name, changeable(expr(value, locals))))
      case Expr.If(condition, yes, no) =>
        line(s"if(${expr(condition, locals).text}){")
        finish(yes, locals)
        line("}else{")
        finish(no, locals)
        line("}")
      case Expr.Call(name, args) if name == function.name =>
        isLoop = true
        val values = many(args, locals)
        // All of them still need the old ones.
        val changed = values.zip(params).filter((value, param) => value.text != param)
        val ready = if changed.length == 1 then changed.map((value, param) => (value.text, param)) else changed.map { (value, param) =>
          val name = fresh()
          line(s"const $name=${value.text};")
          (name, param)
        }
        for (value, param) <- ready do line(s"$param=$value;")
        line("continue;")
      case _ =>
        val value = expr(tree, locals)
        if value.tpe == Type.Unit then
          ignore(value)
          line("return 0;")
        else line(s"return ${value.text};")

    private def bound(value: Value): Value =
      if value.tpe == Type.Unit then
        ignore(value)
        unit
      else if value.kind == Kind.Steady then value
      else
        val name = fresh()
        line(s"const $name=${value.text};")
        Value(name, value.tpe, Kind.Steady)

    private def changeable(value: Value): Value =
      val name = fresh()
      line(s"let $name=${value.text};")
      Value(name, value.tpe, Kind.Reading)

    private def steady(text: String, tpe: Type) = Value(text, tpe, Kind.Steady)
    private def reading(text: String, tpe: Type) = Value(text, tpe, Kind.Reading)
    private def doing(text: String, tpe: Type) = Value(text, tpe, Kind.Doing)

    /** A value made of others, without anything of its own that happens or changes. */
    private def made(text: String, tpe: Type, from: Value*) = Value(text, tpe, kindOf(from*))
    private def kindOf(values: Value*): Kind =
      if values.exists(_.kind == Kind.Doing) then Kind.Doing else if values.exists(_.kind == Kind.Reading) then Kind.Reading else Kind.Steady

    /** The same for what reads the memory. */
    private def loaded(text: String, tpe: Type, from: Value*) = Value(text, tpe, if kindOf(from*) == Kind.Doing then Kind.Doing else Kind.Reading)

    private def expr(tree: Expr, locals: Locals): Value = tree match
      case Expr.UnitConst           => unit
      case Expr.BoolConst(value)    => steady(value.toString, Type.Bool)
      case Expr.Int32Const(value)   => steady(if value < 0 then s"($value)" else value.toString, Type.Int32)
      case Expr.IntConst(value)     => steady(if value < 0 then s"(${value}n)" else s"${value}n", Type.Int64)
      case Expr.Float32Const(value) => steady(decimal(value.toDouble), Type.Float32)
      case Expr.Float64Const(value) => steady(decimal(value), Type.Float64)
      case Expr.TextConst(text)     => steady(constant(text), Type.Text)
      case Expr.BytesConst(_)       => throw IllegalArgumentException("a program in the browser has no files")
      case Expr.Local(name)         => locals(name)
      case Expr.Global(name, tpe)   => reading(globals(name), tpe)
      case Expr.At(_, value)        => expr(value, locals)

      case Expr.Let(name, value, body)        => expr(body, locals.updated(name, bound(expr(value, locals))))
      case Expr.LetMutable(name, value, body) => expr(body, locals.updated(name, changeable(expr(value, locals)))) match
        // Its name ends here, so the value must not change any more.
        case value if value.kind == Kind.Reading => bound(value)
        case value                               => value
      case Expr.Assign(name, value) =>
        val assigned = expr(value, locals)
        line(s"${locals(name).text}=${assigned.text};")
        unit
      case Expr.Then(first, second) =>
        ignore(expr(first, locals))
        expr(second, locals)

      case Expr.If(condition, yes, no) =>
        val chosen = expr(condition, locals)
        val (yesLines, yesValue) = apart(expr(yes, locals))
        val (noLines, noValue) = apart(expr(no, locals))
        if yesLines.isEmpty && noLines.isEmpty && yesValue.tpe != Type.Unit then
          val text =
            if noValue.text == "false" then s"(${chosen.text}&&${yesValue.text})"
            else if yesValue.text == "true" then s"(${chosen.text}||${noValue.text})"
            else s"(${chosen.text}?${yesValue.text}:${noValue.text})"
          made(text, yesValue.tpe, chosen, yesValue, noValue)
        else
          val isUnit = yesValue.tpe == Type.Unit
          val name = fresh()
          if !isUnit then line(s"let $name;")
          def branch(lines: String, value: Value): String =
            lines + (if isUnit then (if value.kind == Kind.Doing then s"${value.text};\n" else "") else s"$name=${value.text};\n")
          val (first, second) = (branch(yesLines, yesValue), branch(noLines, noValue))
          if first.isEmpty then line(s"if(!${chosen.text}){\n$second}")
          else line(s"if(${chosen.text}){\n$first}" + (if second.isEmpty then "" else s"else{\n$second}"))
          if isUnit then unit else steady(name, yesValue.tpe)

      case Expr.While(condition, body) =>
        val (before, value) = apart(expr(condition, locals))
        val (lines, _) = apart(ignore(expr(body, locals)))
        if before.isEmpty then line(s"while(${value.text}){\n$lines}")
        else line(s"for(;;){\n${before}if(!${value.text})break;\n$lines}")
        unit

      case Expr.Binary(op, left, right) =>
        val List(first, second) = many(List(left, right), locals): @unchecked
        made(binary(op, first.tpe, first.text, second.text), if op.isComparison then Type.Bool else first.tpe, first, second)

      case Expr.Checked(op, left, right, message) =>
        val List(first, second) = many(List(left, right), locals): @unchecked
        val size = if first.tpe == Type.Int64 then "64" else "32"
        val name = s"${op.toString.head.toLower}${op.toString.tail}$size"
        doing(s"$name(${first.text},${second.text},${quoted(message)})", first.tpe)

      case Expr.Convert(value, to, isUnsigned) =>
        val from = expr(value, locals)
        made(convert(from, to, isUnsigned), to, from)

      case Expr.Call(name, args) =>
        val values = many(args, locals).map(_.text).mkString("(", ",", ")")
        externals.get(name) match
          case Some(found) =>
            val call = if found.waits then s"(yield* ${external(name)}$values)" else s"${external(name)}$values"
            doing(if found.result == Type.Bool then s"($call!==0)" else call, found.result)
          case None =>
            val (called, text) = functions(name)
            doing(if waiting(name) then s"(yield* $text$values)" else s"$text$values", called.result)

      case Expr.Make(name, caseIndex, fields) =>
        val (found, tpe) = (shape(name), Type.Data(name))
        val values = many(fields, locals)
        if !found.layout.boxed then
          if fields.isEmpty then steady(s"E${found.index}[$caseIndex]", tpe)
          else made((caseIndex.toString :: values.map(_.text)).mkString("[", ",", "]"), tpe, values*)
        else if fields.isEmpty then steady((caseIndex * 2 + 1).toString, tpe)
        else doing(s"M${found.index}_$caseIndex(${values.map(_.text).mkString(",")})", tpe)

      case Expr.Field(place, caseIndex, index) =>
        val data = address(place, locals)
        val found = dataOf(data.tpe)
        val tpe = found.layout.cases(caseIndex)(index)
        if found.layout.boxed then loaded(read(tpe, data.text, found.offsets(caseIndex)(index)), tpe, data)
        else made(s"${data.text}[${index + 1}]", tpe, data)
      case Expr.Load(place, caseIndex, index) =>
        val data = address(place, locals)
        val found = dataOf(data.tpe)
        val tpe = found.layout.cases(caseIndex)(index)
        loaded(read(tpe, data.text, found.offsets(caseIndex)(index)), tpe, data)
      case Expr.Store(place, caseIndex, index, value) =>
        val List(stored, data) = addresses(List(value, place), locals): @unchecked
        val written = bound(stored)
        line(write(written.tpe, data.text, dataOf(data.tpe).offsets(caseIndex)(index), written.text))
        unit
      case Expr.CaseOf(place) =>
        val data = address(place, locals)
        val found = dataOf(data.tpe)
        if found.layout.cases.length == 1 then
          ignore(data)
          steady("0", Type.Int32)
        else if !found.layout.boxed then made(s"${data.text}[0]", Type.Int32, data)
        else if found.layout.cases.forall(_.nonEmpty) then loaded(s"(I32[${data.text}+4>>2]-${found.firstNumber})", Type.Int32, data)
        else
          val name = named(data).text
          reading(s"($name&1?$name>>1:I32[$name+4>>2]-${found.firstNumber})", Type.Int32)

      case Expr.WeakTo(place) =>
        val data = expr(place, locals)
        val found = dataOf(data.tpe)
        doing(s"weakTo(${data.text},${found.boxSizes.head - 4})", Type.Weak(found.layout.name))
      case Expr.WeakToNothing(layout) => steady("linkToNothing", Type.Weak(layout))
      case Expr.Strong(place) =>
        val link = expr(place, locals)
        val Type.Weak(layout) = link.tpe: @unchecked
        doing(s"strong(${link.text})", Type.Data(layout))
      case Expr.Exists(place) =>
        val data = expr(place, locals)
        made(s"(${data.text}!==$nothing)", Type.Bool, data)

      case Expr.NewArray(element, capacity, isFull) =>
        val room = named(expr(capacity, locals))
        doing(s"newArray(${room.text},${sizeOf(element)._1},${arrayNumber(element)},${if isFull then room.text else "0"})", Type.Array(element))
      case Expr.Append(name, value) =>
        val added = bound(expr(value, locals))
        val array = locals(name)
        val Type.Array(element) = array.tpe: @unchecked
        append(element, added, array.text)(grown => s"${array.text}=$grown;")
        unit
      case Expr.AppendTo(place, caseIndex, index, value) =>
        val List(first, second) = addresses(List(value, place), locals): @unchecked
        val (added, data) = (bound(first), named(second))
        val offset = dataOf(data.tpe).offsets(caseIndex)(index)
        val name = fresh()
        val tpe = Type.Array(added.tpe)
        line(s"let $name=${read(tpe, data.text, offset)};")
        append(added.tpe, added, name)(grown => s"$name=$grown;${write(tpe, data.text, offset, name)}")
        unit
      case Expr.Resize(place, length) =>
        val List(size, array) = addresses(List(length, place), locals): @unchecked
        line(s"I32[${array.text}+$lengthPlace>>2]=${size.text};")
        unit
      case Expr.IsOnly(place) =>
        val data = address(place, locals)
        loaded(s"(I32[${data.text}>>2]===1)", Type.Bool, data)
      case Expr.AddressOf(place) =>
        val data = expr(place, locals)
        if program.session.isDefined then doing(s"${external("jez_keep_identity")}(${data.text})", Type.Int64) else made(s"BigInt(${data.text})", Type.Int64, data)
      case Expr.Length(place) =>
        val data = address(place, locals)
        loaded(s"I32[${data.text}+${if data.tpe == Type.Text then capacityPlace else lengthPlace}>>2]", Type.Int32, data)
      case Expr.ByteLength(place) =>
        val data = address(place, locals)
        loaded(s"I32[${data.text}+$lengthPlace>>2]", Type.Int32, data)
      case Expr.ByteAt(place, index) =>
        val List(text, at) = addresses(List(place, index), locals): @unchecked
        loaded(s"U8[${text.text}+$headerSize+${number(at)}]", Type.Int32, text, at)
      case Expr.Element(place, index) =>
        val List(array, at) = addresses(List(place, index), locals): @unchecked
        val Type.Array(element) = array.tpe: @unchecked
        loaded(read(element, elementAt(array.text, element, at), headerSize), element, array, at)
      case Expr.SetElement(place, index, value) =>
        val List(at, stored, array) = addresses(List(index, value, place), locals): @unchecked
        val List(where, written) = List(at, stored).map(bound): @unchecked
        line(write(written.tpe, elementAt(array.text, written.tpe, where), headerSize, written.text))
        unit
      case Expr.Vacate(place, index) =>
        val List(at, array) = addresses(List(index, place), locals): @unchecked
        val Type.Array(element) = array.tpe: @unchecked
        if program.isCounted(element) then line(write(element, elementAt(array.text, element, bound(at)), headerSize, blank(element)))
        unit
      case Expr.MatchingBytes(place, index, byte) =>
        val List(array, at, wanted) = many(List(place, index, byte), locals): @unchecked
        loaded(s"matchingBytes(${elementAt(array.text, Type.Int64, at)}+$headerSize,${wanted.text})", Type.Int64, array, at, wanted)
      case Expr.FirstMatch(value) =>
        val bits = expr(value, locals)
        made(s"firstMatch(${bits.text})", Type.Int32, bits)
      case Expr.TrailingZeros(value) =>
        val bits = named(expr(value, locals))
        made(s"(31-Math.clz32(${bits.text}&-${bits.text}))", Type.Int32, bits)
      case Expr.Bits(value) =>
        val from = expr(value, locals)
        made(s"bitsOf(${from.text})", Type.Int64, from)
      case Expr.Same(left, right) =>
        val List(first, second) = many(List(left, right), locals): @unchecked
        made(s"(${first.text}===${second.text})", Type.Bool, first, second)

      case Expr.Keep(value) =>
        val kept = expr(value, locals)
        if program.isCounted(kept.tpe) then doing(counting("keep", kept.tpe, kept.text), kept.tpe) else kept
      case Expr.Drop(value) =>
        val dropped = expr(value, locals)
        if program.isCounted(dropped.tpe) then line(s"${counting("drop", dropped.tpe, dropped.text)};") else ignore(dropped)
        unit
      case Expr.Open(name, caseIndex, names, body, _) => expr(body, open(name, caseIndex, names, locals))

      case Expr.Write(value, isUnsigned) =>
        val written = expr(value, locals)
        def call(name: String, text: String) = line(s"${external(s"jez_write_$name")}($text);")
        written.tpe match
          case Type.Bool              => call("bool", written.text)
          case Type.Float16           => call("float16", written.text)
          case Type.Float32           => call("float32", written.text)
          case Type.Float64           => call("float64", written.text)
          case whole if whole.isWhole => call(if isUnsigned then "uint64" else "int64", convert(written, Type.Int64, isUnsigned))
          case other                  => throw IllegalArgumentException(s"$other can't be written")
        unit
      case Expr.WriteText(text) =>
        line(s"${external("jez_write_string")}(${constant(text)});")
        unit
      case Expr.WriteIdentity(place) =>
        line(s"${external("jez_write_identity")}(${expr(place, locals).text});")
        unit
      // There is only one thread.
      case Expr.Share(place) =>
        ignore(expr(place, locals))
        unit
      case Expr.Stop(message) =>
        line(s"stop(${quoted(message)});")
        unit
      case Expr.StopAtIndex(message, index, size) =>
        val List(at, limit) = many(List(index, size), locals): @unchecked
        line(s"stopAtIndex(${quoted(message)},${at.text},${limit.text});")
        unit

      case Expr.Return(_, _) | Expr.Take(_, _) | Expr.Put(_, _, _) | Expr.SmallArray(_, _) | Expr.MakeIn(_, _, _, _, _, _) | Expr.FreeRoom(_, _) =>
        throw IllegalArgumentException(s"${tree.productPrefix} has no form in JavaScript")

    /** Gives names to fields, which now belong to them, and gives up the data. */
    private def open(name: String, caseIndex: Int, names: List[(String, Int)], locals: Locals): Locals =
      val data = named(locals(name))
      val found = dataOf(data.tpe)
      val fields = found.layout.cases(caseIndex)
      def field(index: Int) = if found.layout.boxed then read(fields(index), data.text, found.offsets(caseIndex)(index)) else s"${data.text}[${index + 1}]"
      val values = names.map((name, index) => name -> bound(reading(field(index), fields(index))))
      val unused = fields.indices.filter(index => !names.exists(_._2 == index) && program.isCounted(fields(index)))
      val dropped = unused.map(index => s"${counting("drop", fields(index), field(index))};").mkString
      if !found.layout.boxed then line(dropped)
      else
        val kept = values.map(_._2).filter(value => program.isCounted(value.tpe)).map(value => s"${counting("keep", value.tpe, value.text)};").mkString
        line(s"if(I32[${data.text}>>2]===1){${ending(found, caseIndex, data.text)}$dropped${unlinking(found, caseIndex, data.text, "drop")}release(${data.text},${found.boxSizes(caseIndex)});}else{${kept}I32[${data.text}>>2]--;}")
      locals ++ values

    private def append(element: Type, added: Value, array: String)(change: String => String): Unit =
      val size = sizeOf(element)._1
      val length = fresh()
      line(s"const $length=I32[$array+$lengthPlace>>2];")
      line(s"if($length===I32[$array+$capacityPlace>>2]){${change(s"growArray($array,$size)")}}")
      line(write(element, elementAt(array, element, steady(length, Type.Int32)), headerSize, added.text))
      line(s"I32[$array+$lengthPlace>>2]=$length+1;")

    private def elementAt(array: String, element: Type, index: Value): String = sizeOf(element)._1 match
      case 0    => array
      case 1    => s"$array+${number(index)}"
      case size => s"$array+${number(index)}*$size"

    /** An index as a number of JavaScript. */
    private def number(index: Value): String = if index.tpe == Type.Int64 then s"Number(${index.text})" else index.text

  /** A value without references. */
  private def blank(tpe: Type): String = tpe match
    case Type.Int64 => "0n"
    case Type.Bool  => "false"
    case Type.Data(_) if isInPlace(tpe) => ("0" :: dataOf(tpe).layout.cases.headOption.getOrElse(Nil).map(blank)).mkString("[", ",", "]")
    case _ if program.isCounted(tpe)    => nothing
    case _                              => "0"

  private def decimal(value: Double): String =
    if value.isNaN then "NaN"
    else if value.isInfinite then (if value > 0 then "Infinity" else "(-Infinity)")
    else if value < 0 || 1 / value < 0 then s"(-${-value})"
    else value.toString

  /** Cuts the result of an operation to the size of its type. */
  private def cut(tpe: Type, text: String): String = tpe match
    case Type.Int8    => s"($text<<24>>24)"
    case Type.Int16   => s"($text<<16>>16)"
    case Type.Int32   => s"($text|0)"
    case Type.Int64   => s"asInt(64,$text)"
    case Type.Float16 => s"roundToHalf($text)"
    case Type.Float32 => s"fround($text)"
    case _            => s"($text)"

  /** All bits of a whole number count for its value. */
  private def unsigned(tpe: Type, text: String): String = tpe match
    case Type.Int8  => s"($text&255)"
    case Type.Int16 => s"($text&65535)"
    case Type.Int64 => s"asUint(64,$text)"
    case _          => s"($text>>>0)"

  private def binary(op: BinaryOp, tpe: Type, left: String, right: String): String =
    val isLong = tpe == Type.Int64
    def whole(text: String) = cut(tpe, s"($text)")
    op match
      case BinaryOp.WrappingAdd  => whole(s"$left+$right")
      case BinaryOp.WrappingSub  => whole(s"$left-$right")
      case BinaryOp.WrappingMul  => if isLong then whole(s"$left*$right") else cut(tpe, s"Math.imul($left,$right)")
      case BinaryOp.WrappingDiv  => whole(s"$left/$right")
      case BinaryOp.Rem          => whole(s"$left%$right")
      case BinaryOp.UnsignedDiv  => whole(s"${unsigned(tpe, left)}/${unsigned(tpe, right)}")
      case BinaryOp.UnsignedRem  => whole(s"${unsigned(tpe, left)}%${unsigned(tpe, right)}")
      case BinaryOp.And          => if tpe == Type.Bool then s"($left&&$right)" else s"($left&$right)"
      case BinaryOp.Or           => if tpe == Type.Bool then s"($left||$right)" else s"($left|$right)"
      case BinaryOp.Xor          => s"($left^$right)"
      case BinaryOp.ShiftLeft    => if isLong then whole(s"$left<<($right&63n)") else whole(s"$left<<$right")
      case BinaryOp.SignedShiftRight   => if isLong then s"($left>>($right&63n))" else s"($left>>$right)"
      case BinaryOp.UnsignedShiftRight => if isLong then whole(s"${unsigned(tpe, left)}>>($right&63n)") else whole(s"${unsigned(tpe, left)}>>>$right")
      case BinaryOp.DecimalAdd   => cut(tpe, s"($left+$right)")
      case BinaryOp.DecimalSub   => cut(tpe, s"($left-$right)")
      case BinaryOp.DecimalMul   => cut(tpe, s"($left*$right)")
      case BinaryOp.DecimalDiv   => cut(tpe, s"($left/$right)")
      case BinaryOp.DecimalRem   => cut(tpe, s"($left%$right)")
      case BinaryOp.Equal | BinaryOp.DecimalEqual       => s"($left===$right)"
      case BinaryOp.NotEqual | BinaryOp.DecimalNotEqual => s"($left!==$right)"
      case BinaryOp.SignedLess | BinaryOp.DecimalLess               => s"($left<$right)"
      case BinaryOp.SignedLessOrEqual | BinaryOp.DecimalLessOrEqual => s"($left<=$right)"
      case BinaryOp.SignedGreater | BinaryOp.DecimalGreater         => s"($left>$right)"
      case BinaryOp.SignedGreaterOrEqual | BinaryOp.DecimalGreaterOrEqual => s"($left>=$right)"
      case BinaryOp.UnsignedLess => s"(${unsigned(tpe, left)}<${unsigned(tpe, right)})"

  private def convert(from: Value, to: Type, isUnsigned: Boolean): String =
    val text = from.text
    (from.tpe, to) match
      case (same, _) if same == to => text
      case (Type.Int64, _) if to.isWhole => if to == Type.Int32 then s"Number(asInt(32,$text))" else cut(to, s"Number(asInt(32,$text))")
      case (whole, Type.Int64) if whole.isWhole => s"BigInt(${if isUnsigned then unsigned(whole, text) else text})"
      case (whole, _) if whole.isWhole && to.isWhole => if isUnsigned || sizeOf(whole)._1 > sizeOf(to)._1 then cut(to, if isUnsigned then unsigned(whole, text) else text) else text
      case (Type.Int64, Type.Float32) => s"${if isUnsigned then "unsignedToSingle" else "longToSingle"}($text)"
      case (Type.Int64, Type.Float16) => s"roundToHalf(Number(${if isUnsigned then unsigned(Type.Int64, text) else text}))"
      case (Type.Int64, _)            => s"Number(${if isUnsigned then unsigned(Type.Int64, text) else text})"
      case (whole, _) if whole.isWhole => cut(to, if isUnsigned then unsigned(whole, text) else text)
      case (_, _) if to.isDecimal      => if sizeOf(from.tpe)._1 < sizeOf(to)._1 then text else cut(to, text)
      case (_, Type.Int64)             => s"${if isUnsigned then "toUnsignedLong" else "toLong"}($text)"
      case (_, Type.Int32)             => s"${if isUnsigned then "toUnsignedInt" else "toInt"}($text)"
      case (_, _)                      => s"toSmall($text,${sizeOf(to)._1 * 8},$isUnsigned)"

  // What each type of data needs

  /** Calls the `ending` of an object that is about to be freed, while it still holds its fields. */
  private def ending(shape: Shape, caseIndex: Int, data: String): String =
    shape.layout.ending.fold("")(name => s"${external(name)}(${read(shape.layout.cases(caseIndex).head, data, shape.offsets(caseIndex).head)});")

  private def unlinking(shape: Shape, caseIndex: Int, data: String, giveUp: String): String =
    if !shape.layout.isObserved then "" else s"{const l=I32[$data+${shape.boxSizes(caseIndex) - 4}>>2];if(l!==0){I32[l+8>>2]=0;$giveUp(l);}}"

  private def helpers(layout: Layout): String =
    val found = shape(layout.name)
    val index = found.index
    val cases = layout.cases.zipWithIndex
    if layout.boxed then
      cases.collect { case (fields, caseIndex) if fields.nonEmpty =>
        val names = fields.indices.map(field => s"a$field")
        val stored = fields.zip(names).zip(found.offsets(caseIndex)).map { case ((tpe, name), offset) => write(tpe, "p", offset, name) }.mkString
        val link = if layout.isObserved then s"I32[p+${found.boxSizes(caseIndex) - 4}>>2]=0;" else ""
        s"function M${index}_$caseIndex(${names.mkString(",")}){const p=allocate(${found.boxSizes(caseIndex)});I32[p>>2]=1;I32[p+4>>2]=${found.firstNumber + caseIndex};$stored${link}return p;}\n"
      }.mkString
    else
      val hasIndex = layout.cases.length > 1
      def each(use: (Int, List[Type]) => String): String =
        val all = cases.map((fields, caseIndex) => (caseIndex, use(caseIndex, fields)))
        if !hasIndex then all.map(_._2).mkString
        else all.filter(_._2.nonEmpty).map((caseIndex, text) => s"case $caseIndex:$text").mkString("switch(c){", "", "}")
      val load = each { (caseIndex, fields) =>
        if fields.isEmpty then s"return E$index[$caseIndex];"
        else (caseIndex.toString :: fields.zip(found.offsets(caseIndex)).map((tpe, offset) => read(tpe, "p", offset))).mkString("return [", ",", "];")
      }
      val store = each { (caseIndex, fields) =>
        val lines = fields.zip(found.offsets(caseIndex)).zipWithIndex.map { case ((tpe, offset), field) => write(tpe, "p", offset, s"v[${field + 1}]") }.mkString
        if lines.isEmpty then "" else s"${lines}return;"
      }
      def count(function: String) = each { (_, fields) =>
        fields.zipWithIndex.collect { case (tpe, field) if program.isCounted(tpe) => s"${counting(function, tpe, s"v[${field + 1}]")};" } match
          case Nil   => ""
          case lines => lines.mkString + "break;"
      }
      val counted =
        if !program.isCounted(Type.Data(layout.name)) then ""
        else
          List("keep", "drop", "giveUp").map { function =>
            val body = if hasIndex then count(function) else count(function).stripSuffix("break;")
            s"function $function$index(v){${if hasIndex then "const c=v[0];" else ""}$body${if function == "keep" then "return v;" else ""}}\n"
          }.mkString
      val empty = s"const E$index=[${layout.cases.indices.map(caseIndex => s"[$caseIndex]").mkString(",")}];\n"
      val (readIndex, writeIndex) = if hasIndex then ("const c=I32[p>>2];", "const c=v[0];I32[p>>2]=c;") else ("", "")
      s"${empty}function L$index(p){$readIndex$load}\nfunction S$index(p,v){$writeIndex$store}\n$counted"

  /** Frees an object, and then all others that only it kept alive. They wait in a list, so that long chains don't need a deep stack. */
  private def freeing: String =
    val boxed =
      for
        layout <- program.layouts if layout.boxed
        (fields, caseIndex) <- layout.cases.zipWithIndex if fields.nonEmpty
      yield
        val found = shape(layout.name)
        val dropped = fields.zip(found.offsets(caseIndex)).collect { case (tpe, offset) if program.isCounted(tpe) => s"${counting("giveUp", tpe, read(tpe, "p", offset))};" }.mkString
        s"case ${found.firstNumber + caseIndex}:${ending(found, caseIndex, "p")}$dropped${unlinking(found, caseIndex, "p", "giveUp")}release(p,${found.boxSizes(caseIndex)});break;\n"
    val arrays = program.arrays.map { element =>
      val size = sizeOf(element)._1
      val dropped =
        if !program.isCounted(element) then ""
        else s"for(let i=0,n=I32[p+$lengthPlace>>2];i<n;i++)${counting("giveUp", element, read(element, s"p+i*$size", headerSize))};"
      s"case ${arrayNumber(element)}:${dropped}release(p,$headerSize+I32[p+$capacityPlace>>2]*$size);break;\n"
    }
    s"""function free(p){
       |const start=dead.length;
       |for(;;){
       |switch(I32[p+4>>2]){
       |case 0:release(p,$headerSize+I32[p+$lengthPlace>>2]);break;
       |case $linkNumber:release(p,16);break;
       |${boxed.mkString}${arrays.mkString}}
       |if(dead.length===start)return;
       |p=dead.pop();
       |}
       |}
       |""".stripMargin

  /** The values that `jez repl` keeps lie at the places `K` while `keep.c` reads and writes them. */
  private val kept = program.session.map { session =>
    KeptTable(program, session, new DataPlaces:
      def sizeOf(tpe: Type): Int = JavaScript.this.sizeOf(tpe)._1
      def offsets(layout: Layout, caseIndex: Int): List[Int] = shape(layout.name).offsets(caseIndex)
      def boxSize(layout: Layout, caseIndex: Int): Int = shape(layout.name).boxSizes(caseIndex)
      def linkOffset(layout: Layout, caseIndex: Int): Int = shape(layout.name).boxSizes(caseIndex) - 4
      def firstNumber(layout: Layout): Int = shape(layout.name).firstNumber
      def choiceIn(layout: Layout): (String, List[Int]) = if layout.cases.length > 1 then ("index", List(0, 4)) else ("one", Nil)
      def arrayNumber(element: Type): Int = JavaScript.this.arrayNumber(element)
      def linkNumber: Int = JavaScript.this.linkNumber
    )
  }

  private def loading: String = kept.zip(program.session).fold("") { (table, session) =>
    val largest = program.layouts.map(layout => sizeOf(Type.Data(layout.name))._1).maxOption.getOrElse(0)
    val loaded = table.globals.zipWithIndex.collect { case (global, index) if session.loaded(global.name) => s"${globals(global.name)}=${read(global.tpe, s"K[$index]", 0)};\n" }
    s"K=R.keepLoad([${table.numbers.mkString(",")}],${quoted(table.names)},[${table.globals.map(global => sizeOf(global.tpe)._1).mkString(",")}],${program.layouts.length},$largest);\n${loaded.mkString}"
  }

  private def saving: String = kept.zip(program.session).fold("") { (table, session) =>
    table.globals.zipWithIndex.collect { case (global, index) if !session.code(global.name) => write(global.tpe, s"K[$index]", 0, globals(global.name)) + "\n" }.mkString + "R.keepSave(status);\n"
  }

  def all: String =
    val bodies = program.functions.map(Body(_).code).mkString
    val free = freeing
    val kinds = program.layouts.map(helpers).mkString
    def call(name: String, args: String) = if waiting(name) then s"(yield* ${functions(name)._2}($args))" else s"${functions(name)._2}($args)"
    def isNew(global: Global) = !program.session.exists(one => one.loaded(global.name) || one.code(global.name))
    val starts = loading + program.globals.filter(isNew).map(global => s"${globals(global.name)}=${call(global.start, "")};\n").mkString
    val ends = saving + program.globals.reverse.filter(global => program.isCounted(global.tpe) && !program.session.exists(_.code(global.name))).map(global => s"${counting("drop", global.tpe, globals(global.name))};\n").mkString
    val result = if functions(program.entry)._1.result == Type.Unit then s"${call(program.entry, "")};return 0;" else s"return Number(asInt(32,${call(program.entry, "")}));"
    val imported = JavaScript.fromRuntime.mkString("const {", ",", "}=R;\n")
    val constants = texts.map((text, name) => s"const $name=text(${quoted(text)});\n").mkString
    val called = usedExternals.map(name => s"const x_$name=external(${quoted(name)},${externals.get(name).exists(_.waits)});\n").mkString
    s""""use strict";
       |let I8,U8,I16,U16,I32,F32,F64,I64;
       |R.onMemory((b)=>{I8=new Int8Array(b);U8=new Uint8Array(b);I16=new Int16Array(b);U16=new Uint16Array(b);I32=new Int32Array(b);F32=new Float32Array(b);F64=new Float64Array(b);I64=new BigInt64Array(b);});
       |$imported$called$constants${globals.values.toList.sorted.map(name => s"let $name;\n").mkString}${if kept.isDefined then "let K;\n" else ""}const linkToNothing=allocate(16);I32[linkToNothing>>2]=1;I32[linkToNothing+4>>2]=$linkNumber;I32[linkToNothing+8>>2]=0;
       |const dead=[];
       |function keep(p){if(!(p&1))I32[p>>2]++;return p;}
       |function drop(p){if(!(p&1)&&--I32[p>>2]===0)free(p);}
       |function giveUp(p){if(!(p&1)&&--I32[p>>2]===0)dead.push(p);}
       |function strong(l){const p=I32[l+8>>2];return p===0?$nothing:keep(p);}
       |function weakTo(p,at){let l=I32[p+at>>2];if(l===0){l=allocate(16);I32[l>>2]=1;I32[l+4>>2]=$linkNumber;I32[l+8>>2]=p;I32[p+at>>2]=l;}I32[l>>2]++;return l;}
       |$free$kinds${bodies}return {
       |start:function*(){
       |$starts},
       |main:function*(){$result},
       |end(status){
       |$ends},
       |drop,
       |runTask:${program.taskRunner.fold("null")(name => s"function*(task){${call(name, "task")};}")},
       |};
       |""".stripMargin
