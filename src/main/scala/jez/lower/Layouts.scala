package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.BinaryOp
import jez.core.Expr as Core
import jez.syntax.{SourceError, Span}
import jez.typed.*

/** How values are in memory: the layouts of data, of traits and function types, and of weak references. */
private final class Layouts(lowering: Lowering):
  import Lowering.*
  import lowering.*

  /** What the layouts of data in the source stand for. */
  val dataOfLayouts = mutable.LinkedHashMap.empty[String, Type.Data]

  /** What a message calls the cases of all layouts, and their fields. A `*` marks what belongs to the library. */
  def shownCases: Map[String, List[(String, List[String])]] =
    val ofData = dataOfLayouts.toList.map { (layout, data) =>
      val definition = data.definition
      val body = if definition.isRecord then storedFields(definition).map(_.name) else Nil
      layout -> (definition.kind match
        case _ if definition eq DataType.Columns => Nil
        case DataKind.Trait                      => Nil
        case _ if definition.isLibrary           => List.fill(definition.cases.length max 1)(s"*${data.show}" -> Nil)
        case DataKind.Class                      => List(data.show -> storedFields(definition).map(_.name))
        case DataKind.Enum                       => definition.cases.map(one => one.fullName -> one.parameters.map(_.name))
        case _                                   => definition.cases.map(one => data.show -> (one.parameters.map(_.name) ++ body)))
    }
    val ofFunctions = lambdasBehind.toList.map { (layout, functions) =>
      layout -> functions.toList.map(name => s"${if ofProgram(name) then "" else "*"}a function in ${name.split(" \\(lambda ").head}" -> Nil)
    }
    (ofData ++ ofFunctions).toMap

  def layoutOf(data: Type.Data): String =
    shown(List(data), data.definition.name)
    dataOfLayouts(keyOf(data)) = data
    data.definition.kind match
      case _ if data.definition eq DataType.Columns =>
        // On the heap, there is only one reference to count for all of them, which makes threads wait less for each other.
        val columns = collecting.columnTypes(collecting.columnsFor(data.args.head))
        def arrays = columns.map(tpe => coreType(Type.array(tpe)))
        if columns.length == 1 then dataTypes.add(keyOf(data), List(arrays)) else dataTypes.addShared(keyOf(data), arrays)
      case DataKind.Trait => dataTypes.addOpen(keyOf(data))
      case DataKind.Class =>
        val types = data.definition.typeParams.zip(data.args).toMap
        if data.definition.isFuture then dataTypes.end(keyOf(data), Runtime.cancelFuture)
        if data.definition.isSocket then dataTypes.end(keyOf(data), Runtime.dropSocket)
        if data.definition.isHandle then dataTypes.end(keyOf(data), Runtime.dropHandle)
        if data.definition.isShared || data.definition.isChannel then dataTypes.guard(keyOf(data))
        dataTypes.addShared(keyOf(data), storedFields(data.definition).map(field => fieldType(field, field.tpe.get.replace(types))))
      case DataKind.Array => throw IllegalArgumentException("an array has no layout")
      case DataKind.Record | DataKind.Enum =>
        dataTypes.add(keyOf(data), data.definition.cases.map(_.fieldTypes(data.args).map(coreType) ++ bodyTypes(data).map(coreType)))

  def layoutOf(function: Type.Function): String =
    shown(List(function), current)
    dataTypes.addOpen(keyOf(function))

  private def fieldType(field: ObjectField, tpe: Type): core.Type =
    if !field.isWeak then coreType(tpe)
    else weakTrait(tpe).fold(core.Type.Weak(observed(tpe)))(data => core.Type.Data(weakLayout(data, field.span)))

  /** The trait that a weak field refers to, if its type is one. */
  private def weakTrait(tpe: Type): Option[Type.Data] = actual(tpe) match
    case Type.Data(_, List(value: Type.Data)) if value.definition.isTrait => Some(value)
    case _                                                                => None

  /** Data for a weak reference to any type behind a trait. The first case refers to nothing, and then there is one for each type. */
  private def weakLayout(data: Type.Data, span: Span): String =
    val name = dataTypes.addOpen(keyOf(data) + Lowering.weakMark)
    if weakTraits.add(name) then
      dataTypes.addCase(name, Nil): Unit
      weakSpans(name) = span
    name

  val weakTraits = mutable.Set.empty[String]
  private val weakSpans = mutable.Map.empty[String, Span]

  /** Adds the cases for all types behind a trait, and returns the types. */
  private def weakCases(data: Type.Data, layout: String): Vector[Type] =
    val types = functionValues.behind(data)
    for tpe <- types.drop(dataTypes.countCases(layout) - 1) do
      tpe match
        case one: Type.Data if one.definition.isClass && !one.definition.isLibrary =>
          val target = layoutOf(one)
          dataTypes.observe(target)
          dataTypes.addCase(layout, List(core.Type.Weak(target))): Unit
        case other =>
          throw Mistake(SourceError(s"a 'weak' field needs an object of a class, but ${other.show}, which extends ${data.show}, isn't one", weakSpans(layout)))
    types

  /** The function that makes a weak reference to what is behind a trait. */
  private def toWeak(data: Type.Data, layout: String): String =
    val name = s"${keyOf(data)} (to weak)"
    requestOver(name) {
      val params = List(core.Param("value", coreType(data)))
      val place = Core.Local("value")
      val choices = weakCases(data, layout).indices.map(index => Core.Make(layout, index + 1, List(Core.WeakTo(Core.Field(place, index, 0)))))
      core.Function(name, params, core.Type.Data(layout), functionValues.choosing(place, choices, name, params))
    }

  /** The function that gives what such a reference refers to, if it still exists. */
  private def fromWeak(data: Type.Data, layout: String): String =
    val name = s"${keyOf(data)} (from weak)"
    requestOver(name) {
      val params = List(core.Param("value", core.Type.Data(layout)))
      val place = Core.Local("value")
      val option = layoutOf(Type.option(data).asInstanceOf[Type.Data])
      val List(some, none) = DataType.Option.cases: @unchecked
      val nothing = Core.Make(option, none.index, Nil)
      val choices = weakCases(data, layout).zipWithIndex.map { (tpe, index) =>
        once(Core.Strong(Core.Field(place, index + 1, 0))) { found =>
          Core.If(Core.Exists(found), Core.Make(option, some.index, List(functionValues.asTrait(tpe, data, found))), nothing)
        }
      }
      core.Function(name, params, core.Type.Data(option), functionValues.choosing(place, nothing +: choices, name, params))
    }

  /** The layout of what a weak field with this type refers to. */
  private def observed(tpe: Type): String =
    val Type.Data(_, List(value)) = actual(tpe): @unchecked
    val layout = layoutOf(dataOf(value))
    dataTypes.observe(layout)
    layout

  /** Reads a field of the object at `place`. `tpe` is the field's type. */
  def readObject(place: Core, field: ObjectField, index: Int, tpe: Type): Core =
    val read = if field.mutable then Core.Load(place, 0, index) else Core.Field(place, 0, index)
    if !field.isWeak then read
    else if weakTrait(tpe).isDefined then
      val data = weakTrait(tpe).get
      Core.Call(fromWeak(data, weakLayout(data, field.span)), List(read))
    else
      at(read) { link =>
        val option = layoutOf(dataOf(tpe))
        val List(some, none) = DataType.Option.cases: @unchecked
        once(Core.Strong(link)) { found =>
          Core.If(Core.Exists(found), Core.Make(option, some.index, List(found)), Core.Make(option, none.index, Nil))
        }
      }

  /** What a field holds for a value of the type `tpe`. */
  def stored(value: Core, field: ObjectField, tpe: Type): Core =
    if !field.isWeak then value
    else
      once(value) { option =>
        val some = DataType.Option.cases.head
        val exists = Core.Binary(BinaryOp.Equal, Core.CaseOf(option), Core.Int32Const(some.index))
        val target = Core.Field(option, some.index, 0)
        weakTrait(tpe) match
          case None => Core.If(exists, Core.WeakTo(target), Core.WeakToNothing(observed(tpe)))
          case Some(data) =>
            val layout = weakLayout(data, field.span)
            Core.If(exists, Core.Call(toWeak(data, layout), List(target)), Core.Make(layout, 0, Nil))
      }

  def storedFields(definition: DataType): List[ObjectField] = definition.fields.filter(_.isStored)

  /** The types of the values in the body of a record, which stand after its fields. */
  def bodyTypes(data: Type.Data): List[Type] =
    if !data.definition.isRecord then Nil
    else storedFields(data.definition).map(_.tpe.get.replace(data.definition.typeParams.zip(data.args).toMap))

  /** Where the data of a type holds a field. */
  def indexOf(definition: DataType, field: ObjectField): Int =
    storedFields(definition).indexOf(field) + (if definition.isRecord then definition.cases.head.parameters.length else 0)

  /** Creates a record from its fields. That works out the values in its body. */
  def makeRecord(data: Type.Data, values: List[Core], span: Span): Core =
    if data.definition.fields.isEmpty then Core.Make(layoutOf(data), 0, values)
    else Core.Call(constructor(data), values ++ Option.when(stops.canStop(data.definition))(callPlace(span)))
