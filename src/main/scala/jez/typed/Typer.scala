package jez.typed

import scala.annotation.tailrec
import scala.collection.mutable.ListBuffer

import jez.syntax
import jez.syntax.{Definition, ParamKind, Pattern, SourceError, SourceFile, Span, TextPiece}

/** Looks up names and checks types. It covers numbers, `Boolean`, functions,
  * blocks, `if`, `while` and printing, and reports everything else that the
  * parser accepts as "can't be compiled yet".
  */
object Typer:

  /** Returns the program, or every error in the order of the source. */
  def check(file: SourceFile): Either[List[SourceError], Program] =
    val typer = Typer()
    val program = typer.program(file)
    (program, typer.errors) match
      case (Some(program), Nil) => Right(program)
      case (_, errors)          => Left(errors)

  private val types = List(Type.Int, Type.Long, Type.Float, Type.Double, Type.Boolean, Type.Unit).map(t => t.name -> t).toMap

  /** Decided for jez, but without code to run them yet. */
  private val laterTypes = Set(
    "Byte", "Short", "Char", "String", "Array", "List", "Vector", "Map", "Set", "MtList", "MtVector", "MtMap", "MtSet", "Result", "Future", "Shared"
  )
  private val laterNames = laterTypes ++ Set("Some", "None", "Ok", "Err", "Nil", "input")

  private val conversions = Map("toInt" -> Type.Int, "toLong" -> Type.Long, "toFloat" -> Type.Float, "toDouble" -> Type.Double)

  private val arithmetic = Map(
    "+" -> ArithmeticOp.Add,
    "-" -> ArithmeticOp.Subtract,
    "*" -> ArithmeticOp.Multiply,
    "/" -> ArithmeticOp.Divide,
    "%" -> ArithmeticOp.Remainder,
    "&" -> ArithmeticOp.And,
    "|" -> ArithmeticOp.Or,
    "^" -> ArithmeticOp.Xor,
    "<<" -> ArithmeticOp.ShiftLeft,
    ">>" -> ArithmeticOp.ShiftRight,
    ">>>" -> ArithmeticOp.ShiftRightUnsigned
  )
  private val comparisons = Map(
    "==" -> CompareOp.Equal,
    "!=" -> CompareOp.NotEqual,
    "<" -> CompareOp.Less,
    "<=" -> CompareOp.LessOrEqual,
    ">" -> CompareOp.Greater,
    ">=" -> CompareOp.GreaterOrEqual
  )

  /** What a name in a block stands for. */
  private enum Entry:
    case Defined(variable: Variable)

    /** Defined further down in the block, so it hides outer names but can't be used yet. */
    case Later

    /** Its definition has an error. */
    case Broken

  private type Scope = Map[String, Entry]

