package jez.lower

import jez.core
import jez.core.BinaryOp
import jez.core.Expr as Core
import jez.typed.*

/** Whether a value fits a pattern, and the names that it gives to parts of it. */
private final class PatternTests(lowering: Lowering):
  import lowering.*

  /** Tries the cases from first to last. The last one always fits, because the cases cover every value. */
  def matching(value: Core, cases: List[Branch]): Core =
    val Branch(pattern, guard, body) = cases.head
    val result = binding(pattern, value, expr(body))
    if cases.tail.isEmpty then result
    else
      val passes = guard.fold(Core.BoolConst(true))(guard => binding(pattern, value, expr(guard)))
      both(fits(pattern, value), passes) match
        case Core.BoolConst(true) => result
        case test                 => Core.If(test, result, matching(value, cases.tail))

  /** Whether the data at `place` fits the pattern. */
  def fits(pattern: Pattern, place: Core): Core = pattern match
    case Pattern.Anything       => Core.BoolConst(true)
    case Pattern.Bind(_, inner) => fits(inner, place)
    case Pattern.Is(value)      => comparisons.equal(actual(value.tpe), place, expr(value))
    case Pattern.HasType(outer, tpe, inner) =>
      val (data, found) = (dataOf(outer), actual(tpe))
      val name = functionValues.typeTest(data, found)
      if !hasTests(inner) then Core.Call(name, List(place))
      else both(Core.Call(name, List(place)), once(Core.Call(functionValues.typeCast(data, found), List(place)))(fits(inner, _)))
    case Pattern.OneOf(options) =>
      options.map(fits(_, place)).reduceRight((option, others) => Core.If(option, Core.BoolConst(true), others))
    case Pattern.Fits(dataCase, fields) =>
      val hasCase =
        if dataCase.definition.cases.length == 1 then Core.BoolConst(true)
        else Core.Binary(BinaryOp.Equal, Core.CaseOf(place), Core.Int32Const(dataCase.index))
      fields.zipWithIndex.foldLeft(hasCase) { case (test, (field, index)) =>
        both(test, fits(field, Core.Field(place, dataCase.index, index)))
      }
    case all @ Pattern.Holes(_, holes) =>
      holes.zipWithIndex.foldLeft(callLibrary(Known.HasHoles, Nil, place, textsOf(all))) { case (test, (inner, index)) =>
        if hasTests(inner) then both(test, once(hole(all, index, place))(fits(inner, _))) else test
      }
    case Pattern.Items(elements, rest, tpe) =>
      withItems(tpe, place) { items =>
        val size = Core.Length(items)
        val count = Core.Int32Const(elements.length)
        val hasSize = if rest.isDefined then Core.Binary(BinaryOp.SignedLessOrEqual, count, size) else Core.Binary(BinaryOp.Equal, size, count)
        elements.zipWithIndex.foldLeft(hasSize) { case (test, (element, index)) =>
          if hasTests(element) then both(test, once(Core.Element(items, Core.Int32Const(index))())(fits(element, _))) else test
        }
      }

  /** The texts of a pattern as one, because a constant needs no memory. */
  private def textsOf(pattern: Pattern.Holes): Core = expr(Expr.Text(pattern.texts.mkString("\u0000")))

  private def hole(pattern: Pattern.Holes, index: Int, place: Core): Core = callLibrary(Known.Hole, Nil, place, textsOf(pattern), Core.Int32Const(index))

  /** The array with the elements of an array or a vector at `place`. */
  private def withItems(tpe: Type, place: Core)(body: Core => Core): Core = dataOf(tpe) match
    case Type.Data(DataType.MtVector, _) => once(Core.Load(place, 0, 0))(body)
    case _                               => body(place)

  /** Gives the pattern's names to the parts of the data at `place`, for use in
    * `body`. All fields of a value are bound next to each other, before the
    * parts inside them, because then `jez.core.Counting` can take the value apart.
    */
  def binding(pattern: Pattern, place: Core, body: => Core): Core = pattern match
    case Pattern.Bind(variable, inner) =>
      if variable.mutable then
        // The parts must not change together with the variable.
        once(place)(value => bind(variable, value, binding(inner, value, body)))
      else bind(variable, place, binding(inner, Core.Local(nameFor(variable)), body))
    case Pattern.Fits(dataCase, fields) =>
      val parts = fields.zipWithIndex.filter((field, _) => hasNames(field)).map { (field, index) =>
        val (name, rest) = field match
          case Pattern.Bind(variable, inner) if !variable.mutable => (nameFor(variable), inner)
          case _                                                  => (nameTemporary(), field)
        (name, Core.Field(place, dataCase.index, index), rest)
      }
      val inside = parts.foldRight(() => body) { case ((name, _, rest), next) => () => binding(rest, Core.Local(name), next()) }
      parts.foldRight(inside()) { case ((name, value, _), next) => Core.Let(name, value, next) }
    case Pattern.Items(elements, rest, tpe) =>
      withItems(tpe, place) { items =>
        val named = elements.zipWithIndex.collect { case (element, index) if hasNames(element) => element -> Core.Element(items, Core.Int32Const(index))() }
        val others = rest.filter(hasNames).map { pattern =>
          pattern -> callLibrary(Known.Part, dataOf(tpe).args, items, Core.Int32Const(elements.length), Core.Length(items))
        }
        (named ++ others).foldRight(() => body) { case ((pattern, value), next) => () => once(value)(binding(pattern, _, next())) }()
      }
    case all @ Pattern.Holes(_, holes) =>
      holes.zipWithIndex.filter((inner, _) => hasNames(inner)).foldRight(() => body) { case ((inner, index), next) =>
        () => once(hole(all, index, place))(binding(inner, _, next()))
      }()
    case Pattern.HasType(outer, tpe, inner) =>
      if hasNames(inner) then once(Core.Call(functionValues.typeCast(dataOf(outer), actual(tpe)), List(place)))(binding(inner, _, body)) else body
    case Pattern.Anything | Pattern.Is(_) | Pattern.OneOf(_) => body

  private def hasNames(pattern: Pattern): Boolean = pattern match
    case Pattern.Bind(_, _)                                  => true
    case Pattern.Fits(_, fields)                             => fields.exists(hasNames)
    case Pattern.Items(elements, rest, _)                    => (elements ++ rest).exists(hasNames)
    case Pattern.Holes(_, holes)                             => holes.exists(hasNames)
    case Pattern.HasType(_, _, inner)                        => hasNames(inner)
    case Pattern.Anything | Pattern.Is(_) | Pattern.OneOf(_) => false

  /** Whether some values don't fit the pattern. */
  private def hasTests(pattern: Pattern): Boolean = pattern match
    case Pattern.Anything       => false
    case Pattern.Bind(_, inner) => hasTests(inner)
    case _                      => true
