package jez.typed

/** The type of an expression. */
sealed abstract class Type:

  /** Follows what type inference has found out, so an `Open` result is not known yet. */
  final def known: Type = this match
    case open: Type.Open => open.solution.fold(open)(_.known)
    case other           => other

  final def isWhole: Boolean = known == Type.Int || known == Type.Long
  final def isNumber: Boolean = isWhole || known == Type.Float || known == Type.Double

  /** Whether `<` and the like work on values of this type. */
  final def isOrdered: Boolean = isNumber || known == Type.Char || known == Type.String

  final def replace(params: Map[TypeParam, Type]): Type = known match
    case param: Type.Param            => params.getOrElse(param.param, param)
    case Type.Data(definition, args)  => Type.Data(definition, args.map(_.replace(params)))
    case Type.Function(inputs, result) => Type.Function(inputs.map(_.replace(params)), result.replace(params))
    case other                        => other

  /** The type as it is written in jez. */
  final def show: String = known match
    case basic: Type.Basic                => basic.name
    case Type.Data(definition, Nil)       => definition.name
    case Type.Data(definition, args)      => s"${definition.name}[${args.map(_.show).mkString(", ")}]"
    case Type.Param(param)                => param.name
    case Type.Function(List(input), result) =>
      val shown = if input.known.isInstanceOf[Type.Function] then s"(${input.show})" else input.show
      s"$shown => ${result.show}"
    case Type.Function(inputs, result) => s"${inputs.map(_.show).mkString("(", ", ", ")")} => ${result.show}"
    case _: Type.Open | Type.Unknown      => "_"

object Type:
  sealed abstract class Basic(val name: String) extends Type
  case object Int extends Basic("Int")
  case object Long extends Basic("Long")
  case object Float extends Basic("Float")
  case object Double extends Basic("Double")
  case object Boolean extends Basic("Boolean")
  case object Unit extends Basic("Unit")
  case object Char extends Basic("Char")
  case object String extends Basic("String")

  def array(element: Type): Type = Data(DataType.Array, List(element))
  val range: Type = Data(DataType.Range, Nil)

  /** A record, an enum, a class, a trait, or one of the types in the companion of `DataType`. */
  final case class Data(definition: DataType, args: List[Type]) extends Type
  final case class Function(params: List[Type], result: Type) extends Type

  /** A type parameter, inside the definition that has it. */
  final case class Param(param: TypeParam) extends Type

  /** What a type parameter stands for in one use of a definition. It starts without a solution. */
  final class Open(val param: TypeParam) extends Type:
    var solution: Option[Type] = None

  /** The type of code with an error that is already reported. It fits everywhere. */
  case object Unknown extends Type

final class TypeParam(val name: String, val variance: jez.syntax.Variance):

  /** The trait that every type must extend to stand here. Filled in once all definitions are known. */
  var requirement: Option[Type.Data] = None

/** A `vl`, an `mt` or a parameter. Two of them can have the same name. */
final class Variable(val name: String, val tpe: Type, val mutable: Boolean)

enum DataKind:
  case Record, Enum, Class, Trait, Array, Range

/** A record has one case, with its own name. So has a class, whose case holds
  * the parameters that create an object. A trait has none. The parts that can
  * refer to other definitions are filled in once all of them are known.
  */
final class DataType(val name: String, val typeParams: List[TypeParam], val kind: DataKind):
  var cases: List[DataCase] = Nil
  var methods: Map[String, Signature] = Map.empty
  var companion: Map[String, Signature] = Map.empty

  /** The traits after `extends`. */
  var parents: List[Type.Data] = Nil

  /** What an object of a class holds. */
  var fields: List[ObjectField] = Nil

  /** Set for a class. */
  var constructor: Option[Constructor] = None

  def isRecord: Boolean = kind == DataKind.Record
  def isEnum: Boolean = kind == DataKind.Enum
  def isClass: Boolean = kind == DataKind.Class
  def isTrait: Boolean = kind == DataKind.Trait

  /** The type as its own members see it. */
  val self: Type.Data = Type.Data(this, typeParams.map(Type.Param(_)))

  /** Stands for the type that extends this trait, in the trait's own methods. */
  lazy val extender: TypeParam =
    val param = TypeParam(name, jez.syntax.Variance.Exact)
    param.requirement = Some(self)
    param

  def findCase(name: String): Option[DataCase] = cases.find(_.name == name)

object DataType:
  val Array: DataType = DataType("Array", List(TypeParam("T", jez.syntax.Variance.Exact)), DataKind.Array)
  val Range: DataType = DataType("Range", Nil, DataKind.Range)

enum Access:
  case Public, Private

  /** A class parameter without `vl` or `mt`. */
  case Unmarked

final class ObjectField(val name: String, val mutable: Boolean, val access: Access):
  /** Empty until the value of a field without a written type is checked. */
  var tpe: Option[Type] = None

  /** Whether a method reads it. An unmarked parameter takes no space otherwise. */
  var isRead: Boolean = false

  def isStored: Boolean = access != Access.Unmarked || isRead

/** How a class creates an object. */
final class Constructor:
  /** Runs until every field has a value. */
  var before: List[Statement] = Nil

  /** The variable that holds each field's first value after that. */
  var values: Map[ObjectField, Variable] = Map.empty

  /** The object, for the rest of the class body. */
  var self: Option[Variable] = None
  var after: List[Statement] = Nil

/** `params` is empty for a case without parentheses. */
final class DataCase(val definition: DataType, val name: String, val index: Int, val params: Option[List[Parameter]]):
  def parameters: List[Parameter] = params.getOrElse(Nil)

  /** How the case is written outside its enum. */
  def fullName: String = if definition.isEnum then s"${definition.name}.$name" else name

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
    val isInfix: Boolean,
    val isOverride: Boolean,

    /** False for a method that a trait leaves to the types that extend it. */
    val isFinished: Boolean
):
  /** `this`, in a method. */
  val self: Option[Variable] = place match
    case Place.Method(owner) =>
      val tpe = if owner.isTrait then Type.Param(owner.extender) else owner.self
      Some(Variable("this", tpe, mutable = false))
    case _ => None

  /** Filled in once all definitions are known. */
  var body: Expr = Expr.Invalid

  def parameters: List[Parameter] = params.getOrElse(Nil)

  def owner: Option[DataType] = place match
    case Place.File             => None
    case Place.Method(owner)    => Some(owner)
    case Place.Companion(owner) => Some(owner)

  /** Those of the type come first in a method. Before them, a trait's method has
    * one for the type that extends the trait. A companion doesn't see them.
    */
  def typeParams: List[TypeParam] = place match
    case Place.Method(owner) if owner.isTrait => owner.extender :: owner.typeParams ++ ownTypeParams
    case Place.Method(owner)                  => owner.typeParams ++ ownTypeParams
    case _                   => ownTypeParams
