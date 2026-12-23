package jez.typed

import scala.annotation.tailrec

import jez.syntax
import jez.syntax.{Definition, Modifier, Span, TextPiece, Variance}

/** What a name in a block stands for. */
private enum Entry:
  case Defined(variable: Variable)

  /** Defined further down in the block, so it hides outer names but can't be used yet. */
  case Later

  /** A changeable field, in a function value that is made before the object exists. */
  case Unfinished

  /** Its definition has an error. */
  case Broken

/** What code can name. `owner` is the type whose body the code is in, and
  * `self` is `this`, which only methods have. `placeholders` are the
  * parameters that `_` stands for. `unfinished` is set in a class body until
  * every field has a value, and holds the variables of the changeable fields.
  * `outside` holds the changeable variables around the closest function value,
  * which can read them but not change them.
  */
private final case class Scope(
    names: Map[String, Entry],
    typeNames: Typer.TypeNames,
    owner: Option[DataType],
    self: Option[Variable],
    placeholders: List[Variable] = Nil,
    unfinished: Option[Set[Variable]] = None,
    outside: Set[Variable] = Set.empty
)

private object Bodies:

  /** The internal name of the method that defines `-v`. */
  val negation = "-()"

  /** A name for a value that has none in the source. The space keeps it apart from those that do. */
  private val hidden = "a value"

  /** How a method is written in jez. */
  def shownName(name: String): String = if name == negation then "-" else name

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

  def count(number: Int, what: String): String = number match
    case 0 => s"no ${what}s"
    case 1 => s"1 $what"
    case _ => s"$number ${what}s"

  def describe(statement: syntax.Statement): String = statement match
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
    case _: syntax.Expr.Tuple       => "a tuple"
    case _: syntax.Expr.This        => "'this'"
    case _: syntax.Expr.Brackets    => "'[...]' after a value"
    case _: syntax.Expr.PassUp      => "'?'"
    case _: syntax.Expr.Match       => "'match'"
    case _ => "this"

