package jez.typed

import scala.annotation.tailrec

import jez.core.Effect
import jez.syntax
import jez.syntax.{Definition, Modifier, Span, TextPiece, Variance}

/** What a name in a block stands for. */
private enum Entry:
  case Defined(variable: Variable)

  /** Defined further down in the block, so it hides outer names but can't be used yet. */
  case Later

  /** A function that is defined inside another one. */
  case Function(signature: Signature)

  /** A parameter with `=>`, which holds a function that gives its value. */
  case OnDemand(variable: Variable)

  /** A changeable field, in a function value that is made before the object exists. */
  case Unfinished

  /** Its definition has an error. */
  case Broken

  /** The value of a column in the current row of a `Dataset`. */
  case Column(value: Expr)

  /** A column that can't be used here, for the given reason. */
  case Unusable(reason: String)

  /** A window with a name. Its columns only get a meaning where a `Dataset` uses it. */
  case Window(expr: syntax.Expr, scope: Scope)

/** The function or function value that `?` ends. The result type of a function
  * value can be missing until a `?` in it says something about it.
  */
private final class Ending(var result: Option[Type]):
  /** What the `?` left open, and where it is. */
  var open: Option[(Type.Open, Span)] = None

/** What code can name. `owner` is the type whose body the code is in, and
  * `self` is `this`, which only methods have. `placeholders` are the
  * parameters that `_` stands for. `unfinished` is set in a class body until
  * every field has a value, and holds the variables of the changeable fields.
  * `outside` holds the changeable variables around the closest function value,
  * which can read them but not change them. `ending` is empty outside of
  * functions, such as in a default or the body of a class. `rows` is set in the
  * arguments of some operations of a `Dataset`. `typeParams` are all type
  * parameters of the code around, also those whose names something hides.
  */
private final case class Scope(
    names: Map[String, Entry],
    typeNames: Typer.TypeNames,
    owner: Option[DataType],
    self: Option[Variable],
    placeholders: List[Variable] = Nil,
    unfinished: Option[Set[Variable]] = None,
    outside: Set[Variable] = Set.empty,
    ending: Option[Ending] = None,
    rows: Option[RowScope] = None,
    typeParams: List[TypeParam] = Nil,
    test: Option[TestSections] = None
)

/** The sections of a test that have a text, each with the offset where it starts and what it shows, such as `given an empty list`. */
private final case class TestSections(named: List[(Int, String)])

