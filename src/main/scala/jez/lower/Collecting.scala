package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.{BinaryOp, Pass}
import jez.core.Expr as Core
import jez.syntax.Span
import jez.typed.*

/** The collections that `for` and the steps of a chain make, and the rows that are read by column. */
private final class Collecting(lowering: Lowering):
  import Lowering.*
  import lowering.*

  /** Where the rows are that are read by column. */
  val rows = mutable.Map.empty[Variable, (RowPlace, Columns)]

  def columnsFor(tpe: Type): Columns =
    var count = 0
    def visit(tpe: Type, around: Set[Type]): Columns = tpe match
      case data @ Type.Data(definition, args)
          if definition.isRecord && (definition.isTuple || !definition.isLibrary) && !around(data)
            && definition.cases.head.parameters.nonEmpty && !definition.cases.head.fieldTypes(args).contains(Type.Unit) =>
        Columns.Several(data, definition.cases.head.fieldTypes(args).map(visit(_, around + data)))
      case other =>
        count += 1
        Columns.One(count - 1, other)
    visit(actual(tpe), Set.empty)

  private def isStoredByField(tpe: Type): Boolean = columnsFor(tpe) match
    case _: Columns.Several => true
    case _: Columns.One     => false

  def columnTypes(columns: Columns): List[Type] = columns match
    case Columns.One(_, tpe)       => List(tpe)
    case Columns.Several(_, parts) => parts.flatMap(columnTypes)

  def readColumns(columns: Columns, place: RowPlace): Core = columns match
    case Columns.One(index, _)       => Core.Element(Core.Field(place.columns, 0, index), place.index)()
    case Columns.Several(tpe, parts) => layouts.makeRecord(tpe, parts.map(readColumns(_, place)), Span(0, 0))

  /** A row that is read by column, or a field in one. */
  object InRow:
    def unapply(value: Expr): Option[(RowPlace, Columns)] = value match
      case Expr.Read(variable) => rows.get(variable)
      case Expr.Field(target, _, index, _) =>
        unapply(target).collect { case (place, Columns.Several(_, parts)) => (place, parts(index)) }
      case _ => None

  /** Whether code uses a row other than by its fields. A function value inside it can only hold the whole row. */
  def needsWhole(row: Variable, code: Any): Boolean =
    // Variables that are only other names for the row or a record in it.
    val same = mutable.Set(row)
    def isRecord(value: Expr): Boolean = value match
      case Expr.Read(variable)        => same(variable) && isStoredByField(variable.tpe)
      case Expr.Field(target, _, _, tpe) => isRecord(target) && isStoredByField(tpe)
      case _                          => false
    def visit(part: Any, isInside: Boolean): Boolean = part match
      case Statement.Define(variable, value) if !variable.mutable && isRecord(value) =>
        same += variable
        false
      case Expr.Field(Expr.Read(variable), _, _, _) if same(variable) => isInside
      case Expr.Read(variable)                   => same(variable)
      case Expr.Lambda(_, body)                  => visit(body, true)
      case _: (Type | Signature | DataCase | Parameter) => false
      case parts: Iterable[?]                    => parts.exists(visit(_, isInside))
      case part: Product                         => part.productIterator.exists(visit(_, isInside))
      case _                                     => false
    visit(code, false)

  /** Puts the results of a loop in an array. */
  def collect(collected: Expr.Collected): Core =
    val Expr.Collected(result, element, size, body) = collected
    /** The number of rounds and the way to go through them, if every one gives an element. */
    body match
      case Expr.ForEach(variable, Expr.Read(chains.ChainOf(chain)), Expr.Collect(`result`, value), None)
          if chain.steps.forall(_.keepsSize) && chains.hasPositions(chain.source) && !arrays.holdsReferences(actual(element)) =>
        once(chains.sizeOf(chain.source)) { size =>
          arrays.building(element, size) { set =>
            names -= variable
            chains.withStates(chain.steps) { steps =>
              arrays.counting(size)(index => chains.through(steps, chains.elementAt(chain.source, index), identity)(result => Core.Let(nameFor(variable), result, set(index, expr(value)))))
            }
          }
        }
      case Expr.ForEach(variable, values, Expr.Collect(`result`, value), None)
          if size.isDefined && !chains.isChain(values) && isArray(values.tpe) && !arrays.holdsReferences(actual(element)) =>
        once(expr(values)) { array =>
          once(Core.Length(array)) { size =>
            arrays.building(element, size) { set =>
              names -= variable
              arrays.counting(size)(index => Core.Let(nameFor(variable), Core.Element(array, index)(), set(index, expr(value))))
            }
          }
        }
      case Expr.ForEach(variable, Expr.MakeRange(start, end, false, None), Expr.Collect(`result`, value), None)
          if start.tpe.known == Type.Int && !arrays.holdsReferences(actual(element)) =>
        once(expr(start)) { start =>
          once(expr(end)) { end =>
            val isFilled = Core.Binary(BinaryOp.SignedLess, start, end)
            once(Core.If(isFilled, Core.Binary(BinaryOp.WrappingSub, end, start), Core.Int32Const(0))) { size =>
              once(roomFor(size)) { size =>
                arrays.building(element, size) { set =>
                  names -= variable
                  arrays.counting(size)(index => Core.Let(nameFor(variable), Core.Binary(BinaryOp.WrappingAdd, start, index), set(index, expr(value))))
                }
              }
            }
          }
        }
      // Pairs that nothing holds. Their number is known before the loop.
      case Expr.ForEach(variable, call: Expr.Call, Expr.Collect(`result`, value), None)
          if !call.isExact && chains.stepsOf(call).exists((start, steps) => steps.forall(_.isPairing) && (isArray(start.tpe) || chains.isShortRange(start))) =>
        chains.started(call) { (_, start, steps) =>
          chains.withSource(start, steps) { (source, steps) =>
            chains.withStates(steps) { states =>
              val sizes = states.collect { case (step: Step.Zip, _) => step.size }
              def smallest(size: Core, others: List[Core]): Core = others match
                case other :: more => once(Core.If(Core.Binary(BinaryOp.SignedLess, other, size), other, size))(smallest(_, more))
                case Nil           => build(size)
              def build(size: Core): Core =
                names -= variable
                def each(use: Core => Core): Core =
                  arrays.counting(size)(index => chains.through(states, chains.elementAt(source, index), identity)(pair => Core.Let(nameFor(variable), pair, use(index))))
                if arrays.holdsReferences(actual(element)) then
                  val name = nameFor(result)
                  Core.LetMutable(name, arrays.newArray(element, size, isFull = false), Core.Then(each(_ => expr(Expr.Collect(result, value))), Core.Local(name)))
                else arrays.building(element, size)(set => each(index => set(index, expr(value))))
              once(chains.sizeOf(source))(smallest(_, sizes))
            }
          }
        }
      // At most one element for each one of an array.
      case Expr.ForEach(_, Expr.Read(chains.ChainOf(chain)), OneAtMost(), None)
          if isCompact(element) && chain.source.isInstanceOf[Source.Items] && chains.hasPositions(chain.source) && chain.steps.forall(_.givesOneAtMost) =>
        once(chains.sizeOf(chain.source))(compacting(result, element, _)(expr(body)))
      case Expr.ForEach(variable, values, inside @ OneAtMost(), None) if isCompact(element) && !chains.isChain(values) && isArray(values.tpe) =>
        once(expr(values)) { array =>
          once(Core.Length(array)) { size =>
            names -= variable
            compacting(result, element, size)(arrays.counting(size)(index => Core.Let(nameFor(variable), Core.Element(array, index)(), expr(inside))))
          }
        }
      case _ =>
        val capacity = size.fold(Core.Int32Const(0))(expr)
        val name = nameFor(result)
        Core.LetMutable(name, arrays.newArray(element, capacity, isFull = false), Core.Then(expr(body), Core.Local(name)))

  /** Code that collects a value, or does so if a condition is true. */
  private object OneAtMost:
    def unapply(body: Expr): Boolean = body match
      case Expr.Collect(_, _)                                       => true
      case Expr.If(_, then_, Expr.UnitValue)                        => unapply(then_)
      case Expr.Block(Nil, inside)                                  => unapply(inside)
      case _                                                        => false

  /** Whether writing an element that isn't needed costs less than a wrong guess of the processor. */
  private def isCompact(element: Type): Boolean =
    val tpe = actual(element)
    mode == BuildMode.Release && !without(Pass.Fusion) && (tpe.isWhole || tpe.isDecimal || tpe == Type.Bool || tpe == Type.Char)

  /** Turns a loop that adds some elements to `result` into one that writes each of them to the next free place, and only
    * moves on from it if the element belongs there. So the processor has nothing to guess. There are at most `size`.
    */
  private def compacting(result: Variable, element: Type, size: Core)(loop: => Core): Core =
    val (name, counter) = (nameFor(result), nameTemporary())
    val (array, count) = (Core.Local(name), Core.Local(counter))
    def moved(by: Core): Core = Core.Assign(counter, Core.Binary(BinaryOp.WrappingAdd, count, by))
    /** Whether something can be calculated even if nobody asked for it. */
    def isHarmless(value: Core): Boolean = value match
      case _: (Core.Local | Core.Int32Const | Core.IntConst | Core.Float32Const | Core.Float64Const | Core.BoolConst) => true
      case Core.Binary(BinaryOp.WrappingDiv | BinaryOp.Rem | BinaryOp.UnsignedDiv | BinaryOp.UnsignedRem, _, _)       => false
      case _: (Core.Binary | Core.Convert | Core.If | Core.Let) => value.parts.forall(isHarmless)
      case Core.Call(function, args)                            => repeats.harmless(function) && args.forall(isHarmless)
      case _                                                    => false
    def written(value: Core): Option[Core] = value match
      case Core.Append(`name`, value) if isHarmless(value) => Some(Core.SetElement(array, count, value))
      case Core.Let(local, value, rest) if isHarmless(value) => written(rest).map(Core.Let(local, value, _))
      case _                                                 => None
    def change(part: Core): Core = part match
      case Core.If(condition, then_, Core.UnitConst) if written(then_).isDefined =>
        once(change(condition))(fits => Core.Then(written(then_).get, moved(Core.If(fits, Core.Int32Const(1), Core.Int32Const(0)))))
      case Core.Append(`name`, value) => Core.Then(Core.SetElement(array, count, value), moved(Core.Int32Const(1)))
      case other                      => other.mapParts(change)
    // An array that is mostly empty would waste memory for as long as it lives.
    val isMostlyEmpty = Core.Binary(BinaryOp.SignedLess, count, Core.Binary(BinaryOp.UnsignedShiftRight, size, Core.Int32Const(1)))
    val smaller = arrays.building(element, count)(set => arrays.counting(count)(index => set(index, Core.Element(array, index)())))
    val filled = Core.Then(Core.Then(change(loop), Core.Resize(array, count)), Core.If(isMostlyEmpty, smaller, array))
    Core.Let(name, arrays.newArray(element, size, isFull = true), Core.LetMutable(counter, Core.Int32Const(0), filled))

  /** Stops the program if there are more elements than an array can have. */
  def roomFor(size: Core): Core =
    val isTooMany = Core.Binary(BinaryOp.SignedLess, size, Core.Int32Const(0))
    Core.Then(Core.If(isTooMany, Core.Stop("a collection can't have more than 2147483647 elements"), Core.UnitConst), size)
