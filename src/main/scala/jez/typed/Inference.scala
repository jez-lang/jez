package jez.typed

import scala.collection.mutable.ListBuffer

import jez.syntax.Span

/** Finds out what the type parameters of a use stand for. */
private final class Inference(errors: Errors):

  private val unsolved = ListBuffer.empty[(Type.Open, Span)]

  /** The solutions since the current attempt started, to be able to undo them. */
  private var solved = List.empty[Type.Open]

  def open(param: TypeParam, span: Span): Type =
    val open = Type.Open(param)
    mustSolve(open, span)
    open

  /** Reports the type at the end of the current statement if it is still open. */
  def mustSolve(open: Type.Open, span: Span): Unit = unsolved += open -> span

  /** Makes two types the same by solving what is open in them. Returns false and changes nothing if that is impossible. */
  def same(first: Type, second: Type): Boolean =
    val before = solved
    solved = Nil
    val result = unify(first, second)
    if !result then solved.foreach(_.solution = None)
    solved = if result && isTrying then solved ::: before else before
    result

  private var isTrying = false

  /** Keeps what a check finds out about types only if it succeeds. */
  def attempt(check: => Boolean): Boolean =
    val (before, wasTrying) = (solved, isTrying)
    solved = Nil
    isTrying = true
    val result = check
    isTrying = wasTrying
    if !result then solved.foreach(_.solution = None)
    solved = if result && isTrying then solved ::: before else before
    result

  /** Finds something out about types without changing them. */
  def trying(check: => Boolean): Boolean =
    val (before, wasTrying) = (solved, isTrying)
    solved = Nil
    isTrying = true
    try check
    finally
      solved.foreach(_.solution = None)
      solved = before
      isTrying = wasTrying

  private def unify(first: Type, second: Type): Boolean = (first.known, second.known) match
    case (Type.Unknown, other)                                      => forget(other)
    case (other, Type.Unknown)                                      => forget(other)
    case (a: Type.Open, b: Type.Open) if a eq b                     => true
    case (open: Type.Open, other)                                   => solve(open, other)
    case (other, open: Type.Open)                                   => solve(open, other)
    case (Type.Data(a, firstArgs), Type.Data(b, secondArgs))        =>
      (a eq b) && firstArgs.length == secondArgs.length && firstArgs.zip(secondArgs).forall(unify(_, _))
    case (Type.Function(a, firstResult), Type.Function(b, secondResult)) =>
      a.length == b.length && a.zip(b).forall(unify(_, _)) && unify(firstResult, secondResult)
    case (Type.Same(a, firstElement), Type.Same(b, secondElement)) => unify(a, b) && unify(firstElement, secondElement)
    case (same: Type.Same, other)                                  => solveSame(same, other)
    case (other, same: Type.Same)                                  => solveSame(same, other)
    case (unit: Type.Measured, other) => sameUnit(unit, other)
    case (other, unit: Type.Measured) => sameUnit(unit, other)
    case (a, b) => a == b

  /** Units are the same if nothing is left when one is divided by the other. One that is open can take what is left. */
  private def sameUnit(first: Type.Measured, second: Type): Boolean =
    second match
      case _: (Type.Measured | Type.Param) =>
        Type.product(first, second, -1) match
          case Type.Measured(powers, others) =>
            val isEmpty = others.isEmpty && powers.forall(_ == 0)
            isEmpty || others.iterator.collect { case (open: Type.Open, power) => (open, power) }.exists { (open, power) =>
              val rest = Type.Measured(powers.map(-_), (others - open).map((other, power) => other -> -power))
              if power > 0 then Type.root(rest, power).exists(solve(open, _))
              else Type.root(Type.product(Type.Measured(powers.map(_ => 0)), rest, -1), -power).exists(solve(open, _))
            }
          // Something other than a number is left, with nothing around it.
          case open: Type.Open => solve(open, Type.Measured(first.powers.map(_ => 0)))
          case _               => false
      case _ => false

  /** What a collection has as elements can tell what is still open in the type of a method's result. */
  private def solveSame(same: Type.Same, other: Type): Boolean =
    val element = other match
      case Type.Data(DataType.Map | DataType.MtMap, args) => Some(Type.tuple(args))
      case Type.Data(DataType.Vector, List(element))      => Some(element)
      case Type.String                                    => Some(Type.Char)
      case _                                              => None
    element.exists(unify(same.element, _)) && same.known != same && unify(same.known, other)

  private def solve(open: Type.Open, tpe: Type): Boolean =
    val fits = !contains(tpe, open)
    if fits then
      open.solution = Some(tpe)
      solved ::= open
    fits

  private def contains(tpe: Type, open: Type.Open): Boolean = tpe.known match
    case other: Type.Open   => other eq open
    case Type.Data(_, args) => args.exists(contains(_, open))
    case Type.Function(params, result) => (result :: params).exists(contains(_, open))
    case Type.Same(container, element) => contains(container, open) || contains(element, open)
    case Type.Measured(_, others)      => others.contains(open)
    case _                  => false

  /** Code with an error says nothing about the types around it. */
  private def forget(tpe: Type): Boolean =
    tpe match
      case open: Type.Open    => solve(open, Type.Unknown): Unit
      case Type.Data(_, args) => args.foreach(arg => forget(arg.known))
      case Type.Function(params, result) => (result :: params).foreach(part => forget(part.known))
      case Type.Same(_, element)         => forget(element.known)
      case Type.Measured(_, others)      => others.keys.foreach(other => forget(other.known))
      case _                  => ()
    true

  /** Runs `body`, which types a complete statement, and reports what it left open. */
  def completing[T](body: => T): T =
    val start = unsolved.length
    val errorsBefore = errors.count
    val result = body
    for (open, span) <- unsolved.drop(start) if open.known == open do
      // Another error is probably the reason, so it is enough to report that one.
      if errors.count == errorsBefore then
        errors.report(s"can't tell which type '${open.param.name}' stands for here. Write the type of the value", span)
      open.solution = Some(Type.Unknown)
    unsolved.dropRightInPlace(unsolved.length - start)
    result
