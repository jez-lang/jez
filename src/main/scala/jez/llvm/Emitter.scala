package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable

import jez.core.*

/** Turns a program tree into LLVM's text format. The tree must have passed
  * [[jez.core.Checker]].
  */
object Emitter:

  def emit(program: Program): String =
    val texts = Texts()
    val functions = program.functions.map(f => FunctionEmitter(program, texts).emit(f))
    (functions :+ entryPoint(program) :+ texts.definitions :+ declarations).mkString("\n")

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
      "declare void @jez_write_float32(float)",
      "declare void @jez_write_float64(double)",
      "declare void @jez_stop(ptr, i64) cold noreturn"
    )
    (checked ++ toWhole ++ runtime).mkString("", "\n", "\n")

  /** The prefix keeps program functions apart from `main` and the C library. */
  private[llvm] def symbol(name: String): String = s"@\"jez.${escaped(name)}\""

  private[llvm] def escaped(text: String): String =
    text.getBytes(UTF_8).map { byte =>
      val char = (byte & 0xff).toChar
      if char < 128 && (char.isLetterOrDigit || char == '_' || char == '.') then char.toString
      else f"\\${byte & 0xff}%02X"
    }.mkString

  private[llvm] def typeName(tpe: Type): String = tpe match
    case Type.Unit    => "{}"
    case Type.Bool    => "i1"
    case Type.Int32   => "i32"
    case Type.Int64   => "i64"
    case Type.Float32 => "float"
    case Type.Float64 => "double"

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

private final class FunctionEmitter(program: Program, texts: Texts):
  import Emitter.{symbol, typeName}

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

    case Expr.Write(value) =>
      val written = expr(value, locals)
      written.tpe match
        case Type.Bool              => line(s"call void @jez_write_bool(i1 zeroext ${written.text})")
        case Type.Int32 | Type.Int64 => line(s"call void @jez_write_int64(${convert(written, Type.Int64).typed})")
        case Type.Float32           => line(s"call void @jez_write_float32(${written.typed})")
        case Type.Float64           => line(s"call void @jez_write_float64(${written.typed})")
        case Type.Unit              => throw IllegalArgumentException("Unit can't be written")
      unit

    case Expr.WriteText(text) =>
      line(s"call void @jez_write_text(${texts.arguments(text)})")
      unit

    case Expr.Stop(message) =>
      stop(message)
      startBlock(s"after${freshId()}") // never reached, but the code that follows needs a block
      unit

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
