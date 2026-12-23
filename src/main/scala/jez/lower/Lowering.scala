package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.{BinaryOp, CheckedOp}
import jez.core.Expr as Core
import jez.syntax.{Lines, Span}
import jez.typed.*

enum BuildMode:
  /** Whole numbers that get too big stop the program. */
  case Development

  /** Whole numbers that get too big wrap around. */
  case Release

/** Turns a type-checked program into the compiler's internal tree, which is
  * where jez's rules for numbers become machine operations. Each generic
  * definition becomes a copy for every list of types that it is used with.
  *
  * The compiler sees the whole program, so a function type and a trait become
  * data with a case for everything that can be behind them. A function value is
  * the case of its lambda, with the values that it uses from outside as fields. These
  * are the values from when the lambda was created. A
  * trait's case holds a value of a type that extends the trait. Calling either
  * one looks at the case and then calls the right function directly.
  */
object Lowering:

  /** `file` and `source` serve to say where a program stopped. Fails if the
    * program needs endlessly many copies of a generic definition, or if a
    * generic definition compares or prints functions.
    */
  def lower(program: Program, mode: BuildMode, file: String, source: String): Either[String, core.Program] =
    try Right(Lowering(mode, file, Lines(source)).program(program.main))
    catch case unsupported: Unsupported => Left(s"$file: ${unsupported.getMessage}")

  /** The functions in `runtime.c` that programs call. */
  private object Runtime:
    import core.{External, Type as CoreType}
    val writeString = "jez_write_string"
    val writeCharacter = "jez_write_character"
    val beginText = "jez_begin_text"
    val endText = "jez_end_text"
    val characterFrom = "jez_character_from"
    val characterAt = "jez_character_at"
    val equal = "jez_text_equal"
    val compare = "jez_text_compare"
    val join = "jez_text_join"
    val joinCharacter = "jez_text_join_character"

    val all: List[External] = List(
      External(writeString, List(CoreType.Text), CoreType.Unit),
      External(writeCharacter, List(CoreType.Int32), CoreType.Unit),
      External(beginText, Nil, CoreType.Unit),
      External(endText, Nil, CoreType.Text),
      External(characterFrom, List(CoreType.Text, CoreType.Int32), CoreType.Int32),
      External(characterAt, List(CoreType.Text, CoreType.Int32), CoreType.Int32),
      External(equal, List(CoreType.Text, CoreType.Text), CoreType.Bool),
      External(compare, List(CoreType.Text, CoreType.Text), CoreType.Int32),
      External(join, List(CoreType.Text, CoreType.Text), CoreType.Text, takes = Set(0)),
      External(joinCharacter, List(CoreType.Text, CoreType.Int32), CoreType.Text, takes = Set(0))
    )

  /** Types with more parts than this come from a definition that uses itself with ever larger types. */
  private val largestType = 300

  private final class Unsupported(message: String) extends Exception(message, null, false, false)

