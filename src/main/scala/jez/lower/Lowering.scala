package jez.lower

import jez.core
import jez.core.{BinaryOp, CheckedOp}
import jez.core.Expr as Core
import jez.syntax.{Lines, Span}
import jez.typed.*

enum BuildMode:
  /** Whole numbers that get too big stop the program. */
  case Development

  /** Whole numbers that get too big wrap around. */
  case Release

/** Turns a type-checked program into the compiler's internal tree, which is
  * where jez's rules for numbers become machine operations.
  */
object Lowering:

  /** `file` and `source` serve to say where a program stopped. */
  def lower(program: Program, mode: BuildMode, file: String, source: String): core.Program =
    val lowering = Lowering(mode, file, Lines(source))
    core.Program(program.functions.flatMap(lowering.function), program.main.name)

private final class Lowering(mode: BuildMode, file: String, lines: Lines):

  private var temporaries = 0

  /** The function itself, and one for each parameter's default. */
  def function(function: Function): List[core.Function] =
    val signature = function.signature
    val params = signature.parameters.map(p => core.Param(p.variable.name, coreType(p.variable.tpe)))
    val defaults =
      for parameter <- signature.parameters; default <- parameter.default
      yield core.Function(defaultName(signature, parameter), Nil, coreType(parameter.variable.tpe), expr(default))
    core.Function(signature.name, params, coreType(signature.result), expr(function.body)) :: defaults

  /** A name in jez can't have a dot in it, so this one is free. */
  private def defaultName(function: Signature, parameter: Parameter): String =
    s"${function.name}.${parameter.variable.name}.default"

  private def coreType(tpe: Type): core.Type = tpe match
    case Type.Int     => core.Type.Int32
    case Type.Long    => core.Type.Int64
    case Type.Float   => core.Type.Float32
    case Type.Double  => core.Type.Float64
    case Type.Boolean => core.Type.Bool
    case Type.Unit    => core.Type.Unit
    case Type.Unknown => throw IllegalArgumentException("a program with errors can't be lowered")

  private def expr(tree: Expr): Core = tree match
    case Expr.WholeNumber(value, tpe)   => whole(value, tpe)
    case Expr.DecimalNumber(value, tpe) => if tpe == Type.Float then Core.Float32Const(value.toFloat) else Core.Float64Const(value)
    case Expr.Bool(value)               => Core.BoolConst(value)
    case Expr.UnitValue                 => Core.UnitConst
    case Expr.Read(variable)            => Core.Local(variable.name)
    case Expr.Assign(variable, value)   => Core.Assign(variable.name, expr(value))
    case Expr.Call(function, args)      => call(function, args)

    case negate @ Expr.Negate(operand) =>
      val value = expr(operand)
      // Subtracting from -0.0 instead of 0.0 gives the right sign for zero.
      operand.tpe match
        case Type.Float  => Core.Binary(BinaryOp.DecimalSub, Core.Float32Const(-0.0f), value)
        case Type.Double => Core.Binary(BinaryOp.DecimalSub, Core.Float64Const(-0.0), value)
        case tpe         => wholeArithmetic(ArithmeticOp.Subtract, tpe, whole(0, tpe), value, negate.span)

    case Expr.Not(operand) => Core.If(expr(operand), Core.BoolConst(false), Core.BoolConst(true))

    case arithmetic @ Expr.Arithmetic(op, left, right) =>
      if op.isShift then Core.Binary(plainOp(op), expr(left), Core.Convert(expr(right), coreType(left.tpe)))
      else if left.tpe.isWhole then wholeArithmetic(op, left.tpe, expr(left), expr(right), arithmetic.span)
      else Core.Binary(decimalOp(op), expr(left), expr(right))

    case Expr.Compare(op, left, right) =>
      Core.Binary(if left.tpe.isWhole || left.tpe == Type.Boolean then wholeOp(op) else decimalOp(op), expr(left), expr(right))

    case Expr.Both(left, right)   => Core.If(expr(left), expr(right), Core.BoolConst(false))
    case Expr.Either(left, right) => Core.If(expr(left), Core.BoolConst(true), expr(right))
    case convert: Expr.Convert    => conversion(convert)

    case Expr.Block(statements, result) =>
      statements.foldRight(expr(result)) {
        case (Statement.Define(variable, value), rest) if variable.mutable => Core.LetMutable(variable.name, expr(value), rest)
        case (Statement.Define(variable, value), rest)                     => Core.Let(variable.name, expr(value), rest)
        case (Statement.Run(value), rest)                                  => Core.Then(expr(value), rest)
      }

    case Expr.If(condition, thenBranch, elseBranch) => Core.If(expr(condition), expr(thenBranch), expr(elseBranch))
    case Expr.While(condition, body)                => Core.While(expr(condition), expr(body))
    case Expr.Print(pieces, endsLine)               => print(pieces, endsLine)
    case Expr.Invalid                               => throw IllegalArgumentException("a program with errors can't be lowered")

  private def whole(value: Long, tpe: Type): Core =
    if tpe == Type.Int then Core.Int32Const(value.toInt) else Core.IntConst(value)

  /** Evaluates `value` once and gives `body` a way to read it several times. */
  private def once(value: Core)(body: Core => Core): Core =
    temporaries += 1
    val name = s".$temporaries" // can't clash with a name in jez
    Core.Let(name, value, body(Core.Local(name)))

  // Calls and printing

  private def call(function: Signature, args: List[Argument]): Core =
    // Evaluates the arguments in the order in which they are written, then the defaults.
    def evaluate(rest: List[Argument], values: Map[Parameter, Core]): Core = rest match
      case Argument(parameter, value) :: more => once(expr(value))(read => evaluate(more, values.updated(parameter, read)))
      case Nil =>
        Core.Call(
          function.name,
          function.parameters.map(p => values.getOrElse(p, Core.Call(defaultName(function, p), Nil)))
        )
    if args.map(_.parameter) == function.parameters then Core.Call(function.name, args.map(arg => expr(arg.value)))
    else evaluate(args, Map.empty)

  private def print(pieces: List[PrintPiece], endsLine: Boolean): Core =
    def evaluate(rest: List[PrintPiece], writes: Vector[Core]): Core = rest match
      case PrintPiece.Characters(text) :: more => evaluate(more, writes :+ Core.WriteText(text))
      case PrintPiece.Value(value) :: more     => once(expr(value))(read => evaluate(more, writes :+ Core.Write(read)))
      case Nil =>
        val all = if endsLine then writes :+ Core.WriteText("\n") else writes
        all.foldRight(Core.UnitConst: Core)(Core.Then(_, _))
    evaluate(pieces, Vector.empty)

  // Numbers

  private def message(what: String, span: Span): String =
    val (line, column) = lines.position(span.start)
    s"$file:$line:$column: $what"

  private def stopIf(condition: Core, what: String, span: Span)(result: Core): Core =
    Core.Then(Core.If(condition, Core.Stop(message(what, span)), Core.UnitConst), result)

  private def tooBig(tpe: Type): String = s"the result doesn't fit in ${tpe.name}"

  private def wholeArithmetic(op: ArithmeticOp, tpe: Type, left: Core, right: Core, span: Span): Core =
    def checked(checkedOp: CheckedOp): Core = mode match
      case BuildMode.Release     => Core.Binary(plainOp(op), left, right)
      case BuildMode.Development => Core.Checked(checkedOp, left, right, message(tooBig(tpe), span))
    def dividing(result: (Core, Core) => Core): Core =
      once(left)(l => once(right)(r => stopIf(Core.Binary(BinaryOp.Equal, r, whole(0, tpe)), "division by zero", span)(result(l, r))))

    op match
      case ArithmeticOp.Add       => checked(CheckedOp.Add)
      case ArithmeticOp.Subtract  => checked(CheckedOp.Sub)
      case ArithmeticOp.Multiply  => checked(CheckedOp.Mul)
      case ArithmeticOp.Remainder => dividing(Core.Binary(BinaryOp.Rem, _, _))
      case ArithmeticOp.Divide =>
        dividing { (l, r) =>
          val quotient = Core.Binary(BinaryOp.WrappingDiv, l, r)
          mode match
            case BuildMode.Release => quotient
            case BuildMode.Development =>
              // Only the smallest number divided by -1 is too big.
              val smallest = whole(if tpe == Type.Int then Int.MinValue else Long.MinValue, tpe)
              val overflows = Core.If(
                Core.Binary(BinaryOp.Equal, r, whole(-1, tpe)),
                Core.Binary(BinaryOp.Equal, l, smallest),
                Core.BoolConst(false)
              )
              stopIf(overflows, tooBig(tpe), span)(quotient)
        }
      case _ => Core.Binary(plainOp(op), left, right)

  /** Widening always works. In a development build, a number that doesn't fit
    * in the new whole type stops the program.
    */
  private def conversion(convert: Expr.Convert): Core =
    val from = convert.value.tpe
    val to = convert.tpe
    val value = expr(convert.value)
    val converted = Core.Convert(value, coreType(to))
    val alwaysFits = from == to || !to.isWhole || from == Type.Int
    if mode == BuildMode.Release || alwaysFits then converted
    else
      once(value) { v =>
        val fails =
          if from == Type.Long then
            Core.Binary(BinaryOp.NotEqual, Core.Convert(Core.Convert(v, core.Type.Int32), core.Type.Int64), v)
          else
            // The fraction is dropped, so -2147483648.5 still fits in Int. For Long,
            // no Double lies between the smallest Long and the one below it.
            val wide = Core.Convert(v, core.Type.Float64)
            val aboveLowest =
              if to == Type.Int then Core.Binary(BinaryOp.DecimalGreater, wide, Core.Float64Const(Int.MinValue.toDouble - 1))
              else Core.Binary(BinaryOp.DecimalGreaterOrEqual, wide, Core.Float64Const(Long.MinValue.toDouble))
            val limit = if to == Type.Int then Int.MaxValue.toDouble + 1 else Long.MaxValue.toDouble // rounds up to 2^63
            val fits = Core.If(aboveLowest, Core.Binary(BinaryOp.DecimalLess, wide, Core.Float64Const(limit)), Core.BoolConst(false))
            Core.If(fits, Core.BoolConst(false), Core.BoolConst(true)) // also stops for NaN
        stopIf(fails, tooBig(to), convert.span)(Core.Convert(v, coreType(to)))
      }

  private def plainOp(op: ArithmeticOp): BinaryOp = op match
    case ArithmeticOp.Add                => BinaryOp.WrappingAdd
    case ArithmeticOp.Subtract           => BinaryOp.WrappingSub
    case ArithmeticOp.Multiply           => BinaryOp.WrappingMul
    case ArithmeticOp.Divide             => BinaryOp.WrappingDiv
    case ArithmeticOp.Remainder          => BinaryOp.Rem
    case ArithmeticOp.And                => BinaryOp.And
    case ArithmeticOp.Or                 => BinaryOp.Or
    case ArithmeticOp.Xor                => BinaryOp.Xor
    case ArithmeticOp.ShiftLeft          => BinaryOp.ShiftLeft
    case ArithmeticOp.ShiftRight         => BinaryOp.SignedShiftRight
    case ArithmeticOp.ShiftRightUnsigned => BinaryOp.UnsignedShiftRight

  private def decimalOp(op: ArithmeticOp): BinaryOp = op match
    case ArithmeticOp.Add       => BinaryOp.DecimalAdd
    case ArithmeticOp.Subtract  => BinaryOp.DecimalSub
    case ArithmeticOp.Multiply  => BinaryOp.DecimalMul
    case ArithmeticOp.Divide    => BinaryOp.DecimalDiv
    case ArithmeticOp.Remainder => BinaryOp.DecimalRem
    case _                      => throw IllegalArgumentException(s"$op needs whole numbers")

  private def wholeOp(op: CompareOp): BinaryOp = op match
    case CompareOp.Equal          => BinaryOp.Equal
    case CompareOp.NotEqual       => BinaryOp.NotEqual
    case CompareOp.Less           => BinaryOp.SignedLess
    case CompareOp.LessOrEqual    => BinaryOp.SignedLessOrEqual
    case CompareOp.Greater        => BinaryOp.SignedGreater
    case CompareOp.GreaterOrEqual => BinaryOp.SignedGreaterOrEqual

  private def decimalOp(op: CompareOp): BinaryOp = op match
    case CompareOp.Equal          => BinaryOp.DecimalEqual
    case CompareOp.NotEqual       => BinaryOp.DecimalNotEqual
    case CompareOp.Less           => BinaryOp.DecimalLess
    case CompareOp.LessOrEqual    => BinaryOp.DecimalLessOrEqual
    case CompareOp.Greater        => BinaryOp.DecimalGreater
    case CompareOp.GreaterOrEqual => BinaryOp.DecimalGreaterOrEqual
