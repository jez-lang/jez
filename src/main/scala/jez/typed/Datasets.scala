package jez.typed

import java.util.IdentityHashMap

import jez.syntax
import jez.syntax.Span

/** What only the operations of a `Dataset` add to a `Scope`. */
private enum RowScope:
  /** In `agg`, where functions such as `max` go through the rows of a group. */
  case InAgg(aggregates: Aggregates)

  /** In `map`, where they can go through a window. */
  case InMap(windows: Windows)

/** The functions that an `agg` or a window needs. `states` hold what they know about the rows so far. */
private final class Aggregates(val element: Type, val names: Datasets.Names, val scope: Scope):
  var states: List[Aggregates.State] = Nil

private object Aggregates:
  /** `first` makes a state from a row, and `next` a new one from `variable` and another row. */
  final case class State(variable: Variable, first: Datasets.OnRow, next: Datasets.OnRow)

/** The windows in one `map`. */
private final class Windows(val element: Type, val names: Datasets.Names, val scope: Scope):
  val columns: Variable = Variable("columns", Type.Data(DataType.Columns, List(element)), mutable = false)
  val size: Variable = Variable("size", Type.Int, mutable = false)

  /** The order of each different window. */
  var orders: List[(syntax.Expr, Variable, Expr)] = Nil

  /** A variable that stands for the result in the current row, and the results of all rows. */
  var results: List[(Variable, Expr)] = Nil

private object Datasets:

  /** What columns are called, each with the fields that lead to it from a row. */
  type Names = List[(String, List[Int])]

  /** Code that uses a row. */
  final case class OnRow(row: Variable, body: Expr)

  val operations: Set[String] = Set("filter", "where", "map", "groupBy", "sorted", "join", "leftJoin", "collect", "take", "toMap")
  val aggregates: Set[String] = Set("count", "sum", "min", "max", "avg", "countDistinct", "first", "last")
  val windowOnly: Set[String] = Set("rowNumber", "rank", "lag", "lead")

  /** What else a program can use on a `Dataset`. */
  val visible: Set[String] = operations ++ Set(
    "size", "isEmpty", "nonEmpty", "head", "headOption", "foreach", "toVector", "toList", "toArray", "toSet", "toDataset"
  )

  /** The parts of `Window.partitionBy(...).orderBy(...)`, or nothing if this is something else. */
  def window(expr: syntax.Expr): Option[(List[syntax.Argument], List[syntax.Argument])] = expr match
    case syntax.Expr.Call(syntax.Expr.Select(syntax.Expr.Name("Window"), "partitionBy"), parts) => Some((parts, Nil))
    case syntax.Expr.Call(syntax.Expr.Select(syntax.Expr.Name("Window"), "orderBy"), order)     => Some((Nil, order))
    case syntax.Expr.Call(syntax.Expr.Select(before, "orderBy"), order) => window(before).collect { case (parts, Nil) => (parts, order) }
    case _ => None

  def bare(value: syntax.Expr): syntax.Argument = syntax.Argument(None, value, spread = false)(using value.span)

/** Types the operations of a `Dataset`. In their arguments, the names of columns
  * stand for the values in a row. The library gets functions that take all
  * columns and the index of a row, so only the columns that are used are read.
  */
