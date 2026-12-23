package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable

import jez.core.*

/** Turns a program tree into LLVM's text format. The tree must have passed
  * [[jez.core.Checker]].
  */
object Emitter:

  /** With `checkMemory`, all memory goes through functions in `runtime.c` that find mistakes. */
  def emit(program: Program, checkMemory: Boolean = false): String =
    val texts = Texts()
    val layouts = Layouts(program)
    val functions = program.functions.map(f => FunctionEmitter(program, layouts, texts, checkMemory).emit(f))
    val counting = if program.layouts.exists(_.boxed) then List(references, freeLists, FunctionEmitter(program, layouts, texts, checkMemory).freeing) else Nil
    (List(layouts.definitions) ++ functions ++ counting ++ List(entryPoint(program), texts.definitions, declarations)).mkString("\n")

  /** The C `main` that the operating system starts. An `Int64` result of the
    * entry function becomes the exit status, of which Unix keeps only the
    * lowest 8 bits.
    */
  private def entryPoint(program: Program): String =
    val entry = symbol(program.entry)
    val body =
      if program.functions.exists(f => f.name == program.entry && f.result == Type.Unit) then
        s"""  %result = call {} $entry()
           |  ret i32 0""".stripMargin
      else
        s"""  %result = call i64 $entry()
           |  %status = trunc i64 %result to i32
           |  ret i32 %status""".stripMargin
    s"define i32 @main() {\nentry:\n$body\n}\n"

  /** LLVM's own functions, and those in `runtime.c`. */
  private val declarations: String =
    val checked =
      for op <- List("sadd", "ssub", "smul"); size <- List("i32", "i64")
      yield s"declare {$size, i1} @llvm.$op.with.overflow.$size($size, $size)"
    val toWhole =
      for to <- List("i32", "i64"); (from, name) <- List("float" -> "f32", "double" -> "f64")
      yield s"declare $to @llvm.fptosi.sat.$to.$name($from)"
    val runtime = List(
      "declare void @jez_write_text(ptr, i64)",
      "declare void @jez_write_bool(i1 zeroext)",
      "declare void @jez_write_int64(i64)",
      "declare void @jez_write_identity(ptr)",
      "declare void @jez_write_float32(float)",
      "declare void @jez_write_float64(double)",
      "declare void @jez_stop(ptr, i64) cold noreturn",
      "declare noalias nonnull ptr @jez_allocate(i64)",
      "declare void @jez_release(ptr)",
      "declare noalias nonnull ptr @jez_refill(i64) cold",
      "declare void @jez_grow_dead() cold",
      s"@jez_free_lists = external global [${largestClass + 1} x ptr]",
      "@jez_dead_start = external global ptr",
      "@jez_dead_top = external global ptr",
      "@jez_dead_end = external global ptr"
    )
    (checked ++ toWhole ++ runtime).mkString("", "\n", "\n")

  /** Objects of up to 256 bytes have a size class for every 16 bytes. `runtime.c` relies on this. */
  private[llvm] val largestClass = 16

  /** Counts references. An odd address is no reference but a case without
    * fields, which needs no memory. `jez_give_up` is for references inside data
    * that is being freed. It only remembers what else has to be freed, so that
    * freeing long chains of data doesn't recurse.
    */
  private val references: String =
    def change(name: String, by: Int, whenZero: String): String =
      val zeroTest =
        if whenZero.isEmpty then "  br label %done"
        else
          s"""  %is_dead = icmp eq i32 %new, 0
             |  br i1 %is_dead, label %dead, label %done
             |dead:
             |  call void $whenZero(ptr %data)
             |  br label %done""".stripMargin
      s"""define internal void $name(ptr %data) alwaysinline {
         |  %address = ptrtoint ptr %data to i64
         |  %is_plain = trunc i64 %address to i1
         |  br i1 %is_plain, label %done, label %counted
         |counted:
         |  %old = load i32, ptr %data
         |  %new = add i32 %old, $by
         |  store i32 %new, ptr %data
         |$zeroTest
         |done:
         |  ret void
         |}
         |""".stripMargin
    List(
      change("@jez_keep", 1, ""),
      change("@jez_drop", -1, "@jez_free"),
      change("@jez_give_up", -1, "@jez_push_dead"),
      """define internal void @jez_push_dead(ptr %data) alwaysinline {
        |  %top = load ptr, ptr @jez_dead_top
        |  %end = load ptr, ptr @jez_dead_end
        |  %is_full = icmp eq ptr %top, %end
        |  br i1 %is_full, label %grow, label %push
        |grow:
        |  call void @jez_grow_dead()
        |  br label %push
        |push:
        |  %place = load ptr, ptr @jez_dead_top
        |  store ptr %data, ptr %place
        |  %next = getelementptr inbounds ptr, ptr %place, i64 1
        |  store ptr %next, ptr @jez_dead_top
        |  ret void
        |}
        |""".stripMargin
    ).mkString("\n")

  /** Hands out and takes back the memory of small objects. Each size class has
    * a list of free objects, linked through their first bytes.
    */
  private val freeLists: String =
    """define internal ptr @jez_new(i64 %class) alwaysinline {
      |  %list = getelementptr inbounds ptr, ptr @jez_free_lists, i64 %class
      |  %first = load ptr, ptr %list
      |  %is_empty = icmp eq ptr %first, null
      |  br i1 %is_empty, label %refill, label %take
      |refill:
      |  %fresh = call ptr @jez_refill(i64 %class)
      |  ret ptr %fresh
      |take:
      |  %next = load ptr, ptr %first
      |  store ptr %next, ptr %list
      |  ret ptr %first
      |}
      |
      |define internal void @jez_recycle(ptr %data, i64 %class) alwaysinline {
      |  %list = getelementptr inbounds ptr, ptr @jez_free_lists, i64 %class
      |  %first = load ptr, ptr %list
      |  store ptr %first, ptr %data
      |  store ptr %data, ptr %list
      |  ret void
      |}
      |""".stripMargin

  /** The prefix keeps program functions apart from `main` and the C library. */
  private[llvm] def symbol(name: String): String = s"@\"jez.${escaped(name)}\""

  private[llvm] def escaped(text: String): String =
    text.getBytes(UTF_8).map { byte =>
      val char = (byte & 0xff).toChar
      if char < 128 && (char.isLetterOrDigit || char == '_' || char == '.') then char.toString
      else f"\\${byte & 0xff}%02X"
    }.mkString