private object Bodies:

  /** What an expression refers to when it names a definition or a member. */
  enum Meaning:
    case Value(expr: Expr)
    case Function(function: Signature, receiver: Option[Expr], isExact: Boolean)
    case Create(dataCase: DataCase)
    case Copy(receiver: Expr, data: Type.Data)
    case Print(endsLine: Boolean)

    /** An operation of a `Dataset`, whose arguments can name columns. */
    case OnDataset(data: Expr, name: String)

    /** A type such as `List`, whose elements can be written after it. */
    case NewCollection(definition: DataType)

    /** `Bytes(1, 2)`. */
    case NewBytes

    /** `Array.fill` or `Array.tabulate`. */
    case NewArray(function: String)

  /** The package with `Duration` and `Period`. */
  val time: List[String] = List("jez", "time")

  /** The functions of the library that need no import. */
  val openFunctions = Set("input", "using")
  /** The closest number with 16 bits. */
  private[typed] def asHalf(value: BigDecimal): Double =
    val near = jez.Half.bitsOf(value.toFloat)
    // Rounding to a `Float` first can end at a neighbour.
    val choices = List(near.toInt, near - 1, near + 1).map(bits => jez.Half.valueOf(bits.toShort).toDouble)
    val closest = choices.filter(one => !one.isNaN && !one.isInfinite).minByOption(one => (BigDecimal(one) - value).abs)
    if jez.Half.valueOf(near).isInfinite then Double.PositiveInfinity else closest.getOrElse(0.0)

  /** Stands for a function that gets a line of `then`. No source can have this name. */
  private val line = "line:"

  private[typed] val injectForm = "'inject' needs the type to create, and in parentheses what the program itself creates, as in 'inject[App](settings)'"

  /** The words that compare with several values at once, and whether they start with a number. */
  val quantifiers: Map[String, Boolean] = Map("any" -> false, "all" -> false, "none" -> false, "atLeast" -> true, "atMost" -> true, "exactly" -> true)

  /** How a word looks in a comparison. */
  def quantifierForm(word: String): String = s"'x > $word(${if quantifiers(word) then "2, " else ""}values)'"

  /** A comparison with several values, for the message of a test: what runs before it, and what to show. */
  private[typed] final case class Several(setup: List[Statement], value: Expr, shown: List[(String, List[PrintPiece])])

  /** What only functions with `@test` can call. */
  private[typed] val inTests = Set("given", "when", "then", "check")

  /** The internal name of the method that defines `-v`. */
  val negation = "-()"

  /** A name for a value that has none in the source. The space keeps it apart from those that do. */
  private[typed] val hidden = "a value"

  def onlySpread(arg: syntax.Argument): String = arg.value match
    case _: syntax.Expr.Comprehension => "a comprehension can only fill a collection, such as 'List(x for x : xs)', or a parameter with '*'"
    case _                            => "only a parameter with '*' takes an argument with '*'"

  /** How a method is written in jez. */
  def shownName(name: String): String = if name == negation then "-" else name

  /** The methods of collections whose elements have positions. */
  private[typed] val needsPositions = Set("indexOf", "reversed", "sorted", "distinct")

  private[typed] val conversions = (Type.wholes ++ List(Type.Half, Type.Float, Type.Double)).map(tpe => s"to${tpe.name}" -> tpe).toMap

  private[typed] val arithmetic = Map(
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
  private[typed] val comparisons = Map(
    "==" -> CompareOp.Equal,
    "!=" -> CompareOp.NotEqual,
    "<" -> CompareOp.Less,
    "<=" -> CompareOp.LessOrEqual,
    ">" -> CompareOp.Greater,
    ">=" -> CompareOp.GreaterOrEqual
  )

  /** Whether code uses a variable. */
  def uses(code: Any, variable: Variable): Boolean = code match
    case Expr.Read(found)   => found eq variable
    case _: (Type | Signature | DataCase | Parameter | Variable) => false
    case parts: Iterable[?] => parts.exists(uses(_, variable))
    case part: Product      => part.productIterator.exists(uses(_, variable))
    case _                  => false

  /** Gives a variable another name in code that nothing else holds. */
  def renamed(code: Expr, from: Variable, to: Variable): Expr = Expr.Block(List(Statement.Define(from, Expr.Read(to))), code)

  /** The function that an argument for a parameter with `=>` becomes. */
  def onDemand(value: syntax.Expr): syntax.Expr = syntax.Expr.Lambda(Nil, value)(using value.span)

  def count(number: Int, what: String): String = number match
    case 0 => s"no ${what}s"
    case 1 => s"1 $what"
    case _ => s"$number ${what}s"

  def describe(statement: syntax.Statement): String = statement match
    case _: syntax.Import           => "an import"
    case _: Definition.Value        => "a value"
    case _: Definition.Function     => "a function inside a function"
    case _: Definition.Alias        => "a type alias"
    case _: Definition.Unit         => "a unit"
    case _: Definition.Record       => "a record"
    case _: Definition.Class        => "a class"
    case _: Definition.Trait        => "a trait"
    case _: Definition.Enum | _: Definition.EnumCase => "an enum"
    case _: Definition.Object | _: Definition.Companion => "an object"
    case _: Definition.Extension    => "an extension"
    case _: syntax.Expr.Slice       => "a slice"
    case _: syntax.Expr.Places      => "several indexes"
    case _: syntax.Expr.This        => "'this'"
    case _: syntax.Expr.Brackets    => "'[...]' after a value"
    case _: syntax.Expr.Match       => "'match'"
    case _ => "this"

/** Checks the code inside functions and defaults. */
private final class Bodies(
    private[typed] val typer: Typer,
    private[typed] val errors: Errors,
    private[typed] val types: Map[String, DataType],
    private[typed] val functions: Map[String, Signature],
    private[typed] val values: Map[String, FileValue],
    private[typed] val extensions: String => List[List[Signature]]
):
  import Bodies.*

  private[typed] val inference = Inference(errors)
  private[typed] val datasets = Datasets(this, typer, errors, inference)
  private[typed] val quantities = Quantities(this, typer)
  private[typed] val queries = SqlQueries(this, datasets, errors)
  private[typed] val meanings = Meanings(this)
  private[typed] val writtenNumbers = WrittenNumbers(this)
  private[typed] val calls = Calls(this)
  private[typed] val newValues = NewValues(this)
  private[typed] val iteration = LoopBodies(this)
  private[typed] val json = JsonAccess(this)
  private[typed] val comparing = Quantifiers(this)
  private[typed] val blocks = UnderAndUsing(this)
  private[typed] val matches = Matches(this)
  private[typed] val places = Places(this)

  private[typed] def invalid(message: String, span: Span): Expr =
    errors.report(message, span)
    Expr.Invalid

  private def notYet(what: String, span: Span): Expr =
    errors.notYet(what, span)
    Expr.Invalid

  // Expressions

  /** Types code that stands on its own, such as a function's body. */
  def complete(expr: syntax.Expr, expected: Type, scope: Scope): Expr = expr match
    case syntax.Expr.Name("_native") if typer.isLibrary => Expr.Native(expected, Set.empty)
    case syntax.Expr.Call(syntax.Expr.Name("_native"), args) if typer.isLibrary => Expr.Native(expected, args.flatMap(effect).toSet)
    case _ => inference.completing(check(expr, expected, scope))

  private def effect(arg: syntax.Argument): Option[Effect] =
    val found = arg.value match
      case syntax.Expr.Text(List(TextPiece.Characters(word))) => Effect.values.find(_.word == word)
      case _                           => None
    if found.isEmpty then errors.report(s"a function in C can only have ${Effect.values.map(one => s"'${one.word}'").mkString(", ")}", arg.value.span)
    found

  /** Types a function with `@test`. What `given` and `when` define belongs to the whole function. */
  def testBody(body: syntax.Expr, result: Type, scope: Scope): Expr =
    val named = List.newBuilder[(Int, String)]
    def isSection(expr: syntax.Statement) = expr match
      case syntax.Expr.Call(syntax.Expr.Name(name @ ("given" | "when" | "then")), _) => meanings.isFree(name, scope)
      case _                                                                         => false
    val flat = body match
      case syntax.Expr.Block(statements) =>
        val inner = statements.flatMap {
          case section @ syntax.Expr.Call(syntax.Expr.Name(name), args) if isSection(section) =>
            sectionParts(name, args, section.span) match
              case None => Nil
              case Some((text, inside)) =>
                for text <- text do named += section.span.start -> s"$name $text"
                if name == "then" then List(section) else inside
          case other => List(other)
        }
        // The sections have no value, so they can't end with `Ok(())`.
        val end = (statements.lastOption, result.known) match
          case (Some(last), Type.Data(DataType.Result, _)) if isSection(last) =>
            given Span = last.span
            List(syntax.Expr.Call(syntax.Expr.Name("Ok"), List(syntax.Argument(None, syntax.Expr.UnitValue(), spread = false))))
          case _ => Nil
        syntax.Expr.Block(inner ++ end)(using body.span)
      case other => other
    complete(flat, result, scope.copy(test = Some(TestSections(named.result()))))

  /** The text and the code of `given("text") { ... }`. */
  private def sectionParts(name: String, args: List[syntax.Argument], span: Span): Option[(Option[String], List[syntax.Statement])] = args match
    case List(syntax.Argument(None, syntax.Expr.Block(inside), false)) => Some((None, inside))
    case List(syntax.Argument(None, syntax.Expr.Text(List(TextPiece.Characters(text))), false), syntax.Argument(None, syntax.Expr.Block(inside), false)) =>
      Some((Some(text), inside))
    case _ =>
      errors.report(s"'$name' needs a block, as in '$name { ... }' or '$name(\"an empty list\") { ... }'", span)
      None

  /** `given`, `when`, `then` and `check` in a test. Returns nothing for other names. */
  private[typed] def testCall(name: String, call: syntax.Expr.Call, scope: Scope): Option[Expr] = name match
    case Bodies.line =>
      val line = call.args.head.value
      val value = inference.completing(infer(line, None, scope))
      Some(if value.tpe.known == Type.Bool then checked(value, line.span, scope) else notForgotten(value, line.span, scope))
    case "check" if meanings.isFree(name, scope) =>
      call.args match
        case List(syntax.Argument(None, condition, false)) => Some(checked(check(condition, Type.Bool, scope), condition.span, scope))
        case args =>
          iteration.ignoreArguments(args, scope)
          Some(invalid("'check' takes one condition, as in 'check(total == 5)'", call.span))
    case "then" if meanings.isFree(name, scope) =>
      sectionParts(name, call.args, call.span).map { (_, inside) =>
        val lines = inside.map {
          case line: syntax.Expr => syntax.Expr.Call(syntax.Expr.Name(Bodies.line)(using line.span), List(syntax.Argument(None, line, spread = false)(using line.span)))(using line.span)
          case other             => other
        }
        block(lines, scope)(infer(_, Some(Type.Unit), _), Type.Unit, call.span)
      }.orElse(Some(Expr.Invalid))
    case "given" | "when" if meanings.isFree(name, scope) =>
      Some(invalid(s"'$name' has to stand directly in the function with '@test'", call.span))
    case _ => None

  /** Reports a condition of a test that doesn't hold, with the values of both sides of a comparison. */
  private[typed] def checked(condition: Expr, span: Span, scope: Scope): Expr =
    val sections = scope.test.toList.flatMap(_.named).filter(_._1 <= span.start).map(_._2)
    val start = s"${typer.placeOf(span)}: ${typer.codeAt(span)}" + (if sections.isEmpty then "" else sections.mkString("\n  ", ", ", ""))
    def failed(pieces: PrintPiece*) =
      val function = Library.standard.function("_test_failed")
      Expr.Call(function, Nil, None, List(Argument(function.parameters.head, Expr.Format(PrintPiece.Characters(start) :: pieces.toList))), isExact = false)(span)
    def shown(value: Expr) =
      val quote = if value.tpe.known == Type.String then List(PrintPiece.Characters("\"")) else Nil
      quote ++ (PrintPiece.Value(value) :: quote)
    condition match
      case _ if isUnknown(condition) => Expr.Invalid
      case _ if comparing.several.exists(_._1 eq condition) =>
        val parts = comparing.several.find(_._1 eq condition).get._2
        val pieces = parts.shown.flatMap((name, pieces) => PrintPiece.Characters(s"\n  ${(name + ":").padTo(6, ' ')} ") :: pieces)
        comparing.after(parts.setup, Expr.If(parts.value, Expr.UnitValue, failed(pieces*)))
      case Expr.Compare(op, left, right) if comparing.canShow(left.tpe) && comparing.canShow(right.tpe) =>
        val sides = List(Variable("left", left.tpe, mutable = false), Variable("right", right.tpe, mutable = false))
        val List(first, second) = sides.map(Expr.Read(_)): @unchecked
        val pieces = List(PrintPiece.Characters("\n  left:  ")) ++ shown(first) ++ List(PrintPiece.Characters("\n  right: ")) ++ shown(second)
        Expr.Block(sides.zip(List(left, right)).map(Statement.Define(_, _)), Expr.If(Expr.Compare(op, first, second), Expr.UnitValue, failed(pieces*)))
      case _ => Expr.If(condition, Expr.UnitValue, failed())

  /** Types a value that is defined outside of functions. */
  def valueOf(expr: syntax.Expr, declared: Option[Type], scope: Scope): Expr =
    if declared.isEmpty && meanings.isFree("Window", scope) && Datasets.window(expr).isDefined then invalid("a window can only be defined in a function, next to the Dataset that uses it", expr.span)
    else inference.completing(define(expr, declared, scope))

  /** One of the names in the pattern of a value that is defined outside of functions. */
  def partOf(whole: FileValue, target: syntax.Pattern, name: String, scope: Scope): Expr =
    val tpe = typer.valueType(whole, target.span)
    val read = Expr.ReadValue(whole, tpe)
    if isUnknown(read) then Expr.Invalid
    else
      val (pattern, inner) = apart(target, read, tpe, mutable = false, scope)
      (pattern, inner.names.get(name)) match
        case (Some(pattern), Some(Entry.Defined(variable))) => inference.completing(Expr.Block(List(Statement.TakeApart(pattern, read)), Expr.Read(variable)))
        case _                                              => Expr.Invalid

  /** Types an expression in a place that needs `expected`. `Unit` accepts any
    * value and drops it, as in Scala.
    */
  private[typed] def check(expr: syntax.Expr, expected: Type, scope: Scope): Expr = located(expr.span)(checkedAs(expr, expected, scope))

  private def located(span: Span)(typed: Expr): Expr =
    for notes <- typer.notes do notes.locate(typed, span)
    typed

  private def checkedAs(expr: syntax.Expr, expected: Type, scope: Scope): Expr =
    val isOpen = expected.known.isInstanceOf[Type.Open]
    expr match
      case _: (syntax.Expr.Lambda | syntax.Expr.ShortLambda) if JsonCode.isOwn(expected, "JsonPath") => json.jsonPath(expr, scope)
      case text: syntax.Expr.Text if SqlCode.isSql(expected) => newValues.sql(text, scope)
      case syntax.Expr.If(condition, thenBranch, Some(elseBranch)) if !isOpen =>
        Expr.If(
          check(condition, Type.Bool, scope),
          check(thenBranch, expected, scope),
          check(elseBranch, expected, scope)
        )
      case syntax.Expr.Match(value, cases) if !isOpen =>
        matches.matching(value, cases, expr.span, scope)(_.map((body, inner) => check(body, expected, inner)))
      case syntax.Expr.Block(statements) if !isOpen => block(statements, scope)(check(_, expected, _), expected, expr.span)
      case _ => conform(infer(expr, Some(expected), scope), expected, expr, scope)

  private[typed] def conform(typed: Expr, expected: Type, source: syntax.Expr, scope: Scope): Expr =
    val tpe = typed.tpe.known
    if expected.known == Type.Unit && tpe != Type.Unit then dropped(notForgotten(typed, source.span, scope))
    else convert(typed, expected).map(checkCopy(_, source.span)).getOrElse {
      val hint = source match
        case syntax.Expr.If(_, _, None)                         => ". An 'if' without 'else' has no value"
        case _ if (tpe.isNumeric || tpe.isExact) && (expected.isNumeric || expected.isExact) => s". Convert it with '.to${expected.show}'"
        case _ if SqlCode.isSql(expected) && tpe == Type.String =>
          ". A query has to be a text right here, so that its values can't change what it does. 'Sql.raw' takes any text, but nothing from outside may be in it"
        case _                                                  => ""
      val what = expected.known match
        case Type.Data(DataType.Items, List(element)) =>
          element.known match
            case _: Type.Open => "a collection"
            case found        => s"a collection of ${found.show}"
        // Two files can have types with the same name, and so can two versions of a package.
        case known if known.show == tpe.show => s"another ${known.show}"
        case known                           => known.show
      invalid(s"expected $what, found ${tpe.show}$hint", source.span)
    }

  /** Makes a value fit a type that it has or extends. */
  private[typed] def convert(value: Expr, expected: Type): Option[Expr] =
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
        case (found, Type.Data(DataType.Items, List(needed))) =>
          newValues.elementOf(found).filter(inference.same(_, needed)).map { element =>
            val items = DataType.Items.cases.head
            Expr.Create(items, List(element), List(Argument(items.parameters.head, meanings.callMethod(value, "_toArray", Nil, Span(0, 0)))))
          }
        case (Type.String, needed: Type.Data) if Datasets.isOfFiles(needed, "Path") =>
          val path = needed.definition.cases.head
          Some(Expr.Create(path, Nil, List(Argument(path.parameters.head, value))))
        case (found, needed: Type.Data) if needed.definition.isTrait =>
          Members.as(found, needed.definition).filter(special(_, needed)).map(_ => Expr.AsGeneral(value, needed))
        case (found: Type.Data, needed: Type.Data) if special(found, needed) => Some(Expr.AsGeneral(value, needed))
        case _ => None

  /** Reports a value that would have to be copied to fit, but can't be. */
  private[typed] def checkCopy(value: Expr, span: Span): Expr =
    value match
      case Expr.AsGeneral(inner, general) =>
        typer.whenKnown {
          for found <- Members.fixed(inner.tpe, general) do
            errors.report(s"${inner.tpe.show} can't be used as ${general.show}, because that takes a copy, and an object of ${found.definition.name} can't be copied", span)
          for notes <- typer.notes; case Type.Data(definition, _) <- List(general.known) if definition.isCollection && !definition.isTrait && span.end > span.start do
            notes.copies += span -> general
        }
      case _ => ()
    value

  /** The same as `Members.isSpecial`, which also finds out about open types. */
  private def special(tpe: Type, general: Type): Boolean = inference.attempt {
    def fits(tpe: Type, general: Type): Boolean = inference.same(tpe, general) || ((tpe.known, general.known) match
      case (Type.Function(params, result), Type.Function(others, otherResult)) =>
        params.length == others.length && others.zip(params).forall(fits(_, _)) && fits(result, otherResult)
      case (found, needed: Type.Data) =>
        Members.as(found, needed.definition).exists { data =>
          data.args.zip(needed.args).zip(needed.definition.typeParams).forall { case ((arg, other), param) =>
            param.variance match
              case Variance.Out   => fits(arg, other)
              case Variance.In    => fits(other, arg)
              case Variance.Exact => inference.same(arg, other)
          }
        }
      case _ => false
    )
    fits(tpe, general)
  }

  /** Reports a `Future` whose result nothing can wait for, an error that nobody would notice, and a changed copy that is lost. */
  private def notForgotten(value: Expr, span: Span, scope: Scope): Expr =
    value.tpe.known match
      // Another error in it is reported already, and could be the reason.
      case Type.Data(DataType.Result, args) if typer.looksAtResults && !errors.all.exists(one => span.start <= one.span.start && one.span.start < span.end && one.message != unseen) =>
        for notes <- typer.notes do notes.forgotten += Notes.Forgotten(span, canPassOn(args.last, scope))
        invalid(unseen, span)
      case Type.Data(DataType.Future, _) => invalid("nothing uses this Future. Give it a name, or wait for it with 'await()'", span)
      case _ =>
        value match
          case Expr.Call(function, _, Some(receiver), args, _) if !typer.isLibrary && isCopy(function, receiver.tpe.known, value.tpe.known, args) && !args.exists(arg => isBroken(arg.value)) =>
            val kind = value.tpe.known match
              case Type.Data(definition, _) => definition.name
              case other                    => other.show
            invalid(s"'${Bodies.shownName(function.name)}' gives a new $kind and leaves this one as it is, but nothing uses the result", span)
          case _ => value

  /** Whether `?` could end the function around with this error. */
  private def canPassOn(error: Type, scope: Scope): Boolean = scope.ending.flatMap(_.result).exists(_.known match
    case Type.Data(DataType.Result, needed) => convert(Expr.Read(Variable("error", error, mutable = false)), needed.last).isDefined
    case _                                  => false)

  private val unseen = "nothing looks at this Result, so nobody would notice its error. Put '?' behind it to pass the error on, or 'vl _ =' in front of it to ignore it"

  /** Whether an argument has an error itself, which is reported already. */
  private[typed] def isBroken(value: Expr): Boolean = value match
    case Expr.Invalid => true
    case _            => isUnknown(value)

  /** Whether a method of the library only makes another value of the same type. One that takes a function could do anything. */
  private def isCopy(function: Signature, from: Type, to: Type, args: List[Argument]): Boolean =
    function.isLibrary && !args.exists(_.value.tpe.known.isInstanceOf[Type.Function]) && ((from, to) match
      case (Type.Data(DataType.Text, _), Type.String) => true
      case (Type.Data(first, _), Type.Data(second, _)) if first eq second =>
        first.isLibrary && (first.isRecord || first.isCollection || (first.isEnum && !(first eq DataType.Option) && !(first eq DataType.Result)))
      case _ => false)

  private def dropped(expr: Expr): Expr = Expr.Block(List(Statement.Run(expr)), Expr.UnitValue)

  private[typed] def isUnknown(expr: Expr): Boolean = expr.tpe.known == Type.Unknown

  /** Types an expression by what it says itself. `hint` is the type that the
    * surroundings need. Written numbers adapt to it, and it can tell what type
    * parameters stand for.
    */
  private[typed] def infer(expr: syntax.Expr, hint: Option[Type], scope: Scope): Expr =
    located(expr.span)(if typer.hasJoined then inferJoined(joined(expr, scope), hint, scope) else inferJoined(expr, hint, scope))

  /** Puts `orders.Order` and `Config.Item` into one name, if that is what they stand for. */
  private[typed] def joined(expr: syntax.Expr, scope: Scope): syntax.Expr =
    given Span = expr.span
    expr match
      case syntax.Expr.Select(target, name) =>
        joined(target, scope) match
          case syntax.Expr.Name(first) if (typer.isJoined(s"$first.$name") || typer.isPackage(first)) && !scope.names.contains(first) && !scope.self.exists(self => meanings.hasMember(self.tpe, first)) =>
            for notes <- typer.notes; data <- types.get(first) do notes.use(data, target.span, Notes.Position.Last)
            syntax.Expr.Name(s"$first.$name")
          case same if same eq target => expr
          case other                  => syntax.Expr.Select(other, name)
      case call @ syntax.Expr.Call(target, _)            => joined(target, scope) match { case same if same eq target => expr; case other => call.copy(target = other) }
      case brackets @ syntax.Expr.Brackets(target, _, _) => joined(target, scope) match { case same if same eq target => expr; case other => brackets.copy(target = other) }
      case _                                             => expr

  private def inferJoined(expr: syntax.Expr, hint: Option[Type], scope: Scope): Expr = expr match
    case number: syntax.Expr.WholeNumber   => writtenNumbers.wholeNumber(number, hint)
    case number: syntax.Expr.DecimalNumber => writtenNumbers.decimalNumber(number, hint)
    case measure: syntax.Expr.Measure     => this.writtenNumbers.measure(measure, hint)
    case syntax.Expr.Bool(value)           => Expr.Bool(value)
    case syntax.Expr.UnitValue()           => Expr.UnitValue
    case syntax.Expr.This() =>
      val message =
        if scope.unfinished.isDefined then "'this' can't be used before every field has a value" else "'this' can only be used in a method"
      scope.self.fold(invalid(message, expr.span))(Expr.Read(_))
    case _: syntax.Expr.Name | _: syntax.Expr.Select => places.read(expr, None, hint, scope)
    case brackets: syntax.Expr.Brackets    => this.places.brackets(brackets, hint, scope)
    case call: syntax.Expr.Call            => this.calls.call(call, hint, scope)
    case prefix: syntax.Expr.Prefix        => this.prefix(prefix, hint, scope)
    case infix: syntax.Expr.Infix          => this.infix(infix, hint, scope)
    case between: syntax.Expr.Between      => this.comparing.between(between, scope)
    case chain: syntax.Expr.Chain          => this.comparing.chain(chain, scope)
    case all: syntax.Expr.Comprehension =>
      val (setup, array) = iteration.comprehension(all, inference.open(DataType.Vector.typeParams.head, expr.span), scope)
      if isUnknown(array) then Expr.Invalid
      else
        val made = Expr.FromArray(array, Type.Data(DataType.Vector, List(newValues.elementOf(array.tpe).get)))
        if setup.isEmpty then made else Expr.Block(setup, made)
    case assign: syntax.Expr.Assign        => this.places.assign(assign, scope)
    case syntax.Expr.Block(statements)     => block(statements, scope)(infer(_, hint, _), Type.Unit, expr.span)

    case syntax.Expr.If(condition, thenBranch, None) =>
      Expr.If(check(condition, Type.Bool, scope), check(thenBranch, Type.Unit, scope), Expr.UnitValue)

    case syntax.Expr.If(condition, thenBranch, Some(elseBranch)) =>
      val test = check(condition, Type.Bool, scope)
      sameType(writtenNumbers.together(List(thenBranch -> scope, elseBranch -> scope), hint), "the branches of this 'if'", expr.span, List(thenBranch -> scope, elseBranch -> scope)) match
        case List(thenValue, elseValue) => Expr.If(test, thenValue, elseValue)
        case _                          => Expr.Invalid

    case syntax.Expr.Match(value, cases) =>
      matches.matching(value, cases, expr.span, scope)(bodies => sameType(writtenNumbers.together(bodies, hint), "the cases of this 'match'", expr.span, bodies))

    case syntax.Expr.While(condition, body) =>
      Expr.While(check(condition, Type.Bool, scope), check(body, Type.Unit, scope))(Some(expr.span))

    // A loop over a range that starts at 0, which is the fastest one.
    case syntax.Expr.Repeat(count, body) =>
      val range = Expr.MakeRange(Expr.WholeNumber(0, Type.Int), check(count, Type.Int, scope), includesEnd = false, None)(count.span)
      Expr.ForEach(Variable("_", Type.Int, mutable = false), range, check(body, Type.Unit, scope), None)(Some(expr.span))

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
    case _: syntax.Expr.Text                                             => newValues.format(expr, scope)
    case loop: syntax.Expr.For                                           => iteration.forLoop(loop, hint, scope)
    case syntax.Expr.Tuple(elements)                                     => tuple(elements, expr.span, hint, scope)
    case pass: syntax.Expr.PassUp                                        => passUp(pass, hint, scope)
    case syntax.Expr.Repeated(args)                                      => newValues.repeated(args, hint, expr.span, scope)
    case _ => notYet(describe(expr), expr.span)

  /** Types `value?`. */
  private[typed] def passUp(pass: syntax.Expr.PassUp, hint: Option[Type], scope: Scope): Expr =
    val before = scope.ending.flatMap(_.result)
    // A written number inside `Some(...)` can adapt to what the surroundings need.
    val needed = hint.filter(_.known != Type.Unit).flatMap { tpe =>
      before.flatMap(_.known match
        case Type.Data(DataType.Option, _)              => Some(Type.option(tpe))
        case Type.Data(DataType.Result, List(_, error)) => Some(Type.Data(DataType.Result, List(tpe, error)))
        case _                                          => None
      )
    }
    val value = infer(pass.expr, needed, scope)
    value.tpe.known match
      case Type.Unknown => Expr.Invalid
      case Type.Data(definition @ (DataType.Option | DataType.Result), args) =>
        scope.ending match
          case None => invalid("'?' can only be used in a function, because it can end it", pass.span)
          case Some(ending) =>
            // The first `?` in a function value can tell what kind of result it has.
            if ending.result.forall(_.known.isInstanceOf[Type.Open]) then
              // Later statements can tell what this is, so it doesn't belong to the current one.
              val unknown = Type.Open(definition.typeParams.head)
              ending.open = Some(unknown -> pass.span)
              val own = Type.Data(definition, unknown :: args.tail)
              for result <- ending.result do inference.same(result, own): Unit
              if ending.result.isEmpty then ending.result = Some(own)
            datasets.keepNames(value, endingWith(value, definition, args, ending.result.get, pass.span))
      case other =>
        invalid(s"'?' needs a value that can be missing or an error, such as Int+ or Result[Int, String], but this is ${other.show}", pass.expr.span)

  /** `value` is a `T+` or a `Result`, and `result` is the type of the result of the function that `?` can end. */
  private def endingWith(value: Expr, definition: DataType, args: List[Type], result: Type, span: Span): Expr =
    val List(found, other) = definition.cases: @unchecked
    result.known match
      case Type.Unknown => Expr.Invalid
      case Type.Data(`definition`, needed) =>
        val error = Option.when(definition eq DataType.Result)(Variable("error", args.last, mutable = false))
        val fields = other.parameters.zip(error).map { (parameter, variable) =>
          val converted = convert(Expr.Read(variable), needed.last).getOrElse {
            invalid(s"'?' can end this function with the error ${variable.tpe.show}, but its errors are ${needed.last.show}", span)
          }
          Argument(parameter, converted)
        }
        Expr.PassUp(value, found, error, Expr.Create(other, needed, fields), args.head)
      case known =>
        val (ends, example) =
          if definition eq DataType.Option then ("None", Type.option(known)) else ("an error", Type.Data(definition, List(known, args.last)))
        invalid(s"'?' can end this function with $ends, but its result type is ${known.show}. It could be ${example.show}", span)

  private[typed] def tuple(elements: List[syntax.Expr], span: Span, hint: Option[Type], scope: Scope): Expr =
    val size = elements.length
    if size > DataType.largestTuple then invalid(s"a tuple can't have more than ${DataType.largestTuple} values", span)
    else
      val data = DataType.tuple(size)
      val needed = hint.map(_.known) match
        case Some(Type.Data(`data`, args)) => args.map(Some(_))
        case Some(Type.Unknown)            => elements.map(_ => Some(Type.Unknown))
        case _                             => elements.map(_ => None)
      val typed = elements.zip(needed).map { (element, needed) =>
        needed.map(_.known) match
          case Some(tpe) if tpe != Type.Unknown && !tpe.isInstanceOf[Type.Open] => check(element, tpe, scope)
          case other                                                          => infer(element, other, scope)
      }
      for (value, element) <- typed.zip(elements) if value.tpe.known == Type.Unit do errors.report("this has no value", element.span)
      if typed.exists(isUnknown) then Expr.Invalid
      else Expr.Create(data.cases.head, typed.map(_.tpe), data.cases.head.parameters.zip(typed).map(Argument(_, _)))

  // Function values

  /** Types a function value. `params` have their written types. The types of
    * those whose index is in `later` can also come from the body. `body` gets the
    * parameters, the result type that the surroundings need, and the scope.
    */
  private[typed] def lambda(
      params: List[(Option[String], Option[Type], Span)],
      hint: Option[Type],
      span: Span,
      scope: Scope,
      later: Set[Int] = Set.empty
  )(
      body: (List[Variable], Option[Type], Scope) => Expr
  ): Expr =
    /** A function of a tuple can be written with a parameter for each value in it. */
    def tupleInput: Option[Type.Data] = hint.map(_.known).collect { case Type.Function(List(input), _) if params.length > 1 => input.known }.collect {
      case tuple @ Type.Data(definition, args) if definition.isTuple && args.length == params.length => tuple
    }
    val (neededParams, neededResult) = hint.map(_.known) match
      case Some(Type.Function(_, result)) if tupleInput.isDefined => (tupleInput.get.args.map(Some(_)), Some(result))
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
      val variable = Variable(name.getOrElse("_"), tpe, mutable = false)
      for notes <- typer.notes; name <- name do notes.defineLocal(variable, name, place)
      variable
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
    val ending = Ending(neededResult)
    val result = body(variables, neededResult, scope.copy(names = outer ++ inner, outside = changeable, ending = Some(ending)))
    for (open, place) <- ending.open do inference.mustSolve(open, place)
    if isUnknown(result) || variables.exists(_.tpe.known == Type.Unknown) then Expr.Invalid
    else
      tupleInput.fold(Expr.Lambda(variables, result)) { tuple =>
        val whole = Variable("tuple", tuple, mutable = false)
        val parts = Pattern.Fits(tuple.definition.cases.head, variables.map(Pattern.Bind(_, Pattern.Anything)))
        Expr.Lambda(List(whole), Expr.Block(List(Statement.TakeApart(parts, Expr.Read(whole))), result))
      }

  private def lambdaBody(body: syntax.Expr, needed: Option[Type], scope: Scope): Expr = needed match
    case Some(tpe) => check(body, tpe, scope)
    case None =>
      val typed = infer(body, None, scope)
      // A `?` in the body can have found out what the result must be.
      scope.ending.flatMap(_.result).fold(typed)(conform(typed, _, body, scope))

  /** Whether an argument is a function value whose parameters get their types from the call. */
  private[typed] def needsTypes(expr: syntax.Expr): Boolean = expr match
    case syntax.Expr.Lambda(params, _)                              => params.exists(_.tpe.isEmpty)
    case _: syntax.Expr.ShortLambda | _: syntax.Expr.MatchLambda    => true
    case syntax.Expr.Block(List(only: syntax.Expr))                 => needsTypes(only)
    case syntax.Expr.Repeated(args)                                 => args.exists(arg => needsTypes(arg.value))
    case _                                                          => false

  // Fields without a parameter, as in `people.filter(age > 18)`

  /** The type of the parameter if this could be a function that is written without one. */
  private def fieldOwner(expr: syntax.Expr, needed: Type): Option[Type] = needed.known match
    case Type.Function(List(input), _) if !needsTypes(expr) => Some(input.known)
    case _                                                  => None

  /** Whether an argument has a name that only a field can explain. Then the other arguments have to tell the type of its owner. */
  private[typed] def canUseFields(expr: syntax.Expr, needed: Type, scope: Scope): Boolean =
    fieldOwner(expr, needed).isDefined && syntax.FieldNames.free(expr).keys.exists(!isKnown(_, scope))

  /** The fields that code outside of a type can read. Those of the library don't count, because it can get new ones. */
  private[typed] def fieldNames(tpe: Type): Set[String] = tpe.known match
    case Type.Data(data, _) if data.isLibrary || data.isObject => Set.empty
    case Type.Data(data, _) if data.isRecord                   => data.cases.head.parameters.map(_.name).toSet
    case Type.Data(data, _)                                    => data.fields.filter(_.access == Access.Public).map(_.name).toSet
    case _                                                     => Set.empty

  private def hasMethod(tpe: Type, name: String): Boolean =
    name == "size" && tpe.known == Type.String || !name.startsWith("_") && (Members.dataOf(tpe) ++ meanings.methodsOf(tpe).map(_.self)).exists(data => Members.method(data, name).exists(!_.signature.isPrivate) && !meanings.isHidden(data.definition, name))

  /** Whether a name means something without the fields. */
  private def isKnown(name: String, scope: Scope): Boolean =
    scope.names.contains(name) || functions.contains(name) || values.contains(name) || types.contains(name)
      || scope.self.exists(self => meanings.hasMember(self.tpe, name))
      || scope.owner.exists(owner => owner.companion.contains(name) || owner.values.contains(name))
      || typer.memberOf(name).isDefined || name == "print" || name == "printil" || Bodies.openFunctions(name)

  /** Types an argument. If it isn't a function but has to be one, the fields of the parameter can be used by their names. A
    * name that is also defined outside keeps that meaning, so that a new field never changes what a program does.
    */
  private[typed] def withFields(expr: syntax.Expr, needed: Type, scope: Scope): Expr =
    val fields = fieldOwner(expr, needed).fold(Set.empty[String])(fieldNames)
    def method = fieldOwner(expr, needed).flatMap(owner => syntax.FieldNames.free(expr).toList.sortBy(_._2.start).find((name, _) => !fields(name) && !isKnown(name, scope) && hasMethod(owner, name)).map(owner -> _))
    if typer.notes.isEmpty && method.isDefined then
      val (owner, (name, span)) = method.get
      invalid(s"'$name' is a method of ${owner.show}, and only fields can stand without their owner. Write it as in '_.$name'", span)
    else if fields.isEmpty then check(expr, needed, scope)
    else
      val owner = fieldOwner(expr, needed).get
      val used = syntax.FieldNames.free(expr).filter((name, _) => fields(name))
      val (outside, clear) = used.partition((name, _) => isKnown(name, scope))
      def ambiguous(name: String) =
        invalid(s"'$name' is a field of ${owner.show}, but also defined outside of it. Name the parameter, as in 'x => x.$name'", used(name))
      if clear.isEmpty && outside.isEmpty then check(expr, needed, scope)
      else if clear.isEmpty then
        val typed = infer(expr, Some(needed), scope)
        if isUnknown(typed) || typed.tpe.known.isInstanceOf[Type.Function] then conform(typed, needed, expr, scope)
        else ambiguous(outside.minBy(_._2.start)._1)
      else if outside.nonEmpty then ambiguous(outside.minBy(_._2.start)._1)
      else
        lambda(List((None, None, expr.span)), Some(needed), expr.span, scope) { (params, result, inner) =>
          val entries = for
            // An editor also offers the fields that the code doesn't use yet.
            name <- if typer.notes.isDefined then fields.filter(!isKnown(_, scope)) else clear.keySet
            case Meaning.Value(value) <- meanings.member(Expr.Read(params.head), name, expr.span, inner)
          yield name -> Entry.Column(value)
          lambdaBody(expr, result, inner.copy(names = inner.names ++ entries))
        }

  /** Makes a function value of a function's name. */
  private[typed] def functionValue(
      function: Signature,
      receiver: Option[Expr],
      isExact: Boolean,
      written: Option[List[Type]],
      span: Span,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    calls.checkAccess(function, span, scope)
    if !typer.isLibrary && Embedding.isOwn(function) then return invalid(Embedding.form(function.name), span)
    val (typeArgs, replacements) = calls.instantiate(function, receiver, written, span)
    val inputs = function.parameters.map(p => Variable(p.name, p.variable.tpe.replace(replacements), mutable = false))
    for needed <- hint do inference.same(Type.Function(inputs.map(_.tpe), function.result.replace(replacements)), needed): Unit
    def value(receiver: Option[Expr]): Expr =
      val args = function.parameters.zip(inputs).map((parameter, input) => Argument(parameter, Expr.Read(input)))
      Expr.Lambda(inputs, Expr.Call(function, typeArgs, receiver, args, isExact)(span))
    receiver match
      case None => value(None)
      case Some(found) =>
        val (setup, read) = named(found)
        Expr.Block(setup, value(Some(read)))

  /** Gives a value a name if it has none, so that it can be read several times. */
  private[typed] def named(value: Expr): (List[Statement], Expr) = value match
    case Expr.Read(variable) if !variable.mutable => (Nil, value)
    case _ =>
      val variable = Variable("value", value.tpe, mutable = false)
      (List(Statement.Define(variable, value)), Expr.Read(variable))

  /** Calls a function value. */
  private[typed] def callValue(function: Expr, inputs: List[Type], result: Type, args: List[syntax.Argument], span: Span, scope: Scope): Expr =
    for arg <- args do
      if arg.name.isDefined then errors.report("the arguments of a function value have no names", arg.span)
      if arg.spread then errors.report(Bodies.onlySpread(arg), arg.span)
    if args.length != inputs.length then
      errors.report(s"this function takes ${count(inputs.length, "argument")}, not ${args.length}", span)
      iteration.ignoreArguments(args, scope)
    else Expr.CallValue(function, args.zip(inputs).map((arg, input) => check(arg.value, input, scope)), result)

  // Branches

  /** Makes the values of several branches fit together. Returns an empty list if they don't. `written` has the code of each. */
  private[typed] def sameType(values: List[Expr], what: String, span: Span, written: List[(syntax.Expr, Scope)]): List[Expr] =
    if values.exists(isUnknown) then Nil
    else if values.exists(_.tpe.known == Type.Unit) then
      values.zip(written).map { case (v, (code, scope)) => if v.tpe.known == Type.Unit then v else dropped(notForgotten(v, code.span, scope)) }
    else
      values.tail.find(v => !inference.same(values.head.tpe, v.tpe)) match
        case None => values
        case Some(other) =>
          errors.report(s"$what have different types, ${values.head.tpe.show} and ${other.tpe.show}", span)
          Nil

  // Places in a `Json`

  /** Makes `getOrElse`, `orElse` and `toResult` evaluate their argument only when they need it. */
  private[typed] def lazily(call: Expr): Expr = call match
    case Expr.Call(function, _, Some(receiver), List(Argument(_, other)), _)
        if function.owner.exists(owner => (owner eq DataType.Option) || (owner eq DataType.Result)) && !isUnknown(receiver) =>
      val found = receiver.tpe.known.asInstanceOf[Type.Data].definition.cases.head
      val tpe = call.tpe
      function.name match
        case "getOrElse" =>
          val variable = Variable("value", tpe, mutable = false)
          val fits = Pattern.Fits(found, List(Pattern.Bind(variable, Pattern.Anything)))
          Expr.Match(receiver, List(Branch(fits, None, Expr.Read(variable)), Branch(Pattern.Anything, None, other)))
        case "orElse" =>
          val (setup, read) = named(receiver)
          val choice = Expr.Match(read, List(Branch(Pattern.Fits(found, List(Pattern.Anything)), None, read), Branch(Pattern.Anything, None, other)))
          if setup.isEmpty then choice else Expr.Block(setup, choice)
        case "toResult" =>
          val (variable, List(ok, err)) = (Variable("value", receiver.tpe.known.asInstanceOf[Type.Data].args.head, mutable = false), DataType.Result.cases): @unchecked
          val args = List(variable.tpe, other.tpe)
          Expr.Match(receiver, List(
            Branch(Pattern.Fits(found, List(Pattern.Bind(variable, Pattern.Anything))), None, Expr.Create(ok, args, List(Argument(ok.parameters.head, Expr.Read(variable))))),
            Branch(Pattern.Anything, None, Expr.Create(err, args, List(Argument(err.parameters.head, other))))
          ))
        case _ => call
    case _ => call

  /** Sorts in the opposite order at once, instead of reversing what was sorted.
    * Equal elements are reversed too, which `sorted(reverse = true)` doesn't do.
    */
  private[typed] def merged(call: Expr.Call): Expr = call.receiver match
    case Some(sorting: Expr.Call) if call.function.isLibrary && call.function.name == "reversed" && sorting.function.isLibrary =>
      val form = sorting.function.name match
        case "sorted" | "_sortedAs" => Some("_sortedReversed")
        case "_sortedBy"            => Some("_sortedByReversed")
        case _                      => None
      form.fold(call) { name =>
        val function = calls.collectionMethod(name)
        val params = sorting.function.parameters.zip(function.parameters)
        val args = sorting.args.map(arg => arg.copy(parameter = params.find(_._1 eq arg.parameter).get._2))
        Expr.Call(function, sorting.typeArgs, sorting.receiver, args, isExact = false)(sorting.span)
      }
    case _ => call

  // Operators

  private def prefix(prefix: syntax.Expr.Prefix, hint: Option[Type], scope: Scope): Expr =
    val operator = prefix.operator
    if operator == "!" then Expr.Not(check(prefix.operand, Type.Bool, scope))
    else
      val operand = writtenNumbers.widened(infer(prefix.operand, hint, scope))
      if isUnknown(operand) then operand
      else if operator == "-" && (operand.tpe.isNumber && !operand.tpe.isUnsigned || writtenNumbers.isAnyNumber(operand.tpe)) then Expr.Negate(operand)(prefix.span)
      else if operator == "~" && operand.tpe.isWhole then
        Expr.Arithmetic(ArithmeticOp.Xor, operand, Expr.WholeNumber(-1, operand.tpe.known))(prefix.span)
      else if operator == "-" && quantities.isMeasured(operand) then quantities.negate(operand, prefix.span)
      else if operator == "-" then this.operator(operator, operand, None, prefix.span, scope)
      else wrongOperand(operator, operand.tpe, prefix.span)

  private[typed] def wrongOperand(operator: String, tpe: Type, span: Span): Expr =
    invalid(s"'$operator' doesn't work on ${tpe.show}", span)

  private[typed] def methodOf(tpe: Type, name: String): Option[Signature] =
    Members.dataOf(tpe).flatMap(Members.method(_, name)).map(_.signature)

  /** The method that a type or an extension defines for an operator, with the value to call it on. */
  private[typed] def operatorMethod(name: String, receiver: Expr, span: Span): Option[(Signature, Expr)] =
    methodOf(receiver.tpe, name).map(_ -> receiver).orElse(meanings.extended(receiver, name, span))

  /** Calls the method that a type defines for an operator. */
  private[typed] def operator(symbol: String, value: Expr, operand: Option[syntax.Expr], span: Span, scope: Scope): Expr =
    operatorMethod(if operand.isEmpty then negation else symbol, value, span) match
      case Some((method, receiver)) =>
        for notes <- typer.notes do notes.use(method, Span(span.start, operand.fold(span.end)(_.span.start)), Notes.Position.Same)
        val args = operand.toList.map(value => syntax.Argument(None, value, spread = false)(using value.span))
        calls.invoke(method, Some(receiver), isExact = false, None, Some(args), span, None, scope)
      case None =>
        for value <- operand do infer(value, Some(Type.Unknown), scope)
        if isUnknown(value) then Expr.Invalid else wrongOperand(symbol, value.tpe, span)

  private[typed] def infix(infix: syntax.Expr.Infix, hint: Option[Type], scope: Scope): Expr =
    val syntax.Expr.Infix(left, symbol, right) = infix
    if symbol == "&&" then Expr.Both(check(left, Type.Bool, scope), check(right, Type.Bool, scope))
    else if symbol == "||" then Expr.Either(check(left, Type.Bool, scope), check(right, Type.Bool, scope))
    else if arithmetic.contains(symbol) then
      val op = arithmetic(symbol)
      if op.isShift then writtenNumbers.arithmeticOn(op, infix, writtenNumbers.widened(infer(left, hint, scope)), writtenNumbers.widened(infer(right, None, scope)))
      else
        writtenNumbers.operands(symbol, left, right, hint, scope, widens = true) match
          case Left(data) if Tensors.mixing(data.tpe).isDefined =>
            places.onTensor(symbol, data, infer(right, Tensors.mixing(data.tpe).map(_._1), scope), isLeft = true, infix.span)
          case Right((value, data)) if Tensors.mixing(data.tpe).isDefined && value.tpe.isNumeric =>
            // A written number adapts to the other side.
            places.onTensor(symbol, data, if writtenNumbers.isWritten(left) then check(left, Tensors.mixing(data.tpe).get._1, scope) else value, isLeft = false, infix.span)
          case Left(data) if quantities.isMeasured(data) && Set("+", "-", "*", "/")(symbol) =>
            val value = writtenNumbers.widened(infer(right, Some(data.tpe), scope))
            if symbol == "+" || symbol == "-" then quantities.add(symbol, data, value, infix.span)
            else if isUnknown(value) || quantities.canMultiply(symbol, data, value) then quantities.multiply(symbol, data, value, infix.span)
            else wrongOperand(symbol, value.tpe, infix.span)
          case Right((leftValue, rightValue)) if quantities.canMultiply(symbol, leftValue, rightValue) => quantities.multiply(symbol, leftValue, rightValue, infix.span)
          case Right((leftValue, rightValue)) if quantities.isMeasured(rightValue) && (symbol == "+" || symbol == "-") && leftValue.tpe.isNumeric =>
            quantities.add(symbol, leftValue, rightValue, infix.span)
          case Left(data) if data.tpe.isExact => writtenNumbers.onExact(symbol, data, infer(right, Some(Type.exact), scope), infix.span)
          case Right((leftValue, rightValue)) if leftValue.tpe.isExact || rightValue.tpe.isExact => writtenNumbers.onExact(symbol, leftValue, rightValue, infix.span)
          case Left(data) if writtenNumbers.timeOf(data).isDefined && (symbol == "*" || symbol == "/") => writtenNumbers.ofTime(symbol, data, right, infix.span, scope)
          case Left(data)                     => operator(symbol, data, Some(right), infix.span, scope)
          case Right((leftValue, rightValue)) if symbol == "*" && writtenNumbers.timesOf(leftValue, rightValue).isDefined =>
            val function = Library.standard.function(Bodies.time, writtenNumbers.timesOf(leftValue, rightValue).get)
            Expr.Call(function, Nil, None, function.parameters.zip(List(leftValue, rightValue)).map(Argument(_, _)), isExact = false)(infix.span)
          case Right((leftValue, rightValue)) if op == ArithmeticOp.Add && List(leftValue, rightValue).exists(_.tpe.known == Type.String) =>
            asOneText(leftValue, rightValue, infix.span)
          case Right((leftValue, rightValue)) => writtenNumbers.arithmeticOn(op, infix, leftValue, rightValue)
    else if symbol == "in" then comparing.isIn(left, right, infix.span, isInfix = true, scope)((left, inner) => infixMethod(syntax.Expr.Infix(left, symbol, right)(using infix.span), inner))
    else if comparisons.contains(symbol) && comparing.hasQuantifier(List(left, right), scope) then comparing.quantified(List(left, right), List(symbol), infix.span, scope)
    else if comparisons.contains(symbol) then
      val op = comparisons(symbol)
      if op == CompareOp.Equal || op == CompareOp.NotEqual then
        val List(leftValue, rightValue) = writtenNumbers.equalOperands(left, right, scope): @unchecked
        if isUnknown(leftValue) || isUnknown(rightValue) then Expr.Invalid
        else if comparing.isCell(leftValue.tpe) || comparing.isCell(rightValue.tpe) then comparing.withCell(leftValue, left.span, symbol, rightValue, right.span, infix.span)
        else if leftValue.tpe.isExact || rightValue.tpe.isExact then writtenNumbers.onExact(symbol, leftValue, rightValue, infix.span)
        else if leftValue.tpe.known == Type.Unit then wrongOperand(symbol, Type.Unit, infix.span)
        else if Members.holdsFunction(leftValue.tpe) then invalid("functions can't be compared", infix.span)
        else
          convert(rightValue, leftValue.tpe).map(Expr.Compare(op, leftValue, _))
            .orElse(convert(leftValue, rightValue.tpe).map(Expr.Compare(op, _, rightValue)))
            .getOrElse(writtenNumbers.differentOperands(symbol, leftValue.tpe, rightValue.tpe, infix.span))
      else
        writtenNumbers.operands(symbol, left, right, None, scope) match
          case Left(data) if Tensors.mixing(data.tpe).isDefined =>
            places.onTensor(symbol, data, infer(right, Tensors.mixing(data.tpe).map(_._1), scope), isLeft = true, infix.span)
          case Right((value, data)) if Tensors.mixing(data.tpe).isDefined && value.tpe.isNumeric =>
            // A written number adapts to the other side.
            places.onTensor(symbol, data, if writtenNumbers.isWritten(left) then check(left, Tensors.mixing(data.tpe).get._1, scope) else value, isLeft = false, infix.span)
          case Left(data) if comparing.isCell(data.tpe) => comparing.withCell(data, left.span, symbol, infer(right, Some(data.tpe), scope), right.span, infix.span)
          case Right((leftValue, rightValue)) if comparing.isCell(rightValue.tpe) => comparing.withCell(leftValue, left.span, symbol, rightValue, right.span, infix.span)
          case Left(data) if data.tpe.isExact => writtenNumbers.onExact(symbol, data, infer(right, Some(Type.exact), scope), infix.span)
          case Right((leftValue, rightValue)) if leftValue.tpe.isExact || rightValue.tpe.isExact => writtenNumbers.onExact(symbol, leftValue, rightValue, infix.span)
          case Left(data) if methodOf(data.tpe, symbol).isEmpty && calls.extendsOrdered(data.tpe) => Expr.Compare(op, data, check(right, data.tpe, scope))
          case Left(data) => operator(symbol, data, Some(right), infix.span, scope)
          case Right((leftValue, rightValue)) =>
            writtenNumbers.wrongOperands(symbol, leftValue, rightValue, _.isOrdered, sameTypes = true, infix.span)
              .getOrElse(Expr.Compare(op, leftValue, rightValue))
    else if symbol == "::" then comparing.prepended(left, right, hint, scope)
    else if symbol == "->" then tuple(List(left, right), infix.span, hint, scope)
    else if symbol == "to" || symbol == "until" || symbol == "by" then
      iteration.range(infix, scope) match
        case Some(range: Expr.MakeRange) if range.start.tpe.known == Type.Long =>
          val made = Library.standard.function("_longRange")
          val args = List(range.start, range.end, Expr.Bool(range.includesEnd), range.step.getOrElse(Expr.WholeNumber(1, Type.Long)))
          Expr.Call(made, Nil, None, made.parameters.zip(args).map(Argument(_, _)), isExact = false)(infix.span)
        case Some(range)                                                      => range
        case None                                                             => infixMethod(infix, scope)
    else infixMethod(infix, scope)

  // Comparisons with several values

  private def asOneText(left: Expr, right: Expr, span: Span): Expr =
    if isUnknown(left) || isUnknown(right) then Expr.Invalid
    else if left.tpe.known == right.tpe.known then Expr.Join(left, right)
    else
      invalid(
        s"'+' joins a String only with another String, but has ${left.tpe.show} and ${right.tpe.show}. Write the value inside the string, as in \"Total: $$n\"",
        span
      )

  private def infixMethod(infix: syntax.Expr.Infix, scope: Scope): Expr =
    val receiver = infer(infix.left, None, scope)
    if infix.operator == "under" && !isUnknown(receiver) && Members.dataOf(receiver.tpe).flatMap(Members.method(_, "under")).isEmpty && !meanings.hasExtension(receiver.tpe, "under") then
      return blocks.under(infix, receiver, scope)
    val method = operatorMethod(infix.operator, receiver, infix.span).map(_._1)
    for found <- method if !found.isInfix do
      errors.report(s"'${infix.operator}' needs a dot and parentheses, because it is not marked 'infix'", infix.span)
    if method.isDefined then operator(infix.operator, receiver, Some(infix.right), infix.span, scope)
    else
      infer(infix.right, Some(Type.Unknown), scope): Unit
      if isUnknown(receiver) then Expr.Invalid
      else invalid(s"${receiver.tpe.show} has no member '${infix.operator}'", infix.span)

  // Classes

  /** Types the body of a class or a record. Until every field has a value, code can use the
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
    val (paramFields, valueFields) = data.fields.splitAt(if data.isClass then params.length else 0)
    var names = valueFields.map(_.name -> Entry.Later).toMap[String, Entry]
    if data.isRecord then names ++= params.map(param => param.name -> (if param.variable.tpe.known == Type.Unknown then Entry.Broken else Entry.Defined(param.variable)))
    var changeable = Set.empty[Variable]
    def add(field: ObjectField, variable: Variable): Unit =
      constructor.values += field -> variable
      if variable.mutable then changeable += variable
      names += field.name -> (if variable.tpe.known == Type.Unknown then Entry.Broken else Entry.Defined(variable))
    for (field, param) <- paramFields.zip(params) do
      if field.mutable then
        val variable = Variable(field.name, param.variable.tpe, mutable = true)
        for notes <- typer.notes do notes.defineLike(variable, field)
        before += Statement.Define(variable, Expr.Read(param.variable))
        add(field, variable)
      else add(field, param.variable)

    def early = scope.copy(names = names, unfinished = Some(changeable))
    val lastValue = code.lastIndexWhere(_.isInstanceOf[Definition.Value])
    for statement <- code.take(lastValue + 1) do
      statement match
        case definition @ Definition.Value(_, isMutable, syntax.Pattern.Bind(name), written, value) =>
          val field = data.fields.find(f => f.name == name && !constructor.values.contains(f))
          val declared = written.map(typer.typeOf(_, scope.typeNames))
          val typed = inference.completing(define(value, declared, early))
          for found <- field do
            val tpe = declared.getOrElse(typed.tpe)
            if found.tpe.isEmpty then found.tpe = Some(tpe)
            if found.isWeak then checkWeak(tpe, definition.span)
            val variable = Variable(name, tpe, isMutable)
            for notes <- typer.notes do notes.defineLike(variable, found)
            before += Statement.Define(variable, typed)
            add(found, variable)
        case Definition.Value(_, isMutable, target, written, value) =>
          val declared = written.map(typer.typeOf(_, scope.typeNames))
          val typed = inference.completing(define(value, declared, early))
          val (pattern, inner) = apart(target, typed, declared.getOrElse(typed.tpe), isMutable, early)
          pattern.foreach(before += Statement.TakeApart(_, typed))
          for name <- target.names; field <- data.fields.find(f => f.name == name && !constructor.values.contains(f)) do
            inner.names.get(name) match
              case Some(Entry.Defined(variable)) =>
                field.tpe = Some(variable.tpe)
                add(field, variable)
              case _ =>
                field.tpe = Some(Type.Unknown)
                names += name -> Entry.Broken
        case expr: syntax.Expr => before += Statement.Run(notForgotten(inference.completing(infer(expr, None, early)), expr.span, early))
        case other             => errors.notYet(describe(other), other.span)
    // From here on, a changeable field is the one of the object.
    val fixed = names.filter {
      case (_, Entry.Defined(variable)) => !variable.mutable
      case _                            => false
    }
    val late = scope.copy(names = fixed, self = Some(self))
    for case expr: syntax.Expr <- code.drop(lastValue + 1) do
      after += Statement.Run(notForgotten(inference.completing(infer(expr, None, late)), expr.span, late))
    constructor.before = before.result()
    constructor.after = after.result()

  /** Only an object of a class is the same one everywhere, so nothing else can be gone. */
  private def checkWeak(tpe: Type, span: Span): Unit = tpe.known match
    case Type.Unknown => ()
    case Type.Data(DataType.Option, List(value)) =>
      value.known match
        case Type.Unknown => ()
        case Type.Data(definition, _) if definition.isClass && !definition.isLibrary => ()
        case Type.Data(definition, _) if definition.isTrait => () // whether only classes are behind it shows once everything is known
        case other => errors.report(s"a 'weak' field needs an object of a class, but ${other.show} isn't one", span)
    case other => errors.report(s"a 'weak' field needs an optional type, because the object can be gone. Use ${other.show}+", span)

  /** `last` types the final expression. `needed` is the type to give when there is none. */
  private[typed] def block(statements: List[syntax.Statement], outer: Scope)(
      last: (syntax.Expr, Scope) => Expr,
      needed: Type,
      span: Span
  ): Expr =
    val names = statements.collect {
      case value: Definition.Value       => value.target.names
      case function: Definition.Function => List(function.name)
    }.flatten
    val typed = List.newBuilder[Statement]

    def withoutValue: Expr =
      if needed.known == Type.Unit || needed.known == Type.Unknown then Expr.UnitValue
      else invalid(s"expected ${needed.show}, but this block doesn't end with a value", span)

    @tailrec def run(rest: List[syntax.Statement], scope: Scope): Expr = rest match
      case Nil                            => withoutValue
      case List(expr: syntax.Expr)        => last(expr, scope)
      case (expr: syntax.Expr) :: more =>
        typed += Statement.Run(notForgotten(inference.completing(infer(expr, None, scope)), expr.span, scope))
        run(more, scope)
      case (value: Definition.Value) :: more => run(more, inference.completing(define(value, scope, typed += _)))
      case (_: Definition.Function) :: _ =>
        val (functions, more) = rest.span(_.isInstanceOf[Definition.Function])
        run(more, typer.locals(functions.collect { case function: Definition.Function => function }, scope))
      case other :: more =>
        errors.report(s"${describe(other)} has to stand outside of functions", other.span)
        run(more, scope)

    val result = run(statements, outer.copy(names = outer.names ++ names.map(_ -> Entry.Later)))
    Expr.Block(typed.result(), result)

  /** Returns the scope for the statements after the definition. */
  private def define(definition: Definition.Value, scope: Scope, add: Statement => Unit): Scope =
    for modifier <- definition.modifiers do
      errors.report(if modifier == Modifier.Weak then "only a field of a class can be 'weak'" else "a value in a function can't be private, because nothing outside sees it", definition.span)
    (definition.target, definition.value) match
      case (syntax.Pattern.Bind(name), window) if definition.tpe.isEmpty && !definition.mutable && meanings.isFree("Window", scope) && Datasets.window(window).isDefined =>
        scope.copy(names = scope.names.updated(name, Entry.Window(window, scope)))
      case _ => defineValue(definition, scope, add)

  private def defineValue(definition: Definition.Value, scope: Scope, add: Statement => Unit): Scope =
    val declared = definition.tpe.map(typer.typeOf(_, scope.typeNames))
    val value = define(definition.value, declared, scope)
    val tpe = declared.getOrElse(value.tpe)
    for name <- definition.target.names if scope.names.get(name).exists(_ != Entry.Later) do
      errors.report(s"'$name' is defined twice in this block", definition.span)
    definition.target match
      case syntax.Pattern.Bind(name) =>
        if tpe.known == Type.Unknown then scope.copy(names = scope.names.updated(name, Entry.Broken))
        else
          val variable = Variable(name, tpe, definition.mutable)
          for notes <- typer.notes do notes.defineLocal(variable, name, definition.span)
          val (setup, defined) = datasets.define(variable, value)
          setup.foreach(add)
          if !typer.isLibrary && !variable.mutable && SqlChecks.isPart(variable.tpe) then typer.shared.queryParts(variable) = defined
          add(Statement.Define(variable, defined))
          scope.copy(names = scope.names.updated(name, Entry.Defined(variable)))
      case syntax.Pattern.Wildcard() =>
        add(Statement.Run(value))
        scope
      case target =>
        val (pattern, inner) = apart(target, value, tpe, definition.mutable, scope)
        pattern.foreach(pattern => add(Statement.TakeApart(pattern, value)))
        inner

  /** Types the pattern of a definition, and returns the scope after it. There is no pattern if something is wrong. */
  private[typed] def apart(target: syntax.Pattern, value: Expr, tpe: Type, mutable: Boolean, scope: Scope): (Option[Pattern], Scope) =
    val errorsBefore = errors.count
    val (pattern, inner) = matches.patternScope(target, tpe, mutable, scope)
    if errors.count == errorsBefore && !isUnknown(value) then
      if Coverage.missing(List(pattern), tpe).isDefined then errors.report("this pattern doesn't fit every value. Use 'match'", target.span)
      (Some(pattern), inner)
    else (None, inner)

  /** Types the value of a definition. */
  private def define(value: syntax.Expr, declared: Option[Type], scope: Scope): Expr = (declared, value) match
    case (Some(tpe), _)                                            => check(value, tpe, scope)
    case (None, _: syntax.Expr.Name | _: syntax.Expr.Select)       => places.read(joined(value, scope), None, None, scope, canBeFunction = true)
    case (None, _)                                                 => infer(value, None, scope)
