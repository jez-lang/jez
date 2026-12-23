package jez.core

import scala.collection.mutable

/** Makes loops over whole numbers check indexes once and not in every round.
  *
  * An innermost loop such as `for (j : 0 until n) row[j] += other[j]` becomes a
  * choice between two loops. If a test in front of it shows that every index
  * will be in range, a loop without checks runs. Otherwise the original loop
  * does, which stops the program at the right moment. This also reads arrays
  * inside of arrays, such as `grid[i]`, only once if the loop can't replace them.
  * LLVM can then work on several elements at the same time.
  */
object Loops:

  def simplify(program: Program): Program =
    program.copy(functions = program.functions.map(f => f.copy(body = LoopChecks(program, f).simplify())))

private final class LoopChecks(program: Program, function: Function):

  /** Copying a longer body costs more than it gains. */
  private val longestBody = 300

  /** What is known about the types of locals. */
  private val types = mutable.Map.from(function.params.map(p => p.name -> p.tpe))
  private val results = (program.functions.map(f => f.name -> f.result) ++ program.externals.map(e => e.name -> e.result)).toMap
  private val externals = program.externals.map(_.name).toSet

  def simplify(): Expr = simplify(function.body)

  private def simplify(expr: Expr): Expr =
    /** The names inside a value come first, because its type can depend on them. */
    def named(name: String, value: Expr): Expr =
      val simple = simplify(value)
      for tpe <- typeOf(simple) do types(name) = tpe
      simple
    expr match
      case Expr.Let(name, value, body) =>
        val simple = named(name, value)
        Expr.Let(name, simple, simplify(body))
      case Expr.LetMutable(counter, start, loop) =>
        val first = named(counter, start)
        val inner = simplify(loop)
        val checked = Expr.LetMutable(counter, first, inner)
        roundOf(counter, inner).flatMap(withoutChecks(counter, first, _, checked)).getOrElse(checked)
      case other => other.mapParts(simplify)

  /** One round of a loop. `last` is the largest value of the counter, as an `Int64`,
    * and `rebuild` makes the loop from another body.
    */
  private final case class Round(name: String, body: Expr, last: Expr, rebuild: Expr => Expr)

  /** Recognizes the loops that `jez.lower` makes for ranges with a step of 1 and for elements. */
  private def roundOf(counter: String, loop: Expr): Option[Round] =
    val one = Expr.Int32Const(1)
    val next = Expr.Assign(counter, Expr.Binary(BinaryOp.WrappingAdd, Expr.Local(counter), one))
    loop match
      case Expr.While(test @ Expr.Binary(BinaryOp.SignedLess, Expr.Local(`counter`), end), Expr.Then(Expr.Let(name, Expr.Local(`counter`), body), `next`))
          if isInt32(end) =>
        val last = Expr.Binary(BinaryOp.WrappingSub, wide(end), Expr.IntConst(1))
        Some(Round(name, body, last, changed => Expr.While(test, Expr.Then(Expr.Let(name, Expr.Local(counter), changed), next))))
      case Expr.While(
            Expr.Then(Expr.Let(name, Expr.Local(`counter`), body), rest @ Expr.If(Expr.Binary(BinaryOp.Equal, Expr.Local(`counter`), last), _, Expr.Then(`next`, _))),
            Expr.UnitConst
          ) if isInt32(last) =>
        Some(Round(name, body, wide(last), changed => Expr.While(Expr.Then(Expr.Let(name, Expr.Local(counter), changed), rest), Expr.UnitConst)))
      case _ => None

  private def isInt32(expr: Expr): Boolean = expr match
    case Expr.Int32Const(_) => true
    case Expr.Local(name)   => types.get(name).contains(Type.Int32)
    case _                  => false

  private def wide(value: Expr): Expr = Expr.Convert(value, Type.Int64)

  private enum Index:
    /** Has the same value in every round. */
    case Fixed(value: Expr)

    /** The counter plus an `Int32` that is the same in every round. Too large sums wrap around. */
    case Moving(offset: Expr)

  /** Something to do before the loop: a test, or reading an array that the loop then uses. */
  private enum Step:
    case Test(condition: Expr)
    case Read(name: String, value: Expr)

  private def withoutChecks(counter: String, start: Expr, round: Round, checked: Expr): Option[Expr] =
    val body = round.body
    // The end of the loop is a local or a constant, but a mutable local could change in the body.
    val changed = assignedIn(body) ++ boundIn(body)
    val isSimple = isInt32(start) && sizeOf(body) <= longestBody && !hasLoop(body) && isQuiet(body) && !changed.exists(readsLocal(round.last, _))
    if !isSimple then None
    else
      val steps = mutable.ListBuffer.empty[Step]
      val fast = removing(body, round.name, wide(start), round.last, changed, steps)
      Option.when(steps.nonEmpty) {
        // Names of data must be unique in a function, so each copy gets its own.
        val test = renamed(testing(steps.toList), "?")
        val loop = Expr.LetMutable(counter, start, round.rebuild(fast))
        val reads = steps.collect { case Step.Read(name, value) => (name, value) }
        val unchecked = renamed(reads.foldRight(loop: Expr) { case ((name, value), rest) => Expr.Let(name, value, rest) }, "!")
        Expr.If(test, unchecked, checked)
      }

  private def testing(steps: List[Step]): Expr = steps match
    case Nil                              => Expr.BoolConst(true)
    case Step.Test(condition) :: Nil      => condition
    case Step.Test(condition) :: rest     => Expr.If(condition, testing(rest), Expr.BoolConst(false))
    case Step.Read(name, value) :: rest   => Expr.Let(name, value, testing(rest))

  /** Removes the checks that `steps` can do before the loop. */
  private def removing(body: Expr, counter: String, first: Expr, last: Expr, changed: Set[String], steps: mutable.ListBuffer[Step]): Expr =
    val indexes = mutable.Map[String, Index](counter -> Index.Moving(Expr.Int32Const(0)))
    val before = mutable.Set.empty[String]

    def isFixedLocal(name: String): Boolean = before(name) || !changed(name)
    def isFixedPlace(place: Expr): Boolean = place match
      case Expr.Local(name)        => isFixedLocal(name)
      case Expr.Field(inner, _, _) => isFixedPlace(inner)
      case _                       => false

    def indexOf(expr: Expr): Option[Index] = expr match
      case Expr.Int32Const(_)                                                     => Some(Index.Fixed(expr))
      case Expr.Local(name) if indexes.contains(name)                             => indexes.get(name)
      case Expr.Local(name) if !changed(name) && types.get(name).contains(Type.Int32) => Some(Index.Fixed(expr))
      case Expr.Length(place) if isFixedPlace(place)                              => Some(Index.Fixed(expr))
      case Expr.Binary(op, left, right) =>
        (op, indexOf(left), indexOf(right)) match
          case (BinaryOp.WrappingAdd | BinaryOp.WrappingSub | BinaryOp.WrappingMul, Some(Index.Fixed(a)), Some(Index.Fixed(b))) =>
            Some(Index.Fixed(Expr.Binary(op, a, b)))
          case (BinaryOp.WrappingAdd | BinaryOp.WrappingSub, Some(Index.Moving(a)), Some(Index.Fixed(b))) => Some(Index.Moving(Expr.Binary(op, a, b)))
          case (BinaryOp.WrappingAdd, Some(Index.Fixed(a)), Some(Index.Moving(b))) => Some(Index.Moving(Expr.Binary(op, a, b)))
          case _                                                                   => None
      case _ => None

    def test(condition: Expr): Unit = if !steps.contains(Step.Test(condition)) then steps += Step.Test(condition)

    def remove(expr: Expr): Expr = expr match
      // The other branch is for an index that counts from the end, and stops the program if there is no such element.
      case Expr.Let(name, Expr.If(Expr.Binary(BinaryOp.UnsignedLess, index, length @ Expr.Length(place)), same, _), rest)
          if same == index && isFixedPlace(place) && indexOf(index).isDefined =>
        indexOf(index).get match
          case Index.Fixed(value) => test(Expr.Binary(BinaryOp.UnsignedLess, value, length))
          case Index.Moving(offset) =>
            def shifted(value: Expr) = Expr.Binary(BinaryOp.WrappingAdd, value, wide(offset))
            test(Expr.Binary(BinaryOp.SignedGreaterOrEqual, shifted(first), Expr.IntConst(0)))
            test(Expr.Binary(BinaryOp.SignedLess, shifted(last), wide(length)))
        remove(Expr.Let(name, index, rest))
      case Expr.Let(name, value @ Expr.Element(place, index), rest) if isFixedPlace(place) && typeOf(value).exists(program.isCounted) =>
        indexOf(index) match
          case Some(Index.Fixed(fixed)) if steps.contains(Step.Test(Expr.Binary(BinaryOp.UnsignedLess, fixed, Expr.Length(place)))) =>
            before += name
            steps += Step.Read(name, Expr.Element(place, fixed))
            remove(rest)
          case _ => Expr.Let(name, remove(value), remove(rest))
      case Expr.Let(name, value, rest) =>
        for index <- indexOf(value) do indexes(name) = index
        Expr.Let(name, remove(value), remove(rest))
      case other => other.mapParts(remove)

    remove(body)

  // Looking at expressions

  private def exists(expr: Expr)(test: Expr => Boolean): Boolean = test(expr) || expr.parts.exists(exists(_)(test))

  private def sizeOf(expr: Expr): Int = 1 + expr.parts.map(sizeOf).sum

  private def hasLoop(expr: Expr): Boolean = exists(expr) { case Expr.While(_, _) => true; case _ => false }

  private def readsLocal(expr: Expr, name: String): Boolean = exists(expr)(_ == Expr.Local(name))

  private def assignedIn(expr: Expr): Set[String] = expr match
    case Expr.Assign(name, value) => assignedIn(value) + name
    case other                    => other.parts.flatMap(assignedIn).toSet

  private def boundIn(expr: Expr): Set[String] = expr match
    case Expr.Let(name, value, body)        => boundIn(value) ++ boundIn(body) + name
    case Expr.LetMutable(name, value, body) => boundIn(value) ++ boundIn(body) + name
    case other                              => other.parts.flatMap(boundIn).toSet

  /** Whether an expression surely gives no array or object another reference than before. */
  private def isQuiet(expr: Expr): Boolean = !exists(expr) {
    case Expr.Call(name, _)           => !externals(name)
    case _: (Expr.Append | Expr.AppendTo | Expr.Take | Expr.Put | Expr.Resize) => true
    case Expr.Assign(name, _)         => !types.get(name).exists(!program.isCounted(_))
    case Expr.SetElement(place, _, _) => !typeOf(Expr.Element(place, Expr.Int32Const(0))).exists(!program.isCounted(_))
    case Expr.Store(place, caseIndex, index, _) => !typeOf(Expr.Field(place, caseIndex, index)).exists(!program.isCounted(_))
    case _                            => false
  }

  /** The type of an expression, as far as this can tell without looking at everything. */
  private def typeOf(expr: Expr): Option[Type] = expr match
    case Expr.Local(name)             => types.get(name)
    case Expr.UnitConst               => Some(Type.Unit)
    case Expr.BoolConst(_)            => Some(Type.Bool)
    case Expr.Int32Const(_)           => Some(Type.Int32)
    case Expr.IntConst(_)             => Some(Type.Int64)
    case Expr.Float32Const(_)         => Some(Type.Float32)
    case Expr.Float64Const(_)         => Some(Type.Float64)
    case Expr.TextConst(_)            => Some(Type.Text)
    case Expr.Let(_, _, body)         => typeOf(body)
    case Expr.LetMutable(_, _, body)  => typeOf(body)
    case Expr.Then(_, second)         => typeOf(second)
    case Expr.If(_, yes, no)          => typeOf(yes).orElse(typeOf(no))
    case Expr.Binary(op, left, right) => if op.isComparison then Some(Type.Bool) else typeOf(left).orElse(typeOf(right))
    case Expr.Checked(_, left, right, _) => typeOf(left).orElse(typeOf(right))
    case Expr.Convert(_, to)          => Some(to)
    case Expr.Call(name, _)           => results.get(name)
    case Expr.Make(layout, _, _)      => Some(Type.Data(layout))
    case Expr.NewArray(element, _, _) => Some(Type.Array(element))
    case Expr.Field(place, caseIndex, index) => fieldOf(place, caseIndex, index)
    case Expr.Load(place, caseIndex, index)  => fieldOf(place, caseIndex, index)
    case Expr.Element(place, _)       => typeOf(place).collect { case Type.Array(element) => element }
    case Expr.Length(_) | Expr.ByteLength(_) | Expr.ByteAt(_, _) | Expr.CaseOf(_) => Some(Type.Int32)
    case _                            => None

  private def fieldOf(place: Expr, caseIndex: Int, index: Int): Option[Type] =
    typeOf(place).collect { case Type.Data(name) => program.layout(name).get.cases(caseIndex)(index) }

  /** Adds `mark` to all names that the expression binds. */
  private def renamed(expr: Expr, mark: String): Expr =
    val bound = boundIn(expr)
    def name(old: String): String = if bound(old) then old + mark else old
    def change(part: Expr): Expr = part match
      case Expr.Local(old)                   => Expr.Local(name(old))
      case Expr.Let(old, value, body)        => Expr.Let(name(old), change(value), change(body))
      case Expr.LetMutable(old, value, body) => Expr.LetMutable(name(old), change(value), change(body))
      case Expr.Assign(old, value)           => Expr.Assign(name(old), change(value))
      case Expr.Append(old, value)           => Expr.Append(name(old), change(value))
      case other                             => other.mapParts(change)
    change(expr)
