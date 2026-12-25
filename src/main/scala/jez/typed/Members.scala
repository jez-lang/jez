package jez.typed

import jez.syntax.{ParamKind, Variance}

/** Finds the traits that a type extends, and what it gets from them. */
object Members:

  /** The definition whose members a value of this type has. For a type
    * parameter, that is the trait it requires.
    */
  def dataOf(tpe: Type): Option[Type.Data] = tpe.known match
    case data: Type.Data   => Some(data)
    case Type.Param(param) => param.requirement
    case _                 => None

  /** All traits that a type extends, each with its type arguments. */
  def ancestors(data: Type.Data): List[Type.Data] =
    val types = data.definition.typeParams.zip(data.args).toMap
    data.definition.parents.flatMap { parent =>
      val actual = Type.Data(parent.definition, parent.args.map(_.replace(types)))
      actual :: ancestors(actual)
    }.appendedAll(if data.definition.isTrait then Nil else data.definition.added.flatMap(traitsFrom(_, data))).distinct

  /** How a type sees `definition`, if it is the same or extends it. */
  def as(tpe: Type, definition: DataType): Option[Type.Data] =
    dataOf(tpe).flatMap(data => (data :: ancestors(data)).find(_.definition eq definition))
      .orElse(definition.added.iterator.flatMap(traitsFrom(_, tpe)).find(_.definition eq definition))

  /** Whether a value of one type fits the other because of traits, and of `in` and `out` marks. */
  def isSpecial(tpe: Type, general: Type): Boolean = (tpe.known, general.known) match
    case (Type.Function(params, result), Type.Function(others, otherResult)) =>
      params.length == others.length && others.zip(params).forall(isSpecial(_, _)) && isSpecial(result, otherResult)
    case (found, needed: Type.Data) =>
      as(found, needed.definition).exists { data =>
        data.args.zip(needed.args).zip(needed.definition.typeParams).forall { case ((arg, other), param) =>
          param.variance match
            case Variance.Out   => isSpecial(arg, other)
            case Variance.In    => isSpecial(other, arg)
            case Variance.Exact => isSame(arg, other)
        }
      }
    case (found, needed) => found == needed

  private def isSame(first: Type, second: Type): Boolean = first.replace(Map.empty) == second.replace(Map.empty)

  /** A class whose objects would have to be copied to use a value as a more general type. */
  def fixed(tpe: Type, general: Type): Option[Type.Data] =
    val seen = scala.collection.mutable.Set.empty[(Type, Type)]
    def visit(tpe: Type, general: Type): Option[Type.Data] = (tpe.replace(Map.empty), general.replace(Map.empty)) match
      case (a, b) if a == b || !seen.add(a -> b) => None
      case (_, data: Type.Data) if data.definition.isTrait => None
      case (Type.Function(params, result), Type.Function(others, otherResult)) =>
        others.zip(params).flatMap(visit(_, _)).headOption.orElse(visit(result, otherResult))
      case (data @ Type.Data(definition, args), Type.Data(_, others)) =>
        if definition.isClass then Some(data)
        else if definition.isCollection && !(definition eq DataType.Lazy) || (definition eq DataType.Array) then args.zip(others).flatMap(visit(_, _)).headOption
        else definition.cases.flatMap(one => one.fieldTypes(args).zip(one.fieldTypes(others))).flatMap(visit(_, _)).headOption
      case _ => None
    visit(tpe, general)

  /** What an extension's type parameters stand for in a type, if the extension adds its traits to that. */
  private def matched(added: Added, tpe: Type): Option[Map[TypeParam, Type]] =
    val found = parts(added.target, tpe).view.mapValues(_.replace(Map.empty)).toMap
    def fits = added.target.replace(found) == tpe.replace(Map.empty)
    def isMet(param: TypeParam) = param.requirement.forall(needed => meets(found(param), needed.definition))
    Option.when(added.params.forall(found.contains) && fits && added.params.forall(isMet))(found)

  /** The traits that an extension adds to a type. */
  private def traitsFrom(added: Added, tpe: Type): List[Type.Data] =
    matched(added, tpe).toList.flatMap(found => added.traits.map(one => Type.Data(one.definition, one.args.map(_.replace(found)))))

  /** Whether a type fits what a type parameter requires. */
  def meets(tpe: Type, needed: DataType): Boolean = as(tpe, needed).isDefined || (tpe.known match
    case _: Type.Open => true
    case known =>
      needed match
        case DataType.Ordered => known.isOrdered
        case DataType.Number  => known.isNumber
        case DataType.Integer => known.isWhole && !known.isUnsigned
        case DataType.Decimal => known.isDecimal
        case other            => JsonCode.needs(other).isDefined && JsonCode.message(other, known).isEmpty
  )

  /** What a type has for a trait's method, with the arguments for the first type parameters of that. */
  def implementation(tpe: Type, owner: DataType, name: String): Option[(Signature, List[Type])] =
    val own = dataOf(tpe).filterNot(_.definition.isLibrary)
    val fitting = (own.fold(Nil)(_.definition.added) ++ owner.added).iterator
      .filter(_.traits.exists(_.definition eq owner)).flatMap(one => matched(one, tpe).map(one -> _)).nextOption()
    val fromExtension = fitting.flatMap((one, found) => one.methods.get(name).map(_ -> one.params.map(found)))
    def ofType = dataOf(tpe).flatMap(method(_, name)).map(found => found.signature -> ownerArguments(tpe, found.signature))
    def default = fitting.flatMap((one, _) => traitsFrom(one, tpe).flatMap(method(_, name)).find(_.signature.isFinished))
      .map(found => found.signature -> (tpe.known :: found.owner.args))
    fromExtension.orElse(if own.isDefined then ofType else default.orElse(ofType))

  /** A method, with the type or trait that defines it. */
  final case class Method(signature: Signature, owner: Type.Data)

  /** A type in the signature of a method, with the arguments of the method's owner. */
  def asSeen(tpe: Type, method: Method): Type =
    tpe.replace(method.owner.definition.typeParams.zip(method.owner.args).toMap)

  def parameters(method: Method): List[Type] = method.signature.parameters.map(p => asSeen(p.variable.tpe, method))
  def result(method: Method): Type = asSeen(method.signature.result, method)

  /** The method as it is written in jez. */
  def show(method: Method): String =
    val params = method.signature.params.fold("") { params =>
      params.zip(parameters(method)).map((param, tpe) => s"${param.name}: ${written(param, tpe)}").mkString("(", ", ", ")")
    }
    s"fn ${Bodies.shownName(method.signature.name)}$params: ${result(method).show}"

  private def written(param: Parameter, tpe: Type): String = (param.kind, tpe.known) match
    case (ParamKind.Repeated, Type.Data(_, List(element))) => s"${element.show}*"
    case (ParamKind.OnDemand, Type.Function(_, result))    => s"=> ${result.show}"
    case _                                                 => tpe.show

  /** The methods with this name in the type's traits, without those that another one of them replaces. */
  def inherited(data: Type.Data, name: String): List[Method] = inherited(ancestors(data), name)

  /** The same for some traits, together with all that they extend. */
  def inherited(traits: List[Type.Data], name: String): List[Method] =
    val found =
      for
        parent <- traits
        signature <- parent.definition.methods.get(name) if !signature.isPrivate
      yield Method(signature, parent)
    found.filter(one => !found.exists(other => ancestors(other.owner).exists(_.definition eq one.owner.definition)))

  /** The method that a call uses. */
  def method(data: Type.Data, name: String): Option[Method] =
    data.definition.methods.get(name).map(Method(_, data)).orElse {
      val candidates = inherited(data, name)
      candidates.find(_.signature.isFinished).orElse(candidates.headOption)
    }

  /** The `==` that a type defines or gets from a trait. For a type of the library, only its own counts. */
  def equality(data: Type.Data): Option[Method] =
    method(data, "==").filter(found => !data.definition.isLibrary || (found.owner.definition eq data.definition))

  /** Whether a type has a case, a function or a value with this name that needs no value of the type. */
  def isStatic(data: DataType, name: String): Boolean =
    !(data.isLibrary && name.startsWith("_")) && (data.isEnum && data.findCase(name).isDefined
      || data.companion.get(name).exists(!_.isPrivate) || data.values.get(name).exists(!_.isPrivate)
      || data.isObject && data.methods.get(name).exists(!_.isPrivate))

  /** The name of the field that stands for a trait's method, if the type has one. */
  def fieldFor(data: Type.Data, name: String): Option[String] =
    val definition = data.definition
    val fields =
      (if definition.isRecord then definition.cases.head.parameters.map(_.name) else Nil)
        ++ definition.fields.filter(_.access != Access.Unmarked).map(_.name)
    Option.when(!definition.methods.contains(name) && fields.contains(name))(name)

  /** What the first type parameters of a method stand for when it is called on a receiver of this type. */
  def ownerArguments(receiver: Type, function: Signature): List[Type] = function.place match
    case Place.Method(owner) =>
      val args = as(receiver, owner).fold(Nil)(_.args)
      if owner.isTrait then receiver.known :: args else args
    case Place.Extended(extension) =>
      val found = parts(extension.target, receiver)
      extension.typeParams.map(found.getOrElse(_, Type.Unknown))
    case _ => Nil

  /** What the type parameters in `general` stand for, if it is the same type as `tpe` otherwise. */
  private def parts(general: Type, tpe: Type): Map[TypeParam, Type] = (general.known, tpe.known) match
    case (Type.Param(param), found) => Map(param -> found)
    case (Type.Data(_, args), Type.Data(_, others)) => args.zip(others).flatMap(parts(_, _)).toMap
    case (Type.Function(params, result), Type.Function(others, otherResult)) =>
      (result :: params).zip(otherResult :: others).flatMap(parts(_, _)).toMap
    case _ => Map.empty

  /** Whether values of this type hold functions, which can't be compared or
    * printed. What is behind a trait or a type parameter is not known here.
    */
  def holdsFunction(tpe: Type): Boolean =
    val visited = scala.collection.mutable.Set.empty[DataType]
    def visit(tpe: Type): Boolean = tpe.known match
      case _: Type.Function => true
      case Type.Data(definition, args) if definition.isCollection => args.exists(visit)
      case Type.Data(definition, args) if definition.isRecord || definition.isEnum =>
        args.exists(visit) || visited.add(definition) && definition.cases.exists(_.fieldTypes(args).exists(visit))
      case _ => false
    visit(tpe)
