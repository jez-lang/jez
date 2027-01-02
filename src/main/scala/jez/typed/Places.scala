package jez.typed

import jez.syntax
import jez.syntax.Span

/** Places that hold a value, such as elements, slices and fields, and what an assignment does to them. */
private final class Places(bodies: Bodies):
  import Bodies.*
  import bodies.*

  /** Types a name or a member that is not called. The name of a function only
    * becomes a function value where one can be needed.
    */
  def read(
      expr: syntax.Expr,
      typeArgs: Option[List[Type]],
      hint: Option[Type],
      scope: Scope,
      canBeFunction: Boolean = false
  ): Expr =
    val name = meanings.nameOf(expr)
    meanings.meaning(expr, hint, scope) match
      case Meaning.Value(value) => value
      case Meaning.Function(function, receiver, isExact) if function.params.isEmpty =>
        calls.invoke(function, receiver, isExact, typeArgs, None, expr.span, hint, scope)
      case Meaning.Create(dataCase) if dataCase.params.isEmpty => calls.create(dataCase, typeArgs, None, expr.span, hint, scope)
      case Meaning.Create(dataCase) =>
        val what = if dataCase.definition.isEnum then "a case with fields" else "a type"
        invalid(s"'$name' is $what. Create a value with parentheses", expr.span)
      // `user.toJson` and `json.as[User]` need no parentheses if they get no arguments.
      case Meaning.Function(function, receiver @ Some(_), isExact) if function.parameters.forall(_.hasDefault) && function.typeParams.exists(_.requirement.exists(needed => JsonCode.needs(needed.definition).isDefined)) =>
        calls.invoke(function, receiver, isExact, typeArgs, Some(Nil), expr.span, hint, scope)
      case Meaning.Function(function, receiver, isExact) if canBeFunction || needsFunction(hint) =>
        functionValue(function, receiver, isExact, typeArgs, expr.span, hint, scope)
      case Meaning.NewCollection(_) | Meaning.NewBytes => invalid(s"'$name' is a type. Create a value with parentheses", expr.span)
      case Meaning.Print(endsLine) if hint.exists(_.known.isInstanceOf[Type.Function]) =>
        lambda(List((None, None, expr.span)), hint, expr.span, scope) { (params, _, _) =>
          val value = Expr.Read(params.head)
          if isUnknown(value) || !newValues.isPrintable(value, expr.span) then Expr.Invalid else Expr.Print(List(PrintPiece.Value(value)), endsLine)
        }
      case Meaning.OnDataset(data, "toMap") => datasets.operation(data, "toMap", Nil, expr.span, hint, scope)
      case Meaning.OnDataset(data, "sorted") => datasets.operation(data, "sorted", Nil, expr.span, hint, scope)
      case Meaning.Function(_, _, _) | Meaning.OnDataset(_, _) | Meaning.Print(_) | Meaning.Copy(_, _) | Meaning.NewArray(_) =>
        invalid(s"'$name' is a function. Call it with parentheses", expr.span)

  private def needsFunction(hint: Option[Type]): Boolean = hint.map(_.known).exists {
    case _: Type.Function | _: Type.Open => true
    case _                               => false
  }

  def brackets(brackets: syntax.Expr.Brackets, hint: Option[Type], scope: Scope): Expr =
    brackets.typeArgs match
      case Some(typeArgs) if meanings.takesTypes(brackets.target, hint, scope) =>
        read(brackets.target, Some(typeArgs.map(typer.typeOf(_, scope.typeNames))), hint, scope)
      case _ =>
        val receiver = infer(brackets.target, None, scope)
        (brackets.index, receiver.tpe.known) match
          case (Some(places: syntax.Expr.Places), known) if known != Type.Unknown =>
            if Tensors.elementOf(known).orElse(Tensors.changeableOf(known)).isDefined then tensorPart(receiver, places, scope)
            else if brackets.typeArgs.isDefined then invalid("this takes no type arguments", brackets.span)
            else invalid("only a Tensor takes several indexes", places.span)
          case (_, Type.Unknown)                            => Expr.Invalid
          case (None, _)                                    => invalid("this takes no type arguments", brackets.span)
          case (Some(index), _) if json.steps.canStep(receiver)  => json.jsonStep(receiver, index, brackets.span, scope)
          case (Some(slice: syntax.Expr.Slice), _)          => this.slice(receiver, slice, brackets.span, scope)
          case (Some(index), Type.String)                   => Expr.Element(receiver, check(index, Type.Int, scope), Type.Char)(brackets.span)
          case (Some(index), row) if Datasets.isOfTables(row, "Row") =>
            val place = infer(index, None, scope)
            place.tpe.known match
              case Type.Unknown => Expr.Invalid
              case Type.String  => meanings.callMethod(receiver, "_named", List(place), brackets.span)
              case Type.Int     => meanings.callMethod(receiver, "_placed", List(place), brackets.span)
              case other        => invalid(s"a column of a Row has a name or an index, so this can't be ${other.show}", index.span)
          case (Some(index), Type.Data(definition, args)) if definition.isTuple =>
            index match
              case syntax.Expr.WholeNumber(value, _, _) if value >= 0 && value < args.length =>
                Expr.Field(receiver, definition.cases.head, value.toInt, args(value.toInt))
              case _ => invalid(s"the index of this tuple must be a written number from 0 to ${args.length - 1}", index.span)
          case (Some(index), _) =>
            newValues.arrayOf(receiver) match
              case Some(array) => Expr.Element(array, check(index, Type.Int, scope), newValues.elementOf(receiver.tpe).get)(brackets.span)
              case None        => operator("[]", receiver, Some(index), brackets.span, scope)

  /** `t[0, 1]` is a number, and with a slice, as in `t[0, 1:3]`, it is a tensor without the axes that have an index. */
  private def tensorPart(receiver: Expr, places: syntax.Expr.Places, scope: Scope): Expr =
    if places.places.exists(_.isInstanceOf[syntax.Expr.Slice]) then meanings.callMethod(regionOf(receiver, places, scope), "_read", Nil, places.span)
    else atPlaces(receiver, "_at", places, Nil, scope)

  /** Calls the method for this count of indexes. */
  private def atPlaces(receiver: Expr, name: String, places: syntax.Expr.Places, more: => List[Expr], scope: Scope): Expr =
    val indexes = places.places.map(check(_, Type.Int, scope))
    if indexes.exists(isUnknown) then Expr.Invalid
    else if indexes.length <= 3 then meanings.callMethod(receiver, s"$name${indexes.length}", indexes ++ more, places.span)
    else invalid(s"use '${name.replace("_", "")}' with a Vector for more than three indexes", places.span)

  /** The places that indexes and slices stand for. Nothing is copied yet. */
  private def regionOf(receiver: Expr, index: syntax.Expr, scope: Scope): Expr =
    val places = index match
      case several: syntax.Expr.Places => several.places
      case one                         => List(one)
    places.foldLeft((meanings.callMethod(receiver, "_region", Nil, index.span), 0)) {
      case ((region, axis), slice: syntax.Expr.Slice) =>
        val isWhole = slice.start.isEmpty && slice.end.isEmpty && slice.step.isEmpty
        (if isWhole then meanings.callMethod(region, "_whole", List(Expr.WholeNumber(axis, Type.Int)), slice.span)
         else meanings.callMethod(region, "_cut", Expr.WholeNumber(axis, Type.Int) :: endsOf(slice, scope), slice.span), axis + 1)
      case ((region, axis), index) => (meanings.callMethod(region, "_only", List(Expr.WholeNumber(axis, Type.Int), check(index, Type.Int, scope)), index.span), axis)
    }._1

  /** `t[0, 1] = x`, `t[:, 0] = x` and `t[1:] += x` for an `MtTensor`. */
  private def assignPart(assign: syntax.Expr.Assign, target: syntax.Expr.Brackets, scope: Scope): Expr =
    def numbersIn(index: syntax.Expr): List[syntax.Expr] = index match
      case syntax.Expr.Places(places)          => places.flatMap(numbersIn)
      case syntax.Expr.Slice(start, end, step) => List(start, end, step).flatten
      case number                              => List(number)
    def rebuilt(index: syntax.Expr, numbers: Iterator[syntax.Expr]): syntax.Expr = index match
      case syntax.Expr.Places(places)          => syntax.Expr.Places(places.map(rebuilt(_, numbers)))(using index.span)
      case syntax.Expr.Slice(start, end, step) =>
        val List(a, b, c) = List(start, end, step).map(_.map(_ => numbers.next())): @unchecked
        syntax.Expr.Slice(a, b, c)(using index.span)
      case _ => numbers.next()
    reusing(target.target :: numbersIn(target.index.get), scope) { case (owner :: numbers, inner) =>
      val index = rebuilt(target.index.get, numbers.iterator)
      val again = syntax.Expr.Brackets(owner, Some(index), None)(using target.span)
      val receiver = infer(owner, None, inner)
      def wrong(message: String) =
        if !isUnknown(receiver) then errors.report(message, target.span)
        wrongTarget(assign, inner)
      Tensors.changeableOf(receiver.tpe) match
        case None if Tensors.elementOf(receiver.tpe).isDefined => wrong("a Tensor can't be changed. Use 'toMtTensor' for one that can, or 'updated' for a single number")
        case None => wrong(if index.isInstanceOf[syntax.Expr.Slice] then "a slice can't be assigned to" else "only an MtTensor takes several indexes here")
        case Some(element) =>
          index match
            case places: syntax.Expr.Places if !places.places.exists(_.isInstanceOf[syntax.Expr.Slice]) =>
              atPlaces(receiver, "_set", places, List(check(newValue(assign, again), element, inner)), inner)
            case _ =>
              val region = regionOf(receiver, index, inner)
              val value = infer(newValue(assign, again), Some(element), inner)
              val numbers =
                if Tensors.elementOf(value.tpe).exists(inference.same(_, element)) then Some(value)
                else convert(value, element).map(scalarOf(Tensors.origin, element, _, assign.span))
              if isUnknown(value) || isUnknown(region) then Expr.Invalid
              else numbers.fold(invalid(s"this needs a Tensor[${element.show}] or one number, not ${value.tpe.show}", assign.value.span))(found => meanings.callMethod(region, "_fill", List(found), assign.span))
    }

  /** A single number for an operator with a tensor or a complex number on the other side. */
  private def scalarOf(origin: List[String], element: Type, value: Expr, span: Span): Expr =
    val made = Library.standard.function(origin, "_scalar")
    Expr.Call(made, if made.typeParams.isEmpty then Nil else List(element), None, made.parameters.zip(List(value)).map(Argument(_, _)), isExact = false)(span)

  /** An operator between a tensor and another one or a number, on either side. It is the same for complex numbers. */
  def onTensor(symbol: String, tensor: Expr, other: Expr, isLeft: Boolean, span: Span): Expr =
    val Some((element, origin)) = Tensors.mixing(tensor.tpe): @unchecked
    if isUnknown(tensor) || isUnknown(other) then Expr.Invalid
    else if methodOf(tensor.tpe, symbol).isEmpty then wrongOperand(symbol, tensor.tpe, span)
    else
      (if Tensors.mixing(other.tpe).isDefined then convert(other, tensor.tpe) else convert(other, element).map(scalarOf(origin, element, _, span))) match
        case Some(value) => if isLeft then meanings.callMethod(tensor, symbol, List(value), span) else meanings.callMethod(value, symbol, List(tensor), span)
        case None        => if isLeft then writtenNumbers.differentOperands(symbol, tensor.tpe, other.tpe, span) else writtenNumbers.differentOperands(symbol, other.tpe, tensor.tpe, span)

  private def endsOf(slice: syntax.Expr.Slice, scope: Scope): List[Expr] =
    List(slice.start, slice.end, slice.step).map { part =>
      def optional(name: String, values: List[Expr]) =
        val dataCase = DataType.Option.findCase(name).get
        Expr.Create(dataCase, List(Type.Int), dataCase.parameters.zip(values).map(Argument(_, _)))
      part.fold(optional("None", Nil))(value => optional("Some", List(check(value, Type.Int, scope))))
    }

  def slice(receiver: Expr, slice: syntax.Expr.Slice, span: Span, scope: Scope): Expr =
    val parts = endsOf(slice, scope)
    val target = if receiver.tpe.known == Type.String then meanings.withMethods(receiver) else Some(receiver)
    target.filter(found => Members.dataOf(found.tpe).exists(data => data.definition.isSequence || (data.definition eq DataType.Text) || data.definition.isLibrary && !data.definition.isCollection && Members.method(data, "_slice").isDefined)) match
      case Some(found) if slice.step.isEmpty && Members.dataOf(found.tpe).exists(_.definition eq DataType.Text) => meanings.callMethod(found, "_between", parts.take(2), span)
      case Some(found) => meanings.callMethod(found, "_slice", parts, span)
      case None        => wrongOperand("[:]", receiver.tpe, span)

  def assign(assign: syntax.Expr.Assign, scope: Scope): Expr = json.jsonRoot(assign.target, scope).fold(assignPlace(assign, scope))(json.assignJson(assign, _, scope))

  private def assignPlace(assign: syntax.Expr.Assign, scope: Scope): Expr = assign.target match
    case target @ syntax.Expr.Name(name) if scope.names.get(name).exists(!_.isInstanceOf[Entry.Column]) =>
      meanings.variable(name, target.span, scope.names(name)) match
        case None => wrongTarget(assign, scope)
        case Some(variable) =>
          for notes <- typer.notes do notes.use(variable, target.span, Notes.Position.Last, Some(variable.tpe))
          if !variable.mutable then errors.report(s"'$name' can't be changed. Only an 'mt' can", target.span)
          else if scope.outside(variable) then
            errors.report(s"a function can't change '$name', because it is defined outside it", target.span)
          Expr.Assign(variable, check(newValue(assign, target), variable.tpe, scope))
    case target @ syntax.Expr.Name(name) =>
      meanings.meaning(target, None, scope) match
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
    case target @ syntax.Expr.Brackets(_, Some(_: (syntax.Expr.Places | syntax.Expr.Slice)), _) => assignPart(assign, target, scope)
    case target @ syntax.Expr.Brackets(owner, Some(index), _) =>
      reusing(List(owner, index), scope) { case (List(owner, index), inner) =>
        val again = syntax.Expr.Brackets(owner, Some(index), None)(using target.span)
        val receiver = infer(owner, None, inner)
        def method = operatorMethod("[]=", receiver, assign.span)
        (if meanings.isBuiltIn("[]=", receiver.tpe) then None else method) match
          case None if changeableArray(receiver).isDefined =>
            val element = newValues.elementOf(receiver.tpe).get
            Expr.ChangeElement(changeableArray(receiver).get, check(index, Type.Int, inner), check(newValue(assign, again), element, inner))(target.span)
          case None if receiver.tpe.known == Type.String =>
            errors.report("the characters of a String can't be changed", target.span)
            wrongTarget(assign, inner)
          case Some(_) if assign.operator.isDefined && isMtMap(receiver.tpe) =>
            val Type.Data(_, List(keyType, valueType)) = receiver.tpe.known: @unchecked
            val key = check(index, keyType, inner)
            if isUnknown(key) then wrongTarget(assign, inner)
            else
              // One search is enough for reading the value and writing the new one.
              val (findsPlace, place) = named(meanings.callMethod(receiver, "_indexOf", List(key), target.span))
              val (reads, old) = named(meanings.callMethod(receiver, "_valueAt", List(place), target.span))
              val Expr.Read(variable) = old: @unchecked
              val name = s"${hidden}old"
              val changed = check(newValue(assign, syntax.Expr.Name(name)(using target.span)), valueType, inner.copy(names = inner.names + (name -> Entry.Defined(variable))))
              if isUnknown(changed) then Expr.Invalid
              else Expr.Block(findsPlace ++ reads, meanings.callMethod(receiver, "_putBack", List(place, key, changed), assign.span))
          case Some((method, target)) =>
            val args = List(index, newValue(assign, again)).map(value => syntax.Argument(None, value, spread = false)(using value.span))
            calls.invoke(method, Some(target), isExact = false, None, Some(args), assign.span, None, inner)
          case None =>
            if !isUnknown(receiver) then errors.report(s"'[]=' doesn't work on ${receiver.tpe.show}", target.span)
            wrongTarget(assign, inner)
      }
    case target =>
      if !isUnknown(infer(target, None, scope)) then errors.report("this can't be assigned to", target.span)
      wrongTarget(assign, scope)

  private def isMtMap(tpe: Type): Boolean = tpe.known match
    case Type.Data(DataType.MtMap, _) => true
    case _                            => false

  private def changeableArray(value: Expr): Option[Expr] = value.tpe.known match
    case Type.Data(DataType.Array | DataType.MtVector, _) => newValues.arrayOf(value)
    case _                                                => None

  /** Still finds the errors in the new value. */
  private def wrongTarget(assign: syntax.Expr.Assign, scope: Scope): Expr =
    infer(assign.value, Some(Type.Unknown), scope): Unit
    Expr.Invalid

  /** What an assignment writes. For `target += value`, that is `target + value`. */
  def newValue(assign: syntax.Expr.Assign, target: syntax.Expr): syntax.Expr =
    assign.operator.fold(assign.value)(syntax.Expr.Infix(target, _, assign.value)(using assign.span))

  private def isType(expr: syntax.Expr, scope: Scope): Boolean = expr match
    case syntax.Expr.Name(name) => meanings.isTypeName(name, scope)
    case _                      => false

  /** Evaluates parts of a target once, and lets `use` name them as often as it needs. */
  private def reusing(parts: List[syntax.Expr], scope: Scope)(use: PartialFunction[(List[syntax.Expr], Scope), Expr]): Expr =
    val setup = List.newBuilder[Statement]
    var names = scope.names
    val again = parts.zipWithIndex.map { (part, index) =>
      if writtenNumbers.isWritten(part) then part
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
    case Expr.ReadValue(value, _) =>
      errors.report(s"'${value.name}' can't be changed, because it is defined outside a function", target.span)
      wrongTarget(assign, scope)
    case other =>
      if !isUnknown(other) then errors.report("this can't be assigned to", target.span)
      wrongTarget(assign, scope)
