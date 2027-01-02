package jez.lower

import jez.core
import jez.core.BinaryOp
import jez.core.Expr as Core
import jez.typed.*

/** Functions that compare data, and that calculate its hash. */
private final class Comparisons(lowering: Lowering):
  import Lowering.*
  import lowering.*

  /** Compares records and enums by content, and classes by whether they are
    * the same object, unless their type defines its own `==`. For traits, the
    * types behind them decide.
    */
  def equal(tpe: Type, left: Core, right: Core): Core = tpe match
    case data: Type.Data if Members.equality(data).isDefined =>
      val found = Members.equality(data).get
      val args = if found.owner.definition.isTrait then data :: found.owner.args else found.owner.args
      val target = Members.parameters(found).head match
        case tpe: Type.Data if tpe.definition.isTrait => functionValues.asTrait(data, tpe, right)
        case _                                        => right
      callFunction(found.signature, args, List(left, target))
    case Type.Data(DataType.Array, List(element)) => Core.Call(arrayEquality(element), List(left, right))
    case Type.Data(DataType.List, args)      => callLibrary(Known.SameLists, args, left, right)
    case Type.Data(DataType.Map | DataType.MtMap, args)   => callLibrary(Known.SameTables, args, left, right)
    case Type.Data(DataType.Set | DataType.MtSet, args)   => callLibrary(Known.SameTables, args :+ Type.Unit, left, right)
    case Type.Data(DataType.SortedMap, args)              => callLibrary(Known.SameMaps, args, left, right)
    case Type.Data(DataType.SortedSet, args)              => callLibrary(Known.SameSets, args, left, right)
    case Type.Data(DataType.MtPriorityQueue, _) =>
      throw Unsupported(s"'$current' compares priority queues, which have no order that could be compared")
    case data @ Type.Data(definition, _) if definition.isCollection =>
      val List(element) = Members.as(data, DataType.Collection).get.args: @unchecked
      def items(value: Core): Core = callMethod(data, Known.ToArray, value)
      Core.Call(arrayEquality(element), List(items(left), items(right)))
    case Type.Data(definition, _) if definition.isClass => once(left)(first => once(right)(Core.Same(first, _)))
    case data: Type.Data if data.definition.isTrait     => Core.Call(equalityBehind(data), List(left, right))
    case data: Type.Data             => Core.Call(equality(data), List(left, right))
    case Type.String                 => Core.Call(Runtime.equal, List(left, right))
    case _: Type.Function            => throw Unsupported(s"'$current' compares functions, which is not possible")
    case Type.Half | Type.Float | Type.Double => Core.Binary(BinaryOp.DecimalEqual, left, right)
    case Type.Unit                   => Core.Then(left, Core.Then(right, Core.BoolConst(true)))
    case _                           => Core.Binary(BinaryOp.Equal, left, right)

  /** Turns the bits of a `ULong` into a number with a sign, so that the order stays the same. */
  private def withOrder(value: Core): Core = Core.Binary(BinaryOp.Xor, value, Core.IntConst(Long.MinValue))

  /** Compares two values whose type has an order. */
  def compare(op: CompareOp, tpe: Type, left: Core, right: Core): Core = tpe match
    case Type.Char      => Core.Binary(numbers.wholeOp(op), left, right)
    case Type.ULong     => Core.Binary(numbers.wholeOp(op), withOrder(left), withOrder(right))
    case _: Type.Whole => Core.Binary(numbers.wholeOp(op), numbers.withSign(tpe, left), numbers.withSign(tpe, right))
    case basic if basic.holdsDecimal                 => Core.Binary(numbers.decimalOp(op), left, right)
    case _                                           => Core.Binary(numbers.wholeOp(op), order(tpe, left, right), Core.Int32Const(0))

  /** Like `<`, but every number comes before one that is "not a number", so that all of them have an order. */
  def isBefore(tpe: Type, left: Core, right: Core): Core =
    val isLess = compare(CompareOp.Less, tpe, left, right)
    if tpe.holdsDecimal then
      def isNumber(value: Core): Core = Core.Binary(BinaryOp.DecimalEqual, value, value)
      Core.If(isLess, Core.BoolConst(true), both(isNumber(left), Core.If(isNumber(right), Core.BoolConst(false), Core.BoolConst(true))))
    else isLess

  def hasRank(tpe: Type): Boolean = tpe.isNumeric || tpe == Type.Char

  /** A whole number for each value of a type that has a rank. Of two values, one
    * has a lower number exactly if `isBefore` puts it before the other.
    */
  def rank(tpe: Type, value: Core): Core = tpe match
    case Type.Long  => value
    case Type.ULong => withOrder(value)
    case Type.Half | Type.Float => rank(Type.Double, Core.Convert(value, core.Type.Float64))
    case Type.Double =>
      // Adding 0.0 turns -0.0 into 0.0, which is equal to it.
      once(Core.Binary(BinaryOp.DecimalAdd, value, Core.Float64Const(0))) { value =>
        val ofNumber = once(Core.Bits(value)) { bits =>
          // The bits of negative numbers have the opposite order, apart from the sign.
          val others = Core.Binary(BinaryOp.UnsignedShiftRight, Core.Binary(BinaryOp.SignedShiftRight, bits, Core.IntConst(63)), Core.IntConst(1))
          Core.Binary(BinaryOp.Xor, bits, others)
        }
        Core.If(Core.Binary(BinaryOp.DecimalEqual, value, value), ofNumber, Core.IntConst(Long.MaxValue))
      }
    case _ => numbers.converted(value, tpe, core.Type.Int64)

  /** A number below 0, 0 or a number above 0. The operands can be read several times. */
  def order(tpe: Type, left: Core, right: Core): Core = tpe match
    case Type.String => Core.Call(Runtime.compare, List(left, right))
    case data @ Type.Data(definition, args) if definition.isTuple =>
      val name = s"${keyOf(data)} (order)"
      requestOnce(name) {
        val (a, b) = (Core.Local("left"), Core.Local("right"))
        val orders = args.zipWithIndex.map((tpe, index) => order(tpe, Core.Field(a, 0, index), Core.Field(b, 0, index)))
        val body = orders.reduceRight { (first, others) =>
          once(first)(found => Core.If(Core.Binary(BinaryOp.Equal, found, Core.Int32Const(0)), others, found))
        }
        core.Function(name, List(core.Param("left", coreType(data)), core.Param("right", coreType(data))), core.Type.Int32, body)
      }
      Core.Call(name, List(left, right))
    case data: Type.Data => callFunction(DataType.Ordered.methods(Known.Compare.name), List(data, data), List(left, right))
    case basic =>
      Core.If(isBefore(basic, left, right), Core.Int32Const(-1), Core.If(isBefore(basic, right, left), Core.Int32Const(1), Core.Int32Const(0)))

  /** Keep IEEE comparisons for scalar expressions. Keys and the fields of
    * compound values need a reflexive comparison, including for NaNs.
    */
  def sameValue(tpe: Type, left: Core, right: Core): Core =
    if !tpe.holdsDecimal then equal(tpe, left, right)
    else once(left) { a =>
      once(right) { b =>
        val bothNaN = both(Core.Binary(BinaryOp.DecimalNotEqual, a, a), Core.Binary(BinaryOp.DecimalNotEqual, b, b))
        Core.If(Core.Binary(BinaryOp.DecimalEqual, a, b), Core.BoolConst(true), bothNaN)
      }
    }

  /** Whether a type of the library with its own `==` also has hashes that fit it, as `Decimal` does. */
  private def hasOwnHash(data: Type.Data): Boolean = data.definition.isLibrary && Members.equality(data).isDefined && Members.method(data, Known.Hash.name).isDefined

  /** Equal values have the same hash. */
  def hash(tpe: Type, value: Core): Core =
    def constant(value: Int): Core = Core.Int32Const(value)
    /** The upper half of a product, whose bits depend on all of those in the number. */
    def mixed(number: Core): Core =
      val product = Core.Binary(BinaryOp.WrappingMul, number, Core.IntConst(0x9e3779b97f4a7c15L))
      Core.Convert(Core.Binary(BinaryOp.UnsignedShiftRight, product, Core.IntConst(32)), core.Type.Int32)
    tpe match
      case Type.Long | Type.ULong =>
        // The product alone would leave out what only differs in the first bits.
        once(value)(value => mixed(Core.Binary(BinaryOp.Xor, value, Core.Binary(BinaryOp.UnsignedShiftRight, value, Core.IntConst(32)))))
      case _: Type.Whole | Type.Char => mixed(numbers.converted(value, tpe, core.Type.Int64))
      case Type.Bool         => Core.If(value, constant(1), constant(0))
      case Type.Unit            => Core.Then(value, constant(0))
      case Type.String          => Core.Call(Runtime.hashText, List(value))
      // The numeric rank already normalizes signed zeros and all NaN payloads.
      case Type.Double | Type.Half | Type.Float => hash(Type.Long, rank(tpe, value))
      case data @ Type.Data(definition, _) =>
        if definition.isChangeable then throw Unsupported(s"${tpe.show} can't be the key of a map or an element of a set, because its content can change")
        else if definition.isCollection || hasOwnHash(data) then callMethod(data, Known.Hash, value)
        else if Members.equality(data).isDefined then
          throw Unsupported(s"${tpe.show} can't be the key of a map or an element of a set, because it has its own '=='")
        else if definition.isClass then at(value)(place => mixed(Core.AddressOf(place)))
        else if definition.isTrait then
          val name = s"${keyOf(data)} (hash)"
          val params = List(core.Param("value", coreType(data)))
          val place = Core.Local("value")
          requestOver(name) {
            val choices = functionValues.behind(data).zipWithIndex.map((tpe, index) => hash(tpe, Core.Field(place, index, 0)))
            core.Function(name, params, core.Type.Int32, functionValues.choosing(place, choices, name, params))
          }
          Core.Call(name, List(value))
        else
          val name = s"${keyOf(data)} (hash)"
          requestOnce(name) {
            val place = Core.Local("value")
            def combined(first: Core, second: Core): Core =
              Core.Binary(BinaryOp.WrappingAdd, Core.Binary(BinaryOp.WrappingMul, first, constant(31)), second)
            val body = perCase(data, place) { dataCase =>
              dataCase.fieldTypes(data.args).zipWithIndex.map((tpe, index) => hash(tpe, Core.Field(place, dataCase.index, index)))
                .foldLeft(constant(dataCase.index + 1))(combined)
            }
            core.Function(name, List(core.Param("value", coreType(data))), core.Type.Int32, body)
          }
          Core.Call(name, List(value))
      case _: Type.Function => throw Unsupported(s"'$current' compares functions, which is not possible")
      case other            => throw IllegalArgumentException(s"$other has no hash")

  /** Equal values have the same one, in each run of a program and on every system.
    * It can stand for the value itself, because two different values almost never share it.
    */
  def longHash(tpe: Type, value: Core): Core =
    def mixed(number: Core): Core = callLibrary(Known.Mixed, Nil, number)
    def unsupported(reason: String) = throw Unsupported(s"a sketch can't tell apart values of the type ${tpe.show}, because $reason")
    tpe match
      case basic if hasRank(basic) => mixed(rank(basic, value))
      case Type.Bool             => mixed(Core.If(value, Core.IntConst(1), Core.IntConst(0)))
      case Type.Unit             => Core.Then(value, Core.IntConst(0))
      case Type.String           => Core.Call(Runtime.longHashText, List(value))
      case data @ Type.Data(definition, _) =>
        if definition.isChangeable then unsupported("their content can change")
        else if definition.isUnordered then callMethod(data, Known.LongHashInAnyOrder, value)
        else if definition.isCollection || hasOwnHash(data) then callMethod(data, Known.LongHash, value)
        else if Members.equality(data).isDefined then unsupported("it has its own '=='")
        else if definition.isClass then unsupported("they are objects")
        else
          val name = s"${keyOf(data)} (long hash)"
          val params = List(core.Param("value", coreType(data)))
          val place = Core.Local("value")
          if definition.isTrait then
            requestOver(name) {
              val choices = functionValues.behind(data).zipWithIndex.map((tpe, index) => longHash(tpe, Core.Field(place, index, 0)))
              core.Function(name, params, core.Type.Int64, functionValues.choosing(place, choices, name, params))
            }
          else
            requestOnce(name) {
              val body = perCase(data, place) { dataCase =>
                dataCase.fieldTypes(data.args).zipWithIndex.map((tpe, index) => longHash(tpe, Core.Field(place, dataCase.index, index)))
                  .foldLeft(Core.IntConst(dataCase.index + 1): Core) { (before, next) =>
                    mixed(Core.Binary(BinaryOp.WrappingAdd, Core.Binary(BinaryOp.WrappingMul, before, Core.IntConst(31)), next))
                  }
              }
              core.Function(name, params, core.Type.Int64, body)
            }
          Core.Call(name, List(value))
      case _: Type.Function => unsupported("they are functions")
      case other            => throw IllegalArgumentException(s"$other has no hash")

  private def arrayEquality(element: Type): String =
    val tpe = Type.array(element)
    val name = s"${keyOf(tpe)} (==)"
    requestOnce(name) {
      val (left, right) = (Core.Local("left"), Core.Local("right"))
      val index = Core.Local("index")
      def here(array: Core)(use: Core => Core): Core = once(Core.Element(array, index)())(use)
      val isInside = Core.Binary(BinaryOp.SignedLess, index, Core.Length(left))
      val sameHere = here(left)(first => here(right)(second => sameValue(element, first, second)))
      val next = Core.Assign("index", Core.Binary(BinaryOp.WrappingAdd, index, Core.Int32Const(1)))
      // The loop ends at the first difference.
      val search = Core.Then(loop(both(isInside, sameHere), next), not(isInside))
      val body = both(
        Core.Binary(BinaryOp.Equal, Core.Length(left), Core.Length(right)),
        Core.LetMutable("index", Core.Int32Const(0), search)
      )
      core.Function(name, List(core.Param("left", coreType(tpe)), core.Param("right", coreType(tpe))), core.Type.Bool, body)
    }

  private def equality(data: Type.Data): String =
    val name = s"${keyOf(data)} (==)"
    requestOnce(name) {
      val tpe = coreType(data)
      val (left, right) = (Core.Local("left"), Core.Local("right"))
      val fieldTests = data.definition.cases.map { dataCase =>
        dataCase.fieldTypes(data.args).zipWithIndex.map { (tpe, index) =>
          sameValue(tpe, Core.Field(left, dataCase.index, index), Core.Field(right, dataCase.index, index))
        }.reduceRightOption(both).getOrElse(Core.BoolConst(true))
      }
      val sameFields = perCase(data, left)(dataCase => fieldTests(dataCase.index))
      val body =
        if data.definition.cases.length == 1 then sameFields
        else both(Core.Binary(BinaryOp.Equal, Core.CaseOf(left), Core.CaseOf(right)), sameFields)
      core.Function(name, List(core.Param("left", tpe), core.Param("right", tpe)), core.Type.Bool, body)
    }

  private def equalityBehind(data: Type.Data): String =
    val name = s"${keyOf(data)} (==)"
    requestOver(name) {
      val (left, right) = (Core.Local("left"), Core.Local("right"))
      val params = List(core.Param("left", coreType(data)), core.Param("right", coreType(data)))
      val choices = functionValues.behind(data).zipWithIndex.map((tpe, index) => sameValue(tpe, Core.Field(left, index, 0), Core.Field(right, index, 0)))
      val sameType = Core.Binary(BinaryOp.Equal, Core.CaseOf(left), Core.CaseOf(right))
      core.Function(name, params, core.Type.Bool, both(sameType, functionValues.choosing(left, choices, name, params)))
    }

  def inOrder(parts: List[Core]): Core = parts.foldRight(Core.UnitConst: Core)(Core.Then(_, _))

  /** Evaluates all the values, and gives `use` each piece with a way to read its value. */
  def withValues(pieces: List[PrintPiece])(use: List[(PrintPiece, Core)] => Core): Core =
    def evaluate(rest: List[PrintPiece], read: Vector[(PrintPiece, Core)]): Core = rest match
      case (piece @ PrintPiece.Characters(_)) :: more => evaluate(more, read :+ (piece, Core.UnitConst))
      case (piece @ PrintPiece.Value(value)) :: more  => once(expr(value))(found => evaluate(more, read :+ (piece, found)))
      case Nil                                       => use(read.toList)
    evaluate(pieces, Vector.empty)
