package jez.lower

import jez.core
import jez.core.{BinaryOp, CheckedOp}
import jez.core.Expr as Core
import jez.syntax.Span
import jez.typed.*

/** Operators and conversions of numbers, with their checks. */
private final class Arithmetic(lowering: Lowering):
  import Lowering.*
  import lowering.*

  /** Adds numbers for a function of the library, and stops the program where that was called. */
  def zero(tpe: Type): Core = tpe match
    case Type.Half         => Core.Convert(Core.Float32Const(0), core.Type.Float16)
    case Type.Float        => Core.Float32Const(0)
    case Type.Double       => Core.Float64Const(0)
    case _ if tpe.isExact  => callLibrary(Known.ExactOf, Nil, Core.IntConst(0))
    case _                 => whole(0, tpe)

  def adding(tpe: Type, left: Core, right: Core): Core =
    if tpe.isExact then callFunction(DataType.Exact.methods(Known.AddExact.name), Nil, List(left, right))
    else if !tpe.isWhole then Core.Binary(BinaryOp.DecimalAdd, left, right)
    else if mode == BuildMode.Release then Core.Binary(BinaryOp.WrappingAdd, left, right)
    else
      once(left) { left =>
        once(right) { right =>
          once(Core.Binary(BinaryOp.WrappingAdd, left, right)) { sum =>
            val stop = Core.Call(Runtime.stop, List(Core.Local(placeParam), Core.TextConst(tooBig(tpe))))
            // The sum is wrong if its sign differs from both signs before.
            val signs = Core.Binary(BinaryOp.And, Core.Binary(BinaryOp.Xor, left, sum), Core.Binary(BinaryOp.Xor, right, sum))
            val fails = if tpe.isUnsigned then Core.Binary(BinaryOp.UnsignedLess, sum, left) else Core.Binary(BinaryOp.SignedLess, signs, whole(0, tpe))
            Core.Then(Core.If(fails, stop, Core.UnitConst), sum)
          }
        }
      }

  /** Turns a number into another type. The sign that its own type has decides about its new bits. */
  def converted(value: Core, from: Type, to: core.Type): Core = Core.Convert(value, to, from.isUnsigned)

  /** The value in the type that calculations use, unless it has a sign, so that its bits already say everything. */
  def withSign(tpe: Type, value: Core): Core = if tpe.isUnsigned && tpe.onlyStores then converted(value, tpe, coreType(tpe.calculated)) else value

  def stopIf(condition: Core, what: String, span: Span)(result: Core): Core =
    Core.Then(Core.If(condition, Core.Stop(message(what, span)), Core.UnitConst), result)

  def tooBig(tpe: Type): String = s"the result doesn't fit in ${keyOf(tpe)}"

  /** Whether it is a number that the program writes down, and one like this. */
  def isKnown(value: Core, test: Long => Boolean): Boolean = value match
    case Core.Int32Const(number) => test(number.toLong)
    case Core.IntConst(number)   => test(number)
    case _                       => false

  def wholeArithmetic(op: ArithmeticOp, tpe: Type, left: Core, right: Core, span: Span): Core =
    def checked(checkedOp: CheckedOp): Core = mode match
      case _ if isInLibrary      => Core.Binary(plainOp(op, tpe), left, right)
      case BuildMode.Release     => Core.Binary(plainOp(op, tpe), left, right)
      case BuildMode.Development => Core.Checked(checkedOp, left, right, message(tooBig(tpe), span))
    def dividing(result: (Core, Core) => Core): Core =
      once(left) { l =>
        once(right) { r =>
          if isKnown(r, _ != 0) then result(l, r)
          else stopIf(Core.Binary(BinaryOp.Equal, r, whole(0, tpe)), "division by zero", span)(result(l, r))
        }
      }

    op match
      case ArithmeticOp.Add       => checked(if tpe.isUnsigned then CheckedOp.UnsignedAdd else CheckedOp.Add)
      case ArithmeticOp.Subtract  => checked(if tpe.isUnsigned then CheckedOp.UnsignedSub else CheckedOp.Sub)
      case ArithmeticOp.Multiply  => checked(if tpe.isUnsigned then CheckedOp.UnsignedMul else CheckedOp.Mul)
      case ArithmeticOp.Divide | ArithmeticOp.Remainder if tpe.isUnsigned => dividing(Core.Binary(plainOp(op, tpe), _, _))
      case ArithmeticOp.Remainder => dividing(Core.Binary(BinaryOp.Rem, _, _))
      case ArithmeticOp.Divide =>
        dividing { (l, r) =>
          val quotient = Core.Binary(BinaryOp.WrappingDiv, l, r)
          mode match
            case _ if isInLibrary  => quotient
            case BuildMode.Release => quotient
            case BuildMode.Development if isKnown(r, _ != -1) => quotient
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
      case _ => Core.Binary(plainOp(op, tpe), left, right)

  /** Widening always works. In a development build, a number that doesn't fit
    * in the new whole type stops the program.
    */
  def conversion(convert: Expr.Convert): Core =
    val written = actual(convert.value.tpe)
    val to = actual(convert.tpe)
    // A `Half` becomes a whole number like the `Float` with the same value.
    val (from, value) =
      if written == Type.Half && to.holdsWhole then (Type.Float, Core.Convert(expr(convert.value), core.Type.Float32))
      else (written, expr(convert.value))
    // As in Scala, a decimal number becomes an Int on the way to a smaller type, or a Long if that calculates as one.
    def converting(value: Core) =
      if from.isDecimal && to.onlyStores && to.holdsWhole then Core.Convert(Core.Convert(value, coreType(to.calculated)), coreType(to))
      else if from.isDecimal && to == Type.ULong then Core.Convert(value, core.Type.Int64, isUnsigned = true)
      else converted(value, from, coreType(to))
    def stopping(whole: Type.Whole)(fails: Core => Core): Core =
      if mode == BuildMode.Release || isInLibrary then converting(value)
      else once(value)(v => stopIf(fails(v), tooBig(whole), convert.span)(converting(v)))
    (from, to) match
      case (from: Type.Whole, to: Type.Whole) if from.lowest < to.lowest || from.highest > to.highest =>
        // A Long holds the numbers of all types, so that nothing gets lost in the comparison.
        stopping(to) { v =>
          val before = converted(v, from, core.Type.Int64)
          val differs = Core.Binary(BinaryOp.NotEqual, converted(converting(v), to, core.Type.Int64), before)
          // The highest bit of a ULong is the sign of a Long.
          if from != Type.ULong && to != Type.ULong || from.isUnsigned && to.isUnsigned then differs
          else Core.If(Core.Binary(BinaryOp.SignedLess, before, Core.IntConst(0)), Core.BoolConst(true), differs)
        }
      case (_, to: Type.Whole) if from.isDecimal =>
        stopping(to) { v =>
          // The fraction is dropped, so -2147483648.5 still fits in Int. For Long,
          // no Double lies between the smallest Long and the one below it.
          val wide = Core.Convert(v, core.Type.Float64)
          val lowest = to.lowest.toDouble
          val aboveLowest =
            if to != Type.Long then Core.Binary(BinaryOp.DecimalGreater, wide, Core.Float64Const(lowest - 1))
            else Core.Binary(BinaryOp.DecimalGreaterOrEqual, wide, Core.Float64Const(lowest))
          val fits = Core.If(aboveLowest, Core.Binary(BinaryOp.DecimalLess, wide, Core.Float64Const((to.highest + 1).toDouble)), Core.BoolConst(false))
          Core.If(fits, Core.BoolConst(false), Core.BoolConst(true)) // also stops for NaN
        }
      case _ => converting(value)

  def plainOp(op: ArithmeticOp, tpe: Type): BinaryOp = op match
    case ArithmeticOp.Divide if tpe.isUnsigned     => BinaryOp.UnsignedDiv
    case ArithmeticOp.Remainder if tpe.isUnsigned  => BinaryOp.UnsignedRem
    case ArithmeticOp.ShiftRight if tpe.isUnsigned => BinaryOp.UnsignedShiftRight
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

  def decimalOp(op: ArithmeticOp): BinaryOp = op match
    case ArithmeticOp.Add       => BinaryOp.DecimalAdd
    case ArithmeticOp.Subtract  => BinaryOp.DecimalSub
    case ArithmeticOp.Multiply  => BinaryOp.DecimalMul
    case ArithmeticOp.Divide    => BinaryOp.DecimalDiv
    case ArithmeticOp.Remainder => BinaryOp.DecimalRem
    case _                      => throw IllegalArgumentException(s"$op needs whole numbers")

  def wholeOp(op: CompareOp): BinaryOp = op match
    case CompareOp.Equal          => BinaryOp.Equal
    case CompareOp.NotEqual       => BinaryOp.NotEqual
    case CompareOp.Less           => BinaryOp.SignedLess
    case CompareOp.LessOrEqual    => BinaryOp.SignedLessOrEqual
    case CompareOp.Greater        => BinaryOp.SignedGreater
    case CompareOp.GreaterOrEqual => BinaryOp.SignedGreaterOrEqual

  def decimalOp(op: CompareOp): BinaryOp = op match
    case CompareOp.Equal          => BinaryOp.DecimalEqual
    case CompareOp.NotEqual       => BinaryOp.DecimalNotEqual
    case CompareOp.Less           => BinaryOp.DecimalLess
    case CompareOp.LessOrEqual    => BinaryOp.DecimalLessOrEqual
    case CompareOp.Greater        => BinaryOp.DecimalGreater
    case CompareOp.GreaterOrEqual => BinaryOp.DecimalGreaterOrEqual