private final class Lowering(mode: BuildMode, file: String, lines: Lines):
  import Lowering.{Runtime, Unsupported, largestType}

  private val functions = List.newBuilder[core.Function]
  private val requested = mutable.Set.empty[String]
  private val waiting = mutable.Queue.empty[() => core.Function]
  private val dataTypes = DataTypes()
  private var temporaries = 0

  /** Functions that look at every case of a function type or a trait, so they
    * can only be finished when all cases are known.
    */
  private val overCases = mutable.LinkedHashMap.empty[String, () => core.Function]

  /** The types behind each trait, and the lambdas behind each function type, in the order of their cases. */
  private val typesBehind = mutable.Map.empty[String, Vector[Type]]
  private val lambdasBehind = mutable.Map.empty[String, Vector[String]]

  /** The function that is being lowered. */
  private var current = ""
  private var lambdas = 0

  /** What the type parameters of the current copy stand for. */
  private var typeParams = Map.empty[TypeParam, Type]
  private val names = mutable.Map.empty[Variable, String]
  private var named = 0
  private val mutableNames = mutable.Set.empty[String]

  def program(main: Signature): core.Program =
    val entry = request(main, Nil)
    // Going over the cases can ask for functions, and those can add cases.
    var finished = List.empty[core.Function]
    var before = -1
    while waiting.nonEmpty || before != progress do
      while waiting.nonEmpty do functions += waiting.dequeue()()
      before = progress
      finished = overCases.values.toList.map(_())
    core.Program(functions.result() ++ finished, entry, dataTypes.layouts, dataTypes.arrays.toList, Runtime.all)

  private def progress: Int =
    requested.size + overCases.size + typesBehind.values.map(_.length).sum + lambdasBehind.values.map(_.length).sum

  // Functions. Names in jez can't have dots, brackets or spaces in them, so the ones made here are free.

  /** Asks for a function once, and returns its name. */
  private def requestOnce(name: String)(make: => core.Function): String =
    if requested.add(name) then
      waiting.enqueue { () =>
        current = name
        make
      }
    name

  /** The same for a function that looks at every case of a function type or a trait. */
  private def requestOver(name: String)(make: => core.Function): String =
    if !overCases.contains(name) then
      overCases(name) = { () =>
        current = name
        make
      }
    name

  private def request(function: Signature, typeArgs: List[Type]): String =
    val name = nameOf(function, typeArgs)
    requestOnce(name) {
      typeParams = function.typeParams.zip(typeArgs).toMap
      val params = function.self.toList ++ function.parameters.map(_.variable)
      core.Function(name, params.map(p => core.Param(nameFor(p), coreType(p.tpe))), coreType(function.result), expr(function.body))
    }

  private def nameOf(function: Signature, typeArgs: List[Type]): String =
    val place = function.place match
      case Place.File             => ""
      case Place.Method(owner)    => s"${owner.name}."
      case Place.Companion(owner) => s"${owner.name}.object."
    place + function.name + shown(typeArgs, function.name)

  private def shown(types: List[Type], user: String): String =
    def size(tpe: Type): Int = tpe match
      case Type.Data(_, args)            => 1 + args.map(size).sum
      case Type.Function(params, result) => 1 + (result :: params).map(size).sum
      case _                             => 1
    if types.map(size).sum > largestType then throw Unsupported(s"'$user' uses itself with endlessly many different types")
    if types.isEmpty then "" else types.map(_.show).mkString("[", ", ", "]")

  /** Calls the function that evaluates a parameter's default. */
  private def default(parameter: Parameter, owner: String, params: Map[TypeParam, Type]): Core =
    val name = requestOnce(s"$owner.${parameter.name}.default") {
      typeParams = params
      core.Function(s"$owner.${parameter.name}.default", Nil, coreType(parameter.variable.tpe), expr(parameter.default.get))
    }
    Core.Call(name, Nil)

  // Types

  /** The type without type parameters, for the current copy. */
  private def actual(tpe: Type): Type = tpe.replace(typeParams)

  private def coreType(tpe: Type): core.Type = actual(tpe) match
    case Type.Int                         => core.Type.Int32
    case Type.Long                        => core.Type.Int64
    case Type.Float                       => core.Type.Float32
    case Type.Double                      => core.Type.Float64
    case Type.Boolean                     => core.Type.Bool
    case Type.Unit                        => core.Type.Unit
    case Type.Char                        => core.Type.Int32
    case Type.String                      => core.Type.Text
    case data @ Type.Data(DataType.Array, List(element)) =>
      shown(List(data), current): Unit
      val found = coreType(element)
      dataTypes.arrays += found
      core.Type.Array(found)
    case data: Type.Data                  => core.Type.Data(layoutOf(data))
    case function: Type.Function          => core.Type.Data(layoutOf(function))
    case _: Type.Param | _: Type.Open | Type.Unknown => throw IllegalArgumentException(s"the type $tpe is not known")

  private def layoutOf(data: Type.Data): String =
    shown(List(data), data.definition.name)
    data.definition.kind match
      case DataKind.Trait => dataTypes.addOpen(data.show)
      case DataKind.Class =>
        val types = data.definition.typeParams.zip(data.args).toMap
        dataTypes.addShared(data.show, storedFields(data.definition).map(field => coreType(field.tpe.get.replace(types))))
      // The first number, the last one that can be in the range, and the step.
      case DataKind.Range => dataTypes.add("(range)", List(List.fill(3)(core.Type.Int32)))
      case DataKind.Array => throw IllegalArgumentException("an array has no layout")
      case DataKind.Record | DataKind.Enum =>
        dataTypes.add(data.show, data.definition.cases.map(_.fieldTypes(data.args).map(coreType)))

  private def layoutOf(function: Type.Function): String =
    shown(List(function), current)
    dataTypes.addOpen(function.show)

  private def storedFields(definition: DataType): List[ObjectField] = definition.fields.filter(_.isStored)

  // Expressions

  private def nameFor(variable: Variable): String =
    val name = names.getOrElseUpdate(variable, {
      named += 1
      s"${variable.name}.$named"
    })
    if variable.mutable then mutableNames += name
    name

  /** The variables that a lambda uses from the code around it. */
  private def captured(lambda: Expr.Lambda): List[Variable] =
    val used = mutable.LinkedHashSet.empty[Variable]
    val own = mutable.Set.from(lambda.params)
    def visit(part: Any): Unit = part match
      case Expr.Read(variable) => used += variable
      case Expr.Assign(variable, value) =>
        used += variable
        visit(value)
      case Statement.Define(variable, value) =>
        own += variable
        visit(value)
      case Expr.ForEach(variable, values, body) =>
        own += variable
        visit(values)
        visit(body)
      case Expr.FillArray(_, size, index, value) =>
        own += index
        visit(size)
        visit(value)
      case Expr.Collected(result, _, size, body) =>
        own += result
        visit(size)
        visit(body)
      case Pattern.Bind(variable, pattern) =>
        own += variable
        visit(pattern)
      case Expr.Lambda(params, body) =>
        own ++= params
        visit(body)
      case parts: Iterable[?] => parts.foreach(visit)
      case part: Product      => part.productIterator.foreach(visit)
      case _                  => ()
    visit(lambda.body)
    used.toList.filterNot(own)

  private def expr(tree: Expr): Core = tree match
    case Expr.WholeNumber(value, tpe)   => whole(value, tpe)
    case Expr.DecimalNumber(value, tpe) => if tpe == Type.Float then Core.Float32Const(value.toFloat) else Core.Float64Const(value)
    case Expr.Bool(value)               => Core.BoolConst(value)
    case Expr.Character(codePoint)      => Core.Int32Const(codePoint)
    case Expr.Text(value)               => Core.TextConst(value)
    case Expr.UnitValue                 => Core.UnitConst
    case Expr.Read(variable)            => Core.Local(nameFor(variable))
    case Expr.Assign(variable, value)   => Core.Assign(nameFor(variable), expr(value))

    case Expr.Call(function, typeArgs, receiver, args, isExact) =>
      val types = typeArgs.map(actual)
      val name = nameOf(function, types)
      val params = function.typeParams.zip(types).toMap
      def call(self: List[Core]): Core =
        withArguments(function.parameters, args)(default(_, name, params)) { values =>
          if isExact then Core.Call(request(function, types), self ++ values) else callFunction(function, types, self ++ values)
        }
      receiver match
        case None                       => call(Nil)
        case Some(self) if args.isEmpty => call(List(expr(self)))
        case Some(self)                 => once(expr(self))(value => call(List(value)))

    case Expr.Create(dataCase, typeArgs, args) =>
      val types = typeArgs.map(actual)
      val data = Type.Data(dataCase.definition, types)
      val params = dataCase.definition.typeParams.zip(types).toMap
      withArguments(dataCase.parameters, args)(default(_, s"${data.show}.object.${dataCase.name}", params)) { values =>
        if data.definition.isClass then Core.Call(constructor(data), values)
        else Core.Make(layoutOf(data), dataCase.index, values)
      }

    case Expr.Copy(original, dataCase, args) =>
      val layout = layoutOf(dataOf(original.tpe))
      once(expr(original)) { record =>
        withArguments(dataCase.parameters, args)(p => Core.Field(record, dataCase.index, dataCase.parameters.indexOf(p))) { values =>
          Core.Make(layout, dataCase.index, values)
        }
      }

    case Expr.Field(target, dataCase, index, _) => at(expr(target))(Core.Field(_, dataCase.index, index))
    case Expr.ReadObject(target, field, _) =>
      val index = storedFields(dataOf(target.tpe).definition).indexOf(field)
      at(expr(target))(place => if field.mutable then Core.Load(place, 0, index) else Core.Field(place, 0, index))
    case Expr.ChangeObject(target, field, value) =>
      val index = storedFields(dataOf(target.tpe).definition).indexOf(field)
      once(expr(target))(Core.Store(_, 0, index, expr(value)))

    case lambda: Expr.Lambda => makeLambda(lambda)
    case Expr.CallValue(function, args, _) =>
      actual(function.tpe) match
        case tpe: Type.Function => Core.Call(caller(tpe), expr(function) :: args.map(expr))
        case other              => throw IllegalArgumentException(s"$other is not a function")
    case Expr.AsTrait(value, tpe) => asTrait(actual(value.tpe), dataOf(tpe), expr(value))

    case Expr.MakeArray(element, elements)          => makeArray(element, elements)
    case Expr.FillArray(element, size, index, value) => fillArray(element, size, index, value)
    case element: Expr.Element                      => readElement(element)
    case change: Expr.ChangeElement                 => changeElement(change)
    case Expr.Size(target)                          => at(expr(target))(Core.Length(_))
    case range: Expr.MakeRange                      => makeRange(range)
    case Expr.ForEach(variable, values, body)       => forEach(variable, values, body)
    case Expr.Collected(result, element, size, body) =>
      val capacity = size.fold(Core.Int32Const(0))(array => at(expr(array))(Core.Length(_)))
      val name = nameFor(result)
      Core.LetMutable(name, newArray(element, capacity, isFull = false), Core.Then(expr(body), Core.Local(name)))
    case Expr.Collect(result, value) => Core.Append(nameFor(result), expr(value))
    case Expr.Format(pieces)         => format(pieces)
    case Expr.Join(left, right)      => join(expr(left), right)

    case negate @ Expr.Negate(operand) =>
      val value = expr(operand)
      // Subtracting from -0.0 instead of 0.0 gives the right sign for zero.
      operand.tpe.known match
        case Type.Float  => Core.Binary(BinaryOp.DecimalSub, Core.Float32Const(-0.0f), value)
        case Type.Double => Core.Binary(BinaryOp.DecimalSub, Core.Float64Const(-0.0), value)
        case tpe         => wholeArithmetic(ArithmeticOp.Subtract, tpe, whole(0, tpe), value, negate.span)

    case Expr.Not(operand) => not(expr(operand))

    case arithmetic @ Expr.Arithmetic(op, left, right) =>
      if op.isShift then Core.Binary(plainOp(op), expr(left), Core.Convert(expr(right), coreType(left.tpe)))
      else if left.tpe.isWhole then wholeArithmetic(op, left.tpe.known, expr(left), expr(right), arithmetic.span)
      else Core.Binary(decimalOp(op), expr(left), expr(right))

    case Expr.Compare(CompareOp.Equal, left, right)    => equal(actual(left.tpe), expr(left), expr(right))
    case Expr.Compare(CompareOp.NotEqual, left, right) => not(equal(actual(left.tpe), expr(left), expr(right)))
    case Expr.Compare(op, left, right) if left.tpe.known == Type.String =>
      Core.Binary(wholeOp(op), Core.Call(Runtime.compare, List(expr(left), expr(right))), Core.Int32Const(0))
    case Expr.Compare(op, left, right) if left.tpe.known == Type.Char => Core.Binary(wholeOp(op), expr(left), expr(right))
    case Expr.Compare(op, left, right) =>
      Core.Binary(if left.tpe.isWhole then wholeOp(op) else decimalOp(op), expr(left), expr(right))

    case Expr.Both(left, right)   => both(expr(left), expr(right))
    case Expr.Either(left, right) => Core.If(expr(left), Core.BoolConst(true), expr(right))
    case convert: Expr.Convert    => conversion(convert)

    case Expr.Block(statements, result) =>
      val parts = statements.map(statement) // in the order of the source
      parts.foldRight(expr(result))(_(_))

    case Expr.If(condition, thenBranch, elseBranch) => Core.If(expr(condition), expr(thenBranch), expr(elseBranch))
    case Expr.Match(value, cases)                   => once(expr(value))(matching(_, cases))
    case Expr.While(condition, body)                => Core.While(expr(condition), expr(body))
    case Expr.Print(pieces, endsLine)               => print(pieces, endsLine)
    case Expr.Invalid                               => throw IllegalArgumentException("a program with errors can't be lowered")

  /** Returns a function that puts the statement in front of the rest of its block. */
  private def statement(statement: Statement): Core => Core = statement match
    case Statement.Define(variable, value) =>
      expr(value) match
        // Another name for something that has one. Counting a second reference would be useless.
        case Core.Local(name) if !variable.mutable && !mutableNames(name) =>
          names(variable) = name
          identity
        case initial =>
          // In another copy of a generic function, it can have had the name of something else.
          names -= variable
          bind(variable, initial, _)
    case Statement.Run(value) =>
      val first = expr(value)
      Core.Then(first, _)
    case Statement.TakeApart(pattern, value) =>
      val whole = expr(value)
      rest => once(whole)(binding(pattern, _, rest))

  private def bind(variable: Variable, value: Core, rest: Core): Core =
    val (before, last) = split(value)
    before(bindLast(variable, last, rest))

  private def bindLast(variable: Variable, value: Core, rest: Core): Core =
    if variable.mutable then Core.LetMutable(nameFor(variable), value, rest) else Core.Let(nameFor(variable), value, rest)

  private def nameTemporary(): String =
    temporaries += 1
    s".$temporaries" // can't clash with a name in jez

  private def dataOf(tpe: Type): Type.Data = actual(tpe) match
    case data: Type.Data => data
    case other           => throw IllegalArgumentException(s"$other is not data")

  private def both(left: Core, right: Core): Core = (left, right) match
    case (Core.BoolConst(true), other) => other
    case (other, Core.BoolConst(true)) => other
    case _                             => Core.If(left, right, Core.BoolConst(false))

  private def not(value: Core): Core = Core.If(value, Core.BoolConst(false), Core.BoolConst(true))

  private def whole(value: Long, tpe: Type): Core =
    if tpe.known == Type.Int then Core.Int32Const(value.toInt) else Core.IntConst(value)

  /** Evaluates `value` once and gives `body` a way to read it several times. */
  private def once(value: Core)(body: Core => Core): Core =
    val (before, last) = split(value)
    if isFixed(last) then before(body(last))
    else
      val name = nameTemporary()
      before(Core.Let(name, last, body(Core.Local(name))))

  /** Splits a value into what is evaluated before it, such as the check of an
    * index, and the value itself. `jez.core.Counting` can only see that it needs
    * no reference of its own to an element if the name is given to that directly.
    */
  private def split(value: Core): (Core => Core, Core) = value match
    case Core.Then(first, second) =>
      val (before, last) = split(second)
      (rest => Core.Then(first, before(rest)), last)
    // Only the names made here are never used twice.
    case Core.Let(name, inner, body) if name.startsWith(".") =>
      val (before, last) = split(body)
      (rest => Core.Let(name, inner, before(rest)), last)
    case _ => (identity, value)

  /** Lets `body` read a part of `value`, which can change while it has a name. */
  private def at(value: Core)(body: Core => Core): Core = value match
    case place: (Core.Local | Core.Field | Core.TextConst) => body(place)
    case _ =>
      val (before, last) = split(value)
      last match
        case place: (Core.Local | Core.Field | Core.TextConst) => before(body(place))
        case _                                                 => once(value)(body)

  /** Whether the value is a constant, or a part of something that has a name and can't change. */
  private def isFixed(value: Core): Boolean = value match
    case Core.Int32Const(_) | Core.IntConst(_) | Core.TextConst(_) => true
    case Core.Local(name)       => !mutableNames(name)
    case Core.Field(place, _, _) => isFixed(place)
    case _                      => false

  /** Evaluates the arguments in the order in which they are written, then what `otherwise` gives for the rest. */
  private def withArguments(params: List[Parameter], args: List[Argument])(otherwise: Parameter => Core)(
      build: List[Core] => Core
  ): Core =
    def evaluate(rest: List[Argument], values: Map[Parameter, Core]): Core = rest match
      case Argument(parameter, value) :: more => once(expr(value))(read => evaluate(more, values.updated(parameter, read)))
      case Nil                                => build(params.map(p => values.getOrElse(p, otherwise(p))))
    if args.map(_.parameter) == params then build(args.map(arg => expr(arg.value))) else evaluate(args, Map.empty)

  // Arrays and strings

  private def newArray(element: Type, capacity: Core, isFull: Boolean): Core =
    val core.Type.Array(found) = coreType(Type.array(element)): @unchecked
    Core.NewArray(found, capacity, isFull)

  /** Lets `fill` give an array its elements. Elements without references can be
    * written to a full array, which makes faster loops than adding them does.
    */
  private def building(element: Type, size: Core)(fill: ((Core, Core) => Core) => Core): Core =
    val isFull = !holdsReferences(actual(element))
    val name = nameTemporary()
    val array = newArray(element, size, isFull)
    if isFull then
      Core.Let(name, array, Core.Then(fill(Core.SetElement(Core.Local(name), _, _)), Core.Local(name)))
    else
      Core.LetMutable(name, array, Core.Then(fill((_, value) => Core.Append(name, value)), Core.Local(name)))

  /** Whether values of this type can hold references. This is also true for some that turn out not to. */
  private def holdsReferences(tpe: Type): Boolean = tpe match
    case basic: Type.Basic                                             => basic == Type.String
    case data @ Type.Data(definition, args) if definition.isRecord && !visiting(data) =>
      visiting += data
      val result = definition.cases.head.fieldTypes(args).exists(holdsReferences) || countValues(data) > DataTypes.mostInPlace
      visiting -= data
      result
    case _ => true

  /** The records that `holdsReferences` is looking into. */
  private val visiting = mutable.Set.empty[Type]

  private def countValues(tpe: Type): Int = tpe match
    case Type.Data(definition, args) if definition.isRecord => definition.cases.head.fieldTypes(args).map(countValues).sum
    case _                                                  => 1

  private def makeArray(element: Type, elements: List[Expr]): Core =
    // The elements come first, because evaluating them can use the array's own memory or stop the program.
    def evaluate(rest: List[Expr], values: List[Core]): Core = rest match
      case value :: others => once(expr(value))(read => evaluate(others, read :: values))
      case Nil =>
        building(element, Core.Int32Const(elements.length)) { set =>
          inOrder(values.reverse.zipWithIndex.map((value, index) => set(Core.Int32Const(index), value)))
        }
    evaluate(elements, Nil)

  private def fillArray(element: Type, size: Expr, index: Variable, value: Expr): Core =
    once(expr(size)) { wanted =>
      val positive = Core.If(Core.Binary(BinaryOp.SignedLess, wanted, Core.Int32Const(0)), Core.Int32Const(0), wanted)
      once(positive) { size =>
        building(element, size) { set =>
          names -= index
          counting(size)(position => Core.Let(nameFor(index), position, set(Core.Local(nameFor(index)), expr(value))))
        }
      }
    }

  /** Evaluates `body` for every number from 0 up to `size`, without `size`. */
  private def counting(size: Core)(body: Core => Core): Core =
    val name = nameTemporary()
    val position = Core.Local(name)
    val next = Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, position, Core.Int32Const(1)))
    Core.LetMutable(
      name,
      Core.Int32Const(0),
      Core.While(Core.Binary(BinaryOp.SignedLess, position, size), Core.Then(once(position)(body), next))
    )

  /** Lets `read` use an element, after a check that it exists. The target is evaluated before the index. */
  private def withElement(target: Expr, index: Expr, span: Span)(read: (Core, Core) => Core): Core =
    val found = expr(target)
    val position = expr(index)
    def checked(data: Core): Core =
      once(position) { index =>
        val isInside = Core.Binary(BinaryOp.UnsignedLess, index, Core.Length(data))
        val stop = Core.StopAtIndex(message("", span), index, Core.Length(data))
        Core.Then(Core.If(isInside, Core.UnitConst, stop), read(data, index))
      }
    // A variable only needs a second name if the index can give it another value.
    if changesNothing(position) then at(found)(checked) else once(found)(checked)

  /** Whether an expression is only a calculation, so that no variable changes. */
  private def changesNothing(value: Core): Boolean = value match
    case Core.Local(_) | Core.Int32Const(_) | Core.IntConst(_) => true
    case Core.Binary(_, left, right)                          => changesNothing(left) && changesNothing(right)
    case Core.Checked(_, left, right, _)                      => changesNothing(left) && changesNothing(right)
    case Core.Convert(value, _)                               => changesNothing(value)
    case Core.Field(place, _, _)                              => changesNothing(place)
    case Core.Load(place, _, _)                               => changesNothing(place)
    case Core.Length(place)                                   => changesNothing(place)
    case _                                                    => false

  private def readElement(element: Expr.Element): Core =
    withElement(element.target, element.index, element.span) { (data, index) =>
      if element.target.tpe.known != Type.String then Core.Element(data, index)
      else
        // If every character is one byte, its index is also its position.
        val isPlain = Core.Binary(BinaryOp.Equal, Core.Length(data), Core.ByteLength(data))
        Core.If(isPlain, Core.ByteAt(data, index), Core.Call(Runtime.characterAt, List(data, index)))
    }

  private def changeElement(change: Expr.ChangeElement): Core =
    val value = expr(change.value)
    val found = expr(change.array)
    val position = expr(change.index)
    def store(array: Core): Core =
      once(position) { index =>
        once(value) { value =>
          val isInside = Core.Binary(BinaryOp.UnsignedLess, index, Core.Length(array))
          val stop = Core.StopAtIndex(message("", change.span), index, Core.Length(array))
          Core.Then(Core.If(isInside, Core.UnitConst, stop), Core.SetElement(array, index, value))
        }
      }
    if changesNothing(position) && changesNothing(value) then at(found)(store) else once(found)(store)

  /** Adds a string to another one. If it is written with values inside, each
    * piece is added on its own, so that no string is made only to be copied.
    */
  private def join(left: Core, right: Expr): Core = right match
    case Expr.Format(pieces) if pieces.forall(isText) =>
      once(left) { start =>
        withValues(pieces) { read =>
          read.foldLeft(start) {
            case (text, (PrintPiece.Characters(more), _))                             => Core.Call(Runtime.join, List(text, Core.TextConst(more)))
            case (text, (PrintPiece.Value(value), found)) if value.tpe.known == Type.Char => Core.Call(Runtime.joinCharacter, List(text, found))
            case (text, (_, found))                                                   => Core.Call(Runtime.join, List(text, found))
          }
        }
      }
    case _ => Core.Call(Runtime.join, List(left, expr(right)))

  private def isText(piece: PrintPiece): Boolean = piece match
    case PrintPiece.Characters(_) => true
    case PrintPiece.Value(value)  => List(Type.Char, Type.String).contains(actual(value.tpe))

  private def format(pieces: List[PrintPiece]): Core = pieces match
    case List(PrintPiece.Value(value)) if actual(value.tpe) == Type.String => expr(value)
    case List(PrintPiece.Value(value)) if actual(value.tpe) == Type.Char   => join(Core.TextConst(""), Expr.Format(pieces))
    case _ =>
      withPieces(pieces) { writes =>
        Core.Then(Core.Call(Runtime.beginText, Nil), Core.Then(inOrder(writes), Core.Call(Runtime.endText, Nil)))
      }

  // Loops

  /** The first number of a range, the last one that can be in it, the step, and
    * whether there are any. A range ends before it gets past the last number.
    */
  private final case class RangeParts(start: Core, last: Core, step: Core, isFilled: Core, tpe: Type)

  private def rangeParts(range: Expr.MakeRange)(use: RangeParts => Core): Core =
    val tpe = range.start.tpe.known
    val (zero, one) = (whole(0, tpe), whole(1, tpe))
    once(expr(range.start)) { start =>
      once(expr(range.end)) { end =>
        once(range.step.fold(one)(expr)) { step =>
          val goesUp = compareWhole(BinaryOp.SignedGreater, step, zero)
          def choose(up: Core, down: Core): Core = goesUp match
            case Core.BoolConst(isUp) => if isUp then up else down
            case test                 => Core.If(test, up, down)
          val isFilled =
            if range.includesEnd then
              choose(Core.Binary(BinaryOp.SignedLessOrEqual, start, end), Core.Binary(BinaryOp.SignedGreaterOrEqual, start, end))
            else choose(Core.Binary(BinaryOp.SignedLess, start, end), Core.Binary(BinaryOp.SignedGreater, start, end))
          // If the range isn't empty, there is a number before the end, so this can't get too big.
          val last =
            if range.includesEnd then end
            else choose(Core.Binary(BinaryOp.WrappingSub, end, one), Core.Binary(BinaryOp.WrappingAdd, end, one))
          val complete = once(last)(last => use(RangeParts(start, last, step, isFilled, tpe)))
          step match
            case Core.Int32Const(value) if value != 0 => complete
            case Core.IntConst(value) if value != 0   => complete
            case _ => stopIf(Core.Binary(BinaryOp.Equal, step, zero), "the step of a range can't be 0", range.span)(complete)
        }
      }
    }

  /** Compares two whole numbers, right away if both are constants. */
  private def compareWhole(op: BinaryOp, left: Core, right: Core): Core = (op, left, right) match
    case (BinaryOp.SignedGreater, Core.Int32Const(a), Core.Int32Const(b)) => Core.BoolConst(a > b)
    case (BinaryOp.SignedGreater, Core.IntConst(a), Core.IntConst(b))     => Core.BoolConst(a > b)
    case _                                                                => Core.Binary(op, left, right)

  private def makeRange(range: Expr.MakeRange): Core =
    val layout = layoutOf(dataOf(Type.range))
    rangeParts(range) { parts =>
      val none = Core.Make(layout, 0, List(1, 0, 1).map(Core.Int32Const(_)))
      Core.If(parts.isFilled, Core.Make(layout, 0, List(parts.start, parts.last, parts.step)), none)
    }

  private def forEach(variable: Variable, values: Expr, body: Expr): Core =
    names -= variable
    def passing(value: Core): Core = Core.Let(nameFor(variable), value, expr(body))
    values match
      // The most common loop gets the simplest form.
      case Expr.MakeRange(start, end, false, None) =>
        val tpe = start.tpe.known
        val name = nameTemporary()
        val current = Core.Local(name)
        once(expr(start)) { start =>
          once(expr(end)) { end =>
            val next = Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, current, whole(1, tpe)))
            Core.LetMutable(name, start, Core.While(Core.Binary(BinaryOp.SignedLess, current, end), Core.Then(passing(current), next)))
          }
        }
      case range: Expr.MakeRange => rangeParts(range)(overRange(_, passing))
      case _ =>
        values.tpe.known match
          case Type.String                  => once(expr(values))(overText(_, passing))
          case Type.Data(DataType.Range, _) =>
            once(expr(values)) { range =>
              val List(start, last, step) = List.tabulate(3)(Core.Field(range, 0, _))
              val goesUp = Core.Binary(BinaryOp.SignedGreater, step, Core.Int32Const(0))
              val isFilled = Core.If(goesUp, Core.Binary(BinaryOp.SignedLessOrEqual, start, last), Core.Binary(BinaryOp.SignedGreaterOrEqual, start, last))
              overRange(RangeParts(start, last, step, isFilled, Type.Int), passing)
            }
          case _ =>
            once(expr(values))(array => once(Core.Length(array))(size => counting(size)(index => passing(Core.Element(array, index)))))

  /** Goes through a range that can end at the largest number, so it looks for the end before it adds the step. */
  private def overRange(range: RangeParts, body: Core => Core): Core =
    val RangeParts(start, last, step, isFilled, tpe) = range
    val name = nameTemporary()
    val current = Core.Local(name)
    val zero = whole(0, tpe)
    def isNear(from: Core, to: Core, distance: Core): Core =
      Core.Binary(BinaryOp.UnsignedLess, Core.Binary(BinaryOp.WrappingSub, to, from), distance)
    val negated = Core.Binary(BinaryOp.WrappingSub, zero, step)
    val isLast = compareWhole(BinaryOp.SignedGreater, step, zero) match
      case _ if step == whole(1, tpe) => Core.Binary(BinaryOp.Equal, current, last)
      case Core.BoolConst(true)       => isNear(current, last, step)
      case Core.BoolConst(false)      => isNear(last, current, negated)
      case goesUp                     => Core.If(goesUp, isNear(current, last, step), isNear(last, current, negated))
    val next = Core.Then(Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, current, step)), Core.BoolConst(true))
    val round = Core.Then(body(current), Core.If(isLast, Core.BoolConst(false), next))
    Core.If(isFilled, Core.LetMutable(name, start, Core.While(round, Core.UnitConst)), Core.UnitConst)

  private def overText(text: Core, body: Core => Core): Core =
    val name = nameTemporary()
    val position = Core.Local(name)
    def forward(bytes: Core): Core = Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, position, bytes))
    def below(value: Core, limit: Int): Core = Core.Binary(BinaryOp.SignedLess, value, Core.Int32Const(limit))
    once(Core.ByteLength(text)) { size =>
      val round = once(Core.ByteAt(text, position)) { byte =>
        // The first byte of a character tells how many it has.
        val length =
          Core.If(below(byte, 0x80), Core.Int32Const(1), Core.If(below(byte, 0xe0), Core.Int32Const(2), Core.If(below(byte, 0xf0), Core.Int32Const(3), Core.Int32Const(4))))
        once(Core.If(below(byte, 0x80), byte, Core.Call(Runtime.characterFrom, List(text, position)))) { character =>
          Core.Then(body(character), forward(length))
        }
      }
      Core.LetMutable(name, Core.Int32Const(0), Core.While(Core.Binary(BinaryOp.SignedLess, position, size), round))
    }

  // Classes

  /** The function that creates an object. */
  private def constructor(data: Type.Data): String =
    requestOnce(s"${data.show} (new)") {
      val definition = data.definition
      val constructor = definition.constructor.get
      typeParams = definition.typeParams.zip(data.args).toMap
      val params = definition.cases.head.parameters.map(_.variable)
      val before = constructor.before.map(statement)
      val values = storedFields(definition).map(field => expr(Expr.Read(constructor.values(field))))
      val self = nameFor(constructor.self.get)
      val after = constructor.after.map(statement)
      val fields = if values.isEmpty then List(Core.UnitConst) else values
      val made = Core.Let(self, Core.Make(layoutOf(data), 0, fields), after.foldRight(Core.Local(self): Core)(_(_)))
      core.Function(
        s"${data.show} (new)",
        params.map(p => core.Param(nameFor(p), coreType(p.tpe))),
        coreType(data),
        before.foldRight(made: Core)(_(_))
      )
    }

  // Function values and traits

  private def makeLambda(lambda: Expr.Lambda): Core =
    val tpe = actual(lambda.tpe).asInstanceOf[Type.Function]
    val layout = layoutOf(tpe)
    lambdas += 1
    // Two variables can have one name here, if they are the same value.
    val fields = captured(lambda).map(variable => core.Param(nameFor(variable), coreType(variable.tpe))).distinctBy(_.name)
    val outerTypes = typeParams
    val outerNames = captured(lambda).map(variable => variable -> nameFor(variable))
    val name = requestOnce(s"$current (lambda $lambdas)") {
      typeParams = outerTypes
      names ++= outerNames
      val params = lambda.params.map(p => core.Param(nameFor(p), coreType(p.tpe)))
      core.Function(current, fields ++ params, coreType(lambda.body.tpe), expr(lambda.body))
    }
    lambdasBehind(layout) = lambdasBehind.getOrElse(layout, Vector.empty) :+ name
    val index = dataTypes.addCase(layout, fields.map(_.tpe))
    Core.Make(layout, index, fields.map(field => Core.Local(field.name)))

  /** The function that calls a function value of this type. */
  private def caller(tpe: Type.Function): String =
    val layout = layoutOf(tpe)
    val function = Core.Local("function")
    val params = core.Param("function", core.Type.Data(layout)) :: numbered(tpe.params)
    requestOver(s"$layout (call)") {
      val calls = lambdasBehind.getOrElse(layout, Vector.empty).zipWithIndex.map { (lambda, index) =>
        val fields = dataTypes.fieldsOf(layout, index).indices.map(Core.Field(function, index, _)).toList
        Core.Call(lambda, fields ++ locals(params.tail))
      }
      core.Function(s"$layout (call)", params, coreType(tpe.result), choosing(function, calls, s"$layout (call)", params))
    }

  private def numbered(types: List[Type]): List[core.Param] =
    types.zipWithIndex.map((tpe, index) => core.Param(s"input$index", coreType(tpe)))

  private def locals(params: List[core.Param]): List[Core] = params.map(p => Core.Local(p.name))

  /** Evaluates the choice for the case that the data at `place` has. `name` and `params` are those of the function around it. */
  private def choosing(place: Core, choices: Seq[Core], name: String, params: List[core.Param]): Core =
    if choices.isEmpty then
      // Nothing creates such a value, so this is never reached. The call gives the result a type.
      Core.Then(Core.Stop("this value can't exist"), Core.Call(name, locals(params)))
    else
      choices.zipWithIndex.init.foldRight(choices.last) { case ((choice, index), others) =>
        Core.If(Core.Binary(BinaryOp.Equal, Core.CaseOf(place), Core.Int32Const(index)), choice, others)
      }

  private def behind(data: Type.Data): Vector[Type] = typesBehind.getOrElse(layoutOf(data), Vector.empty)

  /** Turns a value into a trait that its type extends. */
  private def asTrait(from: Type, to: Type.Data, value: Core): Core = from match
    case same if same == to => value
    case data: Type.Data if data.definition.isTrait =>
      val name = requestOver(s"${data.show} as ${to.show}") {
        val name = s"${data.show} as ${to.show}"
        val value = Core.Local("value")
        val params = List(core.Param("value", coreType(data)))
        val choices = behind(data).zipWithIndex.map((tpe, index) => asTrait(tpe, to, Core.Field(value, index, 0)))
        core.Function(name, params, coreType(to), choosing(value, choices, name, params))
      }
      Core.Call(name, List(value))
    case _ =>
      val layout = layoutOf(to)
      val types = behind(to)
      val index = types.indexOf(from) match
        case -1 =>
          typesBehind(layout) = types :+ from
          dataTypes.addCase(layout, List(coreType(from)))
        case found => found
      Core.Make(layout, index, List(value))

  /** Calls a function. For a trait's method, this finds the one that the type of the receiver has. */
  private def callFunction(function: Signature, typeArgs: List[Type], args: List[Core]): Core =
    function.place match
      case Place.Method(owner) if owner.isTrait && !function.isPrivate =>
        val receiver = dataOf(typeArgs.head)
        val own = typeArgs.takeRight(function.ownTypeParams.length)
        if receiver.definition.isTrait then
          val name = s"${nameOf(function, typeArgs)} (any)"
          requestOver(name) {
            val types = function.typeParams.zip(typeArgs).toMap
            val self = Core.Local("self")
            val params = core.Param("self", coreType(receiver)) :: numbered(function.parameters.map(_.variable.tpe.replace(types)))
            val choices = behind(receiver).zipWithIndex.map { (tpe, index) =>
              callFunction(function, tpe :: typeArgs.tail, Core.Field(self, index, 0) :: locals(params.tail))
            }
            core.Function(name, params, coreType(function.result.replace(types)), choosing(self, choices, name, params))
          }
          Core.Call(name, args)
        else
          Members.fieldFor(receiver, function.name) match
            case Some(field) => at(args.head)(readField(receiver.definition, field, _))
            case None =>
              val found = Members.method(receiver, function.name).get
              val ofOwner = if found.owner.definition.isTrait then receiver :: found.owner.args else found.owner.args
              Core.Call(request(found.signature, ofOwner ++ own), args)
      case _ => Core.Call(request(function, typeArgs), args)

  private def readField(definition: DataType, name: String, place: Core): Core =
    if definition.isRecord then Core.Field(place, 0, definition.cases.head.parameters.indexWhere(_.name == name))
    else
      val fields = storedFields(definition)
      val index = fields.indexWhere(_.name == name)
      if fields(index).mutable then Core.Load(place, 0, index) else Core.Field(place, 0, index)

  /** The function that tells whether a type is behind a trait. */
  private def typeTest(data: Type.Data, tpe: Type.Data): String =
    val name = s"${data.show} is ${tpe.show}"
    requestOver(name) {
      val params = List(core.Param("value", coreType(data)))
      val choices = behind(data).map(found => Core.BoolConst(isA(found, tpe)))
      core.Function(name, params, core.Type.Bool, choosing(Core.Local("value"), choices, name, params))
    }

  /** The function that takes a value out of a trait, once `typeTest` has found that it has the type. */
  private def typeCast(data: Type.Data, tpe: Type.Data): String =
    val name = s"${data.show} to ${tpe.show}"
    requestOver(name) {
      val value = Core.Local("value")
      val params = List(core.Param("value", coreType(data)))
      val never = choosing(value, Nil, name, params)
      val choices = behind(data).zipWithIndex.map { (found, index) =>
        val inside = Core.Field(value, index, 0)
        if !isA(found, tpe) then never else if tpe.definition.isTrait then asTrait(found, tpe, inside) else inside
      }
      core.Function(name, params, coreType(tpe), choosing(value, choices, name, params))
    }

  private def isA(tpe: Type, general: Type.Data): Boolean = Members.as(tpe, general.definition).contains(general)

  // Matching

  /** Tries the cases from first to last. The last one always fits, because the cases cover every value. */
  private def matching(value: Core, cases: List[Branch]): Core =
    val Branch(pattern, guard, body) = cases.head
    val result = binding(pattern, value, expr(body))
    if cases.tail.isEmpty then result
    else
      val passes = guard.fold(Core.BoolConst(true))(guard => binding(pattern, value, expr(guard)))
      both(fits(pattern, value), passes) match
        case Core.BoolConst(true) => result
        case test                 => Core.If(test, result, matching(value, cases.tail))

  /** Whether the data at `place` fits the pattern. */
  private def fits(pattern: Pattern, place: Core): Core = pattern match
    case Pattern.Anything       => Core.BoolConst(true)
    case Pattern.Bind(_, inner) => fits(inner, place)
    case Pattern.Is(value)      => equal(actual(value.tpe), place, expr(value))
    case Pattern.HasType(outer, tpe, inner) =>
      val (data, found) = (dataOf(outer), dataOf(tpe))
      val name = typeTest(data, found)
      if !hasTests(inner) then Core.Call(name, List(place))
      else both(Core.Call(name, List(place)), once(Core.Call(typeCast(data, found), List(place)))(fits(inner, _)))
    case Pattern.OneOf(options) =>
      options.map(fits(_, place)).reduceRight((option, others) => Core.If(option, Core.BoolConst(true), others))
    case Pattern.Fits(dataCase, fields) =>
      val hasCase =
        if dataCase.definition.cases.length == 1 then Core.BoolConst(true)
        else Core.Binary(BinaryOp.Equal, Core.CaseOf(place), Core.Int32Const(dataCase.index))
      fields.zipWithIndex.foldLeft(hasCase) { case (test, (field, index)) =>
        both(test, fits(field, Core.Field(place, dataCase.index, index)))
      }

  /** Gives the pattern's names to the parts of the data at `place`, for use in
    * `body`. All fields of a value are bound next to each other, before the
    * parts inside them, because then `jez.core.Counting` can take the value apart.
    */
  private def binding(pattern: Pattern, place: Core, body: => Core): Core = pattern match
    case Pattern.Bind(variable, inner) =>
      if variable.mutable then
        // The parts must not change together with the variable.
        once(place)(value => bind(variable, value, binding(inner, value, body)))
      else bind(variable, place, binding(inner, Core.Local(nameFor(variable)), body))
    case Pattern.Fits(dataCase, fields) =>
      val parts = fields.zipWithIndex.filter((field, _) => hasNames(field)).map { (field, index) =>
        val (name, rest) = field match
          case Pattern.Bind(variable, inner) if !variable.mutable => (nameFor(variable), inner)
          case _                                                  => (nameTemporary(), field)
        (name, Core.Field(place, dataCase.index, index), rest)
      }
      val inside = parts.foldRight(() => body) { case ((name, _, rest), next) => () => binding(rest, Core.Local(name), next()) }
      parts.foldRight(inside()) { case ((name, value, _), next) => Core.Let(name, value, next) }
    case Pattern.HasType(outer, tpe, inner) =>
      if hasNames(inner) then once(Core.Call(typeCast(dataOf(outer), dataOf(tpe)), List(place)))(binding(inner, _, body)) else body
    case Pattern.Anything | Pattern.Is(_) | Pattern.OneOf(_) => body

  private def hasNames(pattern: Pattern): Boolean = pattern match
    case Pattern.Bind(_, _)                                  => true
    case Pattern.Fits(_, fields)                             => fields.exists(hasNames)
    case Pattern.HasType(_, _, inner)                        => hasNames(inner)
    case Pattern.Anything | Pattern.Is(_) | Pattern.OneOf(_) => false

  /** Whether some values don't fit the pattern. */
  private def hasTests(pattern: Pattern): Boolean = pattern match
    case Pattern.Anything       => false
    case Pattern.Bind(_, inner) => hasTests(inner)
    case _                      => true

  // Comparing and printing data

  /** Compares records and enums by content, and classes by whether they are
    * the same object, unless their type defines its own `==`. For traits, the
    * types behind them decide.
    */
  private def equal(tpe: Type, left: Core, right: Core): Core = tpe match
    case Type.Data(definition, args) if definition.methods.contains("==") =>
      Core.Call(request(definition.methods("=="), args), List(left, right))
    case Type.Data(DataType.Array, List(element)) => Core.Call(arrayEquality(element), List(left, right))
    case Type.Data(DataType.Range, _)             => throw Unsupported("comparing ranges can't be compiled yet")
    case Type.Data(definition, _) if definition.isClass => once(left)(first => once(right)(Core.Same(first, _)))
    case data: Type.Data if data.definition.isTrait     => Core.Call(equalityBehind(data), List(left, right))
    case data: Type.Data             => Core.Call(equality(data), List(left, right))
    case Type.String                 => Core.Call(Runtime.equal, List(left, right))
    case _: Type.Function            => throw Unsupported(s"'$current' compares functions, which is not possible")
    case Type.Float | Type.Double    => Core.Binary(BinaryOp.DecimalEqual, left, right)
    case Type.Unit                   => Core.Then(left, Core.Then(right, Core.BoolConst(true)))
    case _                           => Core.Binary(BinaryOp.Equal, left, right)

  private def arrayEquality(element: Type): String =
    val tpe = Type.array(element)
    val name = s"${tpe.show} (==)"
    requestOnce(name) {
      val (left, right) = (Core.Local("left"), Core.Local("right"))
      val index = Core.Local("index")
      def here(array: Core)(use: Core => Core): Core = once(Core.Element(array, index))(use)
      val isInside = Core.Binary(BinaryOp.SignedLess, index, Core.Length(left))
      val sameHere = here(left)(first => here(right)(second => equal(element, first, second)))
      val next = Core.Assign("index", Core.Binary(BinaryOp.WrappingAdd, index, Core.Int32Const(1)))
      // The loop ends at the first difference.
      val search = Core.Then(Core.While(both(isInside, sameHere), next), not(isInside))
      val body = both(
        Core.Binary(BinaryOp.Equal, Core.Length(left), Core.Length(right)),
        Core.LetMutable("index", Core.Int32Const(0), search)
      )
      core.Function(name, List(core.Param("left", coreType(tpe)), core.Param("right", coreType(tpe))), core.Type.Bool, body)
    }

  private def arrayWriter(element: Type): String =
    val tpe = Type.array(element)
    val name = s"${tpe.show} (write)"
    requestOnce(name) {
      val array = Core.Local("value")
      val elements = counting(Core.Length(array)) { index =>
        val separator = Core.If(Core.Binary(BinaryOp.Equal, index, Core.Int32Const(0)), Core.UnitConst, Core.WriteText(", "))
        Core.Then(separator, once(Core.Element(array, index))(write(element, _)))
      }
      val body = inOrder(List(Core.WriteText("Array("), elements, Core.WriteText(")")))
      core.Function(name, List(core.Param("value", coreType(tpe))), core.Type.Unit, body)
    }

  private def equality(data: Type.Data): String =
    val name = s"${data.show} (==)"
    requestOnce(name) {
      val tpe = coreType(data)
      val (left, right) = (Core.Local("left"), Core.Local("right"))
      val fieldTests = data.definition.cases.map { dataCase =>
        dataCase.fieldTypes(data.args).zipWithIndex.map { (tpe, index) =>
          equal(tpe, Core.Field(left, dataCase.index, index), Core.Field(right, dataCase.index, index))
        }.reduceRightOption(both).getOrElse(Core.BoolConst(true))
      }
      val sameFields = perCase(data, left)(dataCase => fieldTests(dataCase.index))
      val body =
        if data.definition.cases.length == 1 then sameFields
        else both(Core.Binary(BinaryOp.Equal, Core.CaseOf(left), Core.CaseOf(right)), sameFields)
      core.Function(name, List(core.Param("left", tpe), core.Param("right", tpe)), core.Type.Bool, body)
    }

  private def equalityBehind(data: Type.Data): String =
    val name = s"${data.show} (==)"
    requestOver(name) {
      val (left, right) = (Core.Local("left"), Core.Local("right"))
      val params = List(core.Param("left", coreType(data)), core.Param("right", coreType(data)))
      val choices = behind(data).zipWithIndex.map((tpe, index) => equal(tpe, Core.Field(left, index, 0), Core.Field(right, index, 0)))
      val sameType = Core.Binary(BinaryOp.Equal, Core.CaseOf(left), Core.CaseOf(right))
      core.Function(name, params, core.Type.Bool, both(sameType, choosing(left, choices, name, params)))
    }

  private def perCase(data: Type.Data, place: Core)(body: DataCase => Core): Core =
    data.definition.cases.map(one => one -> body(one)).reduceRight { case ((one, result), (last, others)) =>
      val test = Core.Binary(BinaryOp.Equal, Core.CaseOf(place), Core.Int32Const(one.index))
      last -> Core.If(test, result, others)
    }._2

  private def write(tpe: Type, value: Core): Core = tpe match
    case Type.String => Core.Call(Runtime.writeString, List(value))
    case Type.Char   => Core.Call(Runtime.writeCharacter, List(value))
    case Type.Data(DataType.Array, List(element)) => Core.Call(arrayWriter(element), List(value))
    case Type.Data(DataType.Range, _)             => throw Unsupported("printing a range can't be compiled yet")
    case Type.Data(definition, _) if definition.isClass =>
      Core.Then(Core.WriteText(s"${definition.name}@"), at(value)(Core.WriteIdentity(_)))
    case data: Type.Data if data.definition.isTrait     => Core.Call(writerBehind(data), List(value))
    case data: Type.Data => Core.Call(writer(data), List(value))
    case _: Type.Function => throw Unsupported(s"'$current' prints a function, which is not possible")
    case Type.Unit       => Core.Then(value, Core.WriteText("()"))
    case _               => Core.Write(value)

  private def writer(data: Type.Data): String =
    val name = s"${data.show} (write)"
    requestOnce(name) {
      val value = Core.Local("value")
      val body = perCase(data, value) { dataCase =>
        val fields = dataCase.fieldTypes(data.args).zipWithIndex.map((tpe, index) => write(tpe, Core.Field(value, dataCase.index, index)))
        val separated = fields.flatMap(field => List(Core.WriteText(", "), field)).drop(1)
        val parts = if dataCase.params.isEmpty then Nil else (Core.WriteText("(") :: separated) :+ Core.WriteText(")")
        inOrder(Core.WriteText(dataCase.name) :: parts)
      }
      core.Function(name, List(core.Param("value", coreType(data))), core.Type.Unit, body)
    }

  private def writerBehind(data: Type.Data): String =
    val name = s"${data.show} (write)"
    requestOver(name) {
      val value = Core.Local("value")
      val params = List(core.Param("value", coreType(data)))
      val choices = behind(data).zipWithIndex.map((tpe, index) => write(tpe, Core.Field(value, index, 0)))
      core.Function(name, params, core.Type.Unit, choosing(value, choices, name, params))
    }

  private def inOrder(parts: List[Core]): Core = parts.foldRight(Core.UnitConst: Core)(Core.Then(_, _))

  private def print(pieces: List[PrintPiece], endsLine: Boolean): Core =
    withPieces(pieces)(writes => inOrder(if endsLine then writes :+ Core.WriteText("\n") else writes))

  /** Evaluates all the values before `use` can write anything. */
  private def withPieces(pieces: List[PrintPiece])(use: List[Core] => Core): Core =
    withValues(pieces) { read =>
      use(read.map {
        case (PrintPiece.Characters(text), _)  => Core.WriteText(text)
        case (PrintPiece.Value(value), found) => write(actual(value.tpe), found)
      })
    }

  /** Evaluates all the values, and gives `use` each piece with a way to read its value. */
  private def withValues(pieces: List[PrintPiece])(use: List[(PrintPiece, Core)] => Core): Core =
    def evaluate(rest: List[PrintPiece], read: Vector[(PrintPiece, Core)]): Core = rest match
      case (piece @ PrintPiece.Characters(_)) :: more => evaluate(more, read :+ (piece, Core.UnitConst))
      case (piece @ PrintPiece.Value(value)) :: more  => once(expr(value))(found => evaluate(more, read :+ (piece, found)))
      case Nil                                       => use(read.toList)
    evaluate(pieces, Vector.empty)

  // Numbers

  private def message(what: String, span: Span): String =
    val (line, column) = lines.position(span.start)
    s"$file:$line:$column: $what"

  private def stopIf(condition: Core, what: String, span: Span)(result: Core): Core =
    Core.Then(Core.If(condition, Core.Stop(message(what, span)), Core.UnitConst), result)

  private def tooBig(tpe: Type): String = s"the result doesn't fit in ${tpe.show}"

  private def wholeArithmetic(op: ArithmeticOp, tpe: Type, left: Core, right: Core, span: Span): Core =
    def checked(checkedOp: CheckedOp): Core = mode match
      case BuildMode.Release     => Core.Binary(plainOp(op), left, right)
      case BuildMode.Development => Core.Checked(checkedOp, left, right, message(tooBig(tpe), span))
    def dividing(result: (Core, Core) => Core): Core =
      once(left)(l => once(right)(r => stopIf(Core.Binary(BinaryOp.Equal, r, whole(0, tpe)), "division by zero", span)(result(l, r))))

    op match
      case ArithmeticOp.Add       => checked(CheckedOp.Add)
      case ArithmeticOp.Subtract  => checked(CheckedOp.Sub)
      case ArithmeticOp.Multiply  => checked(CheckedOp.Mul)
      case ArithmeticOp.Remainder => dividing(Core.Binary(BinaryOp.Rem, _, _))
      case ArithmeticOp.Divide =>
        dividing { (l, r) =>
          val quotient = Core.Binary(BinaryOp.WrappingDiv, l, r)
          mode match
            case BuildMode.Release => quotient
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
      case _ => Core.Binary(plainOp(op), left, right)

  /** Widening always works. In a development build, a number that doesn't fit
    * in the new whole type stops the program.
    */
  private def conversion(convert: Expr.Convert): Core =
    val from = convert.value.tpe.known
    val to = convert.tpe
    val value = expr(convert.value)
    val converted = Core.Convert(value, coreType(to))
    val alwaysFits = from == to || !to.isWhole || from == Type.Int
    if mode == BuildMode.Release || alwaysFits then converted
    else
      once(value) { v =>
        val fails =
          if from == Type.Long then
            Core.Binary(BinaryOp.NotEqual, Core.Convert(Core.Convert(v, core.Type.Int32), core.Type.Int64), v)
          else
            // The fraction is dropped, so -2147483648.5 still fits in Int. For Long,
            // no Double lies between the smallest Long and the one below it.
            val wide = Core.Convert(v, core.Type.Float64)
            val aboveLowest =
              if to == Type.Int then Core.Binary(BinaryOp.DecimalGreater, wide, Core.Float64Const(Int.MinValue.toDouble - 1))
              else Core.Binary(BinaryOp.DecimalGreaterOrEqual, wide, Core.Float64Const(Long.MinValue.toDouble))
            val limit = if to == Type.Int then Int.MaxValue.toDouble + 1 else Long.MaxValue.toDouble // rounds up to 2^63
            val fits = Core.If(aboveLowest, Core.Binary(BinaryOp.DecimalLess, wide, Core.Float64Const(limit)), Core.BoolConst(false))
            Core.If(fits, Core.BoolConst(false), Core.BoolConst(true)) // also stops for NaN
        stopIf(fails, tooBig(to), convert.span)(Core.Convert(v, coreType(to)))
      }

  private def plainOp(op: ArithmeticOp): BinaryOp = op match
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

  private def decimalOp(op: ArithmeticOp): BinaryOp = op match
    case ArithmeticOp.Add       => BinaryOp.DecimalAdd
    case ArithmeticOp.Subtract  => BinaryOp.DecimalSub
    case ArithmeticOp.Multiply  => BinaryOp.DecimalMul
    case ArithmeticOp.Divide    => BinaryOp.DecimalDiv
    case ArithmeticOp.Remainder => BinaryOp.DecimalRem
    case _                      => throw IllegalArgumentException(s"$op needs whole numbers")

  private def wholeOp(op: CompareOp): BinaryOp = op match
    case CompareOp.Equal          => BinaryOp.Equal
    case CompareOp.NotEqual       => BinaryOp.NotEqual
    case CompareOp.Less           => BinaryOp.SignedLess
    case CompareOp.LessOrEqual    => BinaryOp.SignedLessOrEqual
    case CompareOp.Greater        => BinaryOp.SignedGreater
    case CompareOp.GreaterOrEqual => BinaryOp.SignedGreaterOrEqual

  private def decimalOp(op: CompareOp): BinaryOp = op match
    case CompareOp.Equal          => BinaryOp.DecimalEqual
    case CompareOp.NotEqual       => BinaryOp.DecimalNotEqual
    case CompareOp.Less           => BinaryOp.DecimalLess
    case CompareOp.LessOrEqual    => BinaryOp.DecimalLessOrEqual
    case CompareOp.Greater        => BinaryOp.DecimalGreater
    case CompareOp.GreaterOrEqual => BinaryOp.DecimalGreaterOrEqual
