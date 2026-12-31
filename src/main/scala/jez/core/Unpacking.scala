package jez.core

import scala.collection.mutable

/** Replaces an object that nothing but the code around it can see with a local for each of its fields.
  *
  * Such an object is made, bound to a name, and only its fields are read or changed. Small functions
  * that get it, such as its methods, move to where they are called, and so do those that make it.
  * Without the object, there is nothing to allocate or to count, and LLVM sees the numbers of a loop.
  *
  * An object stays if anything else could notice it: a weak reference, a comparison, other data,
  * a result, or a function that is too long or that calls itself.
  */
object Unpacking:

  def unpack(program: Program): Program =
    if program.layouts.exists(_.boxed) then ProgramUnpacking(program).unpack() else program

  /** A function up to this size can move to its call. */
  private[core] val mostParts = 80

  /** How much a function can grow in all. */
  private[core] val mostGrowth = 1500

private final class ProgramUnpacking(program: Program):
  private val byName = program.functions.map(f => f.name -> f).toMap
  private val ownership = Ownership(program)
  private val movable = mutable.Map.empty[String, Option[Function]]
  private var names = 0
  private var growth = 0

  def unpack(): Program = program.copy(functions = program.functions.map { function =>
    growth = 0
    function.copy(body = change(function.body))
  })

  /** A new name. Those that start with a point can give up their value before they go out of scope, so that stays as it is. */
  private def newName(from: String): String =
    names += 1
    s"$from.$names"

  private def change(expr: Expr): Expr = expr match
    case Expr.Let(name, value, body) =>
      val changed = change(value)
      unpacked(name, changed, body).fold(Expr.Let(name, changed, change(body)))(change)
    case other => other.mapParts(change)

  /** The same as a `Let` with this name, but without the object, if that is possible. */
  private def unpacked(name: String, value: Expr, body: Expr): Option[Expr] =
    val before = growth
    val found =
      for
        (steps, made) <- making(value)
        layout <- program.layout(made.layout) if layout.boxed && !ownership.isObserved(Type.Data(made.layout))
        fields = made.fields.map(_ => newName(".unpacked"))
        rewriting = Rewriting(made, fields)
        changed <- rewriting.change(body, Set(name))
      yield
        val inside = fields.zip(made.fields).zipWithIndex.foldRight(changed) { case (((field, value), index), rest) =>
          if rewriting.stored(index) then Expr.LetMutable(field, value, rest) else Expr.Let(field, value, rest)
        }
        steps.foldRight(inside) { case ((name, value), rest) => Expr.Let(name, value, rest) }
    if found.isEmpty then growth = before
    found

  /** What `value` does before it makes an object, and how it makes it. */
  private def making(value: Expr): Option[(List[(String, Expr)], Expr.Make)] = value match
    case made: Expr.Make => Some((Nil, made))
    case Expr.Call(name, args) =>
      for
        function <- movableOf(name) if makes(function.body)
        found <- making(moved(function, args, Map.empty))
      yield found
    case Expr.Let(name, first, Expr.Local(result)) if name == result => making(first)
    // The parameters of a class that are fields with 'mt'
    case Expr.LetMutable(name, first, rest) if isFixed(name, rest) => making(Expr.Let(name, first, rest))
    // The name reaches further then, so it has to be a new one.
    case Expr.Let(name, first, rest) if makes(value) && !typeOf(first).exists(ownership.isObserved) =>
      val local = newName(".step")
      making(Parting.reading(rest, name, local)).map((steps, made) => ((local, first) :: steps, made))
    case _ => None

  /** Whether nothing gives the variable another value. */
  private def isFixed(name: String, body: Expr): Boolean = body match
    case Expr.Assign(`name`, _) | Expr.Append(`name`, _) => false
    case other                                           => other.parts.forall(isFixed(name, _))

  private def typeOf(expr: Expr): Option[Type] = ownership.quickTypes.of(expr, _ => None)

  private def makes(body: Expr): Boolean = body match
    case _: Expr.Make         => true
    case Expr.Let(name, made, Expr.Local(result)) if name == result => makes(made)
    case Expr.Let(_, _, rest) => makes(rest)
    case Expr.LetMutable(name, _, rest) => isFixed(name, rest) && makes(rest)
    case Expr.Call(name, _)   => movableOf(name).exists(function => makes(function.body))
    case _                    => false

  /** The function, if it can move to where it is called. */
  private def movableOf(name: String): Option[Function] = movable.getOrElseUpdate(name, {
    def size(expr: Expr): Int = 1 + expr.parts.map(size).sum
    // What these do depends on the function that they are in.
    def isBound(expr: Expr): Boolean = (expr match
      case _: (Expr.Return | Expr.Take | Expr.Put | Expr.Resize)                                                => true
      case Expr.Call(Cancelling.isCancelled | Cancelling.hold | Cancelling.release | Cancelling.border, _) => true
      case _                                                                                                    => false
    ) || expr.parts.exists(isBound)
    byName.get(name).filter { function =>
      !program.taskRunner.contains(name) && size(function.body) <= Unpacking.mostParts && !isBound(function.body) && !ownership.leadsTo(name, name)
    }
  })

  /** The body of a function with new names, where the parameters in `known` stand for other locals. */
  private def moved(function: Function, args: List[Expr], known: Map[Int, String]): Expr =
    def renamed(expr: Expr, to: Map[String, String]): Expr =
      growth += 1
      def own(name: String): String = to.getOrElse(name, name)
      expr match
        case Expr.Local(name) => Expr.Local(own(name))
        case Expr.Let(name, value, body) =>
          val local = newName(name)
          Expr.Let(local, renamed(value, to), renamed(body, to.updated(name, local)))
        case Expr.LetMutable(name, value, body) =>
          val local = newName(name)
          Expr.LetMutable(local, renamed(value, to), renamed(body, to.updated(name, local)))
        case Expr.Assign(name, value) => Expr.Assign(own(name), renamed(value, to))
        case Expr.Append(name, value) => Expr.Append(own(name), renamed(value, to))
        case other                    => other.mapParts(renamed(_, to))
    val locals = function.params.zipWithIndex.map((param, index) => known.getOrElse(index, newName(param.name)))
    val body = renamed(function.body, function.params.map(_.name).zip(locals).toMap)
    locals.zip(args).zipWithIndex.filterNot((_, index) => known.contains(index)).foldRight(body) { case (((local, value), _), rest) => Expr.Let(local, value, rest) }

  /** Puts `fields` in the place of the object that `made` makes. */
  private final class Rewriting(made: Expr.Make, fields: List[String]):
    /** The fields that get another value later. */
    val stored = mutable.Set.empty[Int]

    /** `itself` has the names of the object. The result is empty if the object has to exist. */
    def change(expr: Expr, itself: Set[String]): Option[Expr] = expr match
      case Expr.Field(Expr.Local(name), made.caseIndex, index) if itself(name) => Some(Expr.Local(fields(index)))
      case Expr.Load(Expr.Local(name), made.caseIndex, index) if itself(name)  => Some(Expr.Local(fields(index)))
      case Expr.CaseOf(Expr.Local(name)) if itself(name)                       => Some(Expr.Int32Const(made.caseIndex))
      case Expr.Store(Expr.Local(name), made.caseIndex, index, value) if itself(name) =>
        stored += index
        change(value, itself).map(Expr.Assign(fields(index), _))
      case Expr.Local(name) => Option.when(!itself(name))(expr)
      case Expr.Let(name, Expr.Local(other), body) if itself(other) => change(body, itself + name)
      case Expr.Let(name, _, _) if itself(name)                     => None
      case Expr.LetMutable(name, _, _) if itself(name)              => None
      case Expr.Call(name, args) if args.exists { case Expr.Local(arg) => itself(arg); case _ => false } =>
        val known = args.zipWithIndex.collect { case (Expr.Local(arg), index) if itself(arg) => index -> newName(".itself") }.toMap
        movableOf(name).filter(_ => growth < Unpacking.mostGrowth).flatMap(function => change(moved(function, args, known), itself ++ known.values))
      case other =>
        var isPossible = true
        val changed = other.mapParts { part =>
          if !isPossible then part
          else
            change(part, itself).getOrElse {
              isPossible = false
              part
            }
        }
        Option.when(isPossible)(changed)