/** How data is laid out in LLVM.
  *
  * Data in place is an LLVM struct. If there are several cases, it starts with
  * the case's index, and fields of different cases share a slot if their types
  * allow it. Slots that the current case doesn't use hold a value without
  * references, so that counting doesn't have to look at the case.
  *
  * Boxed data is an address of a struct with the reference count, the case's
  * number and the fields. The number is unique in the program.
  */
private final class Layouts(program: Program):
  import Emitter.escaped

  final case class InPlace(slots: List[Type], slotOf: List[List[Int]], hasIndex: Boolean)

  private val inPlace = mutable.Map.empty[String, InPlace]

  /** The number of the first case of each boxed layout. */
  private val firstNumbers: Map[String, Int] =
    val boxed = program.layouts.filter(_.boxed)
    boxed.map(_.name).zip(boxed.scanLeft(0)(_ + _.cases.length)).toMap

  def layout(tpe: Type): Layout = tpe match
    case Type.Data(name) => program.layout(name).get
    case other           => throw IllegalArgumentException(s"$other has no layout")

  def number(layout: Layout, caseIndex: Int): Int = firstNumbers(layout.name) + caseIndex

  def typeName(tpe: Type): String = tpe match
    case Type.Unit    => "{}"
    case Type.Bool    => "i1"
    case Type.Int32   => "i32"
    case Type.Int64   => "i64"
    case Type.Float32 => "float"
    case Type.Float64 => "double"
    case Type.Data(name) => if layout(tpe).boxed then "ptr" else s"%\"jez.${escaped(name)}\""

  def boxName(layout: Layout, caseIndex: Int): String = s"%\"jez.${escaped(layout.name)}.$caseIndex\""

  def inPlace(layout: Layout): InPlace = inPlace.getOrElseUpdate(layout.name, {
    val slots = mutable.ListBuffer.empty[Type]
    val slotOf = layout.cases.map { fields =>
      val taken = mutable.Set.empty[Int]
      fields.map { field =>
        val free = slots.indices.find(i => !taken(i) && typeName(slots(i)) == typeName(field))
        val slot = free.getOrElse {
          slots += field
          slots.length - 1
        }
        taken += slot
        slot
      }
    }
    InPlace(slots.toList, slotOf, hasIndex = layout.cases.length > 1)
  })

  /** The size and the alignment in bytes, which are the same on all 64-bit systems that jez runs on. */
  private def sizeOf(tpe: Type): (Int, Int) = tpe match
    case Type.Unit                 => (0, 1)
    case Type.Bool                 => (1, 1)
    case Type.Int32 | Type.Float32 => (4, 4)
    case Type.Int64 | Type.Float64 => (8, 8)
    case Type.Data(_) =>
      val data = layout(tpe)
      if data.boxed then (8, 8)
      else
        val InPlace(slots, _, hasIndex) = inPlace(data)
        structSize((if hasIndex then List((4, 4)) else Nil) ++ slots.map(sizeOf))

  private def structSize(fields: List[(Int, Int)]): (Int, Int) =
    def roundUp(size: Int, alignment: Int) = (size + alignment - 1) / alignment * alignment
    val end = fields.foldLeft(0) { case (offset, (size, alignment)) => roundUp(offset, alignment) + size }
    val alignment = fields.map(_._2).maxOption.getOrElse(1)
    (roundUp(end, alignment), alignment)

  /** The bytes that a case takes on the heap. */
  def boxSize(layout: Layout, caseIndex: Int): Int =
    structSize((4, 4) :: (4, 4) :: layout.cases(caseIndex).map(sizeOf))._1.max(16)

  /** A constant of this type that holds no references. */
  def blank(tpe: Type): String = tpe match
    case Type.Data(_) =>
      val data = layout(tpe)
      if data.boxed then plainAddress(0)
      else
        val InPlace(slots, _, hasIndex) = inPlace(data)
        val fields = slots.map(slot => s"${typeName(slot)} ${blank(slot)}")
        (if hasIndex then "i32 0" :: fields else fields).mkString("{ ", ", ", " }")
    case _ => "zeroinitializer"

  /** What stands for a case without fields in boxed data. */
  def plainAddress(caseIndex: Int): String = s"inttoptr (i64 ${caseIndex * 2L + 1} to ptr)"

  def definitions: String =
    program.layouts.flatMap { layout =>
      if layout.boxed then
        layout.cases.zipWithIndex.collect {
          case (fields, index) if fields.nonEmpty =>
            s"${boxName(layout, index)} = type { ${("i32" :: "i32" :: fields.map(typeName)).mkString(", ")} }\n"
        }
      else
        val InPlace(slots, _, hasIndex) = inPlace(layout)
        val fields = slots.map(typeName)
        List(s"${typeName(Type.Data(layout.name))} = type { ${(if hasIndex then "i32" :: fields else fields).mkString(", ")} }\n")
    }.mkString

