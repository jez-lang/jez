package jez.typed

/** The type of an expression. */
sealed abstract class Type:

  /** Follows what type inference has found out, so an `Open` result is not known yet. */
  final def known: Type = this match
    case open: Type.Open => open.solution.fold(open)(_.known)
    case other           => other

  final def isWhole: Boolean = known == Type.Int || known == Type.Long
  final def isNumber: Boolean = isWhole || known == Type.Float || known == Type.Double

  final def replace(params: Map[TypeParam, Type]): Type = known match
    case param: Type.Param            => params.getOrElse(param.param, param)
    case Type.Data(definition, args)  => Type.Data(definition, args.map(_.replace(params)))
    case other                        => other

  /** The type as it is written in jez. */
  final def show: String = known match
    case basic: Type.Basic                => basic.name
    case Type.Data(definition, Nil)       => definition.name
    case Type.Data(definition, args)      => s"${definition.name}[${args.map(_.show).mkString(", ")}]"
    case Type.Param(param)                => param.name
    case _: Type.Open | Type.Unknown      => "_"

object Type:
  sealed abstract class Basic(val name: String) extends Type
  case object Int extends Basic("Int")
  case object Long extends Basic("Long")
  case object Float extends Basic("Float")
  case object Double extends Basic("Double")
  case object Boolean extends Basic("Boolean")
  case object Unit extends Basic("Unit")

  /** A record or an enum. */
  final case class Data(definition: DataType, args: List[Type]) extends Type

  /** A type parameter, inside the definition that has it. */
  final case class Param(param: TypeParam) extends Type

  /** What a type parameter stands for in one use of a definition. It starts without a solution. */
  final class Open(val param: TypeParam) extends Type:
    var solution: Option[Type] = None

  /** The type of code with an error that is already reported. It fits everywhere. */
  case object Unknown extends Type

final class TypeParam(val name: String, val variance: jez.syntax.Variance)

/** A `vl`, an `mt` or a parameter. Two of them can have the same name. */
final class Variable(val name: String, val tpe: Type, val mutable: Boolean)

/** A record has one case, with its own name. The parts that can refer to other
  * definitions are filled in once all of them are known.
  */
final class DataType(val name: String, val typeParams: List[TypeParam], val isRecord: Boolean):
  var cases: List[DataCase] = Nil
  var methods: Map[String, Signature] = Map.empty
  var companion: Map[String, Signature] = Map.empty

  /** The type as its own members see it. */
  val self: Type = Type.Data(this, typeParams.map(Type.Param(_)))

  def findCase(name: String): Option[DataCase] = cases.find(_.name == name)

/** `params` is empty for a case without parentheses. */
final class DataCase(val definition: DataType, val name: String, val index: Int, val params: Option[List[Parameter]]):
  def parameters: List[Parameter] = params.getOrElse(Nil)

  /** How the case is written outside its enum. */
  def fullName: String = if definition.isRecord then name else s"${definition.name}.$name"

  def fieldTypes(typeArgs: List[Type]): List[Type] =
    val types = definition.typeParams.zip(typeArgs).toMap
    parameters.map(_.variable.tpe.replace(types))

/** A function's parameter, or a field. */
final class Parameter(val variable: Variable, val hasDefault: Boolean):
  def name: String = variable.name

  /** Filled in once all definitions are known. */
  var default: Option[Expr] = None

enum Place:
  case File
  case Method(owner: DataType)
  case Companion(owner: DataType)

/** `params` is empty for a function called without parentheses. */
final class Signature(
    val name: String,
    val place: Place,
    val ownTypeParams: List[TypeParam],
    val params: Option[List[Parameter]],
    val result: Type,
    val isPrivate: Boolean,
    val isInfix: Boolean
):
  /** `this`, in a method. */
  val self: Option[Variable] = place match
    case Place.Method(owner) => Some(Variable("this", owner.self, mutable = false))
    case _                   => None

  /** Filled in once all definitions are known. */
  var body: Expr = Expr.Invalid

  def parameters: List[Parameter] = params.getOrElse(Nil)

  def owner: Option[DataType] = place match
    case Place.File             => None
    case Place.Method(owner)    => Some(owner)
    case Place.Companion(owner) => Some(owner)

  /** Those of the type come first in a method. A companion doesn't see them. */
  def typeParams: List[TypeParam] = place match
    case Place.Method(owner) => owner.typeParams ++ ownTypeParams
    case _                   => ownTypeParams
