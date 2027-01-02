package jez.typed

import scala.collection.mutable

import jez.syntax
import jez.syntax.{Span, TextPiece}

/** Arrays, collections and texts that an expression makes. */
private final class NewValues(bodies: Bodies):
  import bodies.*

  /** The type of the elements, if the type is a collection. */
  def elementOf(tpe: Type): Option[Type] = tpe.known match
    case Type.Data(DataType.Array, List(element)) => Some(element)
    case other                                    => Members.as(other, DataType.Collection).map(_.args.head)

  /** The array that holds the elements of a collection, if there is one. */
  def arrayOf(value: Expr): Option[Expr] = value.tpe.known match
    case Type.Data(DataType.Array, _) => Some(value)
    case Type.Data(vector @ (DataType.Vector | DataType.Items), List(element)) => Some(Expr.Field(value, vector.cases.head, 0, Type.array(element)))
    case Type.Data(DataType.MtVector, List(element)) => Some(Expr.ReadObject(value, DataType.MtVector.fields.head, Type.array(element)))
    case _                                           => None

  def filledArray(
      name: String,
      written: Option[List[Type]],
      call: syntax.Expr.Call,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    val List(element) = calls.typeArguments(name, DataType.Array.typeParams, written, call.span): @unchecked
    calls.useHint(Type.array(element), hint)
    val params = List("size" -> Type.Int, if name == "fill" then "value" -> element else "function" -> Type.Function(List(Type.Int), element))
      .map((name, tpe) => Parameter(Variable(name, tpe, mutable = false), writesDefault = false))
    val args = calls.arguments(name, params, params.map(_.variable.tpe), call.args, Some(name), call.span, scope)
    def index = Variable("index", Type.Int, mutable = false)
    params.flatMap(param => args.find(_.parameter eq param)).map(_.value) match
      case List(size, value) if isUnknown(size) || isUnknown(value) => Expr.Invalid
      case List(size, value) if name == "fill"                      => Expr.FillArray(element, size, index, value)
      case List(size, Expr.Lambda(List(param), body)) if !canEnd(body) => Expr.FillArray(element, size, param, body)
      case List(size, function) =>
        // The function comes from an expression, which must run only once and after the size.
        val (setup, read) = named(function)
        val (sizeSetup, readSize) = named(size)
        val position = index
        Expr.Block(sizeSetup ++ setup, Expr.FillArray(element, readSize, position, Expr.CallValue(read, List(Expr.Read(position)), element)))
      case _ => Expr.Invalid

  /** Whether there is a `?` in code that ends the function value around it. */
  private def canEnd(code: Any): Boolean = code match
    case _: Expr.PassUp     => true
    case _: Expr.Lambda     => false
    case _: (Type | Signature | DataCase | Parameter | Variable) => false
    case parts: Iterable[?] => parts.exists(canEnd)
    case part: Product      => part.productIterator.exists(canEnd)
    case _                  => false

  /** `List(1, 2)` and the like. */
  def newCollection(
      definition: DataType,
      written: Option[List[Type]],
      call: syntax.Expr.Call,
      hint: Option[Type],
      scope: Scope
  ): Expr =
    val typeArgs = calls.typeArguments(definition.name, definition.typeParams, written, call.span)
    typer.checkKeys(definition, typeArgs, call.span)
    val tpe = Type.Data(definition, typeArgs)
    calls.useHint(tpe, hint)
    val element = elementOf(tpe).get
    for arg <- call.args do
      if arg.name.isDefined then errors.report("the elements of a collection have no names", arg.span)
    val values = call.args.map(_.value)
    values match
      // The array is only for this collection, so nothing has to be copied.
      case List(all: syntax.Expr.Comprehension) =>
        val (setup, array) = iteration.comprehension(all, element, scope)
        if isUnknown(array) then return Expr.Invalid
        val made = if definition eq DataType.Array then array else Expr.FromArray(array, tpe)
        return if setup.isEmpty then made else Expr.Block(setup, made)
      case _ => ()
    if call.args.exists(_.spread) then
      val all = repeated(call.args.map(arg => arg.copy(name = None)(using arg.span)), Some(Type.Data(DataType.Vector, List(element))), call.span, scope)
      if isUnknown(all) then Expr.Invalid
      else
        val array = meanings.callMethod(all, "toArray", Nil, call.span)
        if definition eq DataType.Array then array else Expr.FromArray(array, tpe)
    else writtenCollection(definition, tpe, element, values, call.span, scope)

  /** The `Vector` that a parameter with `*` gets. `values*` stands for each element of a collection. */
  def repeated(args: List[syntax.Argument], hint: Option[Type], span: Span, scope: Scope): Expr =
    val element = hint.map(_.known) match
      case Some(Type.Data(DataType.Vector, List(element))) => element
      case Some(Type.Unknown)                              => Type.Unknown
      case _                                               => inference.open(DataType.Vector.typeParams.head, span)
    val tpe = Type.Data(DataType.Vector, List(element))
    if !args.exists(_.spread) then writtenCollection(DataType.Vector, tpe, element, args.map(_.value), span, scope)
    else
      // The collections can tell the type of the elements between them.
      val spread = args.map { arg =>
        Option.when(arg.spread) {
          val value = infer(arg.value, None, scope)
          elementOf(value.tpe) match
            case _ if isUnknown(value) => Expr.Invalid
            case None => invalid(s"only a collection can be passed with '*', and ${value.tpe.show} isn't one", arg.span)
            case Some(found) if !inference.same(element, found) =>
              invalid(s"expected elements of the type ${element.show}, found ${found.show}", arg.span)
            case _ => if value.tpe.known.asInstanceOf[Type.Data].definition eq DataType.Vector then value else meanings.callMethod(value, "toVector", Nil, arg.span)
        }
      }
      val parts = args.zip(spread).map((arg, value) => value.getOrElse(writtenCollection(DataType.Vector, tpe, element, List(arg.value), arg.span, scope)))
      if parts.exists(isUnknown) then Expr.Invalid
      else if parts.length == 1 then parts.head
      else
        val join = Library.standard.function("_joinedParts")
        Expr.Call(join, List(element), None, List(Argument(join.parameters.head, Expr.MakeArray(tpe, parts))), isExact = false)(span)

  private def writtenCollection(definition: DataType, tpe: Type, element: Type, values: List[syntax.Expr], span: Span, scope: Scope): Expr =
    val typed =
      if !element.known.isInstanceOf[Type.Open] then values.map(check(_, element, scope))
      else if values.isEmpty then Nil
      else
        val same = sameType(writtenNumbers.together(values.map(_ -> scope), None), "the elements of this collection", span, values.map(_ -> scope))
        for first <- same.headOption do inference.same(element, first.tpe): Unit
        same
    if typed.length < values.length || typed.exists(isUnknown) then Expr.Invalid
    else
      val array = Expr.MakeArray(element, typed)
      if definition eq DataType.Array then array else Expr.FromArray(array, tpe)

  /** A priority queue gets its order like `sorted`, and no elements. */
  def newQueue(written: Option[List[Type]], call: syntax.Expr.Call, hint: Option[Type], scope: Scope): Expr =
    val definition = DataType.MtPriorityQueue
    val List(element) = calls.typeArguments(definition.name, definition.typeParams, written, call.span): @unchecked
    calls.useHint(Type.Data(definition, List(element)), hint)
    def made(name: String, others: Signature => List[Type]): Expr =
      val function = Library.standard.function(name)
      calls.invoke(function, None, isExact = false, Some(element :: others(function)), Some(call.args), call.span, None, scope)
    if call.args.forall(_.name.contains("reverse")) then
      typer.whenKnown {
        if element.known != Type.Unknown && !calls.isOrdered(element) then
          errors.report(s"${element.show} doesn't extend Ordered[${element.show}]. Add a function that gives what to sort by", call.span)
      }
      made("_queueOf", _ => Nil)
    else made("_queueBy", function => List(inference.open(function.ownTypeParams.last, call.span)))

  /** Types a call of something that only the library can do. */
  def builtin(name: String, typeArgs: Option[List[Type]], call: syntax.Expr.Call, hint: Option[Type], scope: Scope): Option[Expr] =
    val args = call.args.map(_.value)
    def value(index: Int): Expr = infer(args(index), None, scope)
    def checked(index: Int, tpe: Type): Expr = check(args(index), tpe, scope)
    def element(array: Expr): Type = elementOf(array.tpe).getOrElse(Type.Unknown)
    /** Something with an array, an index, and perhaps an element. */
    def onElement(operation: Operation, changes: Boolean): Expr =
      val array = value(0)
      val item = element(array)
      val rest = checked(1, Type.Int) :: (if changes then List(checked(2, item)) else Nil)
      Expr.Builtin(operation, array :: rest, if changes then Type.Unit else item)
    def rowOf(columns: Expr): Type = columns.tpe.known.asInstanceOf[Type.Data].args.head.known
    def made(operation: Operation, tpe: Type, args: Expr*) = Expr.Builtin(operation, args.toList, tpe)
    name match
      case "_get"    => Some(onElement(Operation.Get, changes = false))
      case "_set"    => Some(onElement(Operation.Set, changes = true))
      case "_take"   => Some(onElement(Operation.Take, changes = false))
      case "_put"    => Some(onElement(Operation.Put, changes = true))
      case "_vacate" => Some(made(Operation.Vacate, Type.Unit, value(0), checked(1, Type.Int)))
      case "_resize" => Some(made(Operation.Resize, Type.Unit, value(0), checked(1, Type.Int)))
      case "_room"   => Some(made(Operation.Room, Type.array(typeArgs.get.head), checked(0, Type.Int)))
      case "_push" =>
        val array = value(0)
        val added = checked(1, element(array))
        array match
          case Expr.Read(variable) if variable.mutable => Some(Expr.Collect(variable, added))
          case field                                   => Some(made(Operation.Push, Type.Unit, field, added))
      case "_columns" => Some(made(Operation.MakeColumns, Type.Data(DataType.Columns, typeArgs.get), checked(0, Type.Int)))
      case "_row"     => Some { val columns = value(0); made(Operation.Row, rowOf(columns), columns, checked(1, Type.Int)) }
      case "_putRow"  => Some { val columns = value(0); made(Operation.PutRow, Type.Unit, columns, checked(1, Type.Int), checked(2, rowOf(columns))) }
      case "_resizeColumns" => Some(made(Operation.ResizeColumns, Type.Unit, value(0), checked(1, Type.Int)))
      case "_copyRows"      => Some(made(Operation.CopyRows, Type.Unit, args.indices.map(value)*))
      case "_moveRows"      => Some(made(Operation.MoveRows, Type.Unit, args.indices.map(value)*))
      case "_copyTexts" => Some { val columns = value(0); made(Operation.CopyTexts, columns.tpe, columns, checked(1, Type.Int)) }
      case "_secondColumns" =>
        Some { val columns = value(0); made(Operation.SecondColumns, Type.Data(DataType.Columns, List(rowOf(columns).asInstanceOf[Type.Data].args.last)), columns) }
      case "_pairColumns" =>
        val all = args.indices.map(value)
        Some(made(Operation.PairColumns, Type.Data(DataType.Columns, List(Type.tuple(List(rowOf(all(0)), rowOf(all(2)))))), all*))
      case "_matches" => Some(made(Operation.Matches, Type.Long, value(0), checked(1, Type.Int), checked(2, Type.Int)))
      case "_firstMatch" => Some(made(Operation.FirstMatch, Type.Int, checked(0, Type.Long)))
      case "_zeros"  => Some(made(Operation.Zeros, Type.Int, checked(0, Type.Int)))
      case "_isOnly" => Some(made(Operation.IsOnly, Type.Bool, value(0)))
      case "_isSafe" => Some(made(Operation.IsSafe, Type.Bool, value(0)))
      case "_canShare" => Some(made(Operation.CanShare(typeArgs.get.head), Type.Bool))
      case "_share"  => Some(made(Operation.Share, Type.Unit, value(0)))
      case "_less"   => Some(made(Operation.Less, Type.Bool, value(0), value(1)))
      case "_sameValue" => Some { val first = value(0); made(Operation.SameValue, Type.Bool, first, checked(1, first.tpe)) }
      case "_hash"   => Some(made(Operation.Hash, Type.Int, value(0)))
      case "_longHash" => Some(made(Operation.LongHash, Type.Long, value(0)))
      case "_hasRank" => Some(made(Operation.HasRank(typeArgs.get.head), Type.Bool))
      case "_unitTable" => Some(Expr.Text(syntax.Units.table))
      case "_unitName" => Some(made(Operation.UnitName(typeArgs.get.head), Type.String))
      case "_isText"  => Some(made(Operation.IsText(typeArgs.get.head), Type.Bool))
      case "_asText"  => Some(made(Operation.AsText, Type.String, value(0)))
      case "_isPlain"   => Some(made(Operation.IsPlain(typeArgs.get.head), Type.Bool))
      case "_isDecimal" => Some(made(Operation.IsDecimal(typeArgs.get.head), Type.Bool))
      case "_isFloat"   => Some(made(Operation.IsFloat(typeArgs.get.head), Type.Bool))
      case "_wraps"     => Some(made(Operation.Wraps, Type.Bool))
      case "_tooBig"    => Some(made(Operation.TooBig(typeArgs.get.head), Type.Unit))
      case "_convert"   => Some(Expr.Convert(value(0), typeArgs.get.head)(call.span))
      case "_rank"   => Some(made(Operation.Rank, Type.Long, value(0)))
      case "_wrappingAdd" => Some { val first = value(0); made(Operation.WrappingAdd, first.tpe, first, checked(1, first.tpe)) }
      case "_add"    => Some { val first = value(0); made(Operation.Add, first.tpe, first, checked(1, first.tpe)) }
      case "_zero"   => Some(made(Operation.Zero, typeArgs.get.head))
      case "_stop"   => Some(made(Operation.Stop, Type.Unit, checked(0, Type.String)))
      case "_stopAt" => Some(made(Operation.StopAt, Type.Unit, checked(0, Type.Int), checked(1, Type.Int)))
      case "_writeJson"   => Some(made(Operation.WriteJson(typeArgs.get.head), Type.Unit, value(0), checked(1, Type.Bool)))
      case "_readJson"    => Some(made(Operation.ReadJson(typeArgs.get.head), Type.option(typeArgs.get.head), value(0)))
      case "_checkJson"   => Some(made(Operation.CheckJson(typeArgs.get.head), Type.Unit, value(0), value(1)))
      case "_makeJson"    => Some(made(Operation.MakeJson(typeArgs.get.head), types("Json").self, value(0)))
      case "_takeJson"    => Some(made(Operation.TakeJson(typeArgs.get.head), Type.option(typeArgs.get.head), value(0)))
      case "_absentJson"  => Some(made(Operation.AbsentJson(typeArgs.get.head), Type.option(typeArgs.get.head)))
      case "_sqlFields"   => Some(made(Operation.SqlFields(typeArgs.get.head), Type.String))
      case "_sqlTable"    => Some(made(Operation.SqlTable(typeArgs.get.head), Type.String))
      case "_sqlValues"   => Some(made(Operation.SqlValues(typeArgs.get.head), SqlCode.call("_roomForValues").tpe, value(0)))
      case "_writeRow"    => Some(made(Operation.WriteRow(typeArgs.get.head), Type.Unit, value(0)))
      case "_readRow"     => Some(made(Operation.ReadRow(typeArgs.get.head), Type.option(typeArgs.get.head), value(0)))
      case "_schemaPart"  => Some(made(Operation.SchemaPart(typeArgs.get.head), Type.String))
      case "_shapeJson"   => Some(made(Operation.ShapeJson(typeArgs.get.head), Type.String))
      case "_schemaJson"  => Some(made(Operation.SchemaJson(typeArgs.get.head), Type.String))
      case "_schemaAvro"  => Some(made(Operation.SchemaAvro(typeArgs.get.head), Type.String))
      case "_readJsonKey" => Some(made(Operation.ReadJsonKey(typeArgs.get.head), Type.option(typeArgs.get.head), value(0)))
      case "_fail"   => Some(made(Operation.Fail, typeArgs.map(_.head).orElse(hint).get, checked(0, Type.String)))
      case "_toChar" => Some(made(Operation.ToChar, Type.Char, checked(0, Type.Int)))
      case "_from" =>
        val array = value(0)
        Some(Expr.FromArray(array, Type.Same(scope.self.get.tpe, element(array))))
      case "_toMap" =>
        val array = value(0)
        Some(Expr.FromArray(array, Type.Same(Type.Data(DataType.Map, List(Type.Unit, Type.Unit)), element(array))))
      case "_toSortedMap" =>
        val array = value(0)
        Some(Expr.FromArray(array, Type.Same(Type.Data(DataType.SortedMap, List(Type.Unit, Type.Unit)), element(array))))
      case _ => None

  /** A text where a query is expected. Its values go to the database apart from it. */
  def sql(text: syntax.Expr.Text, scope: Scope): Expr =
    val sources = text.parts.collect { case TextPiece.Value(value) => value }
    val texts = mutable.ListBuffer("")
    for part <- text.parts do
      part match
        case TextPiece.Characters(characters) => texts(texts.length - 1) += characters
        case _: TextPiece.Value               => texts += ""
    for index <- SqlCode.hidden(texts.toList) do
      errors.report("a value in quotes or in a comment is not a value for the database. Leave out the quotes, also for a text", sources(index).span)
    val pieces = text.parts.map {
      case TextPiece.Characters(characters) => PrintPiece.Characters(characters)
      case TextPiece.Value(source) =>
        val value = infer(source, None, scope)
        if !isUnknown(value) && !SqlCode.isSql(value.tpe) then
          typer.whenKnown(for problem <- SqlCode.problem(value.tpe, isRow = false) do errors.report(problem, source.span))
        PrintPiece.Value(value)
    }
    val isBroken = pieces.exists {
      case PrintPiece.Value(value) => isUnknown(value)
      case _                       => false
    }
    if isBroken then Expr.Invalid else SqlCode.query(pieces)

  /** The text that a string with values in it stands for. */
  def format(value: syntax.Expr, scope: Scope): Expr =
    val pieces = calls.printed(value, scope)
    val isBroken = pieces.exists {
      case PrintPiece.Value(value) => isUnknown(value)
      case _                       => false
    }
    if isBroken then Expr.Invalid else Expr.Format(pieces)

  def text(value: Expr, source: syntax.Expr): Expr =
    if value.tpe.known == Type.String then value
    else if isPrintable(value, source.span) then Expr.Format(List(PrintPiece.Value(value)))
    else Expr.Invalid

  /** Reports a value that can't be written as text. */
  def isPrintable(value: Expr, span: Span): Boolean =
    if value.tpe.known == Type.Unit then errors.report("this has no value to print", span)
    // The path of `JsonPlaces` can hold one, but only what is there gets printed.
    val holdsFunction = Members.holdsFunction(value.tpe) && !JsonCode.isOwn(value.tpe, "JsonPlaces")
    val isChunked = Datasets.isChunked(value.tpe)
    if holdsFunction then errors.report("a function can't be printed", span)
    if isChunked then errors.report("a ChunkedDataset can't be printed. Use 'collect()' first, or 'take(n).collect()' for the first rows", span)
    value.tpe.known != Type.Unit && !holdsFunction && !isChunked
