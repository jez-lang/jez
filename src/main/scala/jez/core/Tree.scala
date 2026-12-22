package jez.core

/** The compiler's internal program tree: the input to code generation.
  *
  * This is not the jez language. It holds only what a CPU offers directly, so
  * that it does not decide anything about jez's syntax, types or library.
  */
final case class Program(functions: List[Function], entry: String)

final case class Function(
    name: String,
    params: List[Param],
    result: Type,
    body: Expr
)

final case class Param(name: String, tpe: Type)

enum Type:
  case Bool, Int32, Int64, Float32, Float64

  /** A type with a single value, for code that only has an effect. It takes no space. */
  case Unit

  def isWhole: Boolean = this == Int32 || this == Int64
  def isDecimal: Boolean = this == Float32 || this == Float64
  def isNumber: Boolean = isWhole || isDecimal

enum Expr:
  case UnitConst
  case BoolConst(value: Boolean)
  case Int32Const(value: Int)
  case IntConst(value: Long)
  case Float32Const(value: Float)
  case Float64Const(value: Double)

  /** Reads a parameter, or what `Let` or `LetMutable` bound. */
  case Local(name: String)

  /** Evaluates `value`, then `body` with `name` bound to the result. */
  case Let(name: String, value: Expr, body: Expr)

  /** Like `Let`, but `body` can give `name` a new value with `Assign`. */
  case LetMutable(name: String, value: Expr, body: Expr)
  case Assign(name: String, value: Expr)

  /** Evaluates `first`, ignores its result, then evaluates `second`. */
  case Then(first: Expr, second: Expr)

  /** Evaluates only the branch that `condition` selects. */
  case If(condition: Expr, thenBranch: Expr, elseBranch: Expr)

  /** Evaluates `body` for as long as `condition` is true. The result is `Unit`. */
  case While(condition: Expr, body: Expr)

  /** Evaluates `left` before `right`. */
  case Binary(op: BinaryOp, left: Expr, right: Expr)

  /** Like the wrapping operation on whole numbers, but stops the program with
    * `message` if the exact result does not fit.
    */
  case Checked(op: CheckedOp, left: Expr, right: Expr, message: String)

  /** Turns one number type into another. Whole numbers are cut to their lowest
    * bits. Decimal numbers lose their fraction when they become whole numbers,
    * and go to the closest whole number if they are out of range, or to 0 if
    * they are not a number.
    */
  case Convert(value: Expr, to: Type)

  /** Evaluates `args` from first to last. */
  case Call(function: String, args: List[Expr])

  /** Writes a number or a `Bool` to the standard output, as text. */
  case Write(value: Expr)
  case WriteText(text: String)

  /** Ends the program with status 1, after writing `message` to the standard
    * error. Its type is `Unit`, so that it can stand in a branch without a result.
    */
  case Stop(message: String)

/** Operations on two values of the same type. The names spell out the exact
  * behavior (wrapping on overflow, signed comparison), so jez's own operators
  * can be mapped to these or to others added later.
  */
enum BinaryOp(val accepts: Type => Boolean, val isComparison: Boolean = false):
  case WrappingAdd extends BinaryOp(_.isWhole)
  case WrappingSub extends BinaryOp(_.isWhole)
  case WrappingMul extends BinaryOp(_.isWhole)

  /** Rounds towards zero. The right operand must not be 0. */
  case WrappingDiv extends BinaryOp(_.isWhole)

  /** Has the sign of the left operand. The right operand must not be 0. */
  case Rem extends BinaryOp(_.isWhole)
  case And extends BinaryOp(_.isWhole)
  case Or extends BinaryOp(_.isWhole)
  case Xor extends BinaryOp(_.isWhole)

  /** Shifts use only the lowest 5 or 6 bits of the right operand, so that they can't exceed the size of the type. */
  case ShiftLeft extends BinaryOp(_.isWhole)
  case SignedShiftRight extends BinaryOp(_.isWhole)
  case UnsignedShiftRight extends BinaryOp(_.isWhole)
  case DecimalAdd extends BinaryOp(_.isDecimal)
  case DecimalSub extends BinaryOp(_.isDecimal)
  case DecimalMul extends BinaryOp(_.isDecimal)
  case DecimalDiv extends BinaryOp(_.isDecimal)
  case DecimalRem extends BinaryOp(_.isDecimal)
  case Equal extends BinaryOp(t => t.isWhole || t == Type.Bool, isComparison = true)
  case NotEqual extends BinaryOp(t => t.isWhole || t == Type.Bool, isComparison = true)
  case SignedLess extends BinaryOp(_.isWhole, isComparison = true)
  case SignedLessOrEqual extends BinaryOp(_.isWhole, isComparison = true)
  case SignedGreater extends BinaryOp(_.isWhole, isComparison = true)
  case SignedGreaterOrEqual extends BinaryOp(_.isWhole, isComparison = true)

  /** Decimal comparisons are false when an operand is not a number, except `DecimalNotEqual`. */
  case DecimalEqual extends BinaryOp(_.isDecimal, isComparison = true)
  case DecimalNotEqual extends BinaryOp(_.isDecimal, isComparison = true)
  case DecimalLess extends BinaryOp(_.isDecimal, isComparison = true)
  case DecimalLessOrEqual extends BinaryOp(_.isDecimal, isComparison = true)
  case DecimalGreater extends BinaryOp(_.isDecimal, isComparison = true)
  case DecimalGreaterOrEqual extends BinaryOp(_.isDecimal, isComparison = true)

enum CheckedOp:
  case Add, Sub, Mul
