package jez.typed

/** What the compiler knows about `jez.math.tensor` and `jez.math.complex`: operators with single numbers, and several indexes. */
private[typed] object Tensors:

  val origin: List[String] = List("jez", "math", "tensor")
  /** Other types for which a `Double` works on the other side of an operator, with their packages. */
  private val withDouble = Map("Complex" -> List("jez", "math", "complex"), "Polynomial" -> List("jez", "math", "polynomial"))

  private def isNamed(definition: DataType, name: String, origin: List[String]) =
    definition.isLibrary && definition.name == name && definition.origin == origin.mkString(".")

  /** The type of the numbers, if this is a tensor. */
  def elementOf(tpe: Type): Option[Type] = tpe.known match
    case Type.Data(definition, List(element)) if isNamed(definition, "Tensor", origin) => Some(element)
    case _                                                                             => None

  /** The same for a tensor that can be changed. */
  def changeableOf(tpe: Type): Option[Type] = tpe.known match
    case Type.Data(definition, List(element)) if isNamed(definition, "MtTensor", origin) => Some(element)
    case _                                                                               => None

  /** The type of a single number that operators of this type take too, and the package that has `_scalar` for it. */
  def mixing(tpe: Type): Option[(Type, List[String])] = tpe.known match
    case Type.Data(definition, Nil) if withDouble.get(definition.name).exists(isNamed(definition, definition.name, _)) => Some(Type.Double -> withDouble(definition.name))
    case _                                                                          => elementOf(tpe).map(_ -> origin)
