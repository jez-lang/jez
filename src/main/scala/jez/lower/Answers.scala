package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.Effect
import jez.typed.*

/** What is known about the program once all of its functions are there. */
private final class Answers(lowering: Lowering, functions: List[core.Function]):
  import Lowering.*
  import lowering.*

  lazy val needs = Needs(functions, Map.empty, Map.empty)
  val sharing = Sharing(functionValues.behind, layout => usesBehind.getOrElse(layout, Vector.empty), layouts.layoutOf, data => dataTypes.isObserved(keyOf(data)))

  /** The same for work that the program itself gives to other threads. It has to expect that weak references end at any
    * time. When the compiler does that on its own, nobody may notice.
    */
  val acrossThreads = sharing.copy(allowsWeak = true)
  val effects = Effects(functions, externals)
  private lazy val written = functions.map(_.name).toSet ++ answers.map(_._1)
  private lazy val pure = externals.filter(one => one.stops || one.effects(Effect.Local)).map(_.name).toSet
  private val known = mutable.Map.empty[String, Boolean]

  def canShare(tpe: Type): Boolean = sharing.problem(Use("", tpe, isInLibrary = false)).isEmpty

  /** Whether nobody can notice when and on which thread the work runs. */
  def isSafe(work: KnownFunction): Boolean = work.uses.forall(sharing.problem(_).isEmpty) && known.getOrElseUpdate(work.name, {
    val (read, called) = needs.usedBy(work.name)
    called.forall(name => written(name) || pure(name)) && readsOnlyFixed(read)
  })

  /** Whether none of these globals can change. */
  private def readsOnlyFixed(names: Set[String]): Boolean = fileValues.forall { (value, global) =>
    !names(global.name) || !global.isOwn && value.tpe.forall(tpe => sharing.problem(Use(value.name, tpe, value.isLibrary)).isEmpty)
  }

  /** Whether the method at the end of a chain can stop the program, or go on forever, apart from the `steps` in front of it.
    * The loops of the library end, but nobody knows that of those in the program.
    */
  def canFail(method: String, work: List[KnownFunction], steps: List[KnownFunction]): Boolean =
    work.exists(one => !effects.alwaysEnds(one.name)) || effects.canStop(method, written = ofProgram, except = (work ++ steps).map(_.name).toSet)

  /** Whether a function gives a result and does nothing else that anybody can notice. `inputs` are what it gets. */
  def onlyCalculates(name: String, inputs: List[Use]): Boolean =
    val (read, called) = needs.usedBy(name)
    called.forall(name => written(name) || pure(name))
    // Without changeable data from outside, everything that changes is its own.
    && (!called.exists(effects.changesData) || inputs.forall(sharing.problem(_).isEmpty) && readsOnlyFixed(read))
