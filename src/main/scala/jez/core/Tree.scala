package jez.core

/** The compiler's internal program tree: the input to code generation.
  *
  * This is not the jez language. It holds only what a CPU offers directly, so
  * that it does not decide anything about jez's syntax, types or library.
  */
final case class Program(functions: List[Function], entry: String, layouts: List[Layout] = Nil):

  private val layoutsByName = layouts.map(l => l.name -> l).toMap

  def layout(name: String): Option[Layout] = layoutsByName.get(name)

  /** Whether values of this type hold references to the heap, which have to be counted. */
  def isCounted(tpe: Type): Boolean = tpe match
    case Type.Data(name) =>
      val layout = layoutsByName(name)
      layout.boxed || layout.cases.exists(_.exists(isCounted))
    case _ => false

/** Data made of several values. Each case lists the types of its fields, and a
  * value holds the fields of one case. Data without a choice has one case.
  *
  * Boxed data lives on the heap behind a counted reference. Other data is
  * stored in place, so it can't contain itself without a box on the way.
  */
final case class Layout(name: String, cases: List[List[Type]], boxed: Boolean)

final case class Function(
    name: String,
    params: List[Param],
    result: Type,
    body: Expr
)

final case class Param(name: String, tpe: Type)

enum Type:
  case Bool, Int32, Int64, Float32, Float64

  /** The data that the program's layout with this name describes. */
  case Data(name: String)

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

  /** Data holding the given fields, which are evaluated from first to last. */
  case Make(layout: String, caseIndex: Int, fields: List[Expr])

  /** Reads a field of data that has the given case. `place` is a `Local` or
    * another `Field`, so that a path of fields is read without counting the
    * references along it.
    */
  case Field(place: Expr, caseIndex: Int, index: Int)

  /** Reads a field that `Store` can change, of boxed data. The result is not a
    * place, because the field can get another value while the result is in use.
    */
  case Load(place: Expr, caseIndex: Int, index: Int)

  /** Evaluates `value` and writes it to a field of the boxed data at `place`,
    * which everything that refers to the data sees. Such a field must only be
    * read with `Load`.
    */
  case Store(place: Expr, caseIndex: Int, index: Int, value: Expr)

  /** Whether the places `left` and `right` hold references to the same boxed data. */
  case Same(left: Expr, right: Expr)

  /** The index of the case that the data at `place` has, as an `Int32`. */
  case CaseOf(place: Expr)

  /** Evaluates `value` and adds one to the count of each reference in it.
    * `jez.core.Counting` inserts this, `Drop` and `Open`.
    */
  case Keep(value: Expr)

  /** Gives up the references in `value`, and frees the data that nothing refers to any more. */
  case Drop(value: Expr)

  /** Gives up the data in the local `data`, which has the given case, and
    * evaluates `body` with some of its fields bound to names. Each name comes
    * with the index of its field. This saves counting: if nothing else refers
    * to the data, its fields simply move to their names.
    */
  case Open(data: String, caseIndex: Int, names: List[(String, Int)], body: Expr)

  /** Writes a number or a `Bool` to the standard output, as text. */
  case Write(value: Expr)
  case WriteText(text: String)

  /** Writes 8 hexadecimal digits that tell the boxed data at `place` apart from other data that exists at the time. */
  case WriteIdentity(place: Expr)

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
