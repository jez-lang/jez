package jez.lower

import scala.collection.mutable

import jez.core.Pass
import jez.typed.*

/** Results of `map` that are calculated again wherever they are used, because that is faster than keeping them. */
private final class Repeats(lowering: Lowering):
  import lowering.*

  /** The functions that only calculate a bit, so that they can also run if nobody needs what they give. */
  val harmless = mutable.Set.empty[String]

  /** Variables such as `ys` in `vl ys = xs.map(_ + 1)`, if calculating the elements again wherever they are used is
    * faster than keeping them.
    */
  val repeated = mutable.Map.empty[Variable, Expr.Call]

  /** The variables of a block that `repeated` can have. Their elements are numbers, and come from a few quick operations
    * on those of a `Vector`. What follows goes through them a few times at most, or reads single ones, and never in a loop.
    */
  def repeatable(statements: List[Statement], result: Expr): Map[Variable, Expr.Call] =
    if mode != BuildMode.Release || without(Pass.Fusion) then Map.empty
    else
      // What is made from such elements is kept, so that nothing is calculated again and again.
      statements.tails.foldLeft(Map.empty[Variable, Expr.Call]) {
        case (found, Statement.Define(variable, call @ Expr.Call(function, _, Some(Expr.Read(from)), List(Argument(_, Expr.Lambda(List(item), body))), false)) :: rest)
            if !variable.mutable && !from.mutable && Known.Map.isNamed(function) && isLibraryMethod(function) && isVectorOfNumbers(from.tpe) && isVectorOfNumbers(variable.tpe)
              && !repeated.contains(from) && !found.contains(from) && isQuick(body, item, passesThrough(variable, (rest, result))) =>
          found.updated(variable, call)
        case (found, _) => found
      }

  private def isVectorOfNumbers(tpe: Type): Boolean = actual(tpe) match
    case Type.Data(DataType.Vector, List(element)) => element.isWhole || element.isDecimal
    case _                                         => false

  /** Whether calculating the elements again is faster, for what goes through them so many times. A product and a sum of
    * whole numbers in one step take longer than reading their result, so they only pay off if nothing does it twice.
    */
  private def isQuick(body: Expr, item: Variable, passes: Option[Int]): Boolean = passes.exists(count => isHarmless(body, List(item), withProducts = count <= 1))

  /** Whether an expression is a short calculation that can't stop the program in release mode. */
  def isHarmless(body: Expr, items: List[Variable], withProducts: Boolean): Boolean =
    def size(value: Expr): Int = value match
      case Expr.Read(variable) if !variable.mutable && (items.contains(variable) || actual(variable.tpe).isWhole || actual(variable.tpe).isDecimal) => 1
      case _: (Expr.WholeNumber | Expr.DecimalNumber) => 1
      case Expr.Arithmetic(op, left, right) if !Set(ArithmeticOp.Divide, ArithmeticOp.Remainder)(op) && (withProducts || op != ArithmeticOp.Multiply || actual(left.tpe).isDecimal) =>
        1 + size(left) + size(right)
      case Expr.Convert(value, tpe) if actual(value.tpe).isWhole && (actual(tpe).isWhole || actual(tpe).isDecimal) => 1 + size(value)
      case _ => 100
    size(body) <= 7

  /** How many times the code goes through the elements, if it does nothing else than that and reading a few single ones. */
  private def passesThrough(variable: Variable, code: Any): Option[Int] =
    var (passes, reads, isOther) = (0, 0, false)
    def visit(part: Any, isInside: Boolean): Unit = part match
      case Expr.Call(function, _, Some(Itself(`variable`)), args, false) if isLibraryMethod(function) =>
        if isInside then isOther = true
        else if Known.Size.isNamed(function) then reads += 1
        else if collectionMethods.passing(DataType.Collection.methods(function.name)) == Chains.Passing.Whole && args.forall(arg => arg.value.isInstanceOf[Expr.Lambda] || chains.isSimple(arg.value)) then passes += 1
        else isOther = true
        visit(args, isInside)
      case Expr.Element(Itself(`variable`), index, _) =>
        if isInside then isOther = true else reads += 1
        visit(index, isInside = true)
      case Expr.Read(`variable`) => isOther = true
      // Such a function can use the variable without showing it here.
      case Expr.Call(function, _, _, _, _) if function.place.isInstanceOf[Place.Local] => isOther = true
      case Expr.Lambda(_, body)            => visit(body, isInside = true)
      case Expr.While(condition, body)     => visit(List(condition, body), isInside = true)
      case Expr.ForEach(_, values, body, goesOn) =>
        visit(values, isInside)
        visit(List(body, goesOn), isInside = true)
      case Expr.FillArray(_, size, _, value) =>
        visit(size, isInside)
        visit(value, isInside = true)
      case _: (Type | Signature | DataCase | Parameter | Variable) => ()
      case parts: Iterable[?] => parts.foreach(visit(_, isInside))
      case part: Product      => part.productIterator.foreach(visit(_, isInside))
      case _                  => ()
    visit(code, isInside = false)
    Option.when(!isOther && passes <= 3 && reads <= 4 && passes + reads > 0)(passes)

  private def isLibraryMethod(function: Signature): Boolean =
    function.isLibrary && !function.name.startsWith("_") && function.owner.exists(owner => (owner eq DataType.Collection) || owner.isCollection) && DataType.Collection.methods.contains(function.name)

  /** A variable, or what it holds. */
  private object Itself:
    def unapply(value: Expr): Option[Variable] = value match
      case Expr.Read(variable)                                                     => Some(variable)
      case Expr.Field(target, dataCase, _, _) if dataCase.definition.isTransparent => unapply(target)
      case _                                                                       => None

  /** What to calculate instead of using a `repeated` variable. */
  object OnRepeated:
    def unapply(value: Expr): Option[Expr] =
      if repeated.isEmpty then None
      else
        value match
          case call @ Expr.Call(function, _, Some(Itself(variable)), _, false) if repeated.contains(variable) =>
            // There are as many elements as before the step.
            val steps = repeated(variable)
            Some(call.copy(receiver = if Known.Size.isNamed(function) then steps.receiver else Some(steps))(call.span))
          case element @ Expr.Element(Itself(variable), index, _) if repeated.contains(variable) =>
            val Expr.Call(_, _, Some(from), List(Argument(_, Expr.Lambda(List(item), body))), _) = repeated(variable): @unchecked
            Some(Expr.Block(List(Statement.Define(item, Expr.Element(from, index, item.tpe)(element.span))), body))
          case _ => None