private final class Datasets(bodies: Bodies, typer: Typer, errors: Errors, inference: Inference):
  import Datasets.*

  /** The names that `agg` and `map` gave to the columns of a dataset, and the
    * dataset of pairs behind the result of `agg`, whose first part are the keys.
    */
  private final class Known(val names: Option[Names], val keyed: Option[Expr])
  private val known = IdentityHashMap[AnyRef, Known]()

  /** The names of the rows and the keys of the result of `groupBy`. */
  private val groups = IdentityHashMap[AnyRef, (Names, Names)]()

  private def origin(value: Expr): AnyRef = value match
    case Expr.Read(variable) => variable
    case _                   => value

  /** Lets a variable stand for a value that more is known about. Returns what to define before it, and the value. */
  def define(variable: Variable, value: Expr): (List[Statement], Expr) =
    Option(groups.get(origin(value))).foreach(groups.put(variable, _))
    Option(known.get(origin(value))) match
      case Some(found) if !variable.mutable =>
        found.keyed match
          case Some(_: Expr.Read) =>
            known.put(variable, found)
            (Nil, value)
          case Some(keyed) =>
            val hidden = Variable("keyed", keyed.tpe, mutable = false)
            known.put(variable, Known(found.names, Some(Expr.Read(hidden))))
            (List(Statement.Define(hidden, keyed)), withoutKey(Expr.Read(hidden)))
          case None =>
            known.put(variable, found)
            (Nil, value)
      case _ => (Nil, value)

  // Names

  private def namesOf(data: Expr, element: Type): Names =
    Option(known.get(origin(data))).flatMap(_.names).getOrElse(columnNames(element))

  /** The fields of a record. The pairs that `join` makes have the fields of both records. */
  private def columnNames(element: Type): Names = element.known match
    case Type.Data(definition, args) if definition.isTuple =>
      args.zipWithIndex.flatMap((part, index) => if isRecord(part) then under(index, columnNames(part)) else Nil)
    case Type.Data(definition, _) if isRecord(element) => definition.cases.head.parameters.zipWithIndex.map((field, index) => field.name -> List(index))
    case _                                             => Nil

  private def isRecord(tpe: Type): Boolean = tpe.known match
    case Type.Data(definition, _) => definition.isRecord && !definition.isLibrary
    case _                        => false

  private def under(index: Int, names: Names): Names = names.map((name, path) => name -> (index :: path))

  private def at(value: Expr, path: List[Int]): Expr = path.foldLeft(value) { (value, index) =>
    val Type.Data(definition, args) = value.tpe.known: @unchecked
    val record = definition.cases.head
    Expr.Field(value, record, index, record.fieldTypes(args)(index))
  }

  private def entries(row: Expr, names: Names): Map[String, Entry] =
    names.groupBy(_._1).map {
      case (name, List((_, path))) => name -> Entry.Column(at(row, path))
      case (name, _)               => name -> Entry.Unusable(s"several columns are called '$name'. Write a function, such as '_[0].$name' for the first one")
    }

  /** Code in an argument can use changeable variables from outside, but not change them, just as in a function value. */
  private def inside(scope: Scope): Scope =
    val changeable = scope.names.values.collect { case Entry.Defined(variable) if variable.mutable => variable }.toSet
    scope.copy(outside = scope.outside ++ changeable, ending = None, rows = None)

  // Code on rows

  private def isFunction(expr: syntax.Expr, names: Names, scope: Scope): Boolean = expr match
    case _: (syntax.Expr.Lambda | syntax.Expr.ShortLambda | syntax.Expr.MatchLambda) => true
    case syntax.Expr.Block(List(only: syntax.Expr))                                => isFunction(only, names, scope)
    case syntax.Expr.Name(name) if !names.exists(_._1 == name) =>
      scope.names.get(name) match
        case Some(Entry.Defined(variable)) => variable.tpe.known.isInstanceOf[Type.Function]
        case Some(_: Entry.Function)       => true
        case Some(_)                       => false
        case None                          => bodies.isFunctionName(name, expr.span)
    case _ => false

  /** Types an argument that is evaluated for each row. It is an expression with columns, or a function of a row. */
  private def onRow(expr: syntax.Expr, element: Type, names: Names, needed: Option[Type], scope: Scope): OnRow =
    if isFunction(expr, names, scope) then
      val result = needed.getOrElse(inference.open(TypeParam("the result", syntax.Variance.Exact), expr.span))
      val function = bodies.infer(expr, Some(Type.Function(List(element), result)), scope.copy(rows = None))
      function match
        case Expr.Lambda(List(row), body) => OnRow(row, needed.fold(body)(bodies.conform(body, _, expr)))
        case Expr.Invalid                 => OnRow(Variable("row", element, mutable = false), Expr.Invalid)
        case _ =>
          val row = Variable("row", element, mutable = false)
          function.tpe.known match
            case Type.Function(List(input), output) if inference.same(input, element) =>
              OnRow(row, needed.fold(Expr.CallValue(function, List(Expr.Read(row)), output))(bodies.conform(Expr.CallValue(function, List(Expr.Read(row)), output), _, expr)))
            case other => OnRow(row, bodies.invalid(s"expected a function of ${element.show}, found ${other.show}", expr.span))
    else
      val row = Variable("row", element, mutable = false)
      val outer = inside(scope)
      val inner = outer.copy(names = outer.names ++ entries(Expr.Read(row), names), rows = scope.rows)
      OnRow(row, needed.fold(bodies.infer(expr, None, inner))(bodies.check(expr, _, inner)))

  private def columnsOf(element: Type): Type = Type.Data(DataType.Columns, List(element))

  private def onColumns(code: OnRow, columns: Variable, index: Variable): Expr = Expr.WithRow(code.row, columns, index, code.body)

  /** The function for the library that evaluates code on a row. */
  private def function(code: OnRow, before: List[Variable] = Nil): Expr =
    val columns = Variable("columns", columnsOf(code.row.tpe), mutable = false)
    val index = Variable("index", Type.Int, mutable = false)
    Expr.Lambda(before ++ List(columns, index), onColumns(code, columns, index))

  /** Makes one value of several pieces of code on the same kind of row. */
  private def together(codes: List[OnRow], element: Type): OnRow = codes match
    case List(only) => only
    case Nil        => OnRow(Variable("row", element, mutable = false), Expr.Bool(true))
    case _ =>
      val row = Variable("row", element, mutable = false)
      val values = codes.map(code => Bodies.renamed(code.body, code.row, row))
      OnRow(row, tuple(values))

  private def tuple(values: List[Expr]): Expr = values match
    case List(only) => only
    case _ =>
      val record = DataType.tuple(values.length).cases.head
      Expr.Create(record, values.map(_.tpe), record.parameters.zip(values).map(Argument(_, _)))

  private def part(value: Expr, index: Int, count: Int): Expr = if count == 1 then value else at(value, List(index))

  private def call(function: Signature, receiver: Option[Expr], typeArgs: List[Type], args: List[Expr], span: Span): Expr =
    val all = receiver.fold(Nil)(r => Members.ownerArguments(r.tpe, function)) ++ typeArgs
    Expr.Call(function, all, receiver, function.parameters.zip(args).map(Argument(_, _)), isExact = false)(span)

  private def method(data: Expr, name: String, typeArgs: List[Type], args: List[Expr], span: Span): Expr =
    call(data.tpe.known.asInstanceOf[Type.Data].definition.methods(name), Some(data), typeArgs, args, span)

  private def helper(name: String, typeArgs: List[Type], args: List[Expr], span: Span): Expr =
    call(Library.standard.function(name), None, typeArgs, args, span)

  private def elementOf(data: Expr): Type = data.tpe.known.asInstanceOf[Type.Data].args.head

  // Operations

  def operation(data: Expr, name: String, written: List[syntax.Argument], span: Span, hint: Option[Type], scope: Scope): Expr =
    val named = Set("reverse")
    for arg <- written do
      if arg.spread then errors.report("only a parameter with '*' takes an argument with '*'", arg.span)
      if arg.name.exists(name => !named(name)) then errors.report(s"'$name' has no parameter '${arg.name.get}'", arg.span)
    val args = written.filter(_.name.isEmpty).map(_.value)
    def one(use: syntax.Expr => Expr): Expr = args match
      case List(arg) if written.length == 1 => use(arg)
      case _                                => wrongCount(name, "1 argument", written, span)
    if name != "sorted" && written.exists(_.name.isDefined) then Expr.Invalid
    else if data.tpe.known.asInstanceOf[Type.Data].definition eq DataType.Grouped then
      name match
        case "agg" => aggregate(data, args, span, scope)
        case _     => none(name, args, span)(method(data, "toMap", Nil, Nil, span))
    else
      name match
        case "filter" | "where" => one(arg => overRows(data)((rows, names, prefix) => filter(rows, arg, names, prefix, span, scope)))
        case "sorted"           => overRows(data)((rows, names, prefix) => sorted(rows, written, names, prefix, span, scope))
        case "take" => one { arg =>
            val count = bodies.check(arg, Type.Int, scope)
            overRows(data)((rows, _, _) => if count == Expr.Invalid then count else method(rows, "take", Nil, List(count), span))
          }
        case "collect" => none(name, args, span)(overRows(data)((rows, _, _) => method(rows, "collect", Nil, Nil, span)))
        case "toMap"   => none(name, args, span)(toMap(data, span))
        case "map"     => one(map(data, _, hint, span, scope))
        case "groupBy" => groupBy(data, args, span, scope)
        case "join" | "leftJoin" =>
          args match
            case List(other, condition) => join(data, other, condition, isLeft = name == "leftJoin", span, scope)
            case _                      => wrongCount(name, "a dataset and a condition", written, span)

  private def none(name: String, args: List[syntax.Expr], span: Span)(result: => Expr): Expr =
    if args.isEmpty then result else wrongCount(name, "no arguments", args.map(bare), span)

  private def wrongCount(name: String, needed: String, args: List[syntax.Argument], span: Span): Expr =
    errors.report(s"'$name' takes $needed, not ${args.length}", span)
    Expr.Invalid

  /** Runs an operation that keeps the rows as they are. The result of `agg`
    * keeps its keys, so `use` gets the pairs of keys and rows. It also gets the
    * names of the columns, and the fields that lead to the row itself.
    */
  private def overRows(data: Expr)(use: (Expr, Names, List[Int]) => Expr): Expr =
    val names = namesOf(data, elementOf(data))
    Option(known.get(origin(data))) match
      case Some(found) if found.keyed.isDefined =>
        val result = use(found.keyed.get, under(1, names), List(1))
        if result == Expr.Invalid then result else withNames(withoutKey(result), Some(names), Some(result))
      case found =>
        val result = use(data, names, Nil)
        if found.isDefined && result != Expr.Invalid then withNames(result, Some(names), None) else result

  private def withNames(value: Expr, names: Option[Names], keyed: Option[Expr]): Expr =
    known.put(value, Known(names, keyed))
    value

  private def withoutKey(keyed: Expr): Expr =
    val Type.Data(_, args) = elementOf(keyed).known: @unchecked
    helper("_withoutKey", args, List(keyed), Span(0, 0))

  /** Like `onRow`, where a function gets only the part of the row at `prefix`. */
  private def onPart(expr: syntax.Expr, element: Type, names: Names, prefix: List[Int], needed: Option[Type], scope: Scope): OnRow =
    val whole = Variable("row", element, mutable = false)
    if prefix.isEmpty || !isFunction(expr, names, scope) then onRow(expr, element, names, needed, scope)
    else
      val part = at(Expr.Read(whole), prefix)
      val code = onRow(expr, part.tpe, names, needed, scope)
      OnRow(whole, if code.body == Expr.Invalid then Expr.Invalid else Expr.Block(List(Statement.Define(code.row, part)), code.body))

  private def filter(data: Expr, condition: syntax.Expr, names: Names, prefix: List[Int], span: Span, scope: Scope): Expr =
    val code = onPart(condition, elementOf(data), names, prefix, Some(Type.Boolean), scope)
    if code.body == Expr.Invalid then Expr.Invalid else method(data, "_filter", Nil, List(function(code)), span)

  private def toMap(data: Expr, span: Span): Expr =
    val pairs = Option(known.get(origin(data))).flatMap(_.keyed).getOrElse(data)
    pairs.tpe.known match
      case Type.Data(_, List(element)) =>
        element.known match
          case pair @ Type.Data(definition, List(key, _)) if definition eq DataType.tuple(2) =>
            typer.checkKey(key, span)
            Expr.FromArray(method(pairs, "_toArray", Nil, Nil, span), Type.Data(DataType.Map, pair.args))
          case other => bodies.invalid(s"'toMap' doesn't work here, because ${other.show} is not a pair", span)
      case _ => Expr.Invalid

  /** The keys to sort by, from first to last, and whether each one goes down. */
  private def ordered(args: List[syntax.Argument], element: Type, names: Names, prefix: List[Int], what: String, scope: Scope): Option[(OnRow, Expr)] =
    val keys = args.map { arg =>
      if arg.name.isDefined then errors.report(s"'$what' has no parameter '${arg.name.get}'", arg.span)
      val (value, goesDown) = arg.value match
        case syntax.Expr.Call(syntax.Expr.Name("desc"), List(syntax.Argument(None, value, false))) => (value, true)
        case value                                                                       => (value, false)
      val code = onPart(value, element, names, prefix, None, scope)
      if code.body != Expr.Invalid then
        typer.whenKnown {
          val tpe = code.body.tpe
          if !bodies.isOrdered(tpe) && tpe.known != Type.Unknown then errors.report(s"${tpe.show} doesn't extend Ordered[${tpe.show}]", value.span)
        }
      (code, goesDown)
    }
    Option.when(!keys.exists(_._1.body == Expr.Invalid)) {
      val code = together(keys.map(_._1), element)
      val List(left, right) = List("left", "right").map(Variable(_, code.body.tpe, mutable = false))
      def less(first: Expr, second: Expr) = Expr.Builtin(Operation.Less, List(first, second), Type.Boolean)
      val tests = keys.zipWithIndex.map { case ((_, goesDown), index) =>
        val (a, b) = (part(Expr.Read(left), index, keys.length), part(Expr.Read(right), index, keys.length))
        if goesDown then (b, a) else (a, b)
      }
      val isBefore =
        if tests.isEmpty then Expr.Bool(false)
        else
          val (a, b) = tests.last
          tests.init.foldRight(less(a, b): Expr) { case ((a, b), others) =>
            Expr.If(less(a, b), Expr.Bool(true), Expr.If(less(b, a), Expr.Bool(false), others))
          }
      (code, Expr.Lambda(List(left, right), isBefore))
    }

  private def sorted(data: Expr, args: List[syntax.Argument], names: Names, prefix: List[Int], span: Span, scope: Scope): Expr =
    val (reversing, keys) = args.partition(_.name.contains("reverse"))
    val element = elementOf(data)
    val reverse = reversing.headOption.map(arg => bodies.check(arg.value, Type.Boolean, scope))
    val order =
      if keys.nonEmpty then ordered(keys, element, names, prefix, "sorted", scope)
      else
        // Without a key, the rows need an order of their own.
        ordered(List(bare(syntax.Expr.ShortLambda(1, syntax.Expr.Placeholder(0)(using span))(using span))), element, names, prefix, "sorted", scope)
    order match
      case Some((key, isBefore: Expr.Lambda)) if !reverse.contains(Expr.Invalid) =>
        def sort(test: Expr) = method(data, "_sortedWith", List(key.body.tpe), List(function(key), test), span)
        reverse match
          case None => sort(isBefore)
          case Some(value) =>
            val flag = Variable("reverse", Type.Boolean, mutable = false)
            val List(a, b) = isBefore.params.map(param => Variable(param.name, param.tpe, mutable = false))
            def test(first: Variable, second: Variable) =
              Bodies.renamed(Bodies.renamed(isBefore.body, isBefore.params.head, first), isBefore.params.last, second)
            Expr.Block(List(Statement.Define(flag, value)), sort(Expr.Lambda(List(a, b), Expr.If(Expr.Read(flag), test(b, a), test(a, b)))))
      case _ => Expr.Invalid

  /** The parts of a tuple with the names that `as` gives them. A column keeps its own name. */
  private def items(expr: syntax.Expr): List[syntax.Expr] = expr match
    case syntax.Expr.Tuple(elements) => elements
    case other                       => List(other)

  private def unnamed(item: syntax.Expr): (syntax.Expr, Option[String]) = item match
    case syntax.Expr.Infix(value, "as", syntax.Expr.Name(name)) => (value, Some(name))
    case syntax.Expr.Infix(value, "as", other) =>
      errors.report("'as' needs a name after it", other.span)
      (value, None)
    case value @ syntax.Expr.Name(name) => (value, Some(name))
    case value                         => (value, None)

  /** The names of the columns that the items make. */
  private def itemNames(items: List[(Option[String], Type)]): Names =
    val all = items.zipWithIndex.flatMap { case ((name, tpe), index) =>
      name.map(name => List(name -> List(index))).getOrElse(if isRecord(tpe) then under(index, columnNames(tpe)) else Nil)
    }
    if items.length == 1 then
      if items.head._1.isEmpty then columnNames(items.head._2) else all.map((name, path) => name -> path.tail)
    else all

  private def map(data: Expr, arg: syntax.Expr, hint: Option[Type], span: Span, scope: Scope): Expr =
    val element = elementOf(data)
    val names = namesOf(data, element)
    val needed = hint.map(_.known).collect { case Type.Data(DataType.Dataset, List(result)) if !result.known.isInstanceOf[Type.Open] => result }
    val windows = Windows(element, names, scope)
    val inner = scope.copy(rows = Some(RowScope.InMap(windows)))
    val (code, resultNames) =
      if isFunction(arg, names, scope) then (onRow(arg, element, names, needed, inner), None)
      else
        val parts = items(arg).map(unnamed)
        val neededParts = needed.map(_.known) match
          case Some(Type.Data(definition, args)) if definition.isTuple && args.length == parts.length => args.map(Some(_))
          case other if parts.length == 1                                                          => List(other)
          case _                                                                                   => parts.map(_ => None)
        val codes = parts.zip(neededParts).map { case ((value, _), needed) => onRow(value, element, names, needed, inner) }
        checkSize(codes.length, span)
        if codes.exists(_.body == Expr.Invalid) || codes.length > DataType.largestTuple then (codes.head.copy(body = Expr.Invalid), None)
        else (together(codes, element), Some(itemNames(parts.map(_._2).zip(codes.map(_.body.tpe)))))
    val result = code.body.tpe
    if code.body == Expr.Invalid then Expr.Invalid
    else if result.known == Type.Unit then bodies.invalid("this has no value to collect", arg.span)
    else
      val value =
        if windows.results.isEmpty then method(data, "_map", List(result), List(function(code)), span)
        else withWindows(data, windows, code, span)
      withNames(value, resultNames, None)

  private def checkSize(count: Int, span: Span): Unit =
    if count > DataType.largestTuple then errors.report(s"a tuple can't have more than ${DataType.largestTuple} values", span)

  // Groups

  private def groupBy(data: Expr, args: List[syntax.Expr], span: Span, scope: Scope): Expr =
    val element = elementOf(data)
    val names = namesOf(data, element)
    if args.isEmpty then bodies.invalid("'groupBy' needs at least one column", span)
    else
      val codes = args.map(onRow(_, element, names, None, scope))
      checkSize(codes.length, span)
      if codes.exists(_.body == Expr.Invalid) || codes.length > DataType.largestTuple then Expr.Invalid
      else
        val key = together(codes, element)
        for (code, arg) <- codes.zip(args) do typer.whenKnown(typer.checkKey(code.body.tpe, arg.span))
        val keyNames = args.zipWithIndex.collect { case (syntax.Expr.Name(name), index) => name -> (if args.length == 1 then Nil else List(index)) }
        val result = method(data, "_groupedBy", List(key.body.tpe), List(function(key)), span)
        groups.put(result, (names, keyNames))
        result

  private def aggregate(data: Expr, args: List[syntax.Expr], span: Span, scope: Scope): Expr =
    val Type.Data(_, List(keyType, element)) = data.tpe.known: @unchecked
    val (names, keyNames) = Option(groups.get(origin(data))).getOrElse((columnNames(element), Nil))
    val key = Variable("key", keyType, mutable = false)
    val aggregates = Aggregates(element, names, scope)
    val outer = inside(scope)
    val columns = names.map { (name, _) =>
      name -> Entry.Unusable(s"a group has many values of '$name'. Use a function such as 'max($name)', or put '$name' in 'groupBy'")
    }.toMap
    val inner = outer.copy(names = outer.names ++ columns ++ entries(Expr.Read(key), keyNames), rows = Some(RowScope.InAgg(aggregates)))
    val parts = args.map(unnamed)
    val values = parts.map((value, _) => bodies.infer(value, None, inner))
    checkSize(values.length, span)
    checkSize(aggregates.states.length, span)
    for (value, (item, _)) <- values.zip(parts) if value.tpe.known == Type.Unit do errors.report("this has no value", item.span)
    if args.isEmpty then bodies.invalid("'agg' needs at least one value", span)
    else if values.exists(value => value == Expr.Invalid || value.tpe.known == Type.Unknown || value.tpe.known == Type.Unit) then Expr.Invalid
    else if values.length > DataType.largestTuple || aggregates.states.length > DataType.largestTuple then Expr.Invalid
    else
      val result = tuple(values)
      val (first, update, finish) = folding(aggregates, result, List(key))
      val state = first.asInstanceOf[Expr.Lambda].body.tpe
      val keyed = method(data, "_aggregate", List(state, result.tpe), List(first, update, finish), span)
      withNames(withoutKey(keyed), Some(itemNames(parts.map(_._2).zip(values.map(_.tpe)))), Some(keyed))

  /** The functions that start the states, add a row to them, and make the result, which also gets `before`. */
  private def folding(aggregates: Aggregates, result: Expr, before: List[Variable]): (Expr, Expr, Expr) =
    val states = aggregates.states
    val columns = Variable("columns", columnsOf(aggregates.element), mutable = false)
    val index = Variable("index", Type.Int, mutable = false)
    def all(values: List[Expr]): Expr = if values.isEmpty then Expr.Bool(true) else tuple(values)
    val starts = all(states.map(state => onColumns(state.first, columns, index)))
    val state = Variable("state", starts.tpe, mutable = false)
    val parts = states.zipWithIndex.map((one, index) => Statement.Define(one.variable, part(Expr.Read(state), index, states.length)))
    val updated = all(states.map(state => onColumns(state.next, columns, index)))
    (
      Expr.Lambda(List(columns, index), starts),
      Expr.Lambda(List(state, columns, index), Expr.Block(parts, updated)),
      Expr.Lambda(before :+ state, Expr.Block(parts, result))
    )

  /** Types a call of a function such as `max`, if the surroundings give it a meaning. */
  def functionCall(name: String, args: List[syntax.Argument], span: Span, scope: Scope): Option[Expr] = scope.rows match
    // `jez.math` has a `max` too, but that takes two numbers.
    case Some(_) if args.length == 2 && Set("min", "max")(name) && bodies.isFromLibrary(name, scope) => None
    case Some(RowScope.InAgg(aggregates)) if Datasets.aggregates(name)              => Some(aggregateCall(name, args, span, aggregates))
    case Some(RowScope.InAgg(_)) if windowOnly(name) && bodies.isFree(name, scope) => Some(bodies.invalid(s"'$name' needs a window, so it can't be used in 'agg'", span))
    case Some(RowScope.InMap(_)) if (Datasets.aggregates(name) || windowOnly(name)) && bodies.isFree(name, scope) =>
      Some(bodies.invalid(s"'$name' needs a window here, as in '$name(...).over(Window.partitionBy(...))'", span))
    case _ => None

  private def aggregateCall(name: String, args: List[syntax.Argument], span: Span, aggregates: Aggregates): Expr =
    val count = if name == "count" then 0 else 1
    for arg <- args do
      if arg.name.isDefined then errors.report(s"'$name' has no parameter '${arg.name.get}'", arg.span)
    if args.length != count then bodies.invalid(s"'$name' takes ${Bodies.count(count, "argument")}, not ${args.length}", span)
    else
      val element = aggregates.element
      def constant(value: Expr) = OnRow(Variable("row", element, mutable = false), value)
      def state(name: String, first: OnRow)(next: Expr => OnRow): Expr =
        val variable = Variable(name, first.body.tpe, mutable = false)
        aggregates.states :+= Aggregates.State(variable, first, next(Expr.Read(variable)))
        Expr.Read(variable)
      def counted = state("count", constant(Expr.WholeNumber(1, Type.Int))) { before =>
        constant(Expr.Arithmetic(ArithmeticOp.Add, before, Expr.WholeNumber(1, Type.Int))(span))
      }
      if name == "count" then counted
      else
        val code = onRow(args.head.value, element, aggregates.names, None, aggregates.scope.copy(rows = None))
        val tpe = code.body.tpe.known
        def added(code: OnRow) = state("sum", code)(before => code.copy(body = Expr.Arithmetic(ArithmeticOp.Add, before, code.body)(span)))
        def choosing(isBefore: (Expr, Expr) => Expr) = state(name, code) { before =>
          val value = Variable("value", tpe, mutable = false)
          val choice = Expr.If(isBefore(Expr.Read(value), before), Expr.Read(value), before)
          code.copy(body = Expr.Block(List(Statement.Define(value, code.body)), choice))
        }
        def less(first: Expr, second: Expr) = Expr.Builtin(Operation.Less, List(first, second), Type.Boolean)
        def wrong(reason: String) = bodies.invalid(s"'$name' doesn't work here, because ${tpe.show} $reason", span)
        if code.body == Expr.Invalid || tpe == Type.Unknown then Expr.Invalid
        else if tpe == Type.Unit then bodies.invalid("this has no value", args.head.span)
        else
          name match
            case "sum" | "avg" if tpe.isSmall                 => wrong("only stores numbers. Add '.toInt' to it")
            case "sum" | "avg" if !tpe.isNumber               => wrong("is not a number")
            case "min" | "max" if !bodies.isOrdered(tpe)      => wrong(s"doesn't extend Ordered[${tpe.show}]")
            case "sum"                                        => added(code)
            case "min"                                        => choosing(less)
            case "max"                                        => choosing((value, before) => less(before, value))
            case "first"                                      => state(name, code)(constant)
            case "last"                                       => state(name, code)(_ => code)
            case "avg" =>
              val total = added(if tpe == Type.Double then code else code.copy(body = Expr.Convert(code.body, Type.Double)(span)))
              Expr.Arithmetic(ArithmeticOp.Divide, total, Expr.Convert(counted, Type.Double)(span))(span)
            case _ => // countDistinct
              typer.whenKnown(typer.checkKey(tpe, args.head.span))
              val found = state(name, code.copy(body = helper("_distinctOf", List(tpe), List(code.body), span))) { before =>
                code.copy(body = helper("_distinctWith", List(tpe), List(before, code.body), span))
              }
              helper("_distinctCount", List(tpe), List(found), span)

  // Files

  /** Types `Dataset.readCsv[T](...)`. */
  def readCsv(typeArgs: Option[List[Type]], call: syntax.Expr.Call, hint: Option[Type], scope: Scope): Expr =
    val function = Library.standard.function("_readCsv")
    val options = function.parameters.takeWhile(_.name != "names")
    val written = bodies.arguments("readCsv", options, options.map(_.variable.tpe), call.args, Some("readCsv"), call.span, scope)
    val fromHint = hint.map(_.known).collect { case Type.Data(DataType.Result, List(data, _)) => data.known }.collect {
      case Type.Data(DataType.Dataset, List(element)) if !element.known.isInstanceOf[Type.Open] => List(element)
    }
    typeArgs.orElse(fromHint) match
      case Some(List(element)) if isRecord(element) =>
        val Type.Data(definition, args) = element.known: @unchecked
        val record = definition.cases.head
        val places = Variable("places", Type.array(Type.Int), mutable = false)
        // A field with '@skip' gets its default value.
        val read = record.parameters.zip(record.fieldTypes(args)).filterNot(_._1.naming.isSkipped)
        val fields = read.zipWithIndex.map { case ((field, tpe), index) =>
          val place = Expr.Builtin(Operation.Get, List(Expr.Read(places), Expr.WholeNumber(index, Type.Int)), Type.Int)
          field -> readField(tpe, place, call.span)
        }
        for case (field, None) <- fields do
          errors.report(s"'readCsv' can't read the field '${field.name}' of ${element.show}. It can read numbers, Boolean, Char, String and optional ones of these", call.span)
        if fields.exists(_._2.isEmpty) || read.isEmpty || written.exists(_.value == Expr.Invalid) then Expr.Invalid
        else
          def texts(values: List[String]) = Expr.MakeArray(Type.String, values.map(Expr.Text(_)))
          def described(tpe: Type): String = tpe.known match
            case Type.Data(DataType.Option, List(value)) => described(value)
            case Type.Int                                => "an Int"
            case other                                   => s"a ${other.show}"
          val make = Expr.Lambda(List(places), Expr.Create(record, args, fields.map((field, value) => Argument(field, value.get))))
          val names = read.map(_._1.naming)
          val aliases = Expr.MakeArray(Type.array(Type.String), names.map(one => texts(one.aliases)))
          val others = List(texts(names.map(_.name)), aliases, texts(read.map((_, tpe) => described(tpe))), make)
          Expr.Call(function, List(element), None, written ++ function.parameters.drop(options.length).zip(others).map(Argument(_, _)), isExact = false)(call.span)
      case Some(List(element)) =>
        if element.known == Type.Unknown then Expr.Invalid else bodies.invalid(s"'readCsv' needs a record for the rows, but ${element.show} isn't one", call.span)
      case Some(several) => bodies.invalid(s"'readCsv' takes 1 type argument, not ${several.length}", call.span)
      case None          => bodies.invalid("'readCsv' needs the type of the rows, as in 'Dataset.readCsv[Person](\"people.csv\")'", call.span)

  /** Reads a value of the current row, or returns nothing if the type can't be in a file. */
  private def readField(tpe: Type, place: Expr, span: Span): Option[Expr] =
    def read(name: String, more: Expr*) = helper(name, Nil, place :: more.toList, span)
    def bits(count: Int) = Expr.WholeNumber(count, Type.Int)
    tpe.known match
      case Type.String  => Some(read("_csv_text"))
      case Type.Byte    => Some(Expr.Convert(read("_csv_whole", bits(8)), Type.Byte)(span))
      case Type.Short   => Some(Expr.Convert(read("_csv_whole", bits(16)), Type.Short)(span))
      case Type.Int     => Some(Expr.Convert(read("_csv_whole", bits(32)), Type.Int)(span))
      case Type.Long    => Some(read("_csv_whole", bits(64)))
      case Type.Double  => Some(read("_csv_decimal"))
      case Type.Float   => Some(read("_csv_single"))
      case Type.Boolean => Some(read("_csv_boolean"))
      case Type.Char    => Some(read("_csv_character"))
      case Type.Data(DataType.Option, List(value)) if value.known != Type.Unknown && !value.known.isInstanceOf[Type.Data] =>
        readField(value, place, span).map { found =>
          val List(some, none) = DataType.Option.cases: @unchecked
          val present = Expr.Create(some, List(value), List(Argument(some.parameters.head, found)))
          Expr.If(read("_csv_is_null"), Expr.Create(none, List(value), Nil), present)
        }
      case _ => None

  // Windows

  /** Types `function(...).over(window)`. */
  def over(name: String, args: List[syntax.Argument], written: syntax.Expr, span: Span, scope: Scope): Expr = scope.rows match
    case Some(RowScope.InMap(windows)) =>
      val (spec, specScope) = written match
        case syntax.Expr.Name(name) =>
          scope.names.get(name) match
            case Some(Entry.Window(expr, outer)) => (expr, outer)
            case _                               => (written, windows.scope)
        case _ => (written, windows.scope)
      Datasets.window(spec) match
        case None => bodies.invalid("'over' needs a window, such as 'Window.partitionBy(...).orderBy(...)'", written.span)
        case Some((parts, order)) => windowOrder(windows, spec, parts, order, specScope).fold(Expr.Invalid)(window => windowResult(windows, name, args, window, order.nonEmpty, span))
    case _ => bodies.invalid("a window can only be used in the 'map' of a Dataset", span)

  /** The variable with the order of the rows in a window. Equal windows share one. */
  private def windowOrder(
      windows: Windows,
      spec: syntax.Expr,
      parts: List[syntax.Argument],
      order: List[syntax.Argument],
      scope: Scope
  ): Option[Expr] =
    windows.orders.find(_._1 == spec).map(found => Expr.Read(found._2)).orElse {
      val element = windows.element
      val codes = parts.map(arg => onRow(arg.value, element, windows.names, None, scope.copy(rows = None)))
      for (code, arg) <- codes.zip(parts) if code.body != Expr.Invalid do typer.whenKnown(typer.checkKey(code.body.tpe, arg.span))
      val keys = ordered(order, element, windows.names, Nil, "orderBy", scope.copy(rows = None))
      keys.filter(_ => !codes.exists(_.body == Expr.Invalid)).map { (key, isBefore) =>
        val partition = together(codes, element)
        val made = helper(
          "_window",
          List(element, partition.body.tpe, key.body.tpe),
          List(Expr.Read(windows.columns), Expr.Read(windows.size), function(partition), function(key), isBefore),
          spec.span
        )
        val variable = Variable("window", made.tpe, mutable = false)
        windows.orders :+= (spec, variable, made)
        Expr.Read(variable)
      }
    }

  private def windowResult(windows: Windows, name: String, args: List[syntax.Argument], window: Expr, hasOrder: Boolean, span: Span): Expr =
    val element = windows.element
    val columns = Expr.Read(windows.columns)
    def result(values: Expr): Expr =
      val Type.Data(_, List(tpe)) = values.tpe.known: @unchecked
      val variable = Variable(name, tpe, mutable = false)
      windows.results :+= variable -> values
      Expr.Read(variable)
    if windowOnly(name) && !hasOrder then bodies.invalid(s"'$name' needs a window with 'orderBy'", span)
    else
      name match
        case "rowNumber" | "rank" =>
          if args.nonEmpty then bodies.invalid(s"'$name' takes no arguments, not ${args.length}", span)
          else result(helper(if name == "rank" then "_ranks" else "_rowNumbers", Nil, List(window), span))
        case "lag" | "lead" =>
          args match
            case List(syntax.Argument(None, value, false)) =>
              val code = onRow(value, element, windows.names, None, windows.scope.copy(rows = None))
              if code.body == Expr.Invalid then Expr.Invalid
              else result(helper("_neighbors", List(element, code.body.tpe), List(columns, window, function(code), Expr.Bool(name == "lead")), span))
            case _ => bodies.invalid(s"'$name' takes 1 argument, not ${args.length}", span)
        case _ =>
          val aggregates = Aggregates(element, windows.names, windows.scope)
          val value = aggregateCall(name, args, span, aggregates)
          if value == Expr.Invalid then value
          else
            val (first, update, finish) = folding(aggregates, value, Nil)
            val state = first.asInstanceOf[Expr.Lambda].body.tpe
            result(helper("_windowAggregate", List(element, state, value.tpe), List(columns, window, first, update, finish), span))

  private def withWindows(data: Expr, windows: Windows, code: OnRow, span: Span): Expr =
    val setup = windows.orders.map((_, variable, made) => Statement.Define(variable, made))
    val prepared = tuple(windows.results.map(_._2))
    val all = Variable("windows", prepared.tpe, mutable = false)
    val columns = Variable("columns", columnsOf(windows.element), mutable = false)
    val index = Variable("index", Type.Int, mutable = false)
    val read = windows.results.zipWithIndex.map { case ((variable, _), position) =>
      val values = part(Expr.Read(all), position, windows.results.length)
      Statement.Define(variable, Expr.Builtin(Operation.Get, List(values, Expr.Read(index)), variable.tpe))
    }
    method(
      data,
      "_mapWith",
      List(prepared.tpe, code.body.tpe),
      List(
        Expr.Lambda(List(windows.columns, windows.size), Expr.Block(setup, prepared)),
        Expr.Lambda(List(columns, index, all), Expr.Block(read, onColumns(code, columns, index)))
      ),
      span
    )

  // Joins

  private def join(data: Expr, other: syntax.Expr, condition: syntax.Expr, isLeft: Boolean, span: Span, scope: Scope): Expr =
    val right = bodies.infer(other, None, scope)
    right.tpe.known match
      case Type.Unknown => Expr.Invalid
      case Type.Data(DataType.Dataset, List(second)) =>
        val first = elementOf(data)
        bodies.infer(condition, Some(Type.Function(List(first, second), Type.Boolean)), scope.copy(rows = None)) match
          case Expr.Lambda(List(a, b), body) =>
            val all = conditions(bodies.conform(body, Type.Boolean, condition))
            val (keys, others) = all.partitionMap(key(_, a, b))
            val key1 = together(keys.map((left, _) => OnRow(a, left)), first)
            val key2 = together(keys.map((_, right) => OnRow(b, right)), second)
            val columns = List(first, second).map(tpe => Variable("columns", columnsOf(tpe), mutable = false))
            val indexes = List("left", "right").map(Variable(_, Type.Int, mutable = false))
            val fits = others.reduceLeftOption(Expr.Both(_, _)).getOrElse(Expr.Bool(true))
            val test = Expr.Lambda(
              List(columns.head, indexes.head, columns.last, indexes.last),
              Expr.WithRow(a, columns.head, indexes.head, Expr.WithRow(b, columns.last, indexes.last, fits))
            )
            val functions = List(function(key1), function(key2), test)
            if all.contains(Expr.Invalid) then Expr.Invalid
            else
              val made = helper(if isLeft then "_leftJoined" else "_joined", List(first, second, key1.body.tpe), data :: right :: functions, span)
              withNames(made, Some(under(0, namesOf(data, first)) ++ (if isLeft then Nil else under(1, namesOf(right, second)))), None)
          case Expr.Invalid => Expr.Invalid
          case _            => bodies.invalid("a join needs its condition here, as in '_.id == _.personId'", condition.span)
      case found => bodies.invalid(s"expected a Dataset, found ${found.show}", other.span)

  private def conditions(test: Expr): List[Expr] = test match
    case Expr.Both(left, right)  => conditions(left) ++ conditions(right)
    case Expr.Block(Nil, result) => conditions(result)
    case other                   => List(other)

  /** The values to compare on both sides, if the condition only says that they are equal. */
  private def key(test: Expr, a: Variable, b: Variable): Either[(Expr, Expr), Expr] = test match
    case Expr.Compare(CompareOp.Equal, left, right) if typer.canBeKey(left.tpe) =>
      def uses(value: Expr, row: Variable) = Bodies.uses(value, row)
      if !uses(left, b) && !uses(right, a) then Left((left, right))
      else if !uses(left, a) && !uses(right, b) then Left((right, left))
      else Right(test)
    case _ => Right(test)
