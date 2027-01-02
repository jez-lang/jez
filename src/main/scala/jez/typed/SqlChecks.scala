package jez.typed

import scala.collection.mutable

import jez.syntax.Span

/** The queries of a project for `jez sql check`. `program` prints them, as `sql/checks.jez` says, with an index in
  * `places` for each. `open` is how many only the running program knows.
  */
final case class DatabaseQueries(program: Program, places: List[Span], open: Int)

/** Turns calls that run a query into ones that only write it down. They stay as they are, except that another database
  * stands in place of the one of the program, and a marker with its type in place of each value. So the library
  * puts the query together as it does later. That works as long as nothing else of the program decides about it.
  *
  * `definitions` are the values of the program that hold a query or a part of one. `dialect` is as in `_Driver`.
  */
private final class SqlChecks(calls: List[Expr.Call], definitions: collection.Map[Variable, Expr], dialect: Int):
  import SqlChecks.*
  import SqlCode.{callOf, hasParams, number}

  private val made = mutable.ListBuffer.empty[(Span, Expr)]
  private var open = 0

  def found(imported: List[List[String]], inC: List[CFunction]): DatabaseQueries =
    // What starts a query counts only if no call is known that runs it.
    val (starts, runs) = calls.partition(isStart)
    val known = runs.flatMap(add)
    for start <- starts if !known.exists(_ eq start) do add(start)
    val main = Signature("main (queries)", Place.File, Nil, Some(Nil), Type.Unit, isPrivate = false, isInfix = false, isOverride = false, isFinished = true)
    val inOrder = made.toList.sortBy((span, _) => (span.start, span.end))
    main.body = Expr.Block(inOrder.zipWithIndex.map { case ((_, expr), index) => Statement.Run(Expr.Block(List(Statement.Define(place, number(index))), expr)) }, Expr.UnitValue)
    DatabaseQueries(Program(main, (SqlCode.path :: imported).distinct, inC = inC), inOrder.map(_._1), open)

  /** The position of the call in `places`. Each call defines it for itself. */
  private val place = Variable("place", Type.Int, mutable = false)

  /** Returns the starts of queries in the call. */
  private def add(call: Expr.Call): List[Expr.Call] =
    val starts = mutable.ListBuffer.empty[Expr.Call]
    val types = call.receiver.filter(receiver => SqlCode.isOwn(receiver.tpe, "Into")).fold(Nil)(receiver => Members.ownerArguments(receiver.tpe, call.function)) ++ call.typeArgs.takeRight(call.function.ownTypeParams.length)
    def receiver = call.receiver.flatMap(closed(_, starts))
    // Those of 'Query' have the query itself as a type argument, which is no row.
    if call.typeArgs.exists(hasParams) || !ownedBy(call.function, "_Runnable") && types.exists(isOpen) then
      // The text of a query can still be known, although the type of its rows isn't.
      if isText(call) then
        val text = call.args.find(_.parameter.name == "query").flatMap(one => closed(one.value, starts))
        text match
          case Some(text) => made += call.span -> Expr.Call(Library.standard.function(SqlCode.path, "_noteText"), Nil, None, Library.standard.function(SqlCode.path, "_noteText").parameters.zip(List(database, text)).map(Argument(_, _)), isExact = false)(nowhere)
          case None       => open += 1
      Nil
    else
      val changed: Option[Expr] =
        if isStart(call) then receiver.map(callOf("_noteTable", types, _))
        else if call.function.name == "insert" || call.function.name == "insertAll" then
          receiver.map(callOf(if types.length == 2 then "_noteInto" else "_noteInsert", types, _))
        else
          // The rows of a stream only come once somebody takes them.
          val function = if call.function.name == "stream" then call.function.owner.flatMap(_.methods.get("all")).getOrElse(call.function) else call.function
          val args = call.args.filter(one => function.parameters.exists(_.name == one.parameter.name)).map(one => closed(one.value, starts).map(Argument(one.parameter, _)))
          val from = call.receiver.map(closed(_, starts))
          Option.when(args.forall(_.isDefined) && from.forall(_.isDefined))(Expr.Call(function, call.typeArgs, from.flatten, args.flatten, call.isExact)(call.span))
      changed match
        case Some(expr) =>
          made += call.span -> expr
          starts.toList
        case None =>
          if isText(call) then open += 1
          Nil

  private def database: Expr = callOf("_recording", Nil, Expr.Read(place), number(dialect))

  private def isOpen(tpe: Type) = hasParams(tpe) || SqlCode.problem(tpe, isRow = true).isDefined

  /** The same expression without anything from the program, if that is possible. */
  private def closed(expr: Expr, starts: mutable.ListBuffer[Expr.Call], inside: Map[Variable, Expr] = Map.empty): Option[Expr] =
    def all(parts: List[Expr]): Option[List[Expr]] =
      val done = parts.map(closed(_, starts, inside))
      Option.when(done.forall(_.isDefined))(done.flatten)
    expr match
      case _ if SqlCode.isOwn(expr.tpe, "Database")          => Some(database)
      case _: (Expr.Text | Expr.WholeNumber | Expr.Bool)     => Some(expr)
      case Expr.Builtin(Operation.SqlValue(tpe), _, _) =>
        Option.when(!hasParams(tpe) && SqlCode.problem(tpe, isRow = false).isEmpty)(callOf("_marker", Nil, Expr.Text(SqlCode.lineOf(tpe))))
      case Expr.Read(variable) if !variable.mutable =>
        inside.get(variable).orElse(definitions.get(variable).flatMap(closed(_, starts))).orElse(Option.when(isWhole(expr.tpe))(one(expr.tpe)))
      case Expr.Block(statements, result) =>
        // Only what the compiler defines for a step of a query.
        val more = statements.foldLeft(Option(inside)) {
          case (Some(known), Statement.Define(variable, value)) if !variable.mutable => closed(value, starts, known).map(found => known + (variable -> found))
          case _                                                                     => None
        }
        more.flatMap(closed(result, starts, _))
      case Expr.MakeArray(element, parts) => all(parts).map(Expr.MakeArray(element, _))
      case Expr.FromArray(array, tpe)     => closed(array, starts, inside).map(Expr.FromArray(_, tpe))
      case call: Expr.Call if isOwn(call.function) && !call.typeArgs.exists(hasParams) =>
        if isStart(call) then starts += call
        for
          receiver <- call.receiver.fold(Some(None))(one => closed(one, starts, inside).map(Some(_)))
          args <- all(call.args.map(_.value))
        yield Expr.Call(call.function, call.typeArgs, receiver, call.args.map(_.parameter).zip(args).map(Argument(_, _)), call.isExact)(call.span)
      // How many rows 'take' and 'drop' mean doesn't matter.
      case _ if isWhole(expr.tpe) => Some(one(expr.tpe))
      case _                      => None

  private def isWhole(tpe: Type) = tpe.known == Type.Int || tpe.known == Type.Long
  private def one(tpe: Type) = Expr.WholeNumber(1, tpe.known)