/** The constant texts of a program, each stored once. */
private final class Texts:
  private val names = mutable.LinkedHashMap.empty[String, String]

  /** The address and the length in bytes, as call arguments. */
  def arguments(text: String): String =
    val name = names.getOrElseUpdate(text, s"@text${names.size}")
    s"ptr $name, i64 ${text.getBytes(UTF_8).length}"

  def definitions: String =
    names.map { (text, name) =>
      s"$name = private unnamed_addr constant [${text.getBytes(UTF_8).length} x i8] c\"${Emitter.escaped(text)}\"\n"
    }.mkString

private final class FunctionEmitter(program: Program, layouts: Layouts, texts: Texts, checkMemory: Boolean):
  import Emitter.symbol
  import layouts.typeName

  /** An LLVM operand: a constant or a register, with its type. */
  private case class Value(text: String, tpe: Type):
    def typed: String = s"${typeName(tpe)} $text"

  private enum Local:
    case Fixed(value: Value)

    /** Lives in memory at `address`. LLVM moves it to registers. */
    case Mutable(address: String, tpe: Type)

  private type Locals = Map[String, Local]

  private val unit = Value("zeroinitializer", Type.Unit)
  private val resultTypes = program.functions.map(f => f.name -> f.result).toMap
  private val out = StringBuilder()

  /** Memory is reserved at the start of the function, so that loops don't reserve it again. */
  private val reservations = StringBuilder()
  private var nextId = 0
  private var currentBlock = "entry"

  def emit(function: Function): String =
    val params = function.params.zipWithIndex.map((p, i) => p.name -> Value(s"%p$i", p.tpe))
    val signature = params.map((_, value) => value.typed).mkString(", ")
    val result = expr(function.body, params.map((name, value) => name -> Local.Fixed(value)).toMap)
    line(s"ret ${result.typed}")
    s"define internal ${typeName(function.result)} ${symbol(function.name)}($signature) {\nentry:\n$reservations$out}\n"

  private def expr(tree: Expr, locals: Locals): Value = tree match
    case Expr.UnitConst           => unit
    case Expr.BoolConst(value)    => Value(value.toString, Type.Bool)
    case Expr.Int32Const(value)   => Value(value.toString, Type.Int32)
    case Expr.IntConst(value)     => Value(value.toString, Type.Int64)
    case Expr.Float32Const(value) => decimal(value.toDouble, Type.Float32)
    case Expr.Float64Const(value) => decimal(value, Type.Float64)

    case Expr.Local(name) =>
      locals(name) match
        case Local.Fixed(value)          => value
        case Local.Mutable(address, tpe) => register(tpe, s"load ${typeName(tpe)}, ptr $address")

    case Expr.Let(name, value, body) =>
      expr(body, locals.updated(name, Local.Fixed(expr(value, locals))))

    case Expr.LetMutable(name, value, body) =>
      val initial = expr(value, locals)
      val address = s"%m${freshId()}"
      reservations ++= s"  $address = alloca ${typeName(initial.tpe)}\n"
      line(s"store ${initial.typed}, ptr $address")
      expr(body, locals.updated(name, Local.Mutable(address, initial.tpe)))

    case Expr.Assign(name, value) =>
      val assigned = expr(value, locals)
      locals(name) match
        case Local.Mutable(address, _) => line(s"store ${assigned.typed}, ptr $address")
        case Local.Fixed(_)            => throw IllegalArgumentException(s"local '$name' can't be assigned to")
      unit

    case Expr.Then(first, second) =>
      expr(first, locals): Unit
      expr(second, locals)

    case Expr.If(condition, thenBranch, elseBranch) =>
      val id = freshId()
      val conditionValue = expr(condition, locals)
      line(s"br ${conditionValue.typed}, label %then$id, label %else$id")

      startBlock(s"then$id")
      val thenValue = expr(thenBranch, locals)
      val thenEnd = currentBlock // a nested If moves on to another block
      line(s"br label %end$id")

      startBlock(s"else$id")
      val elseValue = expr(elseBranch, locals)
      val elseEnd = currentBlock
      line(s"br label %end$id")

      startBlock(s"end$id")
      register(
        thenValue.tpe,
        s"phi ${typeName(thenValue.tpe)} [ ${thenValue.text}, %$thenEnd ], [ ${elseValue.text}, %$elseEnd ]"
      )

    case Expr.While(condition, body) =>
      val id = freshId()
      line(s"br label %test$id")
      startBlock(s"test$id")
      val conditionValue = expr(condition, locals)
      line(s"br ${conditionValue.typed}, label %body$id, label %end$id")
      startBlock(s"body$id")
      expr(body, locals): Unit
      line(s"br label %test$id")
      startBlock(s"end$id")
      unit

    case Expr.Binary(op, left, right) =>
      val leftValue = expr(left, locals)
      val rightValue = expr(right, locals)
      binary(op, leftValue, rightValue)

    case Expr.Checked(op, left, right, message) =>
      val leftValue = expr(left, locals)
      val rightValue = expr(right, locals)
      val tpe = typeName(leftValue.tpe)
      val name = op match
        case CheckedOp.Add => "sadd"
        case CheckedOp.Sub => "ssub"
        case CheckedOp.Mul => "smul"
      val id = freshId()
      line(s"%pair$id = call {$tpe, i1} @llvm.$name.with.overflow.$tpe(${leftValue.typed}, ${rightValue.typed})")
      line(s"%failed$id = extractvalue {$tpe, i1} %pair$id, 1")
      line(s"br i1 %failed$id, label %stop$id, label %go$id")
      startBlock(s"stop$id")
      stop(message)
      startBlock(s"go$id")
      register(leftValue.tpe, s"extractvalue {$tpe, i1} %pair$id, 0")

    case Expr.Convert(value, to) =>
      val from = expr(value, locals)
      convert(from, to)

    case Expr.Call(name, args) =>
      val argValues = args.map(expr(_, locals))
      val result = resultTypes(name)
      register(result, s"call ${typeName(result)} ${symbol(name)}(${argValues.map(_.typed).mkString(", ")})")

    case Expr.Make(name, caseIndex, fields) =>
      make(program.layout(name).get, caseIndex, fields.map(expr(_, locals)))

    case Expr.Field(place, caseIndex, index) => field(expr(place, locals), caseIndex, index)
    case Expr.CaseOf(place)                  => caseOf(expr(place, locals))

    case Expr.Load(place, caseIndex, index) =>
      val data = expr(place, locals)
      loadField(data.text, layouts.layout(data.tpe), caseIndex, index)
    case Expr.Store(place, caseIndex, index, value) =>
      val stored = expr(value, locals)
      val data = expr(place, locals)
      line(s"store ${stored.typed}, ptr ${fieldAddress(data.text, layouts.layout(data.tpe), caseIndex, index)}")
      unit
    case Expr.Same(left, right) =>
      val first = expr(left, locals)
      val second = expr(right, locals)
      register(Type.Bool, s"icmp eq ${first.typed}, ${second.text}")

    case Expr.Keep(value) =>
      val kept = expr(value, locals)
      eachReference(kept)(reference => line(s"call void @jez_keep(ptr $reference)"))
      kept

    case Expr.Drop(value) =>
      eachReference(expr(value, locals))(reference => line(s"call void @jez_drop(ptr $reference)"))
      unit

    case Expr.Open(name, caseIndex, names, body) =>
      val values = open(expr(Expr.Local(name), locals), caseIndex, names.map(_._2))
      expr(body, locals ++ names.map(_._1).zip(values.map(Local.Fixed(_))))

    case Expr.Write(value) =>
      val written = expr(value, locals)
      written.tpe match
        case Type.Bool              => line(s"call void @jez_write_bool(i1 zeroext ${written.text})")
        case Type.Int32 | Type.Int64 => line(s"call void @jez_write_int64(${convert(written, Type.Int64).typed})")
        case Type.Float32           => line(s"call void @jez_write_float32(${written.typed})")
        case Type.Float64           => line(s"call void @jez_write_float64(${written.typed})")
        case other                  => throw IllegalArgumentException(s"$other can't be written")
      unit

    case Expr.WriteText(text) =>
      line(s"call void @jez_write_text(${texts.arguments(text)})")
      unit

    case Expr.WriteIdentity(place) =>
      line(s"call void @jez_write_identity(${expr(place, locals).typed})")
      unit

    case Expr.Stop(message) =>
      stop(message)
      startBlock(s"after${freshId()}") // never reached, but the code that follows needs a block
      unit

  private def make(layout: Layout, caseIndex: Int, fields: List[Value]): Value =
    val tpe = Type.Data(layout.name)
    if layout.boxed then
      if fields.isEmpty then Value(layouts.plainAddress(caseIndex), tpe)
      else
        val box = layouts.boxName(layout, caseIndex)
        val size = layouts.boxSize(layout, caseIndex)
        val data = register(
          tpe,
          if isSmall(size) then s"call ptr @jez_new(i64 ${sizeClass(size)})" else s"call ptr @jez_allocate(i64 $size)"
        )
        def store(value: String, position: Int): Unit =
          line(s"store $value, ptr ${register(tpe, s"getelementptr inbounds $box, ptr ${data.text}, i32 0, i32 $position").text}")
        store("i32 1", 0)
        store(s"i32 ${layouts.number(layout, caseIndex)}", 1)
        for (value, index) <- fields.zipWithIndex do store(value.typed, index + 2)
        data
    else
      val shape = layouts.inPlace(layout)
      val offset = if shape.hasIndex then 1 else 0
      val start =
        if !shape.hasIndex then Value(layouts.blank(tpe), tpe)
        else register(tpe, s"insertvalue ${typeName(tpe)} ${layouts.blank(tpe)}, i32 $caseIndex, 0")
      fields.zip(shape.slotOf(caseIndex)).foldLeft(start) { case (data, (value, slot)) =>
        // A box in this slot can have another type, but not another LLVM type.
        register(tpe, s"insertvalue ${data.typed}, ${value.typed}, ${slot + offset}")
      }

  private def isSmall(size: Int): Boolean = !checkMemory && sizeClass(size) <= Emitter.largestClass

  private def sizeClass(size: Int): Int = (size + 15) / 16

  /** Gives back the memory of an object, but not what it refers to. */
  private def release(address: String, layout: Layout, caseIndex: Int): Unit =
    val size = layouts.boxSize(layout, caseIndex)
    if isSmall(size) then line(s"call void @jez_recycle(ptr $address, i64 ${sizeClass(size)})")
    else line(s"call void @jez_release(ptr $address)")

  /** Returns the fields with the given indexes, which now belong to the caller, and gives up `data`. */
  private def open(data: Value, caseIndex: Int, indexes: List[Int]): List[Value] =
    val layout = layouts.layout(data.tpe)
    val values = indexes.map(field(data, caseIndex, _))
    val unused = layout.cases(caseIndex).indices.filter(i => !indexes.contains(i) && program.isCounted(layout.cases(caseIndex)(i)))
    def dropUnused(): Unit =
      for index <- unused do
        eachReference(field(data, caseIndex, index))(reference => line(s"call void @jez_drop(ptr $reference)"))
    if !layout.boxed then dropUnused()
    else
      val id = freshId()
      val references = register(Type.Int32, s"load i32, ptr ${data.text}")
      val isOnly = register(Type.Bool, s"icmp eq ${references.typed}, 1")
      line(s"br ${isOnly.typed}, label %only$id, label %shared$id")
      startBlock(s"only$id")
      dropUnused()
      release(data.text, layout, caseIndex)
      line(s"br label %opened$id")
      startBlock(s"shared$id")
      for value <- values do eachReference(value)(reference => line(s"call void @jez_keep(ptr $reference)"))
      val fewer = register(Type.Int32, s"sub ${references.typed}, 1")
      line(s"store ${fewer.typed}, ptr ${data.text}")
      line(s"br label %opened$id")
      startBlock(s"opened$id")
    values

  private def field(data: Value, caseIndex: Int, index: Int): Value =
    val layout = layouts.layout(data.tpe)
    val tpe = layout.cases(caseIndex)(index)
    if layout.boxed then loadField(data.text, layout, caseIndex, index)
    else
      val shape = layouts.inPlace(layout)
      register(tpe, s"extractvalue ${data.typed}, ${shape.slotOf(caseIndex)(index) + (if shape.hasIndex then 1 else 0)}")

  private def loadField(address: String, layout: Layout, caseIndex: Int, index: Int): Value =
    val tpe = layout.cases(caseIndex)(index)
    register(tpe, s"load ${typeName(tpe)}, ptr ${fieldAddress(address, layout, caseIndex, index)}")

  private def fieldAddress(address: String, layout: Layout, caseIndex: Int, index: Int): String =
    val position = s"%r${freshId()}"
    line(s"$position = getelementptr inbounds ${layouts.boxName(layout, caseIndex)}, ptr $address, i32 0, i32 ${index + 2}")
    position

  private def caseOf(data: Value): Value =
    val layout = layouts.layout(data.tpe)
    if layout.cases.length == 1 then Value("0", Type.Int32)
    else if !layout.boxed then register(Type.Int32, s"extractvalue ${data.typed}, 0")
    else
      def loaded: Value =
        val position = s"%r${freshId()}"
        line(s"$position = getelementptr inbounds { i32, i32 }, ptr ${data.text}, i32 0, i32 1")
        val number = register(Type.Int32, s"load i32, ptr $position")
        register(Type.Int32, s"sub ${number.typed}, ${layouts.number(layout, 0)}")
      if layout.cases.forall(_.nonEmpty) then loaded
      else
        val id = freshId()
        val address = register(Type.Int64, s"ptrtoint ptr ${data.text} to i64")
        val isPlain = register(Type.Bool, s"trunc ${address.typed} to i1")
        line(s"br ${isPlain.typed}, label %plain$id, label %boxed$id")
        startBlock(s"plain$id")
        val half = register(Type.Int64, s"lshr ${address.typed}, 1")
        val plainIndex = register(Type.Int32, s"trunc ${half.typed} to i32")
        line(s"br label %known$id")
        startBlock(s"boxed$id")
        val boxedIndex = loaded
        line(s"br label %known$id")
        startBlock(s"known$id")
        register(Type.Int32, s"phi i32 [ ${plainIndex.text}, %plain$id ], [ ${boxedIndex.text}, %boxed$id ]")

  /** Calls `use` with each boxed reference that a value holds. */
  private def eachReference(value: Value)(use: String => Unit): Unit =
    if program.isCounted(value.tpe) then
      val layout = layouts.layout(value.tpe)
      if layout.boxed then use(value.text)
      else
        val shape = layouts.inPlace(layout)
        val offset = if shape.hasIndex then 1 else 0
        for (slot, index) <- shape.slots.zipWithIndex if program.isCounted(slot) do
          eachReference(register(slot, s"extractvalue ${value.typed}, ${index + offset}"))(use)

  /** `jez_free`, which frees an object, and then all others that only it kept alive. */
  def freeing: String =
    val cases =
      for
        layout <- program.layouts if layout.boxed
        (fields, index) <- layout.cases.zipWithIndex if fields.nonEmpty
      yield (layout, index, layouts.number(layout, index))
    for (layout, caseIndex, number) <- cases do
      startBlock(s"case$number")
      for (tpe, index) <- layout.cases(caseIndex).zipWithIndex if program.isCounted(tpe) do
        eachReference(loadField("%data", layout, caseIndex, index))(reference => line(s"call void @jez_give_up(ptr $reference)"))
      release("%data", layout, caseIndex)
      line("br label %next")
    s"""define internal void @jez_free(ptr %first) noinline {
       |entry:
       |  br label %loop
       |loop:
       |  %data = phi ptr [ %first, %entry ], [ %other, %pop ]
       |  %position = getelementptr inbounds { i32, i32 }, ptr %data, i32 0, i32 1
       |  %number = load i32, ptr %position
       |  switch i32 %number, label %impossible [ ${cases.map((_, _, number) => s"i32 $number, label %case$number").mkString(" ")} ]
       |impossible:
       |  unreachable
       |${out}next:
       |  %top = load ptr, ptr @jez_dead_top
       |  %start = load ptr, ptr @jez_dead_start
       |  %is_last = icmp eq ptr %top, %start
       |  br i1 %is_last, label %done, label %pop
       |pop:
       |  %place = getelementptr inbounds ptr, ptr %top, i64 -1
       |  %other = load ptr, ptr %place
       |  store ptr %place, ptr @jez_dead_top
       |  br label %loop
       |done:
       |  ret void
       |}
       |""".stripMargin

  private def stop(message: String): Unit =
    line(s"call void @jez_stop(${texts.arguments(message)})")
    line("unreachable")

  /** LLVM reads a decimal number exactly only as the bits of a `double`, for `float` too. */
  private def decimal(value: Double, tpe: Type): Value =
    Value(f"0x${java.lang.Double.doubleToRawLongBits(value)}%016X", tpe)

  private def binary(op: BinaryOp, left: Value, right: Value): Value =
    val tpe = left.tpe
    val size = typeName(tpe)
    def result(instruction: String, rightText: String = right.text): Value =
      register(if op.isComparison then Type.Bool else tpe, s"$instruction ${left.typed}, $rightText")
    def shift(instruction: String): Value =
      result(instruction, register(tpe, s"and ${right.typed}, ${if tpe == Type.Int32 then 31 else 63}").text)

    op match
      case BinaryOp.WrappingAdd => result("add")
      case BinaryOp.WrappingSub => result("sub")
      case BinaryOp.WrappingMul => result("mul")
      // LLVM leaves the smallest number divided by -1 undefined, so -1 takes another way.
      case BinaryOp.WrappingDiv =>
        val isMinusOne = register(Type.Bool, s"icmp eq ${right.typed}, -1")
        val divisor = register(tpe, s"select ${isMinusOne.typed}, $size 1, ${right.typed}")
        val quotient = result("sdiv", divisor.text)
        val negated = register(tpe, s"sub $size 0, ${left.text}")
        register(tpe, s"select ${isMinusOne.typed}, ${negated.typed}, ${quotient.typed}")
      case BinaryOp.Rem =>
        val isMinusOne = register(Type.Bool, s"icmp eq ${right.typed}, -1")
        val divisor = register(tpe, s"select ${isMinusOne.typed}, $size 1, ${right.typed}")
        result("srem", divisor.text)
      case BinaryOp.And                   => result("and")
      case BinaryOp.Or                    => result("or")
      case BinaryOp.Xor                   => result("xor")
      case BinaryOp.ShiftLeft             => shift("shl")
      case BinaryOp.SignedShiftRight      => shift("ashr")
      case BinaryOp.UnsignedShiftRight    => shift("lshr")
      case BinaryOp.DecimalAdd            => result("fadd")
      case BinaryOp.DecimalSub            => result("fsub")
      case BinaryOp.DecimalMul            => result("fmul")
      case BinaryOp.DecimalDiv            => result("fdiv")
      case BinaryOp.DecimalRem            => result("frem")
      case BinaryOp.Equal                 => result("icmp eq")
      case BinaryOp.NotEqual              => result("icmp ne")
      case BinaryOp.SignedLess            => result("icmp slt")
      case BinaryOp.SignedLessOrEqual     => result("icmp sle")
      case BinaryOp.SignedGreater         => result("icmp sgt")
      case BinaryOp.SignedGreaterOrEqual  => result("icmp sge")
      case BinaryOp.DecimalEqual          => result("fcmp oeq")
      case BinaryOp.DecimalNotEqual       => result("fcmp une")
      case BinaryOp.DecimalLess           => result("fcmp olt")
      case BinaryOp.DecimalLessOrEqual    => result("fcmp ole")
      case BinaryOp.DecimalGreater        => result("fcmp ogt")
      case BinaryOp.DecimalGreaterOrEqual => result("fcmp oge")

  private def convert(from: Value, to: Type): Value =
    def by(instruction: String): Value = register(to, s"$instruction ${from.typed} to ${typeName(to)}")
    (from.tpe, to) match
      case (same, _) if same == to          => from
      case (Type.Int32, Type.Int64)         => by("sext")
      case (Type.Int64, Type.Int32)         => by("trunc")
      case (Type.Float32, Type.Float64)     => by("fpext")
      case (Type.Float64, Type.Float32)     => by("fptrunc")
      case (whole, _) if whole.isWhole      => by("sitofp")
      case (decimal, _) =>
        val source = if decimal == Type.Float32 then "f32" else "f64"
        register(to, s"call ${typeName(to)} @llvm.fptosi.sat.${typeName(to)}.$source(${from.typed})")

  private def register(tpe: Type, instruction: String): Value =
    val name = s"%r${freshId()}"
    line(s"$name = $instruction")
    Value(name, tpe)

  private def startBlock(label: String): Unit =
    out ++= s"$label:\n"
    currentBlock = label

  private def line(text: String): Unit = out ++= s"  $text\n"

  private def freshId(): Int =
    nextId += 1
    nextId
