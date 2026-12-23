package jez.typed

import jez.syntax.Span

/** What the type checker produces: a program in which every name is resolved,
  * every expression has a type, and every written number has its final value.
  * All other definitions are reached from `main`.
  */
final case class Program(main: Signature)

sealed trait Expr:
  def tpe: Type

object Expr:
  final case class WholeNumber(value: Long, tpe: Type) extends Expr
  final case class DecimalNumber(value: Double, tpe: Type) extends Expr
  final case class Bool(value: Boolean) extends Expr:
    def tpe = Type.Boolean
  case object UnitValue extends Expr:
    def tpe = Type.Unit
  final case class Read(variable: Variable) extends Expr:
    def tpe = variable.tpe
  final case class Assign(variable: Variable, value: Expr) extends Expr:
    def tpe = Type.Unit

  /** `typeArgs` belong to the function's `typeParams`. `receiver` is what a
    * method is called on. `args` are in the order in which they are written.
    * Parameters without one use their default. A trait's method stands for the
    * one that the receiver's type has instead, if there is one, unless
    * `isExact` is set, as `super` does.
    */
  final case class Call(
      function: Signature,
      typeArgs: List[Type],
      receiver: Option[Expr],
      args: List[Argument],
      isExact: Boolean
  ) extends Expr:
    def tpe = function.result.replace(function.typeParams.zip(typeArgs).toMap)

  /** Creates a record, an enum value or an object of a class. `args` are as in `Call`. */
  final case class Create(dataCase: DataCase, typeArgs: List[Type], args: List[Argument]) extends Expr:
    def tpe = Type.Data(dataCase.definition, typeArgs)

  /** A record like `original`, except for the fields in `args`. */
  final case class Copy(original: Expr, dataCase: DataCase, args: List[Argument]) extends Expr:
    def tpe = original.tpe
  final case class Field(target: Expr, dataCase: DataCase, index: Int, tpe: Type) extends Expr

  /** Reads what an object of a class holds. */
  final case class ReadObject(target: Expr, field: ObjectField, tpe: Type) extends Expr

  /** `target` is a variable that can't change. */
  final case class ChangeObject(target: Expr, field: ObjectField, value: Expr) extends Expr:
    def tpe = Type.Unit

  /** A function value. */
  final case class Lambda(params: List[Variable], body: Expr) extends Expr:
    def tpe = Type.Function(params.map(_.tpe), body.tpe)

  /** Calls a function value. */
  final case class CallValue(function: Expr, args: List[Expr], tpe: Type) extends Expr

  /** Uses a value as the trait `tpe`, which its type extends. */
  final case class AsTrait(value: Expr, tpe: Type) extends Expr

  /** `-` on a number. */
  final case class Negate(operand: Expr)(val span: Span) extends Expr:
    def tpe = operand.tpe

  /** `!`. */
  final case class Not(operand: Expr) extends Expr:
    def tpe = Type.Boolean

  /** An operator on two numbers of the same type, except that the right side of a shift can have any whole type. */
  final case class Arithmetic(op: ArithmeticOp, left: Expr, right: Expr)(val span: Span) extends Expr:
    def tpe = left.tpe

  /** An operator on two values of the same type. Other types than numbers have only `==` and `!=`. */
  final case class Compare(op: CompareOp, left: Expr, right: Expr) extends Expr:
    def tpe = Type.Boolean

  /** `&&` and `||` evaluate the right side only if the left one doesn't decide. */
  final case class Both(left: Expr, right: Expr) extends Expr:
    def tpe = Type.Boolean
  final case class Either(left: Expr, right: Expr) extends Expr:
    def tpe = Type.Boolean

  /** `number.toLong` and the like. */
  final case class Convert(value: Expr, tpe: Type)(val span: Span) extends Expr
  final case class Block(statements: List[Statement], result: Expr) extends Expr:
    def tpe = result.tpe
  final case class If(condition: Expr, thenBranch: Expr, elseBranch: Expr) extends Expr:
    def tpe = thenBranch.tpe

  /** The cases cover every value. */
  final case class Match(value: Expr, cases: List[Branch]) extends Expr:
    def tpe = cases.head.body.tpe
  final case class While(condition: Expr, body: Expr) extends Expr:
    def tpe = Type.Unit

  /** Evaluates all the values before it writes anything. */
  final case class Print(pieces: List[PrintPiece], endsLine: Boolean) extends Expr:
    def tpe = Type.Unit

  /** Stands for code with an error that is already reported. */
  case object Invalid extends Expr:
    def tpe = Type.Unknown

enum Statement:
  case Define(variable: Variable, value: Expr)

  /** `vl Point(x, y) = p`. The pattern fits every value. */
  case TakeApart(pattern: Pattern, value: Expr)
  case Run(expr: Expr)

final case class Branch(pattern: Pattern, guard: Option[Expr], body: Expr)

enum Pattern:
  case Anything
  case Bind(variable: Variable, pattern: Pattern)
  case Fits(dataCase: DataCase, fields: List[Pattern])

  /** A written number or `Boolean`. */
  case Is(value: Expr)

  /** What is behind the trait `outer` has the type `tpe` and fits `pattern`. */
  case HasType(outer: Type, tpe: Type, pattern: Pattern)
  case OneOf(options: List[Pattern])

final case class Argument(parameter: Parameter, value: Expr)

enum PrintPiece:
  case Characters(text: String)
  case Value(expr: Expr)

enum ArithmeticOp:
  case Add, Subtract, Multiply, Divide, Remainder
  case And, Or, Xor
  case ShiftLeft, ShiftRight, ShiftRightUnsigned

  def isShift: Boolean = this == ShiftLeft || this == ShiftRight || this == ShiftRightUnsigned

  /** Whether the operator works on the bits of whole numbers. */
  def isOnBits: Boolean = isShift || this == And || this == Or || this == Xor

enum CompareOp:
  case Equal, NotEqual, Less, LessOrEqual, Greater, GreaterOrEqual
