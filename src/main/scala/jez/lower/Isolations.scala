package jez.lower

import jez.core
import jez.core.Effect
import jez.core.Expr as Core
import jez.syntax.SourceError
import jez.typed.*

/** Checks that threads only share what nobody changes. */
private final class Isolations(lowering: Lowering):
  import Lowering.*
  import lowering.*

  /** Stops with an error if a `Future` or the data of a `Shared` could refer to
    * data that something else changes at the same time.
    */
  def checkIsolation(answers: Answers): Unit =
    import answers.{needs, acrossThreads as sharing}
    val waits = externals.filter(_.effects(Effect.Waits)).map(_.name).toSet
    for (tpe, span) <- spread; element <- elementTypes(tpe); reason <- sharing.problem(Use("", element, isInLibrary = false)) do
      throw Mistake(SourceError(s"'parallel' can't work with ${element.show}, because $reason", span))
    for (name, tpe, span) <- sent.sortBy(_._1 == "Channel"); reason <- sharing.problem(Use("", tpe, isInLibrary = false)) do
      throw Mistake(SourceError(s"a $name can't take ${tpe.show}, because $reason", span))
    for Isolated(kind, work, result, span) <- isolated.sortBy(found => !Set(Isolation.InTask, Isolation.InRoute, Isolation.InServe, Isolation.InStream)(found.kind)) do
      def fail(what: String, reason: String): Nothing = throw Mistake(SourceError(s"${kind.subject} can't $what, because $reason", span))
      for use <- work.uses; reason <- sharing.problem(use) do fail(s"use '${use.name}'", reason)
      for tpe <- result; reason <- sharing.problem(Use("", tpe, isInLibrary = false)) do fail(s"give back ${tpe.show}", reason)
      val (read, called) = needs.usedBy(work.name)
      for (value, global) <- fileValues if read(global.name) && !global.isOwn; tpe <- value.tpe; reason <- sharing.problem(Use(value.name, tpe, value.isLibrary)) do
        fail(s"use '${value.name}'", reason)
      if kind == Isolation.InUse && called.exists(waits) then fail("wait", "the others need the data in the meantime")

  /** Asks something that only shows once all types and functions are known. */
  def later(answer: Answers => Boolean): Core =
    val name = s"$answerName${answers.length}"
    answers += name -> answer
    Core.Call(name, Nil)

  def elementTypes(collection: Type): List[Type] = collection match
    case Type.Data(_, args) => args
    case _                  => Nil
