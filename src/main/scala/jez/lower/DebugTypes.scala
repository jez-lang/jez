package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.Expr as Core
import jez.syntax.Span
import jez.typed.*

/** What a debugger gets to know about variables, types and places. */
private final class DebugTypes(lowering: Lowering):
  import lowering.*

  /** The variables of the current function that somebody wrote. */
  val variables = mutable.LinkedHashMap.empty[String, core.SourceVariable]

  val sourceTypes = mutable.LinkedHashMap.empty[String, core.SourceType]
  private val undescribed = mutable.Queue.empty[Type]
  private val asked = mutable.Set.empty[String]

  private def placeOf(span: Span): core.Place =
    val (file, line, column) = sources.position(span)
    core.Place(file, line, column)

  def withOrigin(function: core.Function): core.Function =
    def firstPlace(expr: Core): Option[core.Place] = expr match
      case Core.At(place, _) => Some(place)
      case other             => other.parts.iterator.map(firstPlace).collectFirst { case Some(place) => place }
    val place = if notes.isEmpty || isInLibrary then None else firstPlace(function.body)
    place.fold(function)(place => function.copy(origin = Some(core.Origin(place, variables.toMap))))

  /** Remembers a variable for a debugger, if it comes from the source. */
  def notice(variable: Variable, name: String): Unit =
    for notes <- notes if !isInLibrary && (variable.name == "this" || notes.definitions.containsKey(variable)) do
      variables(name) = core.SourceVariable(variable.name, sourceType(variable.tpe))

  /** The key of a type, which `described` then looks at. */
  private def sourceType(tpe: Type): String =
    val found = actual(tpe)
    val key = keyOf(found)
    if asked.add(key) then undescribed.enqueue(found)
    key

  def described(): Map[String, core.SourceType] =
    while undescribed.nonEmpty do
      val tpe = undescribed.dequeue()
      sourceTypes(keyOf(tpe)) = describe(tpe)
    sourceTypes.toMap

  private def describe(tpe: Type): core.SourceType =
    import core.SourceType
    val found = coreType(tpe)
    def named(parameters: List[Parameter], args: Map[TypeParam, Type]) = parameters.map(one => one.name -> sourceType(one.variable.tpe.replace(args)))
    tpe match
      case Type.String                                    => SourceType.Text(tpe.show)
      case Type.Data(DataType.Array, List(element))       => SourceType.Array(tpe.show, sourceType(element))
      case Type.Data(definition, args) if definition.isTransparent =>
        SourceType.Wrapper(tpe.show, definition.cases.head.parameters.head.name, sourceType(definition.cases.head.fieldTypes(args).head))
      case data @ Type.Data(definition, args) if !(definition eq DataType.Columns) =>
        val types = definition.typeParams.zip(args).toMap
        val (kind, cases) = definition.kind match
          case DataKind.Trait => SourceType.Kind.Trait -> functionValues.behind(data).toList.map(one => SourceType.Case("", List("" -> sourceType(one))))
          case DataKind.Class =>
            SourceType.Kind.Class -> List(SourceType.Case("", layouts.storedFields(definition).map(field => field.name -> (if field.isWeak then sourceType(Type.Unit) else sourceType(field.tpe.get.replace(types))))))
          case DataKind.Enum => SourceType.Kind.Enum -> definition.cases.map(one => SourceType.Case(one.name, named(one.parameters, types)))
          case _             => SourceType.Kind.Record -> definition.cases.map(one => SourceType.Case("", named(one.parameters, types)))
        SourceType.Data(tpe.show, layouts.layoutOf(data), kind, cases)
      case _ if found.isNumber || found == core.Type.Bool => SourceType.Number(tpe.show, found)
      case _                                              => SourceType.Other(tpe.show, found)

  /** Says for a debugger where a value comes from. `written` is the expression in the source. */
  def placed(written: Expr, value: Core): Core =
    (for notes <- notes if !isInLibrary; span <- notes.placeOf(written) yield
      val place = placeOf(span)
      spans(place) = span
      Core.At(place, value)
    ).getOrElse(value)
