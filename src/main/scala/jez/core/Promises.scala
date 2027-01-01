package jez.core

import scala.collection.mutable

/** What a function promises about its speed. The compiler looks at everything that it calls to find out whether that is true. */
enum Promise(val annotation: String):
  /** It never asks for memory. */
  case NoAllocation extends Promise("noAllocation")

  /** It never waits for a file, the network, a lock or another thread. */
  case NoWaiting extends Promise("noWaiting")

/** Finds what breaks promises. This looks at the tree as `Lowering` leaves it, so the answer doesn't depend on what later
  * steps make faster. Only small arrays are an exception, as `remaining` tells. Ways that surely stop the program don't count. Giving up data doesn't count either.
  */
final class Promises(program: Program):
  import Promises.*

  private val functions = program.functions.map(one => one.name -> one).toMap
  private val externals = program.externals.map(one => one.name -> one).toMap
  private val stopping = mutable.Map.empty[String, Boolean]

  /** What breaks the promise of this function, each with the way that leads there. */
  def broken(promise: Promise, function: String): List[Broken] =
    val found = mutable.ListBuffer.empty[Broken]
    val seen = mutable.Set(function)
    // The shortest way is the easiest one to understand.
    val waiting = mutable.Queue(function -> List.empty[Call])
    while waiting.nonEmpty do
      val (name, way) = waiting.dequeue()
      def visit(expr: Expr, place: Option[Place]): Unit = if !stops(expr) then
        val here = expr match
          case Expr.At(own, _) => Some(own)
          case _               => place
        for reason <- reasonIn(expr, promise) do found += Broken(reason, (Call(name, here) :: way).reverse)
        expr match
          case Expr.Call(called, _) if functions.contains(called) && seen.add(called) => waiting += called -> (Call(name, here) :: way)
          case _                                                                      => ()
        expr.parts.foreach(visit(_, here))
      functions.get(name).foreach(one => visit(one.body, None))
    found.toList

  private def reasonIn(expr: Expr, promise: Promise): Option[Reason] = promise match
    case Promise.NoAllocation =>
      expr match
        case Expr.NewArray(_, _, _)                                                               => Some(Reason.NewArray)
        case Expr.Append(_, _) | Expr.AppendTo(_, _, _, _)                                        => Some(Reason.Grows)
        case Expr.Make(layout, index, fields) if fields.nonEmpty && program.layout(layout).exists(_.boxed) => Some(Reason.NewObject(layout, index))
        case Expr.WeakTo(_)                                                                       => Some(Reason.NewWeak)
        case Expr.Call(name, _) =>
          externals.get(name).flatMap { external =>
            if external.result == Type.Text then Some(Reason.NewText)
            else if external.stops || external.effects(Effect.Locks) || isPlain(external) then None
            else Some(Reason.Unknown)
          }
        case _ => None
    case Promise.NoWaiting =>
      expr match
        case Expr.Call(name, _) =>
          externals.get(name).flatMap { external =>
            if external.stops || external.effects(Effect.Local) || quick(name) then None
            else if external.effects(Effect.Locks) then Some(Reason.Locks)
            else if external.waits || external.effects(Effect.Starts) then Some(Reason.Waits)
            else Some(Reason.Unknown)
          }
        case _ => None

  /** Whether the program can't go on after this. */
  private def stops(expr: Expr): Boolean = !returns(expr) && surelyStops(expr)

  private def returns(expr: Expr): Boolean = expr.isInstanceOf[Expr.Return] || expr.parts.exists(returns)

  private def surelyStops(expr: Expr): Boolean = expr match
    case Expr.Stop(_) | Expr.StopAtIndex(_, _, _) => true
    case Expr.If(condition, yes, no)              => surelyStops(condition) || surelyStops(yes) && surelyStops(no)
    case Expr.While(condition, _)                 => surelyStops(condition)
    case Expr.Call(name, args)                    => args.exists(surelyStops) || externals.get(name).exists(_.stops) || functions.get(name).exists(neverReturns)
    case other                                    => other.parts.exists(surelyStops)

  private def neverReturns(function: Function): Boolean =
    stopping.getOrElse(function.name, {
      // A function that calls itself is no reason to say so.
      stopping(function.name) = false
      val found = stops(function.body)
      stopping(function.name) = found
      found
    })

object Promises:
  /** A call inside of `function`, or what breaks the promise there. */
  final case class Call(function: String, place: Option[Place])

  /** `way` starts with the function that has the promise. */
  final case class Broken(reason: Reason, way: List[Call]):
    private[Promises] def place: Option[Place] = way.flatMap(_.place).lastOption

  /** What of `found` still holds if `later` is what a later step of the compiler leaves. It can only take arrays away. */
  def remaining(found: List[Broken], later: => List[Broken]): List[Broken] =
    val (arrays, others) = found.partition(_.reason == Reason.NewArray)
    if arrays.isEmpty then found
    else
      val left = later.filter(_.reason == Reason.NewArray)
      val places = left.map(_.place).toSet
      // Without a place for each, nothing tells which ones are left.
      if left.forall(one => one.place.isDefined && arrays.exists(_.place == one.place)) then others ++ arrays.filter(one => places(one.place)) else found

  enum Reason:
    case NewArray, Grows, NewText, NewWeak, Locks, Waits, Unknown
    case NewObject(layout: String, index: Int)

  /** Functions in C that others can notice, but that neither ask for memory nor wait. */
  private val quick = Set("jez_clock_now", "jez_clock_steady", "jez_parallel_clock", "jez_bits_double", "jez_bits_float", "jez_double_bits", "jez_float_bits")

  /** What the names of functions in C start with that only look at what they get. Others, such as those for JSON, keep memory of their own. */
  private val plain = List("llvm.", "cr_", "jez_vector_", "jez_math_", "jez_decimal_", "jez_text_", "jez_character_", "jez_bytes_")

  /** These need memory for long texts. */
  private val withRoom = Set("jez_text_find", "jez_text_to_decimal", "jez_decimal_read")

  private def isPlain(external: External): Boolean =
    quick(external.name) || external.effects(Effect.Local) && !withRoom(external.name) && plain.exists(external.name.startsWith)
