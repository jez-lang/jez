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
    unsolved += open -> span
    open

  /** Makes two types the same by solving what is open in them. Returns false and changes nothing if that is impossible. */
  def same(first: Type, second: Type): Boolean =
    val before = solved
    solved = Nil
    val result = unify(first, second)
    if !result then solved.foreach(_.solution = None)
    solved = before
    result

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
    case (a, b) => a == b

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
    case _                  => false

  /** Code with an error says nothing about the types around it. */
  private def forget(tpe: Type): Boolean =
    tpe match
      case open: Type.Open    => solve(open, Type.Unknown): Unit
      case Type.Data(_, args) => args.foreach(arg => forget(arg.known))
      case Type.Function(params, result) => (result :: params).foreach(part => forget(part.known))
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
