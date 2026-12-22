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
  case Int64, Bool

enum Expr:
  case IntConst(value: Long)
  case BoolConst(value: Boolean)
  case Local(name: String)

  /** Evaluates `value`, then `body` with `name` bound to the result. */
  case Let(name: String, value: Expr, body: Expr)

  /** Evaluates only the branch that `condition` selects. */
  case If(condition: Expr, thenBranch: Expr, elseBranch: Expr)

  /** Evaluates `left` before `right`. */
  case Binary(op: BinaryOp, left: Expr, right: Expr)

  /** Evaluates `args` from first to last. */
  case Call(function: String, args: List[Expr])

/** Operations on two `Int64` values. The names spell out the exact behavior
  * (wrapping on overflow, signed comparison), so jez's own operators can be
  * mapped to these or to others added later.
  */
enum BinaryOp(val result: Type):
  case WrappingAdd extends BinaryOp(Type.Int64)
  case WrappingSub extends BinaryOp(Type.Int64)
  case WrappingMul extends BinaryOp(Type.Int64)
  case Equal extends BinaryOp(Type.Bool)
  case SignedLess extends BinaryOp(Type.Bool)
