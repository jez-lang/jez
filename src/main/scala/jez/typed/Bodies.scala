package jez.typed

import scala.annotation.tailrec

import jez.syntax
import jez.syntax.{Definition, Span, TextPiece}

/** What a name in a block stands for. */
private enum Entry:
  case Defined(variable: Variable)

  /** Defined further down in the block, so it hides outer names but can't be used yet. */
  case Later

  /** Its definition has an error. */
  case Broken

/** What code can name. `owner` is the type whose body the code is in, and
  * `self` is `this`, which only methods have.
  */
private final case class Scope(
    names: Map[String, Entry],
    typeNames: Typer.TypeNames,
    owner: Option[DataType],
    self: Option[Variable]
)

private object Bodies:

  /** The internal name of the method that defines `-v`. */
  val negation = "-()"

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

/** Checks the code inside functions and defaults. */
private final class Bodies(typer: Typer, errors: Errors, types: Map[String, DataType], functions: Map[String, Signature]):
  import Bodies.*

  private val inference = Inference(errors)

  /** What an expression refers to when it names a definition or a member. */
  private enum Meaning:
    case Value(expr: Expr)
    case Function(function: Signature, receiver: Option[Expr])
    case Create(dataCase: DataCase)
    case Copy(receiver: Expr, data: Type.Data)
    case Print(endsLine: Boolean)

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
    else if inference.same(tpe, expected) then typed
    else
      val hint = source match
        case syntax.Expr.If(_, _, None)                         => ". An 'if' without 'else' has no value"
        case _ if tpe.isNumber && expected.isNumber             => s". Convert it with '.to${expected.show}'"
        case _                                                  => ""
      invalid(s"expected ${expected.show}, found ${tpe.show}$hint", source.span)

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
      scope.self.fold(invalid("'this' can only be used in a method", expr.span))(Expr.Read(_))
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

    case _: syntax.Expr.Text =>
      notYet("a string outside 'print' and 'printch'", expr.span)
    case _ => notYet(describe(expr), expr.span)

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
      def ownMember = scope.self.flatMap(self => member(Expr.Read(self), name))
      def neededCase = hint.flatMap(caseOf(_, name)).map(Meaning.Create(_))
      def ownCase = scope.owner.filter(!_.isRecord).flatMap(_.findCase(name)).map(Meaning.Create(_))
      def ownCompanion =
        if scope.self.isDefined then None else scope.owner.flatMap(_.companion.get(name)).map(Meaning.Function(_, None))
      def function = functions.get(name).map(Meaning.Function(_, None))
      def record = types.get(name).filter(_.isRecord).map(data => Meaning.Create(data.cases.head))
      scope.names.get(name) match
        case Some(entry) => Meaning.Value(variable(name, expr.span, entry).fold(Expr.Invalid)(Expr.Read(_)))
        case None =>
          ownMember.orElse(neededCase).orElse(ownCase).orElse(ownCompanion).orElse(function).orElse(record).getOrElse {
            if name == "print" || name == "printch" then Meaning.Print(endsLine = name == "print")
            else if types.contains(name) then Meaning.Value(invalid(s"'$name' is a type, not a value", expr.span))
            else Meaning.Value(undefined(name, hint, expr.span))
          }

    case syntax.Expr.Select(target @ syntax.Expr.Name(typeName), name) if isTypeName(typeName, scope) =>
      val data = types(typeName)
      val dataCase = if data.isRecord then None else data.findCase(name)
      dataCase.map(Meaning.Create(_)).orElse(data.companion.get(name).map(Meaning.Function(_, None))).getOrElse {
        Meaning.Value(invalid(s"'$typeName' has no '$name'", expr.span))
      }

    case syntax.Expr.Select(target, name) =>
      val receiver = infer(target, None, scope)
      if isUnknown(receiver) then Meaning.Value(Expr.Invalid)
      else
        val conversion = if receiver.tpe.isNumber then conversions.get(name) else None
        conversion.map(tpe => Meaning.Value(Expr.Convert(receiver, tpe)(expr.span)))
          .orElse(member(receiver, name))
          .getOrElse(Meaning.Value(invalid(s"${receiver.tpe.show} has no member '$name'", expr.span)))

    case _ => Meaning.Value(infer(expr, None, scope))

  /** Whether a name refers to a type of the file, which something can hide. */
  private def isTypeName(name: String, scope: Scope): Boolean =
    types.contains(name) && !scope.names.contains(name) && !functions.contains(name)
      && !scope.self.exists(self => member(Expr.Read(self), name).isDefined)

  private def member(receiver: Expr, name: String): Option[Meaning] = receiver.tpe.known match
    case data @ Type.Data(definition, args) =>
      val dataCase = definition.cases.headOption.filter(_ => definition.isRecord)
      def field = dataCase.flatMap { record =>
        record.parameters.indexWhere(_.name == name) match
          case -1    => None
          case index => Some(Meaning.Value(Expr.Field(receiver, record, index, record.fieldTypes(args)(index))))
      }
      field.orElse(definition.methods.get(name).map(Meaning.Function(_, Some(receiver))))
        .orElse(Option.when(name == "copy" && definition.isRecord)(Meaning.Copy(receiver, data)))
    case _ => None

  private def variable(name: String, span: Span, entry: Entry): Option[Variable] = entry match
    case Entry.Defined(variable) => Some(variable)
    case Entry.Broken            => None
    case Entry.Later =>
      errors.report(s"'$name' is used before it is defined", span)
      None

  /** The case with this name, if the type is an enum that has it. */
  private def caseOf(tpe: Type, name: String): Option[DataCase] = tpe.known match
    case Type.Data(definition, _) if !definition.isRecord => definition.findCase(name)
    case _                                                => None

  private def undefined(name: String, hint: Option[Type], span: Span): Expr =
    val cases = types.values.filter(!_.isRecord).flatMap(_.findCase(name)).map(one => s"'${one.fullName}'").toList.sorted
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

  /** Types a name or a member that is not called. */
  private def read(expr: syntax.Expr, typeArgs: Option[List[Type]], hint: Option[Type], scope: Scope): Expr =
    val name = nameOf(expr)
    meaning(expr, hint, scope) match
      case Meaning.Value(value) => value
      case Meaning.Function(function, receiver) if function.params.isEmpty =>
        invoke(function, receiver, typeArgs, None, expr.span, hint, scope)
      case Meaning.Create(dataCase) if dataCase.params.isEmpty => create(dataCase, typeArgs, None, expr.span, hint, scope)
      case Meaning.Create(dataCase) =>
        val what = if dataCase.definition.isRecord then "a type" else "a case with fields"
        invalid(s"'$name' is $what. Create a value with parentheses", expr.span)
      case Meaning.Function(_, _) | Meaning.Print(_) | Meaning.Copy(_, _) =>
        invalid(s"'$name' is a function. Call it with parentheses", expr.span)

  private def brackets(brackets: syntax.Expr.Brackets, hint: Option[Type], scope: Scope): Expr =
    brackets.typeArgs match
      case Some(typeArgs) if takesTypes(brackets.target, hint, scope) =>
        read(brackets.target, Some(typeArgs.map(typer.typeOf(_, scope.typeNames))), hint, scope)
      case _ =>
        val receiver = infer(brackets.target, None, scope)
        brackets.index match
          case Some(index) => operator("[]", receiver, Some(index), brackets.span, scope)
          case None =>
            if isUnknown(receiver) then Expr.Invalid else invalid("this takes no type arguments", brackets.span)

  /** Whether brackets after this expression hold types, and not an index. */
  private def takesTypes(target: syntax.Expr, hint: Option[Type], scope: Scope): Boolean = target match
    case syntax.Expr.Name(name) =>
      !scope.names.contains(name) && {
        val own = scope.self.flatMap(self => member(Expr.Read(self), name))
        own match
          case Some(Meaning.Function(function, _)) => function.ownTypeParams.nonEmpty
          case Some(_)                             => false
          case None =>
            val function = scope.owner.filter(_ => scope.self.isEmpty).flatMap(_.companion.get(name)).orElse(functions.get(name))
            function.fold(types.contains(name) || hint.exists(caseOf(_, name).isDefined) || scope.owner.exists(_.findCase(name).isDefined))(f => f.params.isDefined || f.ownTypeParams.nonEmpty)
      }
    case syntax.Expr.Select(syntax.Expr.Name(typeName), _) if isTypeName(typeName, scope) => true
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
    meaning(target, hint, scope) match
      case Meaning.Function(function, receiver) if function.params.isDefined =>
        invoke(function, receiver, typeArgs, Some(call.args), call.span, hint, scope)
      case Meaning.Create(dataCase) if dataCase.params.isDefined =>
        create(dataCase, typeArgs, Some(call.args), call.span, hint, scope)
      case Meaning.Copy(receiver, Type.Data(definition, args)) =>
        val record = definition.cases.head
        Expr.Copy(receiver, record, arguments("copy", record.parameters, record.fieldTypes(args), call.args, None, call.span, scope))
      case Meaning.Print(endsLine) => print(name, endsLine, call, scope)
      case Meaning.Value(value) =>
        if !isUnknown(value) then
          val what = value match
            case _: Expr.Convert => s"'$name' is called without parentheses"
            case _: Expr.Read | _: Expr.Field => s"'$name' is a value, not a function"
            case _ => "this is a value, not a function"
          errors.report(what, if value.isInstanceOf[Expr.Convert] then call.span else target.span)
        ignoreArguments(call.args, scope)
      case Meaning.Function(_, _) | Meaning.Create(_) =>
        errors.report(s"'$name' is called without parentheses", call.span)
        ignoreArguments(call.args, scope)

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
    for needed <- hint if needed.known != Type.Unit && needed.known != Type.Unknown do inference.same(result, needed): Unit

  private def invoke(
      function: Signature,
      receiver: Option[Expr],
      written: Option[List[Type]],
      args: Option[List[syntax.Argument]],
      span: Span,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    if function.isPrivate && function.owner.exists(owner => !scope.owner.contains(owner)) then
      errors.report(s"'${function.name}' is private", span)
    val ofReceiver = receiver.map(_.tpe.known) match
      case Some(Type.Data(_, args)) => args
      case _                        => Nil
    val typeArgs = ofReceiver ++ typeArguments(function.name, function.ownTypeParams, written, span)
    val replacements = function.typeParams.zip(typeArgs).toMap
    useHint(function.result.replace(replacements), hint)
    val paramTypes = function.parameters.map(_.variable.tpe.replace(replacements))
    val typedArgs = args.fold(Nil)(arguments(function.name, function.parameters, paramTypes, _, Some(function.name), span, scope))
    Expr.Call(function, typeArgs, receiver, typedArgs)

  private def create(
      dataCase: DataCase,
      written: Option[List[Type]],
      args: Option[List[syntax.Argument]],
      span: Span,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    val typeArgs = typeArguments(dataCase.name, dataCase.definition.typeParams, written, span)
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
    def waits(arg: syntax.Argument, index: Int) = isWritten(arg.value) && paramTypes(index).known.isInstanceOf[Type.Open]
    val early = targets.map {
      case (arg, None) =>
        infer(arg.value, Some(Type.Unknown), scope): Unit
        None
      case (arg, Some(index)) => Option.when(!waits(arg, index))(typed(arg, index))
    }
    val waiting = targets.zip(early).collect { case ((arg, Some(index)), None) => arg -> index }
    for (_, index) <- waiting do
      val tpe = paramTypes(index).known
      if tpe.isInstanceOf[Type.Open] then
        val numbers = waiting.collect { case (other, otherIndex) if paramTypes(otherIndex).known == tpe => other.value }
        inference.same(tpe, writtenType(numbers, None)): Unit
    val result = targets.zip(early).flatMap {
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
      if typed.tpe.known == Type.Unit then errors.report("this has no value to print", value.span)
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

  /** Calls the method that a type defines for an operator. */
  private def operator(symbol: String, receiver: Expr, operand: Option[syntax.Expr], span: Span, scope: Scope): Expr =
    val method = receiver.tpe.known match
      case Type.Data(definition, _) => definition.methods.get(if operand.isEmpty then negation else symbol)
      case _                        => None
    method match
      case Some(method) =>
        val args = operand.toList.map(value => syntax.Argument(None, value, spread = false)(using value.span))
        invoke(method, Some(receiver), None, Some(args), span, None, scope)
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
          case Right((leftValue, rightValue)) => arithmeticOn(op, infix, leftValue, rightValue)
    else if comparisons.contains(symbol) then
      val op = comparisons(symbol)
      if op == CompareOp.Equal || op == CompareOp.NotEqual then
        val List(leftValue, rightValue) = equalOperands(left, right, scope): @unchecked
        if isUnknown(leftValue) || isUnknown(rightValue) then Expr.Invalid
        else if leftValue.tpe.known == Type.Unit then wrongOperand(symbol, Type.Unit, infix.span)
        else if inference.same(leftValue.tpe, rightValue.tpe) then Expr.Compare(op, leftValue, rightValue)
        else differentOperands(symbol, leftValue.tpe, rightValue.tpe, infix.span)
      else
        operands(left, right, None, scope) match
          case Left(data) => operator(symbol, data, Some(right), infix.span, scope)
          case Right((leftValue, rightValue)) =>
            wrongOperands(symbol, leftValue, rightValue, _.isNumber, sameTypes = true, infix.span)
              .getOrElse(Expr.Compare(op, leftValue, rightValue))
    else if symbol == "::" then notYet("'::'", infix.span)
    else infixMethod(infix, scope)

  private def infixMethod(infix: syntax.Expr.Infix, scope: Scope): Expr =
    val receiver = infer(infix.left, None, scope)
    val method = receiver.tpe.known match
      case Type.Data(definition, _) => definition.methods.get(infix.operator)
      case _                        => None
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
      if leftValue.tpe.known.isInstanceOf[Type.Data] then Left(leftValue)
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
      case syntax.Pattern.Literal(value: (syntax.Expr.WholeNumber | syntax.Expr.DecimalNumber | syntax.Expr.Bool)) =>
        val number = infer(value, Some(tpe), scope)
        fits(number.tpe, tpe, pattern.span)
        Pattern.Is(number)
      case syntax.Pattern.Either(options) =>
        val before = names
        val result = Pattern.OneOf(options.map(typed(_, tpe)))
        if names != before then errors.report("a pattern with '|' can't give names to values", pattern.span)
        result
      case syntax.Pattern.Reference(path)         => fitting(path, None, tpe, pattern.span)
      case syntax.Pattern.Constructor(path, args) => fitting(path, Some(args), tpe, pattern.span)
      case syntax.Pattern.Typed(name, written) =>
        fits(typer.typeOf(written, scope.typeNames), tpe, written.span)
        name.fold(Pattern.Anything)(name => Pattern.Bind(bind(name, tpe, pattern.span), Pattern.Anything))
      case syntax.Pattern.Literal(_: syntax.Expr.UnitValue) | _: syntax.Pattern.Tuple => unsupported("a tuple pattern", pattern.span)
      case syntax.Pattern.Literal(_)                                                 => unsupported("a string or character pattern", pattern.span)
      case _: syntax.Pattern.Cons                                                    => unsupported("'::'", pattern.span)
      case _: syntax.Pattern.Rest                                                    => unsupported("a pattern with '*'", pattern.span)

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
          fits(Type.Data(dataCase.definition, typeArgs), tpe, span)
          val name = path.mkString(".")
          (dataCase.params, args) match
            case (Some(_), None) => errors.report(s"'$name' has fields, so its pattern needs parentheses", span)
            case (None, Some(_)) => errors.report(s"'$name' has no fields, so its pattern has no parentheses", span)
            case (Some(params), Some(args)) if params.length != args.length =>
              errors.report(s"'$name' has ${count(params.length, "field")}, but this pattern has ${args.length}", span)
            case _ => ()
          val fieldTypes = dataCase.fieldTypes(typeArgs)
          Pattern.Fits(dataCase, args.getOrElse(Nil).zipWithIndex.map((arg, i) => typed(arg, fieldTypes.lift(i).getOrElse(Type.Unknown))))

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
        val own = scope.owner.filter(!_.isRecord).flatMap(_.findCase(single))
        caseOf(matched, single).orElse(own).orElse(types.get(single).filter(_.isRecord).map(_.cases.head))
      case List(typeName, caseName) => types.get(typeName).filter(!_.isRecord).flatMap(_.findCase(caseName))
      case _                        => None
    if found.isEmpty then
      (matched.known, path) match
        case (Type.Data(definition, _), List(single)) if !definition.isRecord =>
          errors.report(s"'${definition.name}' has no case '$single'", span)
        case (_, List(single)) => undefined(single, Some(matched), span): Unit
        case _ if Typer.laterNames(path.head) => errors.notYet(s"'$name'", span)
        case _                                => errors.report(s"'$name' is not defined", span)
    found

  // Blocks and variables

  private def assign(assign: syntax.Expr.Assign, scope: Scope): Expr = assign.target match
    case target @ syntax.Expr.Name(name) =>
      val variable = scope.names.get(name) match
        case Some(entry) => this.variable(name, target.span, entry)
        case None =>
          meaning(target, None, scope) match
            case Meaning.Value(field: Expr.Field) => cantChange(field, target.span)
            case Meaning.Value(_)                 => ()
            case Meaning.Create(_)                => errors.report(s"'$name' is a type, so it can't be assigned to", target.span)
            case _                                => errors.report(s"'$name' is a function, so it can't be assigned to", target.span)
          None
      variable match
        case None =>
          infer(assign.value, Some(Type.Unknown), scope): Unit
          Expr.Invalid
        case Some(variable) =>
          if !variable.mutable then errors.report(s"'$name' can't be changed. Only an 'mt' can", target.span)
          val value = assign.operator match
            case None           => assign.value
            case Some(operator) => syntax.Expr.Infix(target, operator, assign.value)(using assign.span)
          Expr.Assign(variable, check(value, variable.tpe, scope))
    case target =>
      infer(assign.value, Some(Type.Unknown), scope): Unit
      infer(target, None, scope) match
        case field: Expr.Field  => cantChange(field, target.span)
        case Expr.Invalid       => ()
        case _                  => errors.report("this can't be assigned to", target.span)
      Expr.Invalid

  private def cantChange(field: Expr.Field, span: Span): Unit =
    val name = field.dataCase.parameters(field.index).name
    errors.report(s"'$name' can't be changed, because it is a field of a record. Use 'copy'", span)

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
    val value = declared match
      case Some(tpe) => check(definition.value, tpe, scope)
      case None      => infer(definition.value, None, scope)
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

  private def boundNames(pattern: syntax.Pattern): List[String] = pattern match
    case syntax.Pattern.Bind(name)           => List(name)
    case syntax.Pattern.Alias(name, inner)   => name :: boundNames(inner)
    case syntax.Pattern.Typed(name, _)       => name.toList
    case syntax.Pattern.Constructor(_, args) => args.flatMap(boundNames)
    case syntax.Pattern.Tuple(elements)      => elements.flatMap(boundNames)
    case syntax.Pattern.Cons(head, tail)     => boundNames(head) ++ boundNames(tail)
    case syntax.Pattern.Either(options)      => options.flatMap(boundNames)
    case _                                   => Nil
