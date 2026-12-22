package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8

import jez.core.*

/** Turns a program tree into LLVM's text format. The tree must have passed
  * [[jez.core.Checker]].
  */
object Emitter:

  def emit(program: Program): String =
    val functions = program.functions.map(f => FunctionEmitter(program).emit(f))
    (functions :+ entryPoint(program.entry)).mkString("\n")

  /** The C `main` that the operating system starts. The entry function's result
    * becomes the exit status, of which Unix keeps only the lowest 8 bits.
    */
  private def entryPoint(entry: String): String =
    s"""define i32 @main() {
       |entry:
       |  %result = call i64 ${symbol(entry)}()
       |  %status = trunc i64 %result to i32
       |  ret i32 %status
       |}
       |""".stripMargin

  /** The prefix keeps program functions apart from `main` and the C library. */
  private[llvm] def symbol(name: String): String =
    val escaped = name.getBytes(UTF_8).map { byte =>
      val char = (byte & 0xff).toChar
      if char < 128 && (char.isLetterOrDigit || char == '_' || char == '.') then char.toString
      else f"\\${byte & 0xff}%02X"
    }
    escaped.mkString("@\"jez.", "", "\"")

  private[llvm] def typeName(tpe: Type): String = tpe match
    case Type.Int64 => "i64"
    case Type.Bool  => "i1"

private final class FunctionEmitter(program: Program):
  import Emitter.{symbol, typeName}

  /** An LLVM operand: a constant or a register, with its type. */
  private case class Value(text: String, tpe: Type):
    def typed: String = s"${typeName(tpe)} $text"

  private val resultTypes = program.functions.map(f => f.name -> f.result).toMap
  private val out = StringBuilder()
  private var nextId = 0
  private var currentBlock = "entry"

  def emit(function: Function): String =
    val params = function.params.zipWithIndex.map((p, i) => p.name -> Value(s"%p$i", p.tpe))
    val signature = params.map((_, value) => value.typed).mkString(", ")
    out ++= s"define internal ${typeName(function.result)} ${symbol(function.name)}($signature) {\n"
    out ++= "entry:\n"
    val result = expr(function.body, params.toMap)
    line(s"ret ${result.typed}")
    out ++= "}\n"
    out.toString

  private def expr(tree: Expr, locals: Map[String, Value]): Value = tree match
    case Expr.IntConst(value)  => Value(value.toString, Type.Int64)
    case Expr.BoolConst(value) => Value(value.toString, Type.Bool)
    case Expr.Local(name)      => locals(name)

    case Expr.Let(name, value, body) =>
      expr(body, locals.updated(name, expr(value, locals)))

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

    case Expr.Binary(op, left, right) =>
      val leftValue = expr(left, locals)
      val rightValue = expr(right, locals)
      register(op.result, s"${instruction(op)} ${leftValue.typed}, ${rightValue.text}")

    case Expr.Call(name, args) =>
      val argValues = args.map(expr(_, locals))
      val result = resultTypes(name)
      register(result, s"call ${typeName(result)} ${symbol(name)}(${argValues.map(_.typed).mkString(", ")})")

  private def instruction(op: BinaryOp): String = op match
    case BinaryOp.WrappingAdd => "add"
    case BinaryOp.WrappingSub => "sub"
    case BinaryOp.WrappingMul => "mul"
    case BinaryOp.Equal       => "icmp eq"
    case BinaryOp.SignedLess  => "icmp slt"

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
