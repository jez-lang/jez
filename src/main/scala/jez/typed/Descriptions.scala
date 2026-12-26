package jez.typed

import jez.syntax.{ParamKind, Variance}

/** Shows definitions as they are written in jez, for an editor. */
private[jez] object Descriptions:

  private def parameter(param: Parameter, tpe: Type): String =
    val shown = (param.kind, tpe.known) match
      case (ParamKind.Repeated, Type.Data(_, List(element))) => s"${element.show}*"
      case (ParamKind.OnDemand, Type.Function(_, result))    => s"=> ${result.show}"
      case _                                                 => tpe.show
    s"${param.name}: $shown${if param.hasDefault then " = ..." else ""}"

  def parameters(params: List[Parameter], types: List[Type]): List[String] = params.zip(types).map(parameter)

  private def typeParams(params: List[TypeParam]): String =
    val shown = params.filter(_.name != "_").map { param =>
      val mark = param.variance match
        case Variance.Exact => ""
        case Variance.In    => "in "
        case Variance.Out   => "out "
      val needed = param.requirement.filter(!_.definition.name.startsWith("_")).fold("")(one => s": ${one.show}")
      s"$mark${param.name}$needed"
    }
    if shown.isEmpty then "" else shown.mkString("[", ", ", "]")

  /** With `isShort`, there are no type parameters. */
  def function(function: Signature, isShort: Boolean = false): String =
    val params = function.params.fold("")(params => parameters(params, params.map(_.variable.tpe)).mkString("(", ", ", ")"))
    val before = List(function.isPrivate -> "private ", function.isInfix -> "infix ").collect { case (true, word) => word }.mkString
    s"${before}fn ${Bodies.shownName(function.name)}${if isShort then "" else typeParams(function.ownTypeParams)}$params: ${function.result.show}"

  def fields(one: DataCase): String = one.params.fold("")(params => parameters(params, params.map(_.variable.tpe)).mkString("(", ", ", ")"))

  private def data(one: DataType): String =
    val params = typeParams(one.typeParams)
    val parents = one.parents.filter(!_.definition.name.startsWith("_")).map(_.show) match
      case Nil  => ""
      case some => some.mkString(" extends ", ", ", "")
    val isHidden = one.isLibrary && one.cases.exists(_.parameters.exists(_.name.startsWith("_")))
    val inside = if isHidden || one.cases.isEmpty || one.isEnum then "" else fields(one.cases.head)
    val word = if one.isObject then "object" else one.kind match
      case DataKind.Record => "record"
      case DataKind.Enum   => "enum"
      case DataKind.Class  => "class"
      case DataKind.Trait  => "trait"
      case DataKind.Array  => "class"
    val cases = if one.isEnum then one.cases.map(one => s"\n  case ${one.name}${fields(one)}").mkString(" {", "", "\n}") else ""
    s"$word ${one.name}$params$inside$parents$cases"

  /** The definition behind a name. `tpe` is its type at the place of the name. */
  def of(what: AnyRef, tpe: Option[Type]): Option[String] = what match
    case variable: Variable  => Some(s"${if variable.mutable then "mt " else "vl "}${variable.name}: ${tpe.getOrElse(variable.tpe).show}")
    case field: ObjectField  => tpe.orElse(field.tpe).map(tpe => s"${if field.isWeak then "weak " else ""}${if field.mutable then "mt" else "vl"} ${field.name}: ${tpe.show}")
    case value: FileValue    => tpe.orElse(value.tpe).map(tpe => s"vl ${value.name}: ${tpe.show}")
    case function: Signature =>
      val owner = function.place match
        case Place.Extended(extension) => s"extension (${function.receiverName.getOrElse("this")}: ${extension.target.show})\n"
        case _                         => ""
      Some(owner + this.function(function))
    case one: DataCase       => Some(s"case ${one.fullName}${fields(one)}")
    case data: DataType      => Some(this.data(data))
    case param: TypeParam    => Some(s"type ${typeParams(List(param)).stripPrefix("[").stripSuffix("]")}")
    case _                   => None