/** Checks the code inside functions and defaults. */
private final class Bodies(typer: Typer, errors: Errors, types: Map[String, DataType], functions: Map[String, Signature]):
  import Bodies.*

  private val inference = Inference(errors)

  /** What an expression refers to when it names a definition or a member. */
  private enum Meaning:
    case Value(expr: Expr)
    case Function(function: Signature, receiver: Option[Expr], isExact: Boolean)
    case Create(dataCase: DataCase)
    case Copy(receiver: Expr, data: Type.Data)
    case Print(endsLine: Boolean)

    /** `Array` itself, or one of `Array.fill` and `Array.tabulate`. */
    case NewArray(function: Option[String])

  private def invalid(message: String, span: Span): Expr =
    errors.report(message, span)
    Expr.Invalid

  private def notYet(what: String, span: Span): Expr =
    errors.notYet(what, span)
    Expr.Invalid

  // Expressions

  /** Types code that stands on its own, such as a function's body. */
  def complete(expr: syntax.Expr, expected: Type, scope: Scope): Expr =
    inference.completing(check(expr, expected, scope))

  /** Types an expression in a place that needs `expected`. `Unit` accepts any
    * value and drops it, as in Scala.
    */
  private def check(expr: syntax.Expr, expected: Type, scope: Scope): Expr =
    val isOpen = expected.known.isInstanceOf[Type.Open]
    expr match
      case syntax.Expr.If(condition, thenBranch, Some(elseBranch)) if !isOpen =>
        Expr.If(
          check(condition, Type.Boolean, scope),
          check(thenBranch, expected, scope),
          check(elseBranch, expected, scope)
        )
      case syntax.Expr.Match(value, cases) if !isOpen =>
        matching(value, cases, expr.span, scope)(_.map((body, inner) => check(body, expected, inner)))
      case syntax.Expr.Block(statements) if !isOpen => block(statements, scope)(check(_, expected, _), expected, expr.span)
      case _ => conform(infer(expr, Some(expected), scope), expected, expr)

  private def conform(typed: Expr, expected: Type, source: syntax.Expr): Expr =
    val tpe = typed.tpe.known
    if expected.known == Type.Unit && tpe != Type.Unit then dropped(typed)
    else convert(typed, expected).getOrElse {
      val hint = source match
        case syntax.Expr.If(_, _, None)                         => ". An 'if' without 'else' has no value"
        case _ if tpe.isNumber && expected.isNumber             => s". Convert it with '.to${expected.show}'"
        case _                                                  => ""
      if isSpecial(tpe, expected) then notYet(s"using ${tpe.show} as ${expected.show}", source.span)
      else invalid(s"expected ${expected.show}, found ${tpe.show}$hint", source.span)
    }

  /** Makes a value fit a type that it has or extends. */
  private def convert(value: Expr, expected: Type): Option[Expr] =
    if inference.same(value.tpe, expected) then Some(value)
    else
      (value.tpe.known, expected.known) match
        case (Type.Function(params, result), Type.Function(neededParams, neededResult)) if params.length == neededParams.length =>
          val function = Variable("function", value.tpe, mutable = false)
          val inputs = neededParams.map(Variable("input", _, mutable = false))
          val args = inputs.zip(params).map((input, param) => convert(Expr.Read(input), param))
          Option.when(args.forall(_.isDefined))(Expr.CallValue(Expr.Read(function), args.flatten, result))
            .flatMap(convert(_, neededResult))
            .map(body => Expr.Block(List(Statement.Define(function, value)), Expr.Lambda(inputs, body)))
        case (found, needed: Type.Data) if needed.definition.isTrait =>
          Members.as(found, needed.definition).filter(inference.same(_, needed)).map(_ => Expr.AsTrait(value, needed))
        case _ => None

  /** Whether `in` and `out` marks make one type a special case of another. */
  private def isSpecial(tpe: Type, general: Type): Boolean = (tpe.known, general.known) match
    case (Type.Function(params, result), Type.Function(others, otherResult)) =>
      params.length == others.length && others.zip(params).forall(isSpecial(_, _)) && isSpecial(result, otherResult)
    case (found, needed: Type.Data) =>
      Members.as(found, needed.definition).exists { data =>
        data.args.zip(needed.args).zip(needed.definition.typeParams).forall { case ((arg, other), param) =>
          param.variance match
            case Variance.Out   => isSpecial(arg, other)
            case Variance.In    => isSpecial(other, arg)
            case Variance.Exact => isSame(arg, other)
        }
      }
    case (found, needed) => isSame(found, needed)

  private def isSame(first: Type, second: Type): Boolean = first.replace(Map.empty) == second.replace(Map.empty)

  private def dropped(expr: Expr): Expr = Expr.Block(List(Statement.Run(expr)), Expr.UnitValue)

  private def isUnknown(expr: Expr): Boolean = expr.tpe.known == Type.Unknown

  /** Types an expression by what it says itself. `hint` is the type that the
    * surroundings need. Written numbers adapt to it, and it can tell what type
    * parameters stand for.
    */
  private def infer(expr: syntax.Expr, hint: Option[Type], scope: Scope): Expr = expr match
    case number: syntax.Expr.WholeNumber   => wholeNumber(number, hint)
    case number: syntax.Expr.DecimalNumber => decimalNumber(number, hint)
    case syntax.Expr.Bool(value)           => Expr.Bool(value)
    case syntax.Expr.UnitValue()           => Expr.UnitValue
    case syntax.Expr.This() =>
      val message =
        if scope.unfinished.isDefined then "'this' can't be used before every field has a value" else "'this' can only be used in a method"
      scope.self.fold(invalid(message, expr.span))(Expr.Read(_))
    case _: syntax.Expr.Name | _: syntax.Expr.Select => read(expr, None, hint, scope)
    case brackets: syntax.Expr.Brackets    => this.brackets(brackets, hint, scope)
    case call: syntax.Expr.Call            => this.call(call, hint, scope)
    case prefix: syntax.Expr.Prefix        => this.prefix(prefix, hint, scope)
    case infix: syntax.Expr.Infix          => this.infix(infix, hint, scope)
    case assign: syntax.Expr.Assign        => this.assign(assign, scope)
    case syntax.Expr.Block(statements)     => block(statements, scope)(infer(_, hint, _), Type.Unit, expr.span)

    case syntax.Expr.If(condition, thenBranch, None) =>
      Expr.If(check(condition, Type.Boolean, scope), check(thenBranch, Type.Unit, scope), Expr.UnitValue)

    case syntax.Expr.If(condition, thenBranch, Some(elseBranch)) =>
      val test = check(condition, Type.Boolean, scope)
      sameType(together(List(thenBranch -> scope, elseBranch -> scope), hint), "the branches of this 'if'", expr.span) match
        case List(thenValue, elseValue) => Expr.If(test, thenValue, elseValue)
        case _                          => Expr.Invalid

    case syntax.Expr.Match(value, cases) =>
      matching(value, cases, expr.span, scope)(bodies => sameType(together(bodies, hint), "the cases of this 'match'", expr.span))

    case syntax.Expr.While(condition, body) =>
      Expr.While(check(condition, Type.Boolean, scope), check(body, Type.Unit, scope))

    case syntax.Expr.Lambda(params, body) =>
      lambda(params.map(p => (p.name, p.tpe.map(typer.typeOf(_, scope.typeNames)), p.span)), hint, expr.span, scope) { (_, needed, inner) =>
        lambdaBody(body, needed, inner)
      }
    case syntax.Expr.ShortLambda(count, body) =>
      // In `add(5, _)`, the called function tells the type.
      val fromCall = body match
        case syntax.Expr.Call(_, args) => args.map(_.value).collect { case syntax.Expr.Placeholder(index) => index }.toSet
        case _                         => Set.empty[Int]
      lambda(List.fill(count)((None, None, expr.span)), hint, expr.span, scope, fromCall) { (params, needed, inner) =>
        lambdaBody(body, needed, inner.copy(placeholders = params))
      }
    case syntax.Expr.MatchLambda(cases) =>
      lambda(List((None, None, expr.span)), hint, expr.span, scope) { (params, needed, inner) =>
        // The value to match is the parameter, which has no name in the source.
        val value = syntax.Expr.Name(hidden)(using expr.span)
        val names = inner.names.updated(hidden, Entry.Defined(params.head))
        lambdaBody(syntax.Expr.Match(value, cases)(using expr.span), needed, inner.copy(names = names))
      }
    case syntax.Expr.Placeholder(index) =>
      scope.placeholders.lift(index).filter(_.tpe.known != Type.Unknown).fold(Expr.Invalid)(Expr.Read(_))

    case syntax.Expr.Character(codePoint)                                => Expr.Character(codePoint)
    case syntax.Expr.Text(Nil)                                           => Expr.Text("")
    case syntax.Expr.Text(List(TextPiece.Characters(text)))              => Expr.Text(text)
    case _: syntax.Expr.Text                                             => format(expr, scope)
    case loop: syntax.Expr.For                                           => forLoop(loop, hint, scope)
    case _ => notYet(describe(expr), expr.span)

  // Function values

  /** Types a function value. `params` have their written types. The types of
    * those whose index is in `later` can also come from the body. `body` gets the
    * parameters, the result type that the surroundings need, and the scope.
    */
  private def lambda(
      params: List[(Option[String], Option[Type], Span)],
      hint: Option[Type],
      span: Span,
      scope: Scope,
      later: Set[Int] = Set.empty
  )(
      body: (List[Variable], Option[Type], Scope) => Expr
  ): Expr =
    val (neededParams, neededResult) = hint.map(_.known) match
      case Some(Type.Function(inputs, result)) =>
        if inputs.length == params.length then (inputs.map(Some(_)), Some(result))
        else
          errors.report(s"expected a function with ${count(inputs.length, "parameter")}, but this one has ${params.length}", span)
          (params.map(_ => Some(Type.Unknown)), Some(Type.Unknown))
      case Some(Type.Unknown) => (params.map(_ => Some(Type.Unknown)), Some(Type.Unknown))
      case _                  => (params.map(_ => None), None)
    val variables = params.zip(neededParams).zipWithIndex.map { case (((name, written, place), needed), index) =>
      def fromBody = Option.when(later(index))(needed.getOrElse(inference.open(TypeParam("_", Variance.Exact), place)))
      val tpe = written.orElse(needed.filter(!_.known.isInstanceOf[Type.Open])).orElse(fromBody).getOrElse {
        val example = name.fold("'(x: Int) => ...'")(name => s"'($name: Int) => ...'")
        errors.report(s"can't tell the type of ${name.fold("this parameter")(n => s"'$n'")}. Write it, as in $example", place)
        Type.Unknown
      }
      for expected <- needed if written.isDefined do inference.same(tpe, expected): Unit
      Variable(name.getOrElse("_"), tpe, mutable = false)
    }
    val named = params.zip(variables).collect { case ((Some(name), _, place), variable) => (name, variable, place) }
    for (name, _, place) <- named.diff(named.distinctBy(_._1)) do errors.report(s"the parameter '$name' is defined twice", place)
    // The object doesn't exist yet, so the function can't share its changeable fields.
    val outer = scope.names.map {
      case (name, Entry.Defined(variable)) if scope.unfinished.exists(_(variable)) => name -> Entry.Unfinished
      case other                                                                 => other
    }
    val inner = named.map((name, variable, _) => name -> (if variable.tpe.known == Type.Unknown then Entry.Broken else Entry.Defined(variable)))
    val changeable = scope.names.values.collect { case Entry.Defined(variable) if variable.mutable => variable }.toSet
    val result = body(variables, neededResult, scope.copy(names = outer ++ inner, outside = changeable))
    if isUnknown(result) || variables.exists(_.tpe.known == Type.Unknown) then Expr.Invalid else Expr.Lambda(variables, result)

  private def lambdaBody(body: syntax.Expr, needed: Option[Type], scope: Scope): Expr = needed match
    case Some(tpe) => check(body, tpe, scope)
    case None      => infer(body, None, scope)

  /** Whether an argument is a function value whose parameters get their types from the call. */
  private def needsTypes(expr: syntax.Expr): Boolean = expr match
    case syntax.Expr.Lambda(params, _)                              => params.exists(_.tpe.isEmpty)
    case _: syntax.Expr.ShortLambda | _: syntax.Expr.MatchLambda    => true
    case syntax.Expr.Block(List(only: syntax.Expr))                 => needsTypes(only)
    case _                                                          => false

  /** Makes a function value of a function's name. */
  private def functionValue(
      function: Signature,
      receiver: Option[Expr],
      isExact: Boolean,
      written: Option[List[Type]],
      span: Span,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    checkAccess(function, span, scope)
    val (typeArgs, replacements) = instantiate(function, receiver, written, span)
    val inputs = function.parameters.map(p => Variable(p.name, p.variable.tpe.replace(replacements), mutable = false))
    for needed <- hint do inference.same(Type.Function(inputs.map(_.tpe), function.result.replace(replacements)), needed): Unit
    def value(receiver: Option[Expr]): Expr =
      val args = function.parameters.zip(inputs).map((parameter, input) => Argument(parameter, Expr.Read(input)))
      Expr.Lambda(inputs, Expr.Call(function, typeArgs, receiver, args, isExact))
    receiver match
      case None => value(None)
      case Some(found) =>
        val (setup, read) = named(found)
        Expr.Block(setup, value(Some(read)))

  /** Gives a value a name if it has none, so that it can be read several times. */
  private def named(value: Expr): (List[Statement], Expr) = value match
    case Expr.Read(variable) if !variable.mutable => (Nil, value)
    case _ =>
      val variable = Variable("value", value.tpe, mutable = false)
      (List(Statement.Define(variable, value)), Expr.Read(variable))

  /** Calls a function value. */
  private def callValue(function: Expr, inputs: List[Type], result: Type, args: List[syntax.Argument], span: Span, scope: Scope): Expr =
    for arg <- args do
      if arg.name.isDefined then errors.report("the arguments of a function value have no names", arg.span)
      if arg.spread then errors.notYet("an argument with '*'", arg.span)
    if args.length != inputs.length then
      errors.report(s"this function takes ${count(inputs.length, "argument")}, not ${args.length}", span)
      ignoreArguments(args, scope)
    else Expr.CallValue(function, args.zip(inputs).map((arg, input) => check(arg.value, input, scope)), result)

  // Branches

  /** Makes the values of several branches fit together. Returns an empty list if they don't. */
  private def sameType(values: List[Expr], what: String, span: Span): List[Expr] =
    if values.exists(isUnknown) then Nil
    else if values.exists(_.tpe.known == Type.Unit) then values.map(v => if v.tpe.known == Type.Unit then v else dropped(v))
    else
      values.tail.find(v => !inference.same(values.head.tpe, v.tpe)) match
        case None => values
        case Some(other) =>
          errors.report(s"$what have different types, ${values.head.tpe.show} and ${other.tpe.show}", span)
          Nil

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

  /** Types expressions that should have the same type, so that written numbers adapt to the others. */
  private def together(parts: List[(syntax.Expr, Scope)], hint: Option[Type]): List[Expr] =
    val written = parts.map((expr, _) => isWritten(expr))
    if written.forall(identity) then
      val common = writtenType(parts.map(_._1), hint)
      parts.map((expr, scope) => infer(expr, Some(common), scope))
    else
      val others = parts.zip(written).map { case ((expr, scope), isWritten) => Option.when(!isWritten)(infer(expr, hint, scope)) }
      val needed = others.flatten.map(_.tpe).find(_.isNumber).orElse(hint)
      parts.zip(others).map { case ((expr, scope), typed) => typed.getOrElse(infer(expr, needed, scope)) }

  private def writtenType(numbers: List[syntax.Expr], hint: Option[Type]): Type =
    val decimal = numbers.exists(hasDecimal)
    hint.map(_.known).filter(t => t.isNumber && !(decimal && t.isWhole)).getOrElse(if decimal then Type.Double else Type.Int)

  private def wholeNumber(number: syntax.Expr.WholeNumber, hint: Option[Type]): Expr =
    val syntax.Expr.WholeNumber(value, hex, long) = number
    val tpe = if long then Type.Long else hint.map(_.known).filter(_.isNumber).getOrElse(Type.Int)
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
            invalid(s"this number doesn't fit in ${tpe.show}$advice", number.span)

  private def decimalNumber(number: syntax.Expr.DecimalNumber, hint: Option[Type]): Expr =
    val tpe = number.precision match
      case Some(syntax.Precision.Single) => Type.Float
      case Some(syntax.Precision.Double) => Type.Double
      case None                          => if hint.exists(_.known == Type.Float) then Type.Float else Type.Double
    decimal(number.value, tpe, number.span)

  private def decimal(value: BigDecimal, tpe: Type, span: Span): Expr =
    val rounded = if tpe == Type.Float then value.toFloat.toDouble else value.toDouble
    if rounded.isInfinite then invalid(s"this number is too large for ${tpe.show}", span)
    else if rounded == 0 && value.signum != 0 then invalid(s"this number is too close to 0 for ${tpe.show}", span)
    else Expr.DecimalNumber(rounded, tpe)

  // Names

  /** Finds out what a name or a member refers to. Reports what doesn't exist.
    * If `hint` is an enum, its cases can be named without it.
    */
  private def meaning(expr: syntax.Expr, hint: Option[Type], scope: Scope): Meaning = expr match
    case syntax.Expr.Name(name) =>
      def ownMember = scope.self.flatMap(self => member(Expr.Read(self), name, expr.span, scope))
      def neededCase = hint.flatMap(caseOf(_, name)).map(Meaning.Create(_))
      def ownCase = scope.owner.filter(_.isEnum).flatMap(_.findCase(name)).map(Meaning.Create(_))
      def ownCompanion =
        if scope.self.isDefined || scope.unfinished.isDefined then None else scope.owner.flatMap(_.companion.get(name)).map(Meaning.Function(_, None, isExact = false))
      def function = functions.get(name).map(Meaning.Function(_, None, isExact = false))
      def record = types.get(name).filter(data => data.isRecord || data.isClass).map(data => Meaning.Create(data.cases.head))
      def tooEarly = scope.unfinished.flatMap(_ => scope.owner).flatMap(owner => Members.method(owner.self, name)).map { _ =>
        Meaning.Value(invalid(s"'$name' can't be used before every field has a value", expr.span))
      }
      scope.names.get(name) match
        case Some(entry) => Meaning.Value(variable(name, expr.span, entry).fold(Expr.Invalid)(Expr.Read(_)))
        case None =>
          ownMember.orElse(tooEarly).orElse(neededCase).orElse(ownCase).orElse(ownCompanion).orElse(function).orElse(record).getOrElse {
            if name == DataType.Array.name then Meaning.NewArray(None)
            else if name == "print" || name == "printch" then Meaning.Print(endsLine = name == "print")
            else if types.contains(name) then Meaning.Value(invalid(s"'$name' is a type, not a value", expr.span))
            else Meaning.Value(undefined(name, hint, expr.span))
          }

    case syntax.Expr.Select(target @ syntax.Expr.Name(typeName), name) if isTypeName(typeName, scope) =>
      val data = types(typeName)
      val dataCase = if data.isEnum then data.findCase(name) else None
      dataCase.map(Meaning.Create(_)).orElse(data.companion.get(name).map(Meaning.Function(_, None, isExact = false))).getOrElse {
        Meaning.Value(invalid(s"'$typeName' has no '$name'", expr.span))
      }

    case syntax.Expr.Select(target @ syntax.Expr.Name(DataType.Array.name), name) if isArrayName(target, scope) =>
      if name == "fill" || name == "tabulate" then Meaning.NewArray(Some(name))
      else Meaning.Value(invalid(s"'Array' has no '$name'", expr.span))

    case syntax.Expr.Select(target: syntax.Expr.Super, name) => replaced(target, name, scope)

    case syntax.Expr.Select(target, name) =>
      val receiver = infer(target, None, scope)
      if isUnknown(receiver) then Meaning.Value(Expr.Invalid)
      else
        val conversion =
          if receiver.tpe.isNumber then conversions.get(name)
          else if receiver.tpe.known == Type.Char && name == "toInt" then Some(Type.Int)
          else None
        conversion.map(tpe => Meaning.Value(Expr.Convert(receiver, tpe)(expr.span)))
          .orElse(member(receiver, name, expr.span, scope))
          .orElse(Option.when(name == "size" && hasSize(receiver.tpe))(Meaning.Value(Expr.Size(receiver))))
          .orElse(Option.when(name == "toString")(Meaning.Value(text(receiver, target))))
          .getOrElse(Meaning.Value(invalid(s"${receiver.tpe.show} has no member '$name'", expr.span)))

    case _ => Meaning.Value(infer(expr, None, scope))

  private def isArrayName(name: syntax.Expr, scope: Scope): Boolean = name match
    case syntax.Expr.Name(DataType.Array.name) => meaning(name, None, scope) == Meaning.NewArray(None)
    case _                                     => false

  private def hasSize(tpe: Type): Boolean = tpe.known == Type.String || elementOf(tpe).isDefined

  /** The type of the elements, if the type is an array. */
  private def elementOf(tpe: Type): Option[Type] = tpe.known match
    case Type.Data(DataType.Array, List(element)) => Some(element)
    case _                                        => None

  /** The finished method that `super` stands for. */
  private def replaced(target: syntax.Expr.Super, name: String, scope: Scope): Meaning =
    def wrong(message: String) = Meaning.Value(invalid(message, target.span))
    (scope.self, scope.owner) match
      case (Some(self), Some(owner)) =>
        val found = target.from match
          case None => Right(Members.inherited(owner.self, name))
          case Some(parentName) =>
            owner.parents.find(_.definition.name == parentName)
              .toRight(s"'${owner.name}' doesn't extend '$parentName' directly")
              .map(parent => Members.method(parent, name).filter(!_.signature.isPrivate).toList)
        found.map(_.filter(_.signature.isFinished)) match
          case Left(message)    => wrong(message)
          case Right(List(one)) => Meaning.Function(one.signature, Some(Expr.Read(self)), isExact = true)
          case Right(Nil)       => wrong(s"no trait of '${owner.name}' has a finished '$name'")
          case Right(several) =>
            val choices = several.map(one => s"'super[${one.owner.definition.name}].$name'")
            wrong(s"several traits have a finished '$name'. Write ${choices.mkString(" or ")}")
      case _ if scope.unfinished.isDefined => wrong("'super' can't be used before every field has a value")
      case _                               => wrong("'super' can only be used in a method")

  /** Whether a name refers to a type of the file, which something can hide. */
  private def isTypeName(name: String, scope: Scope): Boolean =
    types.contains(name) && !scope.names.contains(name) && !functions.contains(name)
      && !scope.self.exists(self => hasMember(self.tpe, name))

  private def hasMember(tpe: Type, name: String): Boolean = Members.dataOf(tpe).exists { data =>
    val definition = data.definition
    definition.fields.exists(_.name == name) || Members.method(data, name).isDefined
      || definition.isRecord && (name == "copy" || definition.cases.head.parameters.exists(_.name == name))
  }

  private def member(receiver: Expr, name: String, span: Span, scope: Scope): Option[Meaning] = Members.dataOf(receiver.tpe).flatMap { data =>
    val Type.Data(definition, args) = data
    def recordField = definition.cases.headOption.filter(_ => definition.isRecord).flatMap { record =>
      record.parameters.indexWhere(_.name == name) match
        case -1    => None
        case index => Some(Meaning.Value(Expr.Field(receiver, record, index, record.fieldTypes(args)(index))))
    }
    def objectField = definition.fields.find(_.name == name).map { field =>
      if !scope.owner.contains(definition) then
        field.access match
          case Access.Public   => ()
          case Access.Private  => errors.report(s"'$name' is private", span)
          case Access.Unmarked => errors.report(s"'$name' can only be used inside '${definition.name}', because it isn't marked 'vl' or 'mt'", span)
      field.isRead = true
      val tpe = typer.fieldType(definition, field, span).replace(definition.typeParams.zip(args).toMap)
      Meaning.Value(if tpe.known == Type.Unknown then Expr.Invalid else Expr.ReadObject(receiver, field, tpe))
    }
    recordField.orElse(objectField)
      .orElse(Members.method(data, name).map(found => Meaning.Function(found.signature, Some(receiver), isExact = false)))
      .orElse(Option.when(name == "copy" && definition.isRecord)(Meaning.Copy(receiver, data)))
  }

  private def variable(name: String, span: Span, entry: Entry): Option[Variable] = entry match
    case Entry.Defined(variable) => Some(variable)
    case Entry.Broken            => None
    case Entry.Unfinished =>
      errors.report(s"'$name' can change, so a function can't use it before every field has a value", span)
      None
    case Entry.Later =>
      errors.report(s"'$name' is used before it is defined", span)
      None

  /** The case with this name, if the type is an enum that has it. */
  private def caseOf(tpe: Type, name: String): Option[DataCase] = tpe.known match
    case Type.Data(definition, _) if definition.isEnum => definition.findCase(name)
    case _                                                => None

  private def undefined(name: String, hint: Option[Type], span: Span): Expr =
    val cases = types.values.filter(_.isEnum).flatMap(_.findCase(name)).map(one => s"'${one.fullName}'").toList.sorted
    if cases.nonEmpty then
      // After an error, nothing is known about the type that is needed here.
      if hint.exists(_.known == Type.Unknown) then Expr.Invalid
      else invalid(s"'$name' needs the name of its enum here. Write ${cases.mkString(" or ")}", span)
    else if Typer.laterNames(name) then notYet(s"'$name'", span) else invalid(s"'$name' is not defined", span)

  /** The name as the source has it. */
  private def nameOf(expr: syntax.Expr): String = expr match
    case syntax.Expr.Name(name)        => name
    case syntax.Expr.Select(_, name)   => name
    case _                             => "this"

  /** Types a name or a member that is not called. The name of a function only
    * becomes a function value where one can be needed.
    */
  private def read(
      expr: syntax.Expr,
      typeArgs: Option[List[Type]],
      hint: Option[Type],
      scope: Scope,
      canBeFunction: Boolean = false
  ): Expr =
    val name = nameOf(expr)
    meaning(expr, hint, scope) match
      case Meaning.Value(value) => value
      case Meaning.Function(function, receiver, isExact) if function.params.isEmpty =>
        invoke(function, receiver, isExact, typeArgs, None, expr.span, hint, scope)
      case Meaning.Create(dataCase) if dataCase.params.isEmpty => create(dataCase, typeArgs, None, expr.span, hint, scope)
      case Meaning.Create(dataCase) =>
        val what = if dataCase.definition.isEnum then "a case with fields" else "a type"
        invalid(s"'$name' is $what. Create a value with parentheses", expr.span)
      case Meaning.Function(function, receiver, isExact) if canBeFunction || needsFunction(hint) =>
        functionValue(function, receiver, isExact, typeArgs, expr.span, hint, scope)
      case Meaning.NewArray(None) => invalid(s"'$name' is a type. Create a value with parentheses", expr.span)
      case Meaning.Function(_, _, _) | Meaning.Print(_) | Meaning.Copy(_, _) | Meaning.NewArray(_) =>
        invalid(s"'$name' is a function. Call it with parentheses", expr.span)

  private def needsFunction(hint: Option[Type]): Boolean = hint.map(_.known).exists {
    case _: Type.Function | _: Type.Open => true
    case _                               => false
  }

  private def brackets(brackets: syntax.Expr.Brackets, hint: Option[Type], scope: Scope): Expr =
    brackets.typeArgs match
      case Some(typeArgs) if takesTypes(brackets.target, hint, scope) =>
        read(brackets.target, Some(typeArgs.map(typer.typeOf(_, scope.typeNames))), hint, scope)
      case _ =>
        val receiver = infer(brackets.target, None, scope)
        brackets.index match
          case Some(index) =>
            val element = if receiver.tpe.known == Type.String then Some(Type.Char) else elementOf(receiver.tpe)
            element match
              case Some(tpe) => Expr.Element(receiver, check(index, Type.Int, scope), tpe)(brackets.span)
              case None      => operator("[]", receiver, Some(index), brackets.span, scope)
          case None =>
            if isUnknown(receiver) then Expr.Invalid else invalid("this takes no type arguments", brackets.span)

  /** Whether brackets after this expression hold types, and not an index. */
  private def takesTypes(target: syntax.Expr, hint: Option[Type], scope: Scope): Boolean = target match
    case syntax.Expr.Name(name) =>
      !scope.names.contains(name) && {
        def ownMethod = scope.self.flatMap(self => Members.dataOf(self.tpe)).flatMap(Members.method(_, name))
        scope.self.filter(self => hasMember(self.tpe, name)) match
          case Some(_) => ownMethod.exists(_.signature.ownTypeParams.nonEmpty)
          case None =>
            val function = scope.owner.filter(_ => scope.self.isEmpty).flatMap(_.companion.get(name)).orElse(functions.get(name))
            function.fold(types.contains(name) || name == DataType.Array.name || hint.exists(caseOf(_, name).isDefined) || scope.owner.exists(_.findCase(name).isDefined))(f => f.params.isDefined || f.ownTypeParams.nonEmpty)
      }
    case syntax.Expr.Select(syntax.Expr.Name(typeName), _) if isTypeName(typeName, scope) => true
    case syntax.Expr.Select(target, _) if isArrayName(target, scope) => true
    case syntax.Expr.Select(target, name) =>
      // Only methods with type parameters of their own take types. The receiver is typed again later.
      types.values.exists(_.methods.get(name).exists(_.ownTypeParams.nonEmpty))
    case _ => false

  // Calls

  private def call(call: syntax.Expr.Call, hint: Option[Type], scope: Scope): Expr =
    val (target, typeArgs) = call.target match
      case syntax.Expr.Brackets(target, _, Some(typeArgs)) if takesTypes(target, hint, scope) =>
        (target, Some(typeArgs.map(typer.typeOf(_, scope.typeNames))))
      case target => (target, None)
    val name = nameOf(target)
    def called(value: Expr): Option[Expr] = value.tpe.known match
      case Type.Function(inputs, result) => Some(callValue(value, inputs, result, call.args, call.span, scope))
      case _                             => None
    meaning(target, hint, scope) match
      case Meaning.Function(function, receiver, isExact) if function.params.isDefined =>
        invoke(function, receiver, isExact, typeArgs, Some(call.args), call.span, hint, scope)
      case Meaning.Function(function, receiver, isExact) if function.result.known.isInstanceOf[Type.Function] =>
        called(invoke(function, receiver, isExact, typeArgs, None, target.span, None, scope)).get
      case Meaning.Create(dataCase) if dataCase.params.isDefined =>
        create(dataCase, typeArgs, Some(call.args), call.span, hint, scope)
      case Meaning.Copy(receiver, Type.Data(definition, args)) =>
        val record = definition.cases.head
        Expr.Copy(receiver, record, arguments("copy", record.parameters, record.fieldTypes(args), call.args, None, call.span, scope))
      case Meaning.Print(endsLine) => print(name, endsLine, call, scope)
      case Meaning.NewArray(function) => newArray(function, typeArgs, call, hint, scope)
      case Meaning.Value(value) =>
        def report(value: Expr): Unit =
          val what = value match
            case _: Expr.Convert | _: Expr.Size | _: Expr.Format => s"'$name' is called without parentheses"
            case _: Expr.Read | _: Expr.Field | _: Expr.ReadObject => s"'$name' is a value, not a function"
            case _ => "this is a value, not a function"
          errors.report(what, if Set("size", "toString")(name) || value.isInstanceOf[Expr.Convert] then call.span else target.span)
        called(value).getOrElse {
          if !isUnknown(value) then report(value)
          ignoreArguments(call.args, scope)
        }
      case Meaning.Function(_, _, _) | Meaning.Create(_) =>
        errors.report(s"'$name' is called without parentheses", call.span)
        ignoreArguments(call.args, scope)

  // Arrays and strings

  private def newArray(
      function: Option[String],
      written: Option[List[Type]],
      call: syntax.Expr.Call,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    val List(element) = typeArguments(function.getOrElse("Array"), DataType.Array.typeParams, written, call.span): @unchecked
    useHint(Type.array(element), hint)
    def filled(name: String, value: Type)(build: (Expr, Expr) => Expr): Expr =
      val params = List("size" -> Type.Int, (if name == "fill" then "value" else "function") -> value)
        .map((name, tpe) => Parameter(Variable(name, tpe, mutable = false), hasDefault = false))
      val args = arguments(name, params, params.map(_.variable.tpe), call.args, Some(name), call.span, scope)
      params.flatMap(param => args.find(_.parameter eq param)) match
        case List(size, value) if !isUnknown(size.value) && !isUnknown(value.value) => build(size.value, value.value)
        case _                                                                    => Expr.Invalid
    def index = Variable("index", Type.Int, mutable = false)
    function match
      case Some("fill") => filled("fill", element)(Expr.FillArray(element, _, index, _))
      case Some(name) =>
        filled(name, Type.Function(List(Type.Int), element)) {
          case (size, Expr.Lambda(List(param), body)) => Expr.FillArray(element, size, param, body)
          case (size, function) =>
            // The function comes from an expression, which must run only once and after the size.
            val (setup, read) = named(function)
            val (sizeSetup, readSize) = named(size)
            val position = index
            Expr.Block(sizeSetup ++ setup, Expr.FillArray(element, readSize, position, Expr.CallValue(read, List(Expr.Read(position)), element)))
        }
      case None =>
        for arg <- call.args do
          if arg.name.isDefined then errors.report("the elements of an array have no names", arg.span)
          if arg.spread then errors.notYet("an argument with '*'", arg.span)
        val values = call.args.map(_.value)
        if element.known.isInstanceOf[Type.Open] then
          val typed =
            if values.isEmpty then Nil else sameType(together(values.map(_ -> scope), None), "the elements of this array", call.span)
          if typed.isEmpty && values.nonEmpty then Expr.Invalid
          else
            for first <- typed.headOption do inference.same(element, first.tpe): Unit
            Expr.MakeArray(element, typed)
        else Expr.MakeArray(element, values.map(check(_, element, scope)))

  /** The text that a string with values in it stands for. */
  private def format(value: syntax.Expr, scope: Scope): Expr =
    val pieces = printed(value, scope)
    val isBroken = pieces.exists {
      case PrintPiece.Value(value) => isUnknown(value)
      case _                       => false
    }
    if isBroken then Expr.Invalid else Expr.Format(pieces)

  private def text(value: Expr, source: syntax.Expr): Expr =
    if value.tpe.known == Type.String then value
    else if isPrintable(value, source.span) then Expr.Format(List(PrintPiece.Value(value)))
    else Expr.Invalid

  /** Reports a value that can't be written as text. */
  private def isPrintable(value: Expr, span: Span): Boolean =
    if value.tpe.known == Type.Unit then errors.report("this has no value to print", span)
    val holdsFunction = Members.holdsFunction(value.tpe)
    if holdsFunction then errors.report("a function can't be printed", span)
    value.tpe.known != Type.Unit && !holdsFunction

  // Loops

  /** A range that is written out, such as `0 until n by 2`, or nothing if this is something else. */
  private def range(expr: syntax.Expr, scope: Scope): Option[Expr] =
    def ends(expr: syntax.Expr, step: Option[syntax.Expr]): Option[Expr] = expr match
      case syntax.Expr.Infix(start, word @ ("to" | "until"), end) =>
        val typed = together((start :: end :: step.toList).map(_ -> scope), None)
        val first = typed.head
        if typed.exists(isUnknown) then Some(Expr.Invalid)
        else if Members.dataOf(first.tpe).isDefined then None
        else
          typed.find(!_.tpe.isWhole).map(wrong => wrongOperand(word, wrong.tpe, expr.span)).orElse {
            typed.tail.find(_.tpe.known != first.tpe.known).map(other => differentOperands(word, first.tpe, other.tpe, expr.span))
          }.orElse(Some(Expr.MakeRange(first, typed(1), includesEnd = word == "to", typed.lift(2))(expr.span)))
      case _ => None
    expr match
      case syntax.Expr.Infix(inner, "by", step) => ends(inner, Some(step))
      case _                                    => ends(expr, None)

  private def forLoop(loop: syntax.Expr.For, hint: Option[Type], scope: Scope): Expr =
    /** `body` gets the scope inside all the loops. */
    def loops(sources: List[syntax.ForSource], first: Option[Expr], scope: Scope)(body: Scope => Expr): Expr = sources match
      case Nil => body(scope)
      case source :: others =>
        val values = first.getOrElse(this.values(source.values, scope))
        val element = values.tpe.known match
          case Type.String => Some(Type.Char)
          case Type.Data(DataType.Range, _) =>
            values match
              case range: Expr.MakeRange => Some(range.start.tpe)
              case _                     => Some(Type.Int)
          case Type.Unknown => Some(Type.Unknown)
          case tpe =>
            val found = elementOf(tpe)
            if found.isEmpty then errors.report(s"'for' can't go through ${tpe.show}", source.values.span)
            found.orElse(Some(Type.Unknown))
        val errorsBefore = errors.count
        val (pattern, inner) = patternScope(source.target, element.get, mutable = false, scope)
        if errors.count == errorsBefore && element.get.known != Type.Unknown && Coverage.missing(List(pattern), element.get).isDefined then
          errors.report("this pattern doesn't fit every value", source.target.span)
        val filters = source.filters.map(check(_, Type.Boolean, inner))
        val rest = loops(others, None, inner)(body)
        val filtered = filters.foldRight(rest)((filter, body) => Expr.If(filter, body, Expr.UnitValue))
        val (variable, complete) = pattern match
          case Pattern.Bind(variable, Pattern.Anything) => (variable, filtered)
          case Pattern.Anything                         => (Variable("_", element.get, mutable = false), filtered)
          case _ =>
            val variable = Variable("element", element.get, mutable = false)
            (variable, Expr.Block(List(Statement.TakeApart(pattern, Expr.Read(variable))), filtered))
        if isUnknown(values) || element.get.known == Type.Unknown then Expr.Invalid else Expr.ForEach(variable, values, complete)

    if !loop.yields then loops(loop.sources, None, scope)(check(loop.body, Type.Unit, _))
    else
      val first = loop.sources.head
      val (setup, values) = named(this.values(first.values, scope))
      val neededElement = hint.flatMap(elementOf).filter(!_.known.isInstanceOf[Type.Open])
      if !isUnknown(values) && elementOf(values.tpe).isEmpty then
        val what = if values.tpe.known == Type.String then "a string" else "a range"
        if hasSize(values.tpe) || values.tpe.known == Type.range then errors.notYet(s"'yield' over $what", loop.span)
      var element: Type = Type.Unknown
      var result = Variable("result", Type.Unknown, mutable = true)
      val body = loops(loop.sources, Some(values), scope) { inner =>
        val value = lambdaBody(loop.body, neededElement, inner)
        element = neededElement.getOrElse(value.tpe)
        if element.known == Type.Unit then errors.report("this has no value to collect", loop.body.span)
        result = Variable("result", Type.array(element), mutable = true)
        Expr.Collect(result, value)
      }
      if isUnknown(body) || element.known == Type.Unknown then Expr.Invalid
      else
        val size = Option.when(loop.sources.length == 1 && first.filters.isEmpty)(values)
        val collected = Expr.Collected(result, element, size, body)
        if setup.isEmpty then collected else Expr.Block(setup, collected)

  /** What a `for` goes through. */
  private def values(expr: syntax.Expr, scope: Scope): Expr = range(expr, scope).getOrElse(infer(expr, None, scope))

  /** Still finds the errors inside the arguments of a call that has one itself. */
  private def ignoreArguments(args: List[syntax.Argument], scope: Scope): Expr =
    args.foreach(arg => infer(arg.value, Some(Type.Unknown), scope))
    Expr.Invalid

  /** What the type parameters stand for in one use of a definition. */
  private def typeArguments(name: String, params: List[TypeParam], written: Option[List[Type]], span: Span): List[Type] =
    written match
      case Some(types) if types.length == params.length => types
      case Some(types) =>
        errors.report(s"'$name' takes ${count(params.length, "type argument")}, not ${types.length}", span)
        params.map(_ => Type.Unknown)
      case None => params.map(inference.open(_, span))

  /** Lets the type that the surroundings need decide about type parameters. A
    * type that doesn't fit is reported later, together with where it is needed.
    */
  private def useHint(result: Type, hint: Option[Type]): Unit =
    for needed <- hint if needed.known != Type.Unit && needed.known != Type.Unknown && !inference.same(result, needed) do
      needed.known match
        case Type.Data(definition, _) => Members.as(result, definition).foreach(inference.same(_, needed))
        case _                        => ()

  private def checkAccess(function: Signature, span: Span, scope: Scope): Unit =
    if function.isPrivate && function.owner.exists(owner => !scope.owner.contains(owner)) then
      errors.report(s"'${function.name}' is private", span)

  /** Returns what the function's type parameters stand for in one use, also as a map. */
  private def instantiate(
      function: Signature,
      receiver: Option[Expr],
      written: Option[List[Type]],
      span: Span
  ): (List[Type], Map[TypeParam, Type]) =
    val own = typeArguments(function.name, function.ownTypeParams, written, span)
    val typeArgs = receiver.fold(Nil)(r => Members.ownerArguments(r.tpe, function)) ++ own
    val replacements = function.typeParams.zip(typeArgs).toMap
    typer.checkRequirements(function.ownTypeParams, own, replacements, span)
    (typeArgs, replacements)

  private def invoke(
      function: Signature,
      receiver: Option[Expr],
      isExact: Boolean,
      written: Option[List[Type]],
      args: Option[List[syntax.Argument]],
      span: Span,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    checkAccess(function, span, scope)
    val (typeArgs, replacements) = instantiate(function, receiver, written, span)
    useHint(function.result.replace(replacements), hint)
    val paramTypes = function.parameters.map(_.variable.tpe.replace(replacements))
    val typedArgs = args.fold(Nil)(arguments(function.name, function.parameters, paramTypes, _, Some(function.name), span, scope))
    Expr.Call(function, typeArgs, receiver, typedArgs, isExact)

  private def create(
      dataCase: DataCase,
      written: Option[List[Type]],
      args: Option[List[syntax.Argument]],
      span: Span,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    val typeParams = dataCase.definition.typeParams
    val typeArgs = typeArguments(dataCase.name, typeParams, written, span)
    typer.checkRequirements(typeParams, typeArgs, typeParams.zip(typeArgs).toMap, span)
    useHint(Type.Data(dataCase.definition, typeArgs), hint)
    val typedArgs = args.fold(Nil) {
      arguments(dataCase.name, dataCase.parameters, dataCase.fieldTypes(typeArgs), _, Some(dataCase.name), span, scope)
    }
    Expr.Create(dataCase, typeArgs, typedArgs)

  /** Types the arguments of a call. `needsAll` is the name to use when one
    * without a default is missing, or empty if they can all be left out.
    */
  private def arguments(
      function: String,
      params: List[Parameter],
      paramTypes: List[Type],
      args: List[syntax.Argument],
      needsAll: Option[String],
      span: Span,
      scope: Scope
  ): List[Argument] =
    var filled = Set.empty[String]
    var named = false
    val targets: List[(syntax.Argument, Option[Int])] = args.zipWithIndex.map { (arg, position) =>
      if arg.spread then errors.notYet("an argument with '*'", arg.span)
      val index = arg.name match
        case Some(name) =>
          named = true
          val index = params.indexWhere(_.name == name)
          if index < 0 then errors.report(s"'$function' has no parameter '$name'", arg.span)
          index
        case None if named =>
          errors.report("an argument without a name can't follow one with a name", arg.span)
          -1
        case None if position < params.length => position
        case None =>
          errors.report(s"'$function' takes ${count(params.length, "argument")}, not ${args.length}", arg.span)
          -1
      if index < 0 then arg -> None
      else
        val name = params(index).name
        if filled(name) then errors.report(s"the parameter '$name' is given twice", arg.span)
        filled += name
        arg -> Some(index)
    }

    def typed(arg: syntax.Argument, index: Int) = Argument(params(index), check(arg.value, paramTypes(index), scope))

    // Written numbers don't decide what a type parameter stands for if anything else does.
    def isNumber(arg: syntax.Argument, index: Int) = isWritten(arg.value) && paramTypes(index).known.isInstanceOf[Type.Open]
    // Function values come last, because the other arguments can tell the types of their parameters.
    def waits(arg: syntax.Argument, index: Int) = isNumber(arg, index) || needsTypes(arg.value)
    val early = targets.map {
      case (arg, None) =>
        infer(arg.value, Some(Type.Unknown), scope): Unit
        None
      case (arg, Some(index)) => Option.when(!waits(arg, index))(typed(arg, index))
    }
    val waiting = targets.zip(early).collect { case ((arg, Some(index)), None) if !needsTypes(arg.value) => arg -> index }
    for (_, index) <- waiting do
      val tpe = paramTypes(index).known
      if tpe.isInstanceOf[Type.Open] then
        val numbers = waiting.collect { case (other, otherIndex) if paramTypes(otherIndex).known == tpe => other.value }
        inference.same(tpe, writtenType(numbers, None)): Unit
    val withNumbers = targets.zip(early).map {
      case ((arg, Some(index)), None) if !needsTypes(arg.value) => Some(typed(arg, index))
      case (_, typed)                                           => typed
    }
    val result = targets.zip(withNumbers).flatMap {
      case ((arg, Some(index)), None) => Some(typed(arg, index))
      case (_, typed)                 => typed
    }

    val missing = params.filter(p => !p.hasDefault && !filled(p.name)).map(p => s"'${p.name}'")
    // With an argument that fits nowhere, the missing one is probably the same mistake.
    for name <- needsAll if missing.nonEmpty && result.length == args.length do
      errors.report(s"this call of '$name' needs a value for ${missing.mkString(" and ")}", span)
    result

  private def print(name: String, endsLine: Boolean, call: syntax.Expr.Call, scope: Scope): Expr =
    call.args match
      case Nil if endsLine                           => Expr.Print(Nil, endsLine)
      case List(syntax.Argument(None, value, false)) => Expr.Print(printed(value, scope), endsLine)
      case _ =>
        errors.report(s"'$name' takes one value", call.span)
        ignoreArguments(call.args, scope)

  private def printed(value: syntax.Expr, scope: Scope): List[PrintPiece] = value match
    case syntax.Expr.Text(pieces) =>
      pieces.flatMap {
        case TextPiece.Characters(text) => List(PrintPiece.Characters(text))
        case TextPiece.Value(inserted)  => printed(inserted, scope)
      }
    case _ =>
      val typed = infer(value, None, scope)
      isPrintable(typed, value.span): Unit
      List(PrintPiece.Value(typed))

  // Operators

  private def prefix(prefix: syntax.Expr.Prefix, hint: Option[Type], scope: Scope): Expr =
    val operator = prefix.operator
    if operator == "!" then Expr.Not(check(prefix.operand, Type.Boolean, scope))
    else
      val operand = infer(prefix.operand, hint, scope)
      if isUnknown(operand) then operand
      else if operator == "-" && operand.tpe.isNumber then Expr.Negate(operand)(prefix.span)
      else if operator == "~" && operand.tpe.isWhole then
        Expr.Arithmetic(ArithmeticOp.Xor, operand, Expr.WholeNumber(-1, operand.tpe.known))(prefix.span)
      else if operator == "-" then this.operator(operator, operand, None, prefix.span, scope)
      else wrongOperand(operator, operand.tpe, prefix.span)

  private def wrongOperand(operator: String, tpe: Type, span: Span): Expr =
    invalid(s"'$operator' doesn't work on ${tpe.show}", span)

  private def methodOf(tpe: Type, name: String): Option[Signature] =
    Members.dataOf(tpe).flatMap(Members.method(_, name)).map(_.signature)

  /** Calls the method that a type defines for an operator. */
  private def operator(symbol: String, receiver: Expr, operand: Option[syntax.Expr], span: Span, scope: Scope): Expr =
    methodOf(receiver.tpe, if operand.isEmpty then negation else symbol) match
      case Some(method) =>
        val args = operand.toList.map(value => syntax.Argument(None, value, spread = false)(using value.span))
        invoke(method, Some(receiver), isExact = false, None, Some(args), span, None, scope)
      case None =>
        for value <- operand do infer(value, Some(Type.Unknown), scope)
        if isUnknown(receiver) then Expr.Invalid else wrongOperand(symbol, receiver.tpe, span)

  private def infix(infix: syntax.Expr.Infix, hint: Option[Type], scope: Scope): Expr =
    val syntax.Expr.Infix(left, symbol, right) = infix
    if symbol == "&&" then Expr.Both(check(left, Type.Boolean, scope), check(right, Type.Boolean, scope))
    else if symbol == "||" then Expr.Either(check(left, Type.Boolean, scope), check(right, Type.Boolean, scope))
    else if arithmetic.contains(symbol) then
      val op = arithmetic(symbol)
      if op.isShift then arithmeticOn(op, infix, infer(left, hint, scope), infer(right, None, scope))
      else
        operands(left, right, hint, scope) match
          case Left(data)                     => operator(symbol, data, Some(right), infix.span, scope)
          case Right((leftValue, rightValue)) if op == ArithmeticOp.Add && List(leftValue, rightValue).exists(_.tpe.known == Type.String) =>
            joined(leftValue, rightValue, infix.span)
          case Right((leftValue, rightValue)) => arithmeticOn(op, infix, leftValue, rightValue)
    else if comparisons.contains(symbol) then
      val op = comparisons(symbol)
      if op == CompareOp.Equal || op == CompareOp.NotEqual then
        val List(leftValue, rightValue) = equalOperands(left, right, scope): @unchecked
        if isUnknown(leftValue) || isUnknown(rightValue) then Expr.Invalid
        else if leftValue.tpe.known == Type.Unit then wrongOperand(symbol, Type.Unit, infix.span)
        else if Members.holdsFunction(leftValue.tpe) then invalid("functions can't be compared", infix.span)
        else
          convert(rightValue, leftValue.tpe).map(Expr.Compare(op, leftValue, _))
            .orElse(convert(leftValue, rightValue.tpe).map(Expr.Compare(op, _, rightValue)))
            .getOrElse(differentOperands(symbol, leftValue.tpe, rightValue.tpe, infix.span))
      else
        operands(left, right, None, scope) match
          case Left(data) => operator(symbol, data, Some(right), infix.span, scope)
          case Right((leftValue, rightValue)) =>
            wrongOperands(symbol, leftValue, rightValue, _.isOrdered, sameTypes = true, infix.span)
              .getOrElse(Expr.Compare(op, leftValue, rightValue))
    else if symbol == "::" then notYet("'::'", infix.span)
    else if symbol == "to" || symbol == "until" || symbol == "by" then
      range(infix, scope) match
        case Some(range: Expr.MakeRange) if range.start.tpe.known == Type.Long => notYet("a range of Long outside 'for'", infix.span)
        case Some(range)                                                      => range
        case None                                                             => infixMethod(infix, scope)
    else infixMethod(infix, scope)

  private def joined(left: Expr, right: Expr, span: Span): Expr =
    if isUnknown(left) || isUnknown(right) then Expr.Invalid
    else if left.tpe.known == right.tpe.known then Expr.Join(left, right)
    else
      invalid(
        s"'+' joins a String only with another String, but has ${left.tpe.show} and ${right.tpe.show}. Write the value inside the string, as in \"Total: $$n\"",
        span
      )

  private def infixMethod(infix: syntax.Expr.Infix, scope: Scope): Expr =
    val receiver = infer(infix.left, None, scope)
    val method = methodOf(receiver.tpe, infix.operator)
    for found <- method if !found.isInfix do
      errors.report(s"'${infix.operator}' needs a dot and parentheses, because it is not marked 'infix'", infix.span)
    if method.isDefined then operator(infix.operator, receiver, Some(infix.right), infix.span, scope)
    else
      infer(infix.right, Some(Type.Unknown), scope): Unit
      if isUnknown(receiver) then Expr.Invalid
      else invalid(s"${receiver.tpe.show} has no member '${infix.operator}'", infix.span)

  /** Types both sides, or only the left one if it is data, whose methods decide about the right side. */
  private def operands(left: syntax.Expr, right: syntax.Expr, hint: Option[Type], scope: Scope): Either[Expr, (Expr, Expr)] =
    def both(values: List[Expr]) = Right((values.head, values.last))
    if isWritten(left) then both(together(List(left -> scope, right -> scope), hint))
    else
      val leftValue = infer(left, hint.filter(_.isNumber), scope)
      if Members.dataOf(leftValue.tpe).isDefined then Left(leftValue)
      else Right((leftValue, infer(right, Some(leftValue.tpe), scope)))

  private def equalOperands(left: syntax.Expr, right: syntax.Expr, scope: Scope): List[Expr] =
    if isWritten(left) then together(List(left -> scope, right -> scope), None)
    else
      val leftValue = infer(left, None, scope)
      List(leftValue, infer(right, Some(leftValue.tpe), scope))

  private def arithmeticOn(op: ArithmeticOp, infix: syntax.Expr.Infix, left: Expr, right: Expr): Expr =
    wrongOperands(infix.operator, left, right, if op.isOnBits then _.isWhole else _.isNumber, sameTypes = !op.isShift, infix.span)
      .getOrElse(Expr.Arithmetic(op, left, right)(infix.span))

  /** Returns the replacement for an operator whose operands are wrong. */
  private def wrongOperands(
      operator: String,
      left: Expr,
      right: Expr,
      accepts: Type => Boolean,
      sameTypes: Boolean,
      span: Span
  ): Option[Expr] =
    if isUnknown(left) || isUnknown(right) then Some(Expr.Invalid)
    else
      List(left.tpe, right.tpe).find(!accepts(_)) match
        case Some(wrong) => Some(wrongOperand(operator, wrong, span))
        case None if sameTypes && left.tpe.known != right.tpe.known =>
          Some(differentOperands(operator, left.tpe, right.tpe, span))
        case None => None

  private def differentOperands(operator: String, left: Type, right: Type, span: Span): Expr =
    val advice = if left.isNumber && right.isNumber then ". Convert one of them, for example with '.toDouble'" else ""
    invalid(s"'$operator' needs the same type on both sides, but has ${left.show} and ${right.show}$advice", span)

  // Matching

  /** `typeBodies` gets the body of each case with the scope that its pattern
    * gives, and returns them typed, or an empty list after an error.
    */
  private def matching(value: syntax.Expr, cases: List[syntax.MatchCase], span: Span, scope: Scope)(
      typeBodies: List[(syntax.Expr, Scope)] => List[Expr]
  ): Expr =
    val matched = infer(value, None, scope)
    val errorsBefore = errors.count
    val typedCases = cases.map { one =>
      val (pattern, inner) = patternScope(one.pattern, matched.tpe, mutable = false, scope)
      (pattern, one.condition.map(check(_, Type.Boolean, inner)), one.body -> inner)
    }
    if errors.count == errorsBefore && !isUnknown(matched) then checkCoverage(typedCases.map(c => (c._1, c._2.isDefined)), cases, matched.tpe, span)
    val bodies = typeBodies(typedCases.map(_._3))
    if bodies.isEmpty || isUnknown(matched) then Expr.Invalid
    else Expr.Match(matched, typedCases.zip(bodies).map { case ((pattern, guard, _), body) => Branch(pattern, guard, body) })

  private def checkCoverage(patterns: List[(Pattern, Boolean)], cases: List[syntax.MatchCase], tpe: Type, span: Span): Unit =
    var earlier = List.empty[Pattern]
    for ((pattern, hasGuard), one) <- patterns.zip(cases) do
      if !Coverage.isReachable(pattern, earlier, tpe) then
        errors.report("this case can never be reached, because the ones above it cover everything it does", one.pattern.span)
      if !hasGuard then earlier :+= pattern
    for example <- Coverage.missing(earlier, tpe) do
      val advice = if example == "_" then "doesn't cover every value. Add a 'case _'" else s"has no case for $example"
      errors.report(s"this 'match' $advice", span)

  /** Types a pattern, and adds the names in it to the scope. */
  private def patternScope(pattern: syntax.Pattern, tpe: Type, mutable: Boolean, scope: Scope): (Pattern, Scope) =
    var names = Map.empty[String, Entry]

    def bind(name: String, tpe: Type, span: Span): Variable =
      if names.contains(name) then errors.report(s"'$name' is defined twice in this pattern", span)
      val variable = Variable(name, tpe, mutable)
      names += name -> (if tpe.known == Type.Unknown then Entry.Broken else Entry.Defined(variable))
      variable

    def typed(pattern: syntax.Pattern, tpe: Type): Pattern = pattern match
      case syntax.Pattern.Wildcard()  => Pattern.Anything
      case syntax.Pattern.Bind(name)  => Pattern.Bind(bind(name, tpe, pattern.span), Pattern.Anything)
      case syntax.Pattern.Alias(name, inner) =>
        val variable = bind(name, tpe, pattern.span)
        Pattern.Bind(variable, typed(inner, tpe))
      case syntax.Pattern.Literal(value: (syntax.Expr.WholeNumber | syntax.Expr.DecimalNumber | syntax.Expr.Bool | syntax.Expr.Character)) =>
        written(value, tpe)
      case syntax.Pattern.Literal(value @ syntax.Expr.Text(Nil | List(TextPiece.Characters(_)))) => written(value, tpe)
      case syntax.Pattern.Either(options) =>
        val before = names
        val result = Pattern.OneOf(options.map(typed(_, tpe)))
        if names != before then errors.report("a pattern with '|' can't give names to values", pattern.span)
        result
      case syntax.Pattern.Reference(path)         => fitting(path, None, tpe, pattern.span)
      case syntax.Pattern.Constructor(path, args) => fitting(path, Some(args), tpe, pattern.span)
      case syntax.Pattern.Typed(name, written) =>
        val found = typer.typeOf(written, scope.typeNames)
        behind(found, tpe, written.span) { inner =>
          name.fold(Pattern.Anything)(name => Pattern.Bind(bind(name, inner, pattern.span), Pattern.Anything))
        }
      case syntax.Pattern.Literal(_: syntax.Expr.UnitValue) | _: syntax.Pattern.Tuple => unsupported("a tuple pattern", pattern.span)
      case syntax.Pattern.Literal(_)                                                 => unsupported("a string pattern with values in it", pattern.span)
      case _: syntax.Pattern.Cons                                                    => unsupported("'::'", pattern.span)
      case _: syntax.Pattern.Rest                                                    => unsupported("a pattern with '*'", pattern.span)

    def written(value: syntax.Expr, tpe: Type): Pattern =
      val typed = infer(value, Some(tpe), scope)
      fits(typed.tpe, tpe, value.span)
      Pattern.Is(typed)

    def unsupported(what: String, span: Span): Pattern =
      errors.notYet(what, span)
      Pattern.Anything

    def fitting(path: List[String], args: Option[List[syntax.Pattern]], tpe: Type, span: Span): Pattern =
      findCase(path, tpe, span, scope) match
        case None =>
          for arg <- args.getOrElse(Nil) do typed(arg, Type.Unknown)
          Pattern.Anything
        case Some(dataCase) =>
          val typeArgs = dataCase.definition.typeParams.map(inference.open(_, span))
          val name = path.mkString(".")
          (dataCase.params, args) match
            case (Some(_), None) => errors.report(s"'$name' has fields, so its pattern needs parentheses", span)
            case (None, Some(_)) => errors.report(s"'$name' has no fields, so its pattern has no parentheses", span)
            case (Some(params), Some(args)) if params.length != args.length =>
              errors.report(s"'$name' has ${count(params.length, "field")}, but this pattern has ${args.length}", span)
            case _ => ()
          val fieldTypes = dataCase.fieldTypes(typeArgs)
          behind(Type.Data(dataCase.definition, typeArgs), tpe, span) { _ =>
            Pattern.Fits(dataCase, args.getOrElse(Nil).zipWithIndex.map((arg, i) => typed(arg, fieldTypes.lift(i).getOrElse(Type.Unknown))))
          }

    /** Makes a pattern for a value of the type `found`. If the matched value is a trait, `found` can be a type that extends it. */
    def behind(found: Type, needed: Type, span: Span)(pattern: Type => Pattern): Pattern =
      (found.known, needed.known) match
        case (inner: Type.Data, outer: Type.Data) if outer.definition.isTrait && (inner.definition ne outer.definition) =>
          val extended = Members.as(inner, outer.definition)
          extended.foreach(inference.same(_, outer))
          // Any type can extend two traits.
          if extended.isEmpty && !inner.definition.isTrait then fits(found, needed, span)
          Pattern.HasType(outer, inner, pattern(inner))
        case _ =>
          fits(found, needed, span)
          pattern(needed)

    def fits(found: Type, needed: Type, span: Span): Unit =
      if !inference.same(found, needed) then
        errors.report(s"this pattern fits ${found.show}, but the value is ${needed.show}", span)

    val result = typed(pattern, tpe)
    (result, scope.copy(names = scope.names ++ names))

  /** The case that a pattern names. If the value is an enum, its cases need no other name. */
  private def findCase(path: List[String], matched: Type, span: Span, scope: Scope): Option[DataCase] =
    val name = path.mkString(".")
    val found = path match
      case List(single) =>
        val own = scope.owner.filter(_.isEnum).flatMap(_.findCase(single))
        caseOf(matched, single).orElse(own).orElse(types.get(single).filter(_.isRecord).map(_.cases.head))
      case List(typeName, caseName) => types.get(typeName).filter(_.isEnum).flatMap(_.findCase(caseName))
      case _                        => None
    if found.isEmpty then
      (matched.known, path) match
        case (_, List(single)) if types.get(single).exists(data => data.isClass || data.isTrait) =>
          errors.report(s"'$single' can't be taken apart, because it isn't a record or a case. Write 'case x: $single'", span)
        case (Type.Data(definition, _), List(single)) if definition.isEnum =>
          errors.report(s"'${definition.name}' has no case '$single'", span)
        case (_, List(single)) => undefined(single, Some(matched), span): Unit
        case _ if Typer.laterNames(path.head) => errors.notYet(s"'$name'", span)
        case _                                => errors.report(s"'$name' is not defined", span)
    found

  // Blocks and variables

  private def assign(assign: syntax.Expr.Assign, scope: Scope): Expr = assign.target match
    case target @ syntax.Expr.Name(name) if scope.names.contains(name) =>
      variable(name, target.span, scope.names(name)) match
        case None => wrongTarget(assign, scope)
        case Some(variable) =>
          if !variable.mutable then errors.report(s"'$name' can't be changed. Only an 'mt' can", target.span)
          else if scope.outside(variable) then
            errors.report(s"a function value can't change '$name', because it is defined outside it", target.span)
          Expr.Assign(variable, check(newValue(assign, target), variable.tpe, scope))
    case target @ syntax.Expr.Name(name) =>
      meaning(target, None, scope) match
        case Meaning.Value(value) => assignField(assign, target, value, scope)
        case Meaning.Create(_) =>
          errors.report(s"'$name' is a type, so it can't be assigned to", target.span)
          wrongTarget(assign, scope)
        case _ =>
          errors.report(s"'$name' is a function, so it can't be assigned to", target.span)
          wrongTarget(assign, scope)
    case target @ syntax.Expr.Select(owner, name) if !isType(owner, scope) =>
      reusing(List(owner), scope) { case (List(owner), inner) =>
        val again = syntax.Expr.Select(owner, name)(using target.span)
        assignField(assign, again, infer(again, None, inner), inner)
      }
    case target @ syntax.Expr.Brackets(owner, Some(index), _) =>
      reusing(List(owner, index), scope) { case (List(owner, index), inner) =>
        val again = syntax.Expr.Brackets(owner, Some(index), None)(using target.span)
        val receiver = infer(owner, None, inner)
        methodOf(receiver.tpe, "[]=") match
          case None if elementOf(receiver.tpe).isDefined =>
            val element = elementOf(receiver.tpe).get
            Expr.ChangeElement(receiver, check(index, Type.Int, inner), check(newValue(assign, again), element, inner))(target.span)
          case None if receiver.tpe.known == Type.String =>
            errors.report("the characters of a String can't be changed", target.span)
            wrongTarget(assign, inner)
          case Some(method) =>
            val args = List(index, newValue(assign, again)).map(value => syntax.Argument(None, value, spread = false)(using value.span))
            invoke(method, Some(receiver), isExact = false, None, Some(args), assign.span, None, inner)
          case None =>
            if !isUnknown(receiver) then errors.report(s"'[]=' doesn't work on ${receiver.tpe.show}", target.span)
            wrongTarget(assign, inner)
      }
    case target =>
      if !isUnknown(infer(target, None, scope)) then errors.report("this can't be assigned to", target.span)
      wrongTarget(assign, scope)

  /** Still finds the errors in the new value. */
  private def wrongTarget(assign: syntax.Expr.Assign, scope: Scope): Expr =
    infer(assign.value, Some(Type.Unknown), scope): Unit
    Expr.Invalid

  /** What an assignment writes. For `target += value`, that is `target + value`. */
  private def newValue(assign: syntax.Expr.Assign, target: syntax.Expr): syntax.Expr =
    assign.operator.fold(assign.value)(syntax.Expr.Infix(target, _, assign.value)(using assign.span))

  private def isType(expr: syntax.Expr, scope: Scope): Boolean = expr match
    case syntax.Expr.Name(name) => isTypeName(name, scope)
    case _                      => false

  /** Evaluates parts of a target once, and lets `use` name them as often as it needs. */
  private def reusing(parts: List[syntax.Expr], scope: Scope)(use: PartialFunction[(List[syntax.Expr], Scope), Expr]): Expr =
    val setup = List.newBuilder[Statement]
    var names = scope.names
    val again = parts.zipWithIndex.map { (part, index) =>
      if isWritten(part) then part
      else
        val value = infer(part, None, scope)
        val (statements, read) = named(value)
        setup ++= statements
        val name = s"$hidden$index"
        names += name -> (read match
          case Expr.Read(variable) if !isUnknown(value) => Entry.Defined(variable)
          case _                                        => Entry.Broken
        )
        syntax.Expr.Name(name)(using part.span)
    }
    val result = use((again, scope.copy(names = names)))
    val statements = setup.result()
    if statements.isEmpty || isUnknown(result) then result else Expr.Block(statements, result)

  private def assignField(assign: syntax.Expr.Assign, target: syntax.Expr, field: Expr, scope: Scope): Expr = field match
    case Expr.ReadObject(owner, field, tpe) =>
      if !field.mutable then errors.report(s"'${field.name}' can't be changed. Only an 'mt' can", target.span)
      Expr.ChangeObject(owner, field, check(newValue(assign, target), tpe, scope))
    case Expr.Field(_, dataCase, index, _) =>
      val name = dataCase.parameters(index).name
      errors.report(s"'$name' can't be changed, because it is a field of a record. Use 'copy'", target.span)
      wrongTarget(assign, scope)
    case other =>
      if !isUnknown(other) then errors.report("this can't be assigned to", target.span)
      wrongTarget(assign, scope)

  // Classes

  /** Types the body of a class. Until every field has a value, code can use the
    * parameters and the fields above it, but not the object itself.
    */
  def construct(data: DataType, code: List[syntax.Statement], scope: Scope): Unit =
    val constructor = Constructor()
    data.constructor = Some(constructor)
    val self = Variable("this", data.self, mutable = false)
    constructor.self = Some(self)
    val before = List.newBuilder[Statement]
    val after = List.newBuilder[Statement]
    val params = data.cases.head.parameters
    val paramFields = data.fields.take(params.length)
    val valueNames = data.fields.drop(params.length).map(_.name)
    var names = valueNames.map(_ -> Entry.Later).toMap[String, Entry]
    var changeable = Set.empty[Variable]
    def add(field: ObjectField, variable: Variable): Unit =
      constructor.values += field -> variable
      if variable.mutable then changeable += variable
      names += field.name -> (if variable.tpe.known == Type.Unknown then Entry.Broken else Entry.Defined(variable))
    for (field, param) <- paramFields.zip(params) do
      if field.mutable then
        val variable = Variable(field.name, param.variable.tpe, mutable = true)
        before += Statement.Define(variable, Expr.Read(param.variable))
        add(field, variable)
      else add(field, param.variable)

    def early = scope.copy(names = names, unfinished = Some(changeable))
    val lastValue = code.lastIndexWhere(_.isInstanceOf[Definition.Value])
    for statement <- code.take(lastValue + 1) do
      statement match
        case definition @ Definition.Value(modifiers, isMutable, syntax.Pattern.Bind(name), written, value) =>
          if modifiers(Modifier.Weak) then errors.notYet("'weak'", definition.span)
          val field = data.fields.find(f => f.name == name && !constructor.values.contains(f))
          val declared = written.map(typer.typeOf(_, scope.typeNames))
          val typed = inference.completing(define(value, declared, early))
          for found <- field do
            val tpe = declared.getOrElse(typed.tpe)
            if found.tpe.isEmpty then found.tpe = Some(tpe)
            val variable = Variable(name, tpe, isMutable)
            before += Statement.Define(variable, typed)
            add(found, variable)
        case definition: Definition.Value =>
          errors.notYet("a pattern in front of a class's value", definition.span)
        case expr: syntax.Expr => before += Statement.Run(inference.completing(infer(expr, None, early)))
        case other             => errors.notYet(describe(other), other.span)
    // From here on, a changeable field is the one of the object.
    val fixed = names.filter {
      case (_, Entry.Defined(variable)) => !variable.mutable
      case _                            => false
    }
    val late = scope.copy(names = fixed, self = Some(self))
    for case expr: syntax.Expr <- code.drop(lastValue + 1) do
      after += Statement.Run(inference.completing(infer(expr, None, late)))
    constructor.before = before.result()
    constructor.after = after.result()

  /** `last` types the final expression. `needed` is the type to give when there is none. */
  private def block(statements: List[syntax.Statement], outer: Scope)(
      last: (syntax.Expr, Scope) => Expr,
      needed: Type,
      span: Span
  ): Expr =
    val names = statements.collect { case value: Definition.Value => boundNames(value.target) }.flatten
    val typed = List.newBuilder[Statement]

    def withoutValue: Expr =
      if needed.known == Type.Unit || needed.known == Type.Unknown then Expr.UnitValue
      else invalid(s"expected ${needed.show}, but this block doesn't end with a value", span)

    @tailrec def run(rest: List[syntax.Statement], scope: Scope): Expr = rest match
      case Nil                            => withoutValue
      case List(expr: syntax.Expr)        => last(expr, scope)
      case (expr: syntax.Expr) :: more =>
        typed += Statement.Run(inference.completing(infer(expr, None, scope)))
        run(more, scope)
      case (value: Definition.Value) :: more => run(more, inference.completing(define(value, scope, typed += _)))
      case other :: more =>
        notYet(describe(other), other.span): Unit
        run(more, scope)

    val result = run(statements, outer.copy(names = outer.names ++ names.map(_ -> Entry.Later)))
    Expr.Block(typed.result(), result)

  /** Returns the scope for the statements after the definition. */
  private def define(definition: Definition.Value, scope: Scope, add: Statement => Unit): Scope =
    if definition.modifiers.nonEmpty then notYet("a marked value in a function", definition.span): Unit
    val declared = definition.tpe.map(typer.typeOf(_, scope.typeNames))
    val value = define(definition.value, declared, scope)
    val tpe = declared.getOrElse(value.tpe)
    for name <- boundNames(definition.target) if scope.names.get(name).exists(_ != Entry.Later) do
      errors.report(s"'$name' is defined twice in this block", definition.span)
    definition.target match
      case syntax.Pattern.Bind(name) =>
        if tpe.known == Type.Unknown then scope.copy(names = scope.names.updated(name, Entry.Broken))
        else
          val variable = Variable(name, tpe, definition.mutable)
          add(Statement.Define(variable, value))
          scope.copy(names = scope.names.updated(name, Entry.Defined(variable)))
      case syntax.Pattern.Wildcard() =>
        add(Statement.Run(value))
        scope
      case target =>
        val errorsBefore = errors.count
        val (pattern, inner) = patternScope(target, tpe, definition.mutable, scope)
        if errors.count == errorsBefore && !isUnknown(value) then
          if Coverage.missing(List(pattern), tpe).isDefined then
            errors.report("this pattern doesn't fit every value. Use 'match'", target.span)
          add(Statement.TakeApart(pattern, value))
        inner

  /** Types the value of a definition. */
  private def define(value: syntax.Expr, declared: Option[Type], scope: Scope): Expr = (declared, value) match
    case (Some(tpe), _)                                            => check(value, tpe, scope)
    case (None, _: syntax.Expr.Name | _: syntax.Expr.Select)       => read(value, None, None, scope, canBeFunction = true)
    case (None, _)                                                 => infer(value, None, scope)

  private def boundNames(pattern: syntax.Pattern): List[String] = pattern match
    case syntax.Pattern.Bind(name)           => List(name)
    case syntax.Pattern.Alias(name, inner)   => name :: boundNames(inner)
    case syntax.Pattern.Typed(name, _)       => name.toList
    case syntax.Pattern.Constructor(_, args) => args.flatMap(boundNames)
    case syntax.Pattern.Tuple(elements)      => elements.flatMap(boundNames)
    case syntax.Pattern.Cons(head, tail)     => boundNames(head) ++ boundNames(tail)
    case syntax.Pattern.Either(options)      => options.flatMap(boundNames)
    case _                                   => Nil
