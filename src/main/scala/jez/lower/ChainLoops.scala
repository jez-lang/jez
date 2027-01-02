package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.{BinaryOp, Pass}
import jez.core.Expr as Core
import jez.syntax.Span
import jez.typed.*

/** One loop for the steps of a chain, such as `xs.filter(f).map(g).sum`, and faster methods for some pairs of steps. */
private final class ChainLoops(lowering: Lowering):
  import Lowering.*
  import lowering.*

  /** The chain that a variable stands for. */
  object ChainOf:
    def unapply(variable: Variable): Option[Chain] = knownChain.collect { case (`variable`, chain) => chain }

  def isChain(value: Expr): Boolean = value match
    case Expr.Read(ChainOf(_)) => true
    case _                     => false

  /** A call of a method on the result of a step such as `map` or `filter`. If nobody
    * can notice, the method goes through the collection in front of these steps,
    * and each element passes all of them before the next one starts. So no
    * collection holds the results in between.
    */
  object OnChain:
    def unapply(call: Expr.Call): Option[Core] =
      if call.isExact || !call.function.isLibrary then None
      else
        call.receiver.flatMap {
          case Expr.Read(ChainOf(chain)) =>
            // Such a method was chosen because it needs no more than this.
            if Known.Expected.isNamed(call.function) then
              val isKnown = chain.steps.forall(_.keepsSize) && hasPositions(chain.source)
              Some(if isKnown then sizeOf(chain.source) else Core.Int32Const(0))
            else
              val types = call.typeArgs.map(actual)
              val known = call.args.flatMap(arg => functionInChain(arg.value).map(arg.parameter -> _))
              val others = call.args.filter(arg => !known.exists(_._1.eq(arg.parameter)))
              val name = request(call.function, types, known.map((parameter, found) => parameter.variable -> found).toMap, Some(chain), chainPlace)
              Some(callOnChain(name, call.function, types, chain.params.map(p => Core.Local(p.name)), known, others, call.span))
          case receiver: Expr.Call =>
            for
              method <- DataType.Collection.methods.get(call.function.name) if Known.inParallel(method).isEmpty && !call.function.owner.exists(_ eq DataType.Lazy)
              passing = collectionMethods.passing(method) if passing != Chains.Passing.Never
              owner <- call.function.owner if owner.isCollection || (owner eq DataType.Collection)
              _ <- stepsOf(receiver) if isOrdered(receiver.tpe)
              if call.args.forall(arg => functionInChain(arg.value).isDefined || !actual(arg.value.tpe).isInstanceOf[Type.Function])
            yield started(receiver)((chain, source, steps) => joined(call.copy(receiver = Some(chain))(call.span), method, passing, source, steps))
          case _ => None
        }

  /** What `sum` or `size` gives for the result of a step after `parallel`. Then no collection has to hold that
    * result, because each thread can work out its part. That needs an operation whose order nobody can see, so a
    * sum must not be able to stop the program or to round.
    */
  object InParts:
    private def together(step: Signature, last: Signature): Option[Known] = Known.inParallel(step) match
      case Some(Known.ParallelMap) if Known.Sum.isNamed(last)     => Some(Known.ParallelMapSum)
      case Some(Known.ParallelFilter) if Known.Sum.isNamed(last)  => Some(Known.ParallelFilterSum)
      case Some(Known.ParallelFilter) if Known.Size.isNamed(last) => Some(Known.ParallelCount)
      case _                                                      => None

    def unapply(call: Expr.Call): Option[Expr.Call] = call match
      case Expr.Call(function, _, Some(step: Expr.Call), Nil, false)
          if !without(Pass.Fusion) && function.isLibrary && function.owner.exists(owner => (owner eq DataType.Collection) || owner.isCollection) && isOrdered(step.tpe)
            && (Known.Size.isNamed(function) || mode == BuildMode.Release && actual(call.tpe).holdsWhole) =>
        together(step.function, function).map { known =>
          val method = known.signature
          val args = step.args.map(arg => arg.copy(parameter = method.parameters(step.function.parameters.indexWhere(_ eq arg.parameter))))
          Expr.Call(method, step.typeArgs, step.receiver, args, isExact = false)(call.span)
        }
      case _ => None

  /** Sorting by a key such as `(age, name)`, which is faster if its parts are sorted one after the other. */
  object ByParts:
    def unapply(call: Expr.Call): Option[Expr.Call] = call match
      case Expr.Call(function, List(container, element, key), receiver @ Some(_), args, false) if Known.SortedBy.is(function) || Known.SortedByReversed.is(function) =>
        val turnsEqual = Known.SortedByReversed.is(function)
        val found = actual(key) match
            case Type.Data(definition, parts) if definition.isTuple && parts.size == 2 => Some(Known.SortedByTwo -> parts)
            case Type.Data(definition, parts) if definition.isTuple && parts.size == 3 => Some(Known.SortedByThree -> parts)
            case _                                                                     => None
        found.map { (known, parts) =>
          val method = known.signature
          val List(by, reverse, turns) = method.parameters: @unchecked
          // The second of two reversals turns the first one around, but not the order of equal elements.
          def direction(value: Expr) = if turnsEqual then Expr.Not(value) else value
          val given_ = args.map(arg => if arg.parameter eq function.parameters.head then Argument(by, arg.value) else Argument(reverse, direction(arg.value)))
          val missing = Option.when(args.size == 1)(Argument(reverse, direction(Expr.Bool(false))))
          Expr.Call(method, container :: element :: parts, receiver, given_ ++ missing :+ Argument(turns, Expr.Bool(turnsEqual)), isExact = false)(call.span)
        }
      case _ => None

  /** The steps in front of a method, with the collection where they start. */
  def stepsOf(receiver: Expr): Option[(Expr, List[Step])] = receiver match
    case call @ Expr.Call(function, _, Some(before), args, false)
        if function.isLibrary && function.owner.exists(owner => (owner eq DataType.Collection) || owner.isCollection || (owner eq DataType.Text) && DataType.pairing(function.name))
          // Pairs with an element of a set or a map are as different as the elements, so they stay in this order.
          && (isOrdered(call.tpe) || DataType.pairing(function.name)) && canStartChain(before.tpe) && !isChain(before) =>
      val step = Known.step(function.name).flatMap(kind => args match
        case List(Argument(_, value)) if Known.applying.contains(kind)                    => functionInChain(value).map(Step.Apply(kind, _))
        case List(Argument(_, value)) if Known.counting.contains(kind) && isSimple(value) => Some(Step.Count(kind, expr(value)))
        case Nil if Known.numbering.contains(kind)                                        => Some(Step.Number(kind, pairIn(call.tpe), Core.Int32Const(0)))
        case List(Argument(_, value)) if Known.numbering.contains(kind)                   => Some(Step.Number(kind, pairIn(call.tpe), simple(value)))
        case List(Argument(_, value)) if kind == Known.Zip && isItems(value.tpe)          => Some(Step.Zip(pairIn(call.tpe), simple(value), originOf(value), coreType(actual(value.tpe)), Core.UnitConst))
        case _                                                                            => None
      )
      step.flatMap { step =>
        def first = before match
          // Nothing can change these until the steps run.
          case Expr.Call(start, _, Some(values), Nil, false) if Known.Lazily.isNamed(start) && isLazy(before.tpe) && !dataOf(values.tpe).definition.isChangeable && !isChain(values) => Some((values, List(step)))
          // A collection with a method of its own, such as 'take' of a 'Vector', does that faster.
          case _ => Option.when(function.owner.exists(owner => (owner eq DataType.Collection) || (owner eq DataType.Lazy) || (owner eq DataType.Text)))((before, List(step)))
        // Other arguments are evaluated before the loop, so no function may have to run before them.
        val isFirst = step.isPairing && !args.forall(arg => isSimple(arg.value)) && stepsOf(before).exists(!_._2.forall(_.isPairing))
        if isFirst then first else stepsOf(before).fold(first)((source, steps) => Some((source, steps :+ step)))
      }
    case _ => None

  /** The type of the pairs in a collection. */
  private def pairIn(tpe: Type): Type.Data = actual(tpe) match
    case Type.Data(DataType.Map | DataType.MtMap | DataType.SortedMap, args) => dataOf(Type.tuple(args))
    case found                                                               => dataOf(isolations.elementTypes(found).head)

  private def isItems(tpe: Type): Boolean = actual(tpe) match
    case Type.Data(DataType.Items, _) => true
    case _                            => false

  /** The types of the collections that named arguments of `zip` come from. */
  private val origins = mutable.Map.empty[Variable, Type]

  /** The type of the collection that an argument of `zip` was before it became a plain array. */
  private def originOf(value: Expr): Type = value match
    case Expr.Read(variable) => origins.getOrElse(variable, actual(variable.tpe))
    case Expr.Create(_, _, List(Argument(_, array)), _) =>
      array match
        case Expr.Call(_, _, Some(collection), Nil, _) => actual(collection.tpe)
        case Expr.Field(collection, _, _, _)           => actual(collection.tpe)
        case other                                     => actual(other.tpe)
    case other => actual(other.tpe)

  /** An argument of a step. `started` gives those that aren't simple a name before anything uses the steps. */
  private def simple(value: Expr): Core = if isSimple(value) then expr(value) else Core.UnitConst

  /** Names what the steps up to `call` need, and gives them, their start and the same steps after it to `body`. */
  def started(call: Expr.Call)(body: (Expr.Call, Expr, List[Step]) => Core): Core =
    def withArgs(call: Expr.Call)(body: Expr.Call => Core): Core =
      def own(call: Expr.Call): Core = call.args match
        case List(Argument(parameter, value)) if DataType.pairing(call.function.name) && !isSimple(value) =>
          val variable = Variable("others", value.tpe, mutable = false)
          val from = expr(value)
          if Known.Zip.isNamed(call.function) then origins(variable) = originOf(value)
          Core.Let(nameFor(variable), from, body(call.copy(args = List(Argument(parameter, Expr.Read(variable))))(call.span)))
        case _ => body(call)
      call.receiver.get match
        case before: Expr.Call if stepsOf(before).isDefined => withArgs(before)(before => own(call.copy(receiver = Some(before))(call.span)))
        case _                                              => own(call)
    withStart(stepsOf(call).get._1)(start => withArgs(startingAt(call, start))(chain => body(chain, start, stepsOf(chain).get._2)))

  /** Names what a chain starts with, so that both ways to evaluate the chain can use it. */
  private def withStart(start: Expr)(body: Expr => Core): Core =
    def named(value: Expr)(body: Expr => Core): Core = value match
      case Expr.Read(variable) if !variable.mutable => body(value)
      case _: Expr.WholeNumber                      => body(value)
      case _ =>
        val variable = Variable("start", value.tpe, mutable = false)
        val from = expr(value)
        Core.Let(nameFor(variable), from, body(Expr.Read(variable)))
    start match
      case range @ Expr.MakeRange(from, end, false, None) => named(from)(from => named(end)(end => body(Expr.MakeRange(from, end, false, None)(range.span))))
      case _                                              => named(start)(body)

  /** The same steps after another start. */
  private def startingAt(receiver: Expr.Call, start: Expr): Expr.Call =
    val before = receiver.receiver.get match
      case call: Expr.Call if stepsOf(call).isDefined => startingAt(call, start)
      case _                                          => start
    receiver.copy(receiver = Some(before))(receiver.span)

  /** Whether a type keeps its elements as they are given, which a `Set` doesn't. */
  private def isOrdered(tpe: Type): Boolean = actual(tpe) match
    case Type.Data(DataType.Vector | DataType.List | DataType.Array | DataType.MtVector | DataType.Lazy, _) => true
    case _                                                                                  => false

  private def isLazy(tpe: Type): Boolean = actual(tpe) match
    case Type.Data(DataType.Lazy, _) => true
    case _                           => false

  private def canStartChain(tpe: Type): Boolean = actual(tpe) match
    case Type.Data(DataType.Dataset | DataType.Option, _) => false
    case Type.Data(definition, _)                         => (definition eq DataType.Array) || (definition eq DataType.Text) || definition.isCollection
    case _                                                => false

  /** The function of a lambda, which is the same one if the lambda is lowered again. */
  private def inChain(lambda: Expr.Lambda): KnownFunction =
    val values = captured(lambda).map(variable => Core.Local(nameFor(variable)))
    Option(chained.get(lambda)).collect { case (around, used, found) if around == current && used == values => found }.getOrElse {
      val made = functionValues.functionOf(lambda)
      val _ = chained.put(lambda, (current, values, made))
      made
    }

  /** The function that an argument stands for. */
  private def functionInChain(value: Expr): Option[KnownFunction] = value match
    case lambda: Expr.Lambda => Some(inChain(lambda))
    case Expr.Read(variable) => knownFunctions.get(variable)
    case _                   => None

  /** Evaluates a call in one loop with the `steps` in front of it, if that turns out to be possible. */
  private def joined(call: Expr.Call, method: Signature, passing: Chains.Passing, start: Expr, steps: List[Step]): Core =
    val data = dataOf(call.receiver.get.tpe)
    val owner = Members.as(data, DataType.Collection).get
    val types = data :: owner.args ++ call.typeArgs.map(actual).takeRight(method.ownTypeParams.length)
    val args = call.args.map(arg => arg.copy(parameter = method.parameters(call.function.parameters.indexWhere(_ eq arg.parameter))))
    val known = args.flatMap(arg => functionInChain(arg.value).map(arg.parameter -> _))
    val others = args.filter(arg => !known.exists(_._1.eq(arg.parameter)))
    val startType = actual(start.tpe)
    val source = start match
      case Expr.MakeRange(from, _, false, None) if from.tpe.known == Type.Int => Source.Numbers(core.Param("start", core.Type.Int32), core.Param("end", core.Type.Int32))
      case _                                                                  => Source.Items(startType, core.Param("source", coreType(startType)), keyOf(startType))
    val name = request(method, types, known.map((parameter, found) => parameter.variable -> found).toMap, Some(Chain(source, steps)), if isInLibrary then chainPlace else placeAt(call.span))
    val areSimple = others.forall(arg => isSimple(arg.value))
    val functions = known.map(_._2) ++ steps.flatMap(_.function)
    val inputTypes = startType :: steps.collect { case step: Step.Zip => step.from } ++ others.map(arg => actual(arg.value.tpe)) ++ functions.flatMap(_.tpe.params)
    val inputs = inputTypes.map(Use("", _, isInLibrary = false)) ++ functions.flatMap(_.uses)
    val isWhole = passing == Chains.Passing.Whole && !steps.exists(_.endsEarly)
    // Nobody can see the order of functions that only calculate, as long as all of them run and at most
    // one of them can stop the program or go on forever. With two, one loop could meet the other one first.
    def keepsFailure(answers: Answers) =
      val ofSteps = steps.flatMap(_.function).count(work => !answers.effects.alwaysEnds(work.name))
      ofSteps == 0 || isWhole && ofSteps == 1 && !answers.canFail(name, known.map(_._2), steps.flatMap(_.function))
    def isAllowed(answers: Answers) =
      areSimple && keepsFailure(answers) && answers.onlyCalculates(name, inputs) || canWait(startType, steps, answers)
    def isPossible = isolations.later(isAllowed)
    if !isLazy(data) && !isInLibrary then
      for place <- placeAt(call.span) do
        val all = (steps.map(_.method.name) :+ (if Known.JoinedBy.is(method) then "join" else method.name)).map(name => s"'$name'")
        val isReached = isUsed
        val isInner = isPart
        val named = s"${all.init.mkString(", ")} and ${all.last}"
        chainNotes += { answers =>
          val note =
            if without(Pass.Fusion) then s"$named run one after the other, because JEZ_WITHOUT says so"
            else if isAllowed(answers) then s"$named share one loop"
            else
              val reason =
                if !areSimple then s"an argument of ${all.last} has to be calculated between them"
                else if !keepsFailure(answers) then "more than one of them can stop the program or go on forever, and the first one has to do so first"
                else "their functions use data that can change, or do more than calculate"
              s"$named run one after the other and make a collection for each step, because $reason. 'lazy' in front of them asks for one loop"
          Option.when(isReached(answers) && (!isInner || isAllowed(answers)))(place -> note)
        }

    val from = start match
      case Expr.MakeRange(from, end, _, _) if source.isInstanceOf[Source.Numbers] => List(expr(from), expr(end))
      case _                                                                      => List(expr(start))
    /** The steps use the values from now, even if the other arguments change a variable. */
    def withFields(rest: List[Core], values: List[Core])(body: List[Core] => Core): Core = rest match
      case field :: more => once(field)(value => withFields(more, values :+ value)(body))
      case Nil           => body(values)
    val together = withFields(steps.flatMap(_.values.map(_._1)), Nil)(fields => callOnChain(name, method, types, from ++ fields, known, others, call.span))
    // Lazy steps are meant to run like that.
    if isLazy(data) then together
    else if without(Pass.Fusion) then directCall(call)
    else
      val (around, wasPart) = (isUsed, isPart)
      isPart = true
      isUsed = answers => around(answers) && !isAllowed(answers)
      val apart =
        try directCall(call)
        finally
          isUsed = around
          isPart = wasPart
      Core.If(isPossible, together, apart)

  private def alwaysEnd(steps: List[Step], answers: Answers): Boolean =
    steps.flatMap(_.function).forall(work => answers.effects.alwaysEnds(work.name))

  /** Whether nothing that happens in the meantime can change what the steps give, or tell when they run. */
  private def canWait(start: Type, steps: List[Step], answers: Answers): Boolean =
    alwaysEnd(steps, answers) && answers.canShare(start) && steps.collect { case step: Step.Zip => step.from }.forall(answers.canShare)
      && steps.flatMap(_.function).forall(work => answers.isSafe(work) && work.tpe.params.forall(answers.canShare))

  /** Names the values that the start and the steps of a chain use, so that nothing in the loop changes them. */
  def withSource(start: Expr, steps: List[Step])(body: (Source, List[Step]) => Core): Core =
    def fixed(rest: List[Step], done: List[Step])(use: List[Step] => Core): Core = rest match
      case Step.Count(kind, count) :: more => withCopies(List(count))(copies => fixed(more, done :+ Step.Count(kind, copies.head))(use))
      case Step.Apply(kind, work) :: more =>
        withCopies(work.fields.map(field => Core.Local(field.name))) { copies =>
          val fields = work.fields.zip(copies).map { case (field, copy) => core.Param(copy.name, field.tpe) }
          fixed(more, done :+ Step.Apply(kind, work.copy(fields = fields)))(use)
        }
      case (step: Step.Zip) :: more => withCopies(List(step.others))(copies => fixed(more, done :+ step.copy(others = copies.head))(use))
      case (step: Step.Number) :: more if step.values.nonEmpty =>
        withCopies(List(step.start))(copies => fixed(more, done :+ step.copy(start = copies.head))(use))
      case step :: more => fixed(more, done :+ step)(use)
      case Nil          => use(done)
    fixed(steps, Nil) { steps =>
      start match
        case Expr.MakeRange(from, end, _, _) if isShortRange(start) => withCopies(List(expr(from), expr(end))) { copies =>
          val List(first, last) = copies.map(copy => core.Param(copy.name, core.Type.Int32)): @unchecked
          body(Source.Numbers(first, last), steps)
        }
        case _ =>
          val startType = actual(start.tpe)
          withCopies(List(expr(start)))(copies => body(Source.Items(startType, core.Param(copies.head.name, coreType(startType)), ""), steps))
    }

  /** Whether this is a range such as `0 until n`, of `Int`. */
  def isShortRange(value: Expr): Boolean = value match
    case Expr.MakeRange(from, _, false, None) => from.tpe.known == Type.Int
    case _                                    => false

  /** Goes through the results of some steps, in one loop with them if that turns out to be possible. */
  def forEachOf(values: Expr.Call, start: Expr, steps: List[Step], body: Core => Core, and: Core => Core): Core =
    val startType = actual(start.tpe)
    val together = withSource(start, steps)((source, steps) => overChain(Chain(source, steps), body, and))
    // A loop over pairs goes through the collection itself, as one without them does.
    if isLazy(values.tpe) || steps.forall(_.isPairing) then together
    else if without(Pass.Fusion) then overElements(actual(values.tpe), directCall(values), body, and)
    else Core.If(isolations.later(canWait(startType, steps, _)), together, overElements(actual(values.tpe), directCall(values), body, and))

  /** Gives each value a name of its own. */
  private def withCopies(values: List[Core])(body: List[Core.Local] => Core): Core =
    val copies = values.map(value => nameTemporary() -> value)
    copies.foldRight(body(copies.map((name, _) => Core.Local(name)))) { case ((name, value), rest) => Core.Let(name, value, rest) }

  /** Calls the function `name`, which `request` has made from `method` for a chain. `values` are those that the chain needs. */
  private def callOnChain(
      name: String,
      method: Signature,
      typeArgs: List[Type],
      values: List[Core],
      known: List[(Parameter, KnownFunction)],
      others: List[Argument],
      span: Span
  ): Core =
    def functionFor(parameter: Parameter) = known.collectFirst { case (`parameter`, function) => function }
    withArguments(method.parameters.filter(functionFor(_).isEmpty), others)(default(_, nameOf(method, typeArgs), method.typeParams.zip(typeArgs).toMap)) { found =>
      val rest = found.iterator
      val args = method.parameters.flatMap(parameter => functionFor(parameter).fold(List(rest.next()))(_.fields.map(field => Core.Local(field.name))))
      Core.Call(name, values ++ args ++ Option.when(stops.canStop(method))(callPlace(span)))
    }

  /** Whether evaluating something does nothing else, so that it doesn't matter when it happens. */
  def isSimple(value: Expr): Boolean = value match
    case _: (Expr.WholeNumber | Expr.DecimalNumber | Expr.Bool | Expr.Character | Expr.Text | Expr.Read | Expr.ReadValue) | Expr.UnitValue => true
    // The smallest whole number has no opposite.
    case Expr.Negate(operand) => (mode == BuildMode.Release || operand.isInstanceOf[Expr.WholeNumber] || actual(operand.tpe).holdsDecimal) && isSimple(operand)
    case Expr.MakeArray(_, elements)                                                                                                      => elements.forall(isSimple)
    case _                                                                                                                                => false

  def overChain(chain: Chain, body: Core => Core, around: Core => Core): Core = withStates(chain.steps) { steps =>
    def round(value: Core): Core = through(steps, value, around)(body)
    def and(test: Core): Core = goingOn(steps, around)(test)
    chain.source match
      case Source.Items(tpe, place, _) => overElements(tpe, Core.Local(place.name), round, and)
      case Source.Numbers(start, end) =>
        val name = nameTemporary()
        val current = Core.Local(name)
        val next = Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, current, Core.Int32Const(1)))
        val isInside = Core.Binary(BinaryOp.SignedLess, current, Core.Local(end.name))
        Core.LetMutable(name, Core.Local(start.name), loop(and(isInside), Core.Then(once(current)(round), next)))
  }

  /** Adds to the condition of a loop that it ends as soon as nothing gets through the `steps` behind it any more. */
  private def goingOn(steps: List[(Step, String)], and: Core => Core)(test: Core): Core =
    val conditions = steps.collect {
      case (Step.Count(Known.Take, _), left)        => Core.Binary(BinaryOp.SignedGreater, Core.Local(left), Core.Int32Const(0))
      case (Step.Apply(Known.TakeWhile, _), goesOn) => Core.Local(goesOn)
      case (Step.Zip(_, _, _, _, size), index)  => Core.Binary(BinaryOp.SignedLess, Core.Local(index), size)
    }
    conditions.foldRight(and(test))(both)

  /** Gives each step a variable that lives as long as the loop, if it needs one. */
  def withStates(all: List[Step])(body: List[(Step, String)] => Core): Core =
    val sizes = all.collect { case step: Step.Zip => nameTemporary() -> Core.Length(step.others) }
    val names = sizes.iterator
    val steps = all.map {
      case step: Step.Zip => step.copy(size = Core.Local(names.next()._1))
      case step           => step
    }
    val states = steps.map(_ -> nameTemporary())
    val inside = states.foldRight(body(states)) { case ((step, name), rest) =>
      step match
        case Step.Count(_, count)                         => Core.LetMutable(name, count, rest)
        case Step.Number(_, _, start)                     => Core.LetMutable(name, start, rest)
        case _: Step.Zip                                  => Core.LetMutable(name, Core.Int32Const(0), rest)
        case Step.Apply(Known.TakeWhile | Known.DropWhile, _)     => Core.LetMutable(name, Core.BoolConst(true), rest)
        case Step.Apply(_, _)                             => rest
    }
    sizes.foldRight(inside) { case ((name, size), rest) => Core.Let(name, size, rest) }

  /** Lets one element pass the steps, and gives what comes out to `body`. */
  def through(steps: List[(Step, String)], value: Core, and: Core => Core)(body: Core => Core): Core = steps match
    case Nil => body(value)
    case (step, state) :: others =>
      val current = Core.Local(state)
      def rest(value: Core): Core = through(others, value, and)(body)
      def countingDown = Core.Assign(state, Core.Binary(BinaryOp.WrappingSub, current, Core.Int32Const(1)))
      step match
        case Step.Count(Known.Take, _) => once(value)(value => Core.Then(countingDown, rest(value)))
        case Step.Count(_, _) =>
          once(value)(value => Core.If(Core.Binary(BinaryOp.SignedGreater, current, Core.Int32Const(0)), countingDown, rest(value)))
        case _: (Step.Number | Step.Zip) =>
          once(value) { value =>
            withCopies(List(current)) { copies =>
              val index = copies.head
              val counting = Core.Assign(state, Core.Binary(BinaryOp.WrappingAdd, index, Core.Int32Const(1)))
              Core.Then(counting, step match
                case Step.Number(Known.Enumerate, pair, _) => rest(Core.Make(layouts.layoutOf(pair), 0, List(index, value)))
                case Step.Number(_, pair, _)           => rest(Core.Make(layouts.layoutOf(pair), 0, List(value, index)))
                case Step.Zip(pair, others, _, _, _)   => once(Core.Element(others, index)())(other => rest(Core.Make(layouts.layoutOf(pair), 0, List(value, other))))
                case _                                 => throw IllegalStateException(step.name)
              )
            }
          }
        case Step.Apply(kind, function) =>
          def result(input: Core) = Core.Call(function.name, function.fields.map(field => Core.Local(field.name)) :+ input)
          kind match
            case Known.Map       => rest(result(value))
            case Known.Filter    => once(value)(value => Core.If(result(value), rest(value), Core.UnitConst))
            case Known.TakeWhile => once(value)(value => Core.If(result(value), rest(value), Core.Assign(state, Core.BoolConst(false))))
            case Known.DropWhile =>
              once(value) { value =>
                val stillDrops = Core.If(current, Core.Then(Core.Assign(state, result(value)), current), Core.BoolConst(false))
                Core.If(stillDrops, Core.UnitConst, rest(value))
              }
            case _ => overElements(function.tpe.result, result(value), rest, goingOn(others, and))

  /** Whether each element has a known position, if all steps are `map`. */
  def hasPositions(source: Source): Boolean = source match
    case Source.Items(tpe, _, _) => isArray(tpe)
    case _: Source.Numbers       => true

  def sizeOf(source: Source): Core = source match
    case Source.Items(_, place, _) => Core.Length(Core.Local(place.name))
    case Source.Numbers(start, end) =>
      val (first, last) = (Core.Local(start.name), Core.Local(end.name))
      once(Core.If(Core.Binary(BinaryOp.SignedLess, first, last), Core.Binary(BinaryOp.WrappingSub, last, first), Core.Int32Const(0)))(collecting.roomFor)

  def elementAt(source: Source, index: Core): Core = source match
    case Source.Items(tpe, place, _) =>
      val isSteady = actual(tpe) match
        case Type.Data(DataType.Vector, _) => true
        case _                             => false
      Core.Element(Core.Local(place.name), index)(isSteady)
    case Source.Numbers(start, _)  => Core.Binary(BinaryOp.WrappingAdd, Core.Local(start.name), index)

  /** Goes through a range that can end at the largest number, so it looks for the end before it adds the step. */
  def overRange(range: RangeParts, body: Core => Core, and: Core => Core): Core =
    val RangeParts(start, last, step, isFilled, tpe) = range
    val name = nameTemporary()
    val current = Core.Local(name)
    val zero = whole(0, tpe)
    def isNear(from: Core, to: Core, distance: Core): Core =
      Core.Binary(BinaryOp.UnsignedLess, Core.Binary(BinaryOp.WrappingSub, to, from), distance)
    val negated = Core.Binary(BinaryOp.WrappingSub, zero, step)
    val isLast = compareWhole(BinaryOp.SignedGreater, step, zero) match
      case _ if step == whole(1, tpe) => Core.Binary(BinaryOp.Equal, current, last)
      case Core.BoolConst(true)       => isNear(current, last, step)
      case Core.BoolConst(false)      => isNear(last, current, negated)
      case goesUp                     => Core.If(goesUp, isNear(current, last, step), isNear(last, current, negated))
    val next = Core.Then(Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, current, step)), Core.BoolConst(true))
    val round = and(Core.BoolConst(true)) match
      case Core.BoolConst(true) => Core.Then(body(current), Core.If(isLast, Core.BoolConst(false), next))
      case goesOn => Core.If(goesOn, Core.Then(body(current), Core.If(isLast, Core.BoolConst(false), next)), Core.BoolConst(false))
    Core.If(isFilled, Core.LetMutable(name, start, loop(round, Core.UnitConst)), Core.UnitConst)

  def overText(text: Core, body: Core => Core, and: Core => Core): Core =
    val name = nameTemporary()
    val position = Core.Local(name)
    def forward(bytes: Core): Core = Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, position, bytes))
    def below(value: Core, limit: Int): Core = Core.Binary(BinaryOp.SignedLess, value, Core.Int32Const(limit))
    once(Core.ByteLength(text)) { size =>
      val round = once(Core.ByteAt(text, position)) { byte =>
        // The first byte of a character tells how many it has.
        val length = Core.If(below(byte, 0xe0), Core.Int32Const(2), Core.If(below(byte, 0xf0), Core.Int32Const(3), Core.Int32Const(4)))
        // The position moves on in both branches. So the processor doesn't have to wait for
        // the byte to know where the next one is, as long as it guesses the branch.
        val longer = once(Core.Call(Runtime.characterFrom, List(text, position)))(character => Core.Then(forward(length), character))
        once(Core.If(below(byte, 0x80), Core.Then(forward(Core.Int32Const(1)), byte), longer))(body)
      }
      Core.LetMutable(name, Core.Int32Const(0), loop(and(Core.Binary(BinaryOp.SignedLess, position, size)), round))
    }
