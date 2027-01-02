package jez.typed

import jez.syntax
import jez.syntax.Span

/** Finds out what a name stands for: a variable, a definition, or a member of a value, also one from an extension. */
private final class Meanings(bodies: Bodies):
  import Bodies.*
  import bodies.*

  /** Finds out what a name or a member refers to. Reports what doesn't exist.
    * If `hint` is an enum, its cases can be named without it.
    */
  def meaning(expr: syntax.Expr, hint: Option[Type], scope: Scope): Meaning = typer.notes match
    case None => meaningOf(expr, hint, scope)
    case Some(notes) =>
      expr match
        case syntax.Expr.Name(name) if notes.isMarked(name) => notes.offer(completions.visible(name, hint, scope))
        case _                                              => ()
      val result = meaningOf(expr, hint, scope)
      if expr.isInstanceOf[syntax.Expr.Name | syntax.Expr.Select] then
        result match
          case Meaning.Value(value)             => for what <- definitionOf(value) do notes.use(what, expr.span, Notes.Position.Last, Some(value.tpe))
          case Meaning.Function(function, _, _) => notes.use(function, expr.span, Notes.Position.Last)
          case Meaning.Create(dataCase)         => notes.use(dataCase.defined, expr.span, Notes.Position.Last)
          case Meaning.NewCollection(data)      => notes.use(data, expr.span, Notes.Position.Last)
          case _                                => ()
      result

  /** The definition that a value reads. */
  private def definitionOf(value: Expr): Option[AnyRef] = value match
    case Expr.Read(variable)                      => Some(variable)
    case Expr.CallValue(Expr.Read(variable), _, _) => Some(variable)
    case Expr.ReadValue(value, _)                 => Some(value)
    case Expr.ReadObject(_, field, _)             => Some(field)
    case Expr.Field(_, dataCase, index, _)        => Some(dataCase.parameters(index).variable)
    case Expr.Create(dataCase, _, Nil, _)         => Some(dataCase.defined)
    case _                                        => None

  lazy val completions = Completions(bodies, typer, types, functions, values, extensions)

  private def meaningOf(expr: syntax.Expr, hint: Option[Type], scope: Scope): Meaning = expr match
    case syntax.Expr.Name(name) =>
      def ownMember = scope.self.flatMap(self => member(Expr.Read(self), name, expr.span, scope))
      def neededCase = hint.flatMap(caseOf(_, name)).map(Meaning.Create(_))
      def ownCase = scope.owner.filter(_.isEnum).flatMap(_.findCase(name)).map(Meaning.Create(_))
      def ownCompanion =
        if scope.self.isDefined || scope.unfinished.isDefined then None else scope.owner.flatMap(inCompanion(_, name, expr.span, scope))
      def imported = typer.memberOf(name).map((owner, member) => meaning(syntax.Expr.Select(syntax.Expr.Name(owner)(using expr.span), member)(using expr.span), hint, scope))
      def single = types.get(name).filter(_.isObject).map(data => Meaning.Value(Expr.Create(data.cases.head, Nil, Nil, expr.span)))
      def function = functions.get(name).map(Meaning.Function(_, None, isExact = false))
      def fileValue = values.get(name).map { value =>
        val tpe = typer.valueType(value, expr.span)
        Meaning.Value(if tpe.known == Type.Unknown then Expr.Invalid else Expr.ReadValue(value, tpe))
      }
      def record = types.get(name).filter(data => (data.isRecord || data.isClass) && (data.isLibrary == typer.isLibrary || data.isImported || data.isFuture || data.isShared || data.isChannel)).map { data =>
        // Some types of the library check what a program creates.
        data.companion.get("_create").filter(_ => !typer.isLibrary && data.isLibrary).fold(Meaning.Create(data.cases.head))(Meaning.Function(_, None, isExact = false))
      }
      def collection = types.get(name).filter(data => (DataType.writable(data) || (data eq DataType.MtPriorityQueue)) && !typer.isLibrary).map(Meaning.NewCollection(_))
      def isOwnCase = types.values.exists(data => data.isEnum && !data.isLibrary && data.findCase(name).isDefined)
      def libraryCase =
        if isOwnCase then None
        else DataType.Option.findCase(name).orElse(DataType.Result.findCase(name)).orElse(DataType.List.findCase(name).filter(_ => name == "Nil")).map(Meaning.Create(_))
      def tooEarly = scope.unfinished.flatMap(_ => scope.owner).flatMap(owner => Members.method(owner.self, name)).map { _ =>
        Meaning.Value(invalid(s"'$name' can't be used before every field has a value", expr.span))
      }
      scope.names.get(name) match
        case Some(Entry.Column(value)) => Meaning.Value(value)
        case Some(Entry.Function(signature)) => Meaning.Function(signature, None, isExact = false)
        case Some(Entry.OnDemand(variable)) =>
          Meaning.Value(variable.tpe.known match
            case Type.Function(_, result) => Expr.CallValue(Expr.Read(variable), Nil, result)
            case _                        => Expr.Invalid
          )
        case Some(entry) => Meaning.Value(variable(name, expr.span, entry).fold(Expr.Invalid)(Expr.Read(_)))
        case None =>
          ownMember.orElse(tooEarly).orElse(neededCase).orElse(ownCase).orElse(ownCompanion).orElse(function).orElse(fileValue).orElse(single).orElse(record).orElse(imported).orElse(collection).orElse(libraryCase).getOrElse {
            if name == "print" || name == "printil" then Meaning.Print(endsLine = name == "print")
            else if Bodies.openFunctions(name) && !typer.isLibrary then Meaning.Function(Library.standard.function(name), None, isExact = false)
            else if name == "Bytes" then Meaning.NewBytes
            else if types.contains(name) || typer.isAlias(name) then Meaning.Value(invalid(s"'$name' is a type, not a value", expr.span))
            else if typer.isOwnUnit(name) then Meaning.Value(invalid(s"'$name' is a unit, so it needs a number, as in '1 $name'", expr.span))
            else Meaning.Value(undefined(name, hint, expr.span))
          }

    case syntax.Expr.Select(target, name) if isArrayName(target, scope) && (name == "fill" || name == "tabulate") => Meaning.NewArray(name)
    case syntax.Expr.Select(target @ syntax.Expr.Name(typeName), name) if isTypeName(typeName, scope) && !types(typeName).isObject =>
      val data = types(typeName)
      for notes <- typer.notes do
        notes.use(data, target.span, Notes.Position.Last)
        if notes.isMarked(name) then notes.offer(completions.static(data, scope))
      val dataCase = if data.isEnum then data.findCase(name) else None
      def values = Option.when(name == "values" && data.isEnum && (!data.isLibrary || data.isImported || JsonCode.hasOnlyNames(data)))(Meaning.Value(valuesOf(data, expr.span)))
      dataCase.map(Meaning.Create(_)).orElse(Option.when(!isHidden(data, name))(inCompanion(data, name, expr.span, scope)).flatten).orElse(values).getOrElse {
        Meaning.Value(invalid(s"'$typeName' has no '$name'", expr.span))
      }

    case syntax.Expr.Select(syntax.Expr.Name("Bytes"), name) if !scope.names.contains("Bytes") && !functions.contains("Bytes") && !values.contains("Bytes") =>
      DataType.Bytes.companion.get(name).filter(_ => !name.startsWith("_") || typer.isLibrary) match
        case Some(function) => Meaning.Function(function, None, isExact = false)
        case None           => Meaning.Value(invalid(s"'Bytes' has no '$name'", expr.span))

    case syntax.Expr.Select(target: syntax.Expr.Super, name) => replaced(target, name, scope)

    case syntax.Expr.Select(target, name) =>
      // `parallel` is no value of its own, but says how to do what comes after it.
      val spread = target match
        case syntax.Expr.Select(source, "parallel") if !typer.isLibrary && !isTypeOf(source, scope) => Some(infer(source, None, scope)).filter(value => isUnknown(value) || canSpread(value.tpe))
        case _                                                                                       => None
      val receiver = spread.getOrElse(infer(target, None, scope))
      for notes <- typer.notes if notes.isMarked(name) && !isUnknown(receiver) do notes.offer(completions.members(receiver.tpe, scope))
      if isUnknown(receiver) then Meaning.Value(Expr.Invalid)
      else if spread.isDefined then
        if parallel.contains(name) then Meaning.Function(calls.collectionMethod(s"_parallel${name.capitalize}"), Some(receiver), isExact = false)
        else Meaning.Value(invalid(s"'parallel' has no '$name', only ${parallel.init.mkString(", ")} and ${parallel.last}", expr.span))
      else if name == "parallel" && canSpread(receiver.tpe) then
        Meaning.Value(invalid("'parallel' needs an operation after it, such as in 'xs.parallel.map(f)'", expr.span))
      else
        val conversion =
          if receiver.tpe.isNumeric && name == "toDecimal" then return Meaning.Value(writtenNumbers.asExact(receiver, target, expr.span))
          else if receiver.tpe.isNumeric then conversions.get(name)
          else if receiver.tpe.known == Type.Char && name == "toInt" then Some(Type.Int)
          else None
        conversion.map(tpe => Meaning.Value(Expr.Convert(receiver, tpe)(expr.span)))
          .orElse(member(receiver, name, expr.span, scope))
          .orElse(Option.when(name == "size" && receiver.tpe.known == Type.String)(Meaning.Value(Expr.Size(receiver))))
          .orElse(Option.when(name == "toString")(Meaning.Value(newValues.text(receiver, target))))
          .orElse(withMethods(receiver).flatMap(member(_, name, expr.span, scope)))
          .orElse(extended(receiver, name, expr.span).map((method, value) => Meaning.Function(method, Some(value), isExact = false)))
          .orElse(Option.when(json.steps.canStep(receiver) && !name.startsWith("_"))(Meaning.Value(json.steps.key(receiver, Expr.Text(name)))))
          .getOrElse(Meaning.Value(unknownMember(name, expr.span)(Datasets.needsAll(receiver.tpe, name).getOrElse(s"${receiver.tpe.show} has no member '$name'"))))

    case _ => Meaning.Value(infer(expr, None, scope))

  /** A function or a value in the companion of a type. */
  private def inCompanion(data: DataType, name: String, span: Span, scope: Scope): Option[Meaning] =
    data.companion.get(name).map(Meaning.Function(_, None, isExact = false)).orElse(data.values.get(name).map(valueIn(data, _, name, span, scope)))

  /** Reads a value of an object or a companion. */
  private def valueIn(data: DataType, value: FileValue, name: String, span: Span, scope: Scope): Meaning =
    if value.isPrivate && !scope.owner.contains(data) then errors.report(s"'$name' is private", span)
    val tpe = typer.valueType(value, span)
    Meaning.Value(if tpe.known == Type.Unknown then Expr.Invalid else Expr.ReadValue(value, tpe))

  private val parallel = Vector("map", "filter", "flatMap", "reduce", "sum", "count", "foreach")

  /** Whether `parallel` can stand after a value of this type. */
  private def canSpread(tpe: Type): Boolean =
    newValues.elementOf(tpe).isDefined && !Members.dataOf(tpe).exists(_.definition eq DataType.Dataset) && extensions("parallel").flatten.isEmpty

  private def isTypeOf(expr: syntax.Expr, scope: Scope): Boolean = expr match
    case syntax.Expr.Name(name) => isTypeName(name, scope)
    case _                      => false

  /** `Color.values`. */
  private def valuesOf(data: DataType, span: Span): Expr =
    data.cases.find(_.params.isDefined) match
      case Some(one) => invalid(s"'${data.name}' has no 'values', because '${one.name}' has fields", span)
      case None =>
        // Without fields, nothing says what a type parameter stands for.
        val typeArgs = data.typeParams.map(inference.open(_, span))
        val tpe = Type.Data(data, typeArgs)
        Expr.FromArray(Expr.MakeArray(tpe, data.cases.map(Expr.Create(_, typeArgs, Nil, span))), Type.Data(DataType.Vector, List(tpe)))

  private def isArrayName(name: syntax.Expr, scope: Scope): Boolean = name match
    case syntax.Expr.Name(name @ DataType.Array.name) => isTypeName(name, scope)
    case _                                            => false

  /** A value of a basic type as the data of the library that has its methods. */
  def withMethods(value: Expr): Option[Expr] =
    methodsOf(value.tpe).map(data => Expr.Create(data.cases.head, Nil, List(Argument(data.cases.head.parameters.head, value))))

  def methodsOf(tpe: Type): Option[DataType] = tpe.known match
    case Type.String => Some(DataType.Text)
    case Type.Char   => Some(DataType.Character)
    case Type.Int    => Some(DataType.Whole)
    case Type.Data(DataType.Vector, List(element)) if element.known == Type.Byte => Some(DataType.Bytes)
    case _           => None

  def extensionOf(method: Signature): Option[Extension] = method.place match
    case Place.Extended(extension) => Some(extension)
    case _                         => None

  /** Whether an extension is for a type. With `strictly`, its type parameters must also extend what they require. */
  def fits(extension: Extension, tpe: Type, strictly: Boolean): Boolean =
    tpe.known match
      case _: Type.Open | Type.Unknown => false
      case found =>
        inference.trying {
          val opens = extension.typeParams.map(Type.Open(_))
          val target = extension.target.replace(extension.typeParams.zip(opens).toMap)
          val isFor = inference.same(target, found) || (target match
            case needed: Type.Data if needed.definition.isTrait => Members.as(found, needed.definition).exists(inference.same(_, needed))
            case _                                              => false
          )
          isFor && (!strictly || opens.forall(open => open.param.requirement.forall(needed => Members.meets(open.known, needed.definition))))
        }

  /** The method that a type of the library gets from a trait of the program that this file knows. */
  private def fromTrait(tpe: Type, name: String): Option[Signature] =
    if typer.isLibrary then None
    else
      types.values.iterator.filter(one => one.isTrait && one.added.nonEmpty).flatMap(Members.as(tpe, _))
        .flatMap(Members.method(_, name)).map(_.signature).find(!_.isPrivate)

  def hasExtension(tpe: Type, name: String): Boolean =
    fromTrait(tpe, name).isDefined || extensions(name).flatten.flatMap(extensionOf).exists(fits(_, tpe, strictly = false))

  /** Finds the method of an extension for a value, which it returns as the type that the extension names. */
  def extended(receiver: Expr, name: String, span: Span): Option[(Signature, Expr)] =
    def fitting(strictly: Boolean) =
      extensions(name).map(_.filter(method => extensionOf(method).exists(fits(_, receiver.tpe, strictly)))).find(_.nonEmpty)
    fromTrait(receiver.tpe, name).map(_ -> receiver).orElse(fitting(strictly = true).orElse(fitting(strictly = false)).map { found =>
      def target(method: Signature) = extensionOf(method).get.target
      // One for a `Circle` comes before one for every `Shape`.
      val closest = found.filter(one => found.forall(other => fits(extensionOf(other).get, target(one), strictly = false)))
      if closest.length != 1 then
        val several = if closest.isEmpty then found else closest
        val targets = several.map(target(_).show).distinct
        val reason = if targets.length > 1 then s"extensions of ${targets.init.mkString(", ")} and ${targets.last}" else s"several extensions of ${targets.head}"
        errors.report(s"${reason} have '${shownName(name)}', so it isn't clear which one is meant", span)
      val method = closest.headOption.getOrElse(found.head)
      val extension = extensionOf(method).get
      val opens = extension.typeParams.map(inference.open(_, span))
      method -> convert(receiver, extension.target.replace(extension.typeParams.zip(opens).toMap)).get
    })

  /** Whether an operator works on a type without a method for it. */
  def isBuiltIn(symbol: String, tpe: Type): Boolean = symbol match
    case "==" | "!="           => true
    case Bodies.negation       => tpe.isNumeric && tpe.known != Type.ULong
    case "+"                   => tpe.isNumeric || tpe.known == Type.String
    case "[]"                  =>
      tpe.known match
        case Type.String | Type.Data(DataType.Array | DataType.Vector | DataType.MtVector, _) => true
        case Type.Data(definition, _)                                                          => definition.isTuple
        case _                                                                                 => false
    case "[]="                 =>
      tpe.known match
        case Type.String | Type.Data(DataType.Array | DataType.MtVector, _) => true
        case _                                                              => false
    case _ if arithmetic.contains(symbol)  => if arithmetic(symbol).isOnBits || arithmetic(symbol).isShift then tpe.holdsWhole else tpe.isNumeric
    case _ if comparisons.contains(symbol) => tpe.isOrdered || calls.extendsOrdered(tpe)
    case _                                 => false

  /** Whether a type has a member, so that nothing would ever use an extension's method with this name. */
  def alreadyHas(tpe: Type, name: String): Boolean =
    def isSpecial = tpe.known match
      case Type.String                        => name == "size"
      case Type.Char                          => name == "toInt"
      case Type.Data(DataType.Array, _)       => name == "size"
      case Type.Data(DataType.Dataset, _)     => Datasets.operations(name)
      case Type.Data(DataType.ChunkedDataset, _) => Datasets.chunkedOperations(name)
      case known                              => known.isNumeric && (conversions.contains(name) || name == "toDecimal")
    def inData = Members.dataOf(tpe).orElse(methodsOf(tpe).map(_.self)).exists { data =>
      !isHidden(data.definition, name) && hasMember(data, name) && !(name == "copy" && data.definition.isLibrary)
    }
    tpe.known != Type.Unknown && (name == "toString" || isSpecial || isBuiltIn(name, tpe) || inData)

  /** Calls a method of the library with typed arguments. */
  def callMethod(receiver: Expr, name: String, args: List[Expr], span: Span): Expr =
    val method = Members.method(Members.dataOf(receiver.tpe).get, name).get.signature
    Expr.Call(method, Members.ownerArguments(receiver.tpe, method), Some(receiver), method.parameters.zip(args).map(Argument(_, _)), isExact = false)(span)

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

  /** Whether nothing in the program has this name. What it imports from the library doesn't count. */
  def isFree(name: String, scope: Scope): Boolean =
    !scope.names.contains(name) && !functions.get(name).exists(_.isLibrary == typer.isLibrary) && !values.contains(name) && !scope.self.exists(self => hasMember(self.tpe, name))

  /** Whether a name stands for a function that the program imports from the library. */
  def isFromLibrary(name: String, scope: Scope): Boolean = isFree(name, scope) && functions.contains(name)

  /** Whether a name from outside of functions stands for a function or a function value. */
  def isFunctionName(name: String, span: Span): Boolean =
    functions.contains(name) || values.get(name).exists(typer.valueType(_, span).known.isInstanceOf[Type.Function])

  /** Whether a name refers to a type of the file, which something can hide. */
  def isTypeName(name: String, scope: Scope): Boolean =
    types.contains(name) && !scope.names.contains(name) && !functions.contains(name) && !values.contains(name)
      && !scope.self.exists(self => hasMember(self.tpe, name))

  def hasMember(tpe: Type, name: String): Boolean = Members.dataOf(tpe).exists { data =>
    val definition = data.definition
    definition.fields.exists(_.name == name) || definition.isObject && definition.values.contains(name) || Members.method(data, name).isDefined
      || definition.isRecord && !definition.isObject && (name == "copy" || definition.cases.head.parameters.exists(_.name == name))
  }

  def member(receiver: Expr, name: String, span: Span, scope: Scope): Option[Meaning] = Members.dataOf(receiver.tpe).flatMap { data =>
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
    val isOperation = definition match
      case DataType.Dataset        => Datasets.operations(name)
      case DataType.Grouped        => Set("agg", "toMap")(name)
      case DataType.ChunkedDataset => Datasets.chunkedOperations(name) || name == "sorted"
      case DataType.ChunkedGroups  => name == "agg"
      case _                       => SqlQueries.isOperation(definition, name)
    if isOperation && !typer.isLibrary then Some(Meaning.OnDataset(receiver, name))
    else if (definition eq DataType.Array) && name == "size" then Some(Meaning.Value(Expr.Size(receiver)))
    else if isHidden(definition, name) then None
    else
      recordField.orElse(objectField)
        .orElse(definition.values.get(name).filter(_ => definition.isObject).map(valueIn(definition, _, name, span, scope)))
        .orElse(Members.method(data, name).map(found => Meaning.Function(found.signature, Some(receiver), isExact = false)))
        .orElse(Option.when(name == "copy" && definition.isRecord && !definition.isObject && !definition.isLibrary)(Meaning.Copy(receiver, data)))
  }

  /** Whether a record of the library has fields that only the library uses. */
  def hidesContent(record: DataType): Boolean =
    record.isLibrary && (!record.isImported || record.cases.head.parameters.exists(_.variable.name.startsWith("_")))

  /** Whether a program can't use a member of a type of the library. */
  def isHidden(definition: DataType, name: String): Boolean =
    definition.isLibrary && !typer.isLibrary && (name.startsWith("_") || (definition eq DataType.Dataset) && !Datasets.visible(name) || definition.isUnordered && Bodies.needsPositions(name))

  def variable(name: String, span: Span, entry: Entry): Option[Variable] = entry match
    case Entry.Defined(variable) => Some(variable)
    case Entry.Broken            => None
    case Entry.Unfinished =>
      errors.report(s"'$name' can change, so a function can't use it before every field has a value", span)
      None
    case Entry.Later =>
      errors.report(s"'$name' is used before it is defined", span)
      None
    case Entry.Unusable(reason) =>
      errors.report(reason, span)
      None
    case Entry.Window(_, _) =>
      errors.report(s"'$name' is a window, which can only be used in 'over'", span)
      None
    case Entry.Function(_) =>
      errors.report(s"'$name' is a function, so it can't be assigned to", span)
      None
    case Entry.OnDemand(_) =>
      errors.report(s"'$name' can't be changed. Only an 'mt' can", span)
      None
    case Entry.Column(_) => None

  /** The case with this name, if the type is an enum that has it. */
  def caseOf(tpe: Type, name: String): Option[DataCase] = tpe.known match
    case Type.Data(definition, _) if definition.isEnum => definition.findCase(name)
    case _                                                => None

  private def unknownMember(name: String, span: Span)(message: String): Expr =
    for notes <- typer.notes do notes.undefined += Notes.Undefined(name, span, isMember = true)
    invalid(message, span)

  def undefined(name: String, hint: Option[Type], span: Span): Expr =
    val cases = if typer.isAmbiguous(name) then Nil else types.values.filter(data => data.isEnum && !data.isLibrary).flatMap(_.findCase(name)).map(one => s"'${one.fullName}'").toList.sorted
    if cases.nonEmpty then
      // After an error, nothing is known about the type that is needed here.
      if hint.exists(_.known == Type.Unknown) then Expr.Invalid
      else
        for notes <- typer.notes; one <- cases do notes.replacements += Notes.Replacement(s"Write $one", span, one.stripPrefix("'").stripSuffix("'"))
        invalid(s"'$name' needs the name of its enum here. Write ${cases.mkString(" or ")}", span)
    else
      val message = if Bodies.inTests(name) then s"'$name' can only be called in a function with '@test'" else if name == "inject" then Bodies.injectForm else if Bodies.quantifiers.contains(name) then s"'$name' only works on one side of a comparison, as in ${Bodies.quantifierForm(name)}" else s"'$name' is not defined"
      typer.undefined(name, message, span)
      Expr.Invalid

  /** The name as the source has it. */
  def nameOf(expr: syntax.Expr): String = expr match
    case syntax.Expr.Name(name)        => name
    case syntax.Expr.Select(_, name)   => name
    case _                             => "this"

  /** Whether brackets after this expression hold types, and not an index. */
  def takesTypes(target: syntax.Expr, hint: Option[Type], scope: Scope): Boolean = target match
    case syntax.Expr.Name("_room" | "_zero" | "_hasRank" | "_isText" | "_unitName" | "_columns" | "_canShare" | "_isDecimal" | "_isPlain" | "_isFloat" | "_tooBig" | "_convert" | "_writeJson" | "_readJson" | "_checkJson" | "_readJsonKey" | "_makeJson" | "_takeJson" | "_absentJson" | "_shapeJson" | "_schemaJson" | "_schemaPart" | "_schemaAvro" | "_sqlFields" | "_sqlTable" | "_sqlValues" | "_readRow" | "_writeRow") if typer.isLibrary => true
    case syntax.Expr.Name(name) if scope.names.contains(name) =>
      scope.names(name) match
        case Entry.Function(function) => function.params.isDefined || function.ownTypeParams.nonEmpty
        case _                        => false
    case syntax.Expr.Name(name) =>
      {
        def ownMethod = scope.self.flatMap(self => Members.dataOf(self.tpe)).flatMap(Members.method(_, name))
        scope.self.filter(self => hasMember(self.tpe, name)) match
          case Some(_) => ownMethod.exists(_.signature.ownTypeParams.nonEmpty)
          case None =>
            val function = scope.owner.filter(_ => scope.self.isEmpty).flatMap(_.companion.get(name)).orElse(functions.get(name))
            function.fold(!values.contains(name) && (types.contains(name) || name == "Bytes" || name == "inject" && isFree(name, scope)) || hint.exists(caseOf(_, name).isDefined) || scope.owner.exists(_.findCase(name).isDefined))(f => f.params.isDefined || f.ownTypeParams.nonEmpty)
      }
    case syntax.Expr.Select(syntax.Expr.Name(typeName), _) if isTypeName(typeName, scope) => true
    case syntax.Expr.Select(target, name) =>
      // Only methods with type parameters of their own take types. The receiver is typed again later.
      types.values.exists(_.methods.get(name).exists(_.ownTypeParams.nonEmpty)) || extensions(name).flatten.exists(_.ownTypeParams.nonEmpty)
    case _ => false