private object SqlChecks:
  private val nowhere = Span(0, 0)
  private val texts = Set("first", "all", "one", "run", "stream")
  private val ofRows = Set("all", "first", "one", "stream", "count", "exists")

  private def isOwn(function: Signature): Boolean = function.isLibrary && function.origin == SqlCode.path.mkString(".")
  private def ownedBy(function: Signature, name: String) = isOwn(function) && function.owner.exists(_.name == name)

  /** The start of a query that the program makes from code. */
  private def isStart(call: Expr.Call) = ownedBy(call.function, "Database") && call.function.name == "from"

  /** A query that is written as SQL. */
  private def isText(call: Expr.Call) = ownedBy(call.function, "Database") && texts(call.function.name)

  /** Whether `jez sql check` wants to know about a call. */
  def matters(call: Expr.Call): Boolean =
    val name = call.function.name
    isStart(call) || isText(call)
      || (ownedBy(call.function, "Database") || ownedBy(call.function, "Into")) && (name == "insert" || name == "insertAll")
      || ownedBy(call.function, "_Runnable") && ofRows(name)
      || ownedBy(call.function, "Table") && name == "delete"
      || isOwn(call.function) && name == "_updated"

  /** Whether a variable can hold a part of a query. */
  def isPart(tpe: Type): Boolean = SqlQueries.isQuery(tpe) || SqlCode.isSql(tpe) || SqlCode.isOwn(tpe, "Into")
