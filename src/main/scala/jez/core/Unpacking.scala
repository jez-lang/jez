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
  *
  * A small array that only the code around it can see, such as the one in `xs.flatMap(x => Vector(x, -x))`,
  * goes to the memory of the function for the same reasons.
  */
object Unpacking:

  def unpack(program: Program): Program =
    if program.layouts.exists(_.boxed) || program.arrays.nonEmpty then ProgramUnpacking(program).unpack() else program

  /** A function up to this size can move to its call. */
  private[core] val mostParts = 80

  /** How much a function can grow in all. */
  private[core] val mostGrowth = 1500

  /** How many elements an array in the memory of a function can have. */
  private[core] val mostElements = 16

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
      unpacked(name, changed, body).orElse(inPlace(name, changed, body)).fold(Expr.Let(name, changed, change(body)))(change)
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

  /** The same as a `Let` with this name, but with a small array in the memory of the function, if that is possible. */
  private def inPlace(name: String, value: Expr, body: Expr): Option[Expr] =
    if !isSmallArray(value, Set.empty) then None
    else
      val size = growth
      val found = placed(before(value, Set.empty)(Expr.Let(name, _, body)))
      if found.isEmpty then growth = size
      found

  /** Whether the result is a new array that is small enough. `known` has the names of such arrays. */
  private def isSmallArray(value: Expr, known: Set[String]): Boolean = value match
    case Expr.NewArray(element, Expr.Int32Const(size), true) => size <= Unpacking.mostElements && !program.isCounted(element)
    case Expr.Local(name)                                    => known(name)
    case Expr.Then(_, last)                                  => isSmallArray(last, known)
    case Expr.At(_, value)                                   => isSmallArray(value, known)
    case Expr.Let(name, first, rest) =>
      !typeOf(first).exists(ownership.isObserved) && isSmallArray(rest, if isSmallArray(first, known) then known + name else known - name)
    case Expr.Call(name, args) =>
      movableOf(name).exists(function => isSmallArray(function.body, function.params.map(_.name).zip(args).collect { case (param, arg) if isSmallArray(arg, known) => param }.toSet))
    case _ => false

  /** Does everything in `value`, which is a small array, before `use` gets the result. The names in it get new ones, because
    * they reach further then. `known` is as for `isSmallArray`.
    */
  private def before(value: Expr, known: Set[String])(use: Expr => Expr): Expr = value match
    case Expr.Then(first, last) => Expr.Then(first, before(last, known)(use))
    case Expr.At(place, steps)  => before(within(place, steps), known)(use)
    case Expr.Let(name, first, rest) =>
      val local = newName(".step")
      val reading = Parting.reading(rest, name, local)
      if isSmallArray(first, known) then before(first, known)(result => Expr.Let(local, result, before(reading, known + local)(use)))
      else Expr.Let(local, first, before(reading, known)(use))
    case Expr.Call(name, args) => before(moved(movableOf(name).get, args, Map.empty), known)(use)
    case other                 => use(other)

  /** The same steps, where each tells its place and not all of them together. */
  private def within(place: Place, steps: Expr): Expr = steps match
    case Expr.Then(first, last)      => Expr.Then(Expr.At(place, first), within(place, last))
    case Expr.Let(name, first, rest) => Expr.Let(name, Expr.At(place, first), within(place, rest))
    case other                       => other

  /** Puts the first small array of these steps into the memory of the function, unless something could refer to it later. */
  private def placed(steps: Expr): Option[Expr] = steps match
    case Expr.Then(first, rest) => placed(rest).map(Expr.Then(first, _))
    case Expr.Let(name, Expr.NewArray(element, Expr.Int32Const(size), true), rest) if size <= Unpacking.mostElements && !program.isCounted(element) =>
      Reading.change(rest, Set(name)).map(Expr.Let(name, Expr.SmallArray(element, size), _))
    case Expr.Let(name, Expr.At(_, array: Expr.NewArray), rest) => placed(Expr.Let(name, array, rest))
    case Expr.Let(name, value, rest)                          => placed(rest).map(Expr.Let(name, value, _))
    case _                           => None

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
      case _: (Expr.Return | Expr.Take | Expr.Put | Expr.Vacate | Expr.Resize)                                   => true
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
  private final class Rewriting(made: Expr.Make, fields: List[String]) extends Using:
    /** The fields that get another value later. */
    val stored = mutable.Set.empty[Int]

    def change(expr: Expr, itself: Set[String]): Option[Expr] = expr match
      case Expr.Field(Expr.Local(name), made.caseIndex, index) if itself(name) => Some(Expr.Local(fields(index)))
      case Expr.Load(Expr.Local(name), made.caseIndex, index) if itself(name)  => Some(Expr.Local(fields(index)))
      case Expr.CaseOf(Expr.Local(name)) if itself(name)                       => Some(Expr.Int32Const(made.caseIndex))
      case Expr.Store(Expr.Local(name), made.caseIndex, index, value) if itself(name) =>
        stored += index
        change(value, itself).map(Expr.Assign(fields(index), _))
      case other => changeRest(other, itself)

  /** Changes nothing about an array of which only the elements and the size are used. */
  private object Reading extends Using:
    def change(expr: Expr, itself: Set[String]): Option[Expr] = expr match
      case Expr.Length(Expr.Local(name)) if itself(name) => Some(expr)
      case Expr.Let(name, value @ Expr.Local(other), body) if itself(other) => change(body, itself + name).map(Expr.Let(name, value, _))
      case element @ Expr.Element(Expr.Local(name), index) if itself(name) =>
        change(index, itself).map(Expr.Element(Expr.Local(name), _)(element.isSteady))
      case Expr.SetElement(Expr.Local(name), index, value) if itself(name) =>
        for index <- change(index, itself); value <- change(value, itself) yield Expr.SetElement(Expr.Local(name), index, value)
      case other => changeRest(other, itself)

  /** Changes the code that uses something which nothing else may see. */
  private abstract class Using:
    /** `itself` has the names of the object or the array. The result is empty if something else could see it. */
    def change(expr: Expr, itself: Set[String]): Option[Expr]

    protected def changeRest(expr: Expr, itself: Set[String]): Option[Expr] = expr match
      case Expr.Local(name) => Option.when(!itself(name))(expr)
      case Expr.Let(name, Expr.Local(other), body) if itself(other) => change(body, itself + name)
      case Expr.Let(name, _, _) if itself(name)                     => None
      case Expr.LetMutable(name, _, _) if itself(name)              => None
      case Expr.Call(name, args) if args.exists { case Expr.Local(arg) => itself(arg); case _ => false } =>
        val known = args.zipWithIndex.collect { case (Expr.Local(arg), index) if itself(arg) => index -> arg }.toMap
        movableOf(name).filter(_ => growth < Unpacking.mostGrowth).flatMap(function => change(moved(function, args, known), itself))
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
