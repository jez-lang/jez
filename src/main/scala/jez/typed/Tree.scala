package jez.typed

import jez.syntax.Span

/** What the type checker produces: a program in which every name is resolved,
  * every expression has a type, and every written number has its final value.
  */
final case class Program(functions: List[Function], main: Signature)

final case class Function(signature: Signature, body: Expr)

/** `params` is empty for a function called without parentheses. */
final class Signature(val name: String, val params: Option[List[Parameter]], val result: Type):
  def parameters: List[Parameter] = params.getOrElse(Nil)

final case class Parameter(variable: Variable, default: Option[Expr])

/** A `vl`, an `mt` or a parameter. Two of them can have the same name. */
final class Variable(val name: String, val tpe: Type, val mutable: Boolean)

enum Type(val name: String):
  case Int extends Type("Int")
  case Long extends Type("Long")
  case Float extends Type("Float")
  case Double extends Type("Double")
  case Boolean extends Type("Boolean")
  case Unit extends Type("Unit")

  /** The type of code with an error that is already reported. It fits everywhere. */
  case Unknown extends Type("an unknown type")

  def isWhole: scala.Boolean = this == Int || this == Long
  def isNumber: scala.Boolean = isWhole || this == Float || this == Double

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

  /** `args` are in the order in which they are written. Parameters without one use their default. */
  final case class Call(function: Signature, args: List[Argument]) extends Expr:
    def tpe = function.result

  /** `-` on a number. */
  final case class Negate(operand: Expr)(val span: Span) extends Expr:
    def tpe = operand.tpe

  /** `!`. */
  final case class Not(operand: Expr) extends Expr:
    def tpe = Type.Boolean

  /** An operator on two numbers of the same type, except that the right side of a shift can have any whole type. */
  final case class Arithmetic(op: ArithmeticOp, left: Expr, right: Expr)(val span: Span) extends Expr:
    def tpe = left.tpe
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
  case Run(expr: Expr)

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
