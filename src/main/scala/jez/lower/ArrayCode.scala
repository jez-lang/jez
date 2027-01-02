package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.BinaryOp
import jez.core.Expr as Core
import jez.syntax.Span
import jez.typed.*

/** Arrays that a program makes, and the changes of elements inside of other data. */
private final class ArrayCode(lowering: Lowering):
  import Lowering.*
  import lowering.*

  def newArray(element: Type, capacity: Core, isFull: Boolean): Core =
    val core.Type.Array(found) = coreType(Type.array(element)): @unchecked
    Core.NewArray(found, capacity, isFull)

  /** Lets `fill` give an array its elements. Elements without references can be
    * written to a full array, which makes faster loops than adding them does.
    */
  def building(element: Type, size: Core)(fill: ((Core, Core) => Core) => Core): Core =
    val isFull = !holdsReferences(actual(element))
    val name = nameTemporary()
    val array = newArray(element, size, isFull)
    if isFull then
      Core.Let(name, array, Core.Then(fill(Core.SetElement(Core.Local(name), _, _)), Core.Local(name)))
    else
      Core.LetMutable(name, array, Core.Then(fill((_, value) => Core.Append(name, value)), Core.Local(name)))

  /** Whether values of this type can hold references. This is also true for some that turn out not to. */
  def holdsReferences(tpe: Type): Boolean = tpe match
    case Type.Data(DataType.Columns, _)                                => true
    case basic: Type.Basic                                             => basic == Type.String
    case data @ Type.Data(definition, args) if definition.isRecord && !visiting(data) =>
      visiting += data
      val result = (definition.cases.head.fieldTypes(args) ++ layouts.bodyTypes(data)).exists(holdsReferences) || countValues(data) > DataTypes.mostInPlace
      visiting -= data
      result
    case _ => true

  /** The records that `holdsReferences` is looking into. */
  private val visiting = mutable.Set.empty[Type]

  private def countValues(tpe: Type): Int = tpe match
    case data @ Type.Data(definition, args) if definition.isRecord => (definition.cases.head.fieldTypes(args) ++ layouts.bodyTypes(data)).map(countValues).sum
    case _                                                  => 1

  def makeBytes(value: String): Core =
    coreType(Type.array(Type.Byte)): Unit
    Core.BytesConst(value)

  def makeArray(element: Type, elements: List[Expr]): Core =
    // The elements come first, because evaluating them can use the array's own memory or stop the program.
    def evaluate(rest: List[Expr], values: List[Core]): Core = rest match
      case value :: others => once(expr(value))(read => evaluate(others, read :: values))
      case Nil =>
        building(element, Core.Int32Const(elements.length)) { set =>
          comparisons.inOrder(values.reverse.zipWithIndex.map((value, index) => set(Core.Int32Const(index), value)))
        }
    evaluate(elements, Nil)

  def fillArray(element: Type, size: Expr, index: Variable, value: Expr): Core =
    once(expr(size)) { wanted =>
      val positive = Core.If(Core.Binary(BinaryOp.SignedLess, wanted, Core.Int32Const(0)), Core.Int32Const(0), wanted)
      once(positive) { size =>
        building(element, size) { set =>
          names -= index
          counting(size)(position => Core.Let(nameFor(index), position, set(Core.Local(nameFor(index)), expr(value))))
        }
      }
    }

  /** Evaluates `body` for every number from 0 up to `size`, without `size`. */
  def counting(size: Core)(body: Core => Core): Core =
    val name = nameTemporary()
    val position = Core.Local(name)
    val next = Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, position, Core.Int32Const(1)))
    Core.LetMutable(
      name,
      Core.Int32Const(0),
      loop(Core.Binary(BinaryOp.SignedLess, position, size), Core.Then(once(position)(body), next))
    )

  /** Lets `read` use an element, after a check that it exists. The target is evaluated before the index. */
  private def withElement(target: Expr, index: Expr, span: Span)(read: (Core, Core) => Core): Core =
    val found = expr(target)
    val position = expr(index)
    def checked(data: Core): Core = once(position)(index => once(insideOf(data, index, span))(read(data, _)))
    // A variable only needs a second name if the index can give it another value.
    if changesNothing(position) then at(found)(checked) else once(found)(checked)

  /** The position that an index stands for, which can count from the end. Stops the program if there is none. */
  private def insideOf(data: Core, index: Core, span: Span): Core =
    val size = Core.Length(data)
    // For an index below 0 or too large, the sum is in range only if the index counts from the end.
    val fromEnd = once(Core.Binary(BinaryOp.WrappingAdd, index, size)) { position =>
      val stop = Core.StopAtIndex(message("", span), index, size)
      Core.Then(Core.If(Core.Binary(BinaryOp.UnsignedLess, position, size), Core.UnitConst, stop), position)
    }
    Core.If(Core.Binary(BinaryOp.UnsignedLess, index, size), index, fromEnd)

  /** Whether an expression is only a calculation, so that no variable changes. */
  def changesNothing(value: Core): Boolean = value match
    case Core.Local(_) | Core.Global(_, _) | Core.Int32Const(_) | Core.IntConst(_) => true
    case Core.Binary(_, left, right)                          => changesNothing(left) && changesNothing(right)
    case Core.Checked(_, left, right, _)                      => changesNothing(left) && changesNothing(right)
    case Core.Convert(value, _, _)                            => changesNothing(value)
    case Core.Field(place, _, _)                              => changesNothing(place)
    case Core.Load(place, _, _)                               => changesNothing(place)
    case Core.Length(place)                                   => changesNothing(place)
    case _                                                    => false

  /** Whether the array is that of a `Vector`, whose elements never change. */
  private def isVector(array: Expr): Boolean = array match
    case Expr.Field(vector, _, _, _) => actual(vector.tpe) match
        case Type.Data(DataType.Vector, _) => true
        case _                             => false
    case _ => false

  /** Whether an object can't get something else at this place. */
  private def isStill(place: Core): Boolean = place match
    case Core.Local(_)           => true
    case Core.Field(place, _, _) => isStill(place)
    case _                       => false

  def readElement(element: Expr.Element): Core =
    withElement(element.target, element.index, element.span) { (data, index) =>
      if element.target.tpe.known != Type.String then Core.Element(data, index)(isVector(element.target) && isStill(data))
      else
        // If every character is one byte, its index is also its position.
        val isPlain = Core.Binary(BinaryOp.Equal, Core.Length(data), Core.ByteLength(data))
        Core.If(isPlain, Core.ByteAt(data, index), Core.Call(Runtime.characterAt, List(data, index)))
    }

  def changeElement(change: Expr.ChangeElement): Core =
    val value = expr(change.value)
    val found = expr(change.array)
    val position = expr(change.index)
    def store(array: Core): Core =
      once(position) { index =>
        once(value)(value => once(insideOf(array, index, change.span))(Core.SetElement(array, _, value)))
      }
    if changesNothing(position) && changesNothing(value) then at(found)(store) else once(found)(store)