private final class Typer:
  import Typer.*

  private val found = ListBuffer.empty[SourceError]
  private var functions = Map.empty[String, Signature]

  def errors: List[SourceError] = found.toList.distinct.sortBy(_.span.start)

  private def report(message: String, span: Span): Unit = found += SourceError(message, span)

  private def invalid(message: String, span: Span): Expr =
    report(message, span)
    Expr.Invalid

  private def notYet(what: String, span: Span): Expr = invalid(s"$what can't be compiled yet", span)

  // Definitions

  def program(file: SourceFile): Option[Program] =
    val definitions = file.statements.flatMap {
      case function: Definition.Function => Some(function)
      case other =>
        notYet(describe(other), other.span): Unit
        None
    }
    val signatures = definitions.map(function => function -> signature(function))
    for (function, signature) <- signatures do
      if functions.contains(signature.name) then report(s"'${signature.name}' is defined twice", function.span)
      else functions += signature.name -> signature

    // Defaults can call any function, so they wait until all of them are known.
    val typed = signatures.map((function, early) => Function(withDefaults(function, early), body(function, early)))
    val complete = typed.map(f => f.signature.name -> f.signature).toMap
    main(definitions).map(_ => Program(typed, complete("main")))

  private def main(definitions: List[Definition.Function]): Option[Definition.Function] =
    val main = definitions.find(_.name == "main")
    main match
      case None => report("the program needs a 'fn main(): Unit' to start from", Span(0, 0))
      case Some(function) =>
        function.params match
          case None         => report("'main' needs parentheses: 'fn main(): Unit'", function.span)
          case Some(_ :: _) => notYet("a 'main' with parameters", function.span): Unit
          case Some(Nil)    => ()
        for result <- functions.get("main").map(_.result) if result != Type.Unit && result != Type.Unknown do
          report("'main' must have the result type 'Unit'", function.result.span)
    main

  private def signature(function: Definition.Function): Signature =
    if function.typeParams.nonEmpty then notYet("a function with type parameters", function.typeParams.head.span): Unit
    val params = function.params.map(_.map(parameter))
    for names <- function.params; duplicate <- names.diff(names.distinctBy(_.name)) do
      report(s"the parameter '${duplicate.name}' is defined twice", duplicate.span)
    Signature(function.name, params, typeOf(function.result))

  private def parameter(param: syntax.Param): Parameter =
    param.kind match
      case ParamKind.Single   => ()
      case ParamKind.Repeated => notYet("a parameter with '*'", param.span): Unit
      case ParamKind.OnDemand => notYet("a parameter with '=>'", param.span): Unit
    // The placeholder says only that there is a default.
    Parameter(Variable(param.name, typeOf(param.tpe), mutable = false), param.default.map(_ => Expr.Invalid))

  private def withDefaults(function: Definition.Function, early: Signature): Signature =
    val params = early.params.map(_.zip(function.params.getOrElse(Nil)).map { (parameter, param) =>
      parameter.copy(default = param.default.map(check(_, parameter.variable.tpe, Map.empty)))
    })
    Signature(early.name, params, early.result)

  private def body(function: Definition.Function, signature: Signature): Expr =
    val scope = signature.parameters.map(p => p.variable.name -> Entry.Defined(p.variable)).toMap
    function.body match
      case Some(body) => check(body, signature.result, scope)
      case None       => Expr.Invalid // the parser allows it only in traits

  private def typeOf(tpe: syntax.Type): Type = tpe match
    case syntax.Type.Named(List(name), Nil) if types.contains(name) => types(name)
    case syntax.Type.Named(path, _) =>
      val name = path.mkString(".")
      if laterTypes(name) then notYet(s"the type '$name'", tpe.span): Unit
      else if types.contains(name) then report(s"'$name' takes no type arguments", tpe.span)
      else report(s"there is no type '$name'", tpe.span)
      Type.Unknown
    case _: syntax.Type.Tuple    => unknownType("a tuple type", tpe.span)
    case _: syntax.Type.Function => unknownType("a function type", tpe.span)
    case _: syntax.Type.Optional => unknownType("an optional type", tpe.span)

  private def unknownType(what: String, span: Span): Type =
    notYet(what, span): Unit
    Type.Unknown

  // Expressions

  /** Types an expression in a place that needs `expected`. `Unit` accepts any
    * value and drops it, as in Scala.
    */
  private def check(expr: syntax.Expr, expected: Type, scope: Scope): Expr = expr match
    case syntax.Expr.If(condition, thenBranch, Some(elseBranch)) =>
      Expr.If(
        check(condition, Type.Boolean, scope),
        check(thenBranch, expected, scope),
        check(elseBranch, expected, scope)
      )
    case syntax.Expr.Block(statements) => block(statements, scope)(check(_, expected, _), expected, expr.span)
    case _ =>
      val typed = infer(expr, Some(expected), scope)
      conform(typed, expected, expr)

  private def conform(typed: Expr, expected: Type, source: syntax.Expr): Expr =
    if typed.tpe == expected || typed.tpe == Type.Unknown || expected == Type.Unknown then typed
    else if expected == Type.Unit then dropped(typed)
    else
      val hint = source match
        case syntax.Expr.If(_, _, None) => ". An 'if' without 'else' has no value"
        case _ if typed.tpe.isNumber && expected.isNumber => s". Convert it with '.to${expected.name}'"
        case _ => ""
      invalid(s"expected ${expected.name}, found ${typed.tpe.name}$hint", source.span)

  private def dropped(expr: Expr): Expr = Expr.Block(List(Statement.Run(expr)), Expr.UnitValue)

  /** Types an expression by what it says itself. `hint` is the type that the
    * surroundings need, and only written numbers adapt to it.
    */
  private def infer(expr: syntax.Expr, hint: Option[Type], scope: Scope): Expr = expr match
    case number: syntax.Expr.WholeNumber   => wholeNumber(number, hint)
    case number: syntax.Expr.DecimalNumber => decimalNumber(number, hint)
    case syntax.Expr.Bool(value)           => Expr.Bool(value)
    case syntax.Expr.UnitValue()           => Expr.UnitValue
    case syntax.Expr.Name(name)            => read(name, expr.span, scope)
    case syntax.Expr.Select(target, name)  => select(target, name, expr.span, scope)
    case call: syntax.Expr.Call            => this.call(call, scope)
    case prefix: syntax.Expr.Prefix        => this.prefix(prefix, hint, scope)
    case infix: syntax.Expr.Infix          => this.infix(infix, hint, scope)
    case assign: syntax.Expr.Assign        => this.assign(assign, scope)
    case syntax.Expr.Block(statements)     => block(statements, scope)(infer(_, hint, _), Type.Unit, expr.span)

    case syntax.Expr.If(condition, thenBranch, None) =>
      Expr.If(check(condition, Type.Boolean, scope), check(thenBranch, Type.Unit, scope), Expr.UnitValue)

    case syntax.Expr.If(condition, thenBranch, Some(elseBranch)) =>
      val test = check(condition, Type.Boolean, scope)
      val (thenValue, elseValue) = sameType(thenBranch, elseBranch, hint, scope)
      if thenValue.tpe == elseValue.tpe then Expr.If(test, thenValue, elseValue)
      else if thenValue.tpe == Type.Unknown || elseValue.tpe == Type.Unknown then Expr.Invalid
      else if thenValue.tpe == Type.Unit then Expr.If(test, thenValue, dropped(elseValue))
      else if elseValue.tpe == Type.Unit then Expr.If(test, dropped(thenValue), elseValue)
      else invalid(s"the branches of this 'if' have different types, ${thenValue.tpe.name} and ${elseValue.tpe.name}", expr.span)

    case syntax.Expr.While(condition, body) =>
      Expr.While(check(condition, Type.Boolean, scope), check(body, Type.Unit, scope))

    case _: syntax.Expr.Text =>
      notYet("a string outside 'print' and 'printch'", expr.span)
    case _ => notYet(describe(expr), expr.span)

  // Written numbers

  /** Whether an expression is a calculation made only of written numbers, which adapts as a whole. */
  private def isWritten(expr: syntax.Expr): Boolean = expr match
    case syntax.Expr.WholeNumber(_, _, long)                => !long
    case syntax.Expr.DecimalNumber(_, precision)            => precision.isEmpty
    case syntax.Expr.Prefix("-" | "~", operand)             => isWritten(operand)
    case syntax.Expr.Infix(left, "<<" | ">>" | ">>>", _)    => isWritten(left)
    case syntax.Expr.Infix(left, op, right)                 => arithmetic.contains(op) && isWritten(left) && isWritten(right)
    case syntax.Expr.If(_, thenBranch, Some(elseBranch))    => isWritten(thenBranch) && isWritten(elseBranch)
    case syntax.Expr.Block(List(only: syntax.Expr))         => isWritten(only)
    case _                                                  => false

  private def hasDecimal(expr: syntax.Expr): Boolean = expr match
    case _: syntax.Expr.DecimalNumber                    => true
    case syntax.Expr.Prefix(_, operand)                  => hasDecimal(operand)
    case syntax.Expr.Infix(left, "<<" | ">>" | ">>>", _) => hasDecimal(left)
    case syntax.Expr.Infix(left, _, right)               => hasDecimal(left) || hasDecimal(right)
    case syntax.Expr.If(_, thenBranch, Some(elseBranch)) => hasDecimal(thenBranch) || hasDecimal(elseBranch)
    case syntax.Expr.Block(List(only: syntax.Expr))      => hasDecimal(only)
    case _                                               => false

  /** Types two expressions that should have the same type, so that written numbers in one adapt to the other. */
  private def sameType(left: syntax.Expr, right: syntax.Expr, hint: Option[Type], scope: Scope): (Expr, Expr) =
    (isWritten(left), isWritten(right)) match
      case (true, true) =>
        val decimal = hasDecimal(left) || hasDecimal(right)
        val common = hint.filter(t => t.isNumber && !(decimal && t.isWhole)).getOrElse(if decimal then Type.Double else Type.Int)
        (infer(left, Some(common), scope), infer(right, Some(common), scope))
      case (true, false) =>
        val typed = infer(right, hint, scope)
        (infer(left, Some(typed.tpe), scope), typed)
      case (false, true) =>
        val typed = infer(left, hint, scope)
        (typed, infer(right, Some(typed.tpe), scope))
      case (false, false) => (infer(left, hint, scope), infer(right, hint, scope))

  private def wholeNumber(number: syntax.Expr.WholeNumber, hint: Option[Type]): Expr =
    val syntax.Expr.WholeNumber(value, hex, long) = number
    val tpe = if long then Type.Long else hint.filter(_.isNumber).getOrElse(Type.Int)
    // As in Scala, hexadecimal digits give the bits, so 0xFFFFFFFF is the Int -1.
    def fitting(size: Int): Option[Long] =
      if value.bitLength < size then Some(value.toLong)
      else if hex && value.signum > 0 && value.bitLength == size then Some((value - (BigInt(1) << size)).toLong)
      else None
    tpe match
      case Type.Float | Type.Double => decimal(BigDecimal(value), tpe, number.span)
      case _ =>
        fitting(if tpe == Type.Int then 32 else 64) match
          case Some(fits) => Expr.WholeNumber(fits, tpe)
          case None =>
            val advice = if tpe == Type.Int && fitting(64).isDefined then s". Write an 'L' after it to make it a Long" else ""
            invalid(s"this number doesn't fit in ${tpe.name}$advice", number.span)

  private def decimalNumber(number: syntax.Expr.DecimalNumber, hint: Option[Type]): Expr =
    val tpe = number.precision match
      case Some(syntax.Precision.Single) => Type.Float
      case Some(syntax.Precision.Double) => Type.Double
      case None                          => if hint.contains(Type.Float) then Type.Float else Type.Double
    decimal(number.value, tpe, number.span)

  private def decimal(value: BigDecimal, tpe: Type, span: Span): Expr =
    val rounded = if tpe == Type.Float then value.toFloat.toDouble else value.toDouble
    if rounded.isInfinite then invalid(s"this number is too large for ${tpe.name}", span)
    else if rounded == 0 && value.signum != 0 then invalid(s"this number is too close to 0 for ${tpe.name}", span)
    else Expr.DecimalNumber(rounded, tpe)

  // Names and calls

  private def variable(name: String, span: Span, entry: Entry): Option[Variable] = entry match
    case Entry.Defined(variable) => Some(variable)
    case Entry.Broken            => None
    case Entry.Later =>
      report(s"'$name' is used before it is defined", span)
      None

  private def read(name: String, span: Span, scope: Scope): Expr =
    scope.get(name) match
      case Some(entry) => variable(name, span, entry).fold(Expr.Invalid)(Expr.Read(_))
      case None =>
        functions.get(name) match
          case Some(function) if function.params.isEmpty => Expr.Call(function, Nil)
          case Some(_)                                   => invalid(s"'$name' is a function. Call it with parentheses", span)
          case None if name == "print" || name == "printch" => invalid(s"'$name' is a function. Call it with parentheses", span)
          case None                                      => undefined(name, span)

  private def undefined(name: String, span: Span): Expr =
    if laterNames(name) then notYet(s"'$name'", span) else invalid(s"'$name' is not defined", span)

  private def select(target: syntax.Expr, name: String, span: Span, scope: Scope): Expr =
    val value = infer(target, None, scope)
    if value.tpe == Type.Unknown then Expr.Invalid
    else
      conversions.get(name) match
        case Some(tpe) if value.tpe.isNumber => Expr.Convert(value, tpe)(span)
        case _                               => invalid(s"${value.tpe.name} has no member '$name'", span)

  private def call(call: syntax.Expr.Call, scope: Scope): Expr = call.target match
    case syntax.Expr.Name(name) =>
      (scope.get(name), functions.get(name)) match
        case (Some(entry), _) =>
          for found <- variable(name, call.target.span, entry) if found.tpe != Type.Unknown do
            report(s"'$name' is a value, not a function", call.target.span)
          ignoreArguments(call.args, scope)
        case (None, Some(function)) =>
          function.params match
            case Some(params) => Expr.Call(function, arguments(name, params, call, scope))
            case None =>
              report(s"'$name' is called without parentheses", call.span)
              ignoreArguments(call.args, scope)
        case (None, None) if name == "print" || name == "printch" => print(name, call, scope)
        case (None, None) =>
          undefined(name, call.target.span): Unit
          ignoreArguments(call.args, scope)
    case syntax.Expr.Select(target, name) if conversions.contains(name) && call.args.isEmpty =>
      infer(target, None, scope): Unit
      invalid(s"'$name' is called without parentheses", call.span)
    case _ => notYet("calling anything but a named function", call.span)

  /** Still finds the errors inside the arguments of a call that has one itself. */
  private def ignoreArguments(args: List[syntax.Argument], scope: Scope): Expr =
    args.foreach(arg => infer(arg.value, None, scope))
    Expr.Invalid

  private def arguments(function: String, params: List[Parameter], call: syntax.Expr.Call, scope: Scope): List[Argument] =
    var filled = Map.empty[String, Span]
    var named = false
    val result = call.args.zipWithIndex.flatMap { (arg, index) =>
      if arg.spread then notYet("an argument with '*'", arg.span): Unit
      val parameter = arg.name match
        case Some(name) =>
          named = true
          val parameter = params.find(_.variable.name == name)
          if parameter.isEmpty then report(s"'$function' has no parameter '$name'", arg.span)
          parameter
        case None if named =>
          report("an argument without a name can't follow one with a name", arg.span)
          None
        case None =>
          val parameter = params.lift(index)
          if parameter.isEmpty then report(s"'$function' takes ${count(params.length, "argument")}, not ${call.args.length}", arg.span)
          parameter
      parameter match
        case None =>
          infer(arg.value, None, scope): Unit
          None
        case Some(parameter) =>
          val name = parameter.variable.name
          if filled.contains(name) then report(s"the parameter '$name' is given twice", arg.span)
          filled += name -> arg.span
          Some(Argument(parameter, check(arg.value, parameter.variable.tpe, scope)))
    }
    val missing = params.filter(p => p.default.isEmpty && !filled.contains(p.variable.name)).map(p => s"'${p.variable.name}'")
    // With an argument that fits nowhere, the missing one is probably the same mistake.
    if missing.nonEmpty && result.length == call.args.length then
      report(s"this call of '$function' needs a value for ${missing.mkString(" and ")}", call.span)
    result

  private def count(number: Int, what: String): String = number match
    case 0 => s"no ${what}s"
    case 1 => s"1 $what"
    case _ => s"$number ${what}s"

  private def print(name: String, call: syntax.Expr.Call, scope: Scope): Expr =
    call.args match
      case Nil if name == "print" => Expr.Print(Nil, endsLine = true)
      case List(syntax.Argument(None, value, false)) => Expr.Print(printed(value, scope), endsLine = name == "print")
      case _ =>
        report(s"'$name' takes one value", call.span)
        ignoreArguments(call.args, scope)

  private def printed(value: syntax.Expr, scope: Scope): List[PrintPiece] = value match
    case syntax.Expr.Text(pieces) =>
      pieces.flatMap {
        case TextPiece.Characters(text) => List(PrintPiece.Characters(text))
        case TextPiece.Value(inserted)  => printed(inserted, scope)
      }
    case _ =>
      val typed = infer(value, None, scope)
      if typed.tpe == Type.Unit then report("this has no value to print", value.span)
      List(PrintPiece.Value(typed))

  // Operators

  private def prefix(prefix: syntax.Expr.Prefix, hint: Option[Type], scope: Scope): Expr =
    val operator = prefix.operator
    if operator == "!" then Expr.Not(check(prefix.operand, Type.Boolean, scope))
    else
      val operand = infer(prefix.operand, hint, scope)
      if operand.tpe == Type.Unknown then operand
      else if operator == "-" && operand.tpe.isNumber then Expr.Negate(operand)(prefix.span)
      else if operator == "~" && operand.tpe.isWhole then
        Expr.Arithmetic(ArithmeticOp.Xor, operand, Expr.WholeNumber(-1, operand.tpe))(prefix.span)
      else wrongOperand(operator, operand.tpe, prefix.span)

  private def wrongOperand(operator: String, tpe: Type, span: Span): Expr =
    invalid(s"'$operator' doesn't work on ${tpe.name}", span)

  private def infix(infix: syntax.Expr.Infix, hint: Option[Type], scope: Scope): Expr =
    val syntax.Expr.Infix(left, operator, right) = infix
    operator match
      case "&&" => Expr.Both(check(left, Type.Boolean, scope), check(right, Type.Boolean, scope))
      case "||" => Expr.Either(check(left, Type.Boolean, scope), check(right, Type.Boolean, scope))
      case _ if arithmetic.contains(operator) =>
        val op = arithmetic(operator)
        val (leftValue, rightValue) =
          if op.isShift then (infer(left, hint, scope), infer(right, None, scope))
          else sameType(left, right, hint, scope)
        val accepts = (tpe: Type) => if op.isOnBits then tpe.isWhole else tpe.isNumber
        operands(operator, leftValue, rightValue, accepts, sameTypes = !op.isShift, infix.span)
          .getOrElse(Expr.Arithmetic(op, leftValue, rightValue)(infix.span))
      case _ if comparisons.contains(operator) =>
        val op = comparisons(operator)
        val (leftValue, rightValue) = sameType(left, right, None, scope)
        val isEquality = op == CompareOp.Equal || op == CompareOp.NotEqual
        val accepts = (tpe: Type) => tpe.isNumber || isEquality && tpe == Type.Boolean
        operands(operator, leftValue, rightValue, accepts, sameTypes = true, infix.span)
          .getOrElse(Expr.Compare(op, leftValue, rightValue))
      case _ => notYet(s"'$operator' between two values", infix.span)

  /** Returns the replacement for an operator whose operands are wrong. */
  private def operands(
      operator: String,
      left: Expr,
      right: Expr,
      accepts: Type => Boolean,
      sameTypes: Boolean,
      span: Span
  ): Option[Expr] =
    if left.tpe == Type.Unknown || right.tpe == Type.Unknown then Some(Expr.Invalid)
    else
      List(left.tpe, right.tpe).find(!accepts(_)) match
        case Some(wrong) => Some(wrongOperand(operator, wrong, span))
        case None if sameTypes && left.tpe != right.tpe =>
          val advice = "Convert one of them, for example with '.toDouble'"
          Some(invalid(s"'$operator' needs the same type on both sides, but has ${left.tpe.name} and ${right.tpe.name}. $advice", span))
        case None => None

  // Blocks and variables

  private def assign(assign: syntax.Expr.Assign, scope: Scope): Expr = assign.target match
    case target @ syntax.Expr.Name(name) =>
      val variable = scope.get(name) match
        case Some(entry) => this.variable(name, target.span, entry)
        case None =>
          if functions.contains(name) then report(s"'$name' is a function, so it can't be assigned to", target.span)
          else undefined(name, target.span): Unit
          None
      variable match
        case None =>
          infer(assign.value, None, scope): Unit
          Expr.Invalid
        case Some(variable) =>
          if !variable.mutable then report(s"'$name' can't be changed. Only an 'mt' can", target.span)
          val value = assign.operator match
            case None           => assign.value
            case Some(operator) => syntax.Expr.Infix(target, operator, assign.value)(using assign.span)
          Expr.Assign(variable, check(value, variable.tpe, scope))
    case _ => notYet("assigning to anything but a name", assign.span)

  /** `last` types the final expression. `needed` is the type to give when there is none. */
  private def block(statements: List[syntax.Statement], outer: Scope)(
      last: (syntax.Expr, Scope) => Expr,
      needed: Type,
      span: Span
  ): Expr =
    val names = statements.collect { case Definition.Value(_, _, Pattern.Bind(name), _, _) => name }
    val typed = List.newBuilder[Statement]

    def withoutValue: Expr =
      if needed == Type.Unit || needed == Type.Unknown then Expr.UnitValue
      else invalid(s"expected ${needed.name}, but this block doesn't end with a value", span)

    @tailrec def run(rest: List[syntax.Statement], scope: Scope): Expr = rest match
      case Nil                            => withoutValue
      case List(expr: syntax.Expr)        => last(expr, scope)
      case (expr: syntax.Expr) :: more =>
        typed += Statement.Run(infer(expr, None, scope))
        run(more, scope)
      case (value: Definition.Value) :: more => run(more, define(value, scope, typed += _))
      case other :: more =>
        notYet(describe(other), other.span): Unit
        run(more, scope)

    val result = run(statements, outer ++ names.map(_ -> Entry.Later))
    Expr.Block(typed.result(), result)

  /** Returns the scope for the statements after the definition. */
  private def define(definition: Definition.Value, scope: Scope, add: Statement => Unit): Scope =
    if definition.modifiers.nonEmpty then notYet("a marked value in a function", definition.span): Unit
    val declared = definition.tpe.map(typeOf)
    val value = declared match
      case Some(tpe) => check(definition.value, tpe, scope)
      case None      => infer(definition.value, None, scope)
    definition.target match
      case Pattern.Bind(name) =>
        if scope.get(name).exists(_ != Entry.Later) then report(s"'$name' is defined twice in this block", definition.span)
        val tpe = declared.getOrElse(value.tpe)
        if tpe == Type.Unknown then scope.updated(name, Entry.Broken)
        else
          val variable = Variable(name, tpe, definition.mutable)
          add(Statement.Define(variable, value))
          scope.updated(name, Entry.Defined(variable))
      case Pattern.Wildcard() =>
        add(Statement.Run(value))
        scope
      case _ =>
        notYet("taking a value apart", definition.target.span): Unit
        scope

  private def describe(statement: syntax.Statement): String = statement match
    case _: syntax.Import           => "an import"
    case _: Definition.Value        => "a value outside a function"
    case _: Definition.Function     => "a function inside a function"
    case _: Definition.Alias        => "a type alias"
    case _: Definition.Record       => "a record"
    case _: Definition.Class        => "a class"
    case _: Definition.Trait        => "a trait"
    case _: Definition.Enum | _: Definition.EnumCase => "an enum"
    case _: Definition.Object | _: Definition.Companion => "an object"
    case _: Definition.Extension    => "an extension"
    case _: syntax.Expr.Character   => "a character"
    case _: syntax.Expr.Tuple       => "a tuple"
    case _: syntax.Expr.This        => "'this'"
    case _: syntax.Expr.Brackets    => "'[...]' after a value"
    case _: syntax.Expr.PassUp      => "'?'"
    case _: syntax.Expr.For         => "'for'"
    case _: syntax.Expr.Match       => "'match'"
    case _: syntax.Expr.Lambda | _: syntax.Expr.MatchLambda | _: syntax.Expr.ShortLambda | _: syntax.Expr.Placeholder =>
      "a function value"
    case _ => "this"
