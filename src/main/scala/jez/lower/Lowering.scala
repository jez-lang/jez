package jez.lower

import scala.collection.mutable

import jez.core
import jez.core.{BinaryOp, Effect, Pass, Report}
import jez.core.Expr as Core
import jez.llvm.NativeCode
import jez.syntax.{SourceError, Sources, Span}
import jez.typed.*

enum BuildMode:
  /** Whole numbers that get too big stop the program. */
  case Development

  /** Whole numbers that get too big wrap around. */
  case Release

/** Turns a type-checked program into the compiler's internal tree, which is
  * where jez's rules for numbers become machine operations. Each generic
  * definition becomes a copy for every list of types that it is used with.
  *
  * The compiler sees the whole program, so a function type and a trait become
  * data with a case for everything that can be behind them. A function value is
  * the case of its lambda, with the values that it uses from outside as fields. These
  * are the values from when the lambda was created. A
  * trait's case holds a value of a type that extends the trait. Calling either
  * one looks at the case and then calls the right function directly.
  */
object Lowering:

  /** `sources` serve to say where a program stopped. Fails if the
    * program needs endlessly many copies of a generic definition, or if a
    * generic definition compares or prints functions. With `notes`, the tree says what comes from where, for a debugger. With a `session`, it has all values of the program.
    */
  def lower(program: Program, mode: BuildMode, sources: Sources, without: Set[Pass] = Set.empty, report: Option[Report] = None, notes: Option[Notes] = None, session: Option[core.Session] = None): Either[String, core.Program] =
    attempt(program, mode, sources, without, report, notes, session)(_.program(program.main, program.others, if session.isDefined then program.values else Nil)).map { lowered =>
      val natives = Library.nativesIn(program.imported)
      lowered.copy(parts = () => NativeCode.of(natives, program.inC))
    }

  /** Finds the promises that the functions of a program don't keep, such as `@noAllocation`. `notes` have to come from its
    * type check, and serve only to say where that is. This always looks at a development build, so that all builds agree.
    */
  def brokenPromises(program: Program, sources: Sources, notes: Notes): Either[String, Unit] =
    attempt(program, BuildMode.Development, sources, notes = Some(notes)) { lowering =>
      // Nobody may have called these yet. The types of others only show where they are called.
      val started = program.promising.filter(one => one.typeParams.isEmpty && !one.place.isInstanceOf[Place.Local]).map(_ -> Nil)
      lowering.brokenPromises(lowering.program(program.main, program.others ++ started))
    }.flatMap(errors => if errors.isEmpty then Right(()) else Left(errors.map(sources.render).mkString("\n\n")))

  /** What the compiler decides about the steps of `Dataset`s and of chains, for tests. */
  private[jez] def decisions(program: Program, mode: BuildMode, sources: Sources): Either[String, List[Boolean]] =
    attempt(program, mode, sources) { lowering =>
      val _ = lowering.program(program.main)
      lowering.decisions.toList.map(_._2)
    }

  private[lower] def attempt[A](program: Program, mode: BuildMode, sources: Sources, without: Set[Pass] = Set.empty, report: Option[Report] = None, notes: Option[Notes] = None, session: Option[core.Session] = None)(run: Lowering => A): Either[String, A] =
    try Right(run(Lowering(mode, sources, Library.standard.stopsWith(program.imported), without, report, notes, session)))
    catch
      case unsupported: Unsupported => Left(s"${sources.main}: ${unsupported.getMessage}")
      case mistake: Mistake         => Left(sources.render(mistake.error))

  /** What follows the name of a trait in that of the data for weak references to it. */
  private[lower] val weakMark = " (weak)"

  /** The functions in `runtime.c` that programs call. */
  private[lower] object Runtime:
    import core.{External, Type as CoreType}
    val writeString = "jez_write_string"
    val writeCharacter = "jez_write_character"
    val beginText = "jez_begin_text"
    val endText = "jez_end_text"
    val beginLine = "jez_begin_line"
    val endLine = "jez_end_line"
    val cancelFuture = "jez_future_cancel"

    /** Closes what a `_Socket` stands for. */
    val dropSocket = "jez_net_drop"

    /** The same for a `_Handle`. */
    val dropHandle = "jez_handle_drop"

    val characterFrom = "jez_character_from"
    val characterAt = "jez_character_at"
    val equal = "jez_text_equal"
    val compare = "jez_text_compare"
    val copy = "jez_text_copy"
    val join = "jez_text_join"
    val joinCharacter = "jez_text_join_character"
    val stop = "jez_stop_with"
    val stopAtIndex = "jez_stop_with_index"
    val hashText = "jez_text_hash"
    val longHashText = "jez_text_long_hash"

    private val running = Set(Effect.Local, Effect.Runs)
    private val ending = Set(Effect.Local, Effect.Ends)

    val all: List[External] = List(
      External(writeString, List(CoreType.Text), CoreType.Unit, effects = running),
      External(writeCharacter, List(CoreType.Int32), CoreType.Unit, effects = running),
      External(beginText, Nil, CoreType.Unit, effects = running),
      External(endText, Nil, CoreType.Text, effects = running),
      External(beginLine, Nil, CoreType.Unit),
      External(endLine, Nil, CoreType.Unit),
      External(cancelFuture, List(CoreType.Array(CoreType.Int64)), CoreType.Unit),
      External(dropSocket, List(CoreType.Int64), CoreType.Unit),
      External(dropHandle, List(CoreType.Int64), CoreType.Unit),
      External(characterFrom, List(CoreType.Text, CoreType.Int32), CoreType.Int32, effects = running),
      External(characterAt, List(CoreType.Text, CoreType.Int32), CoreType.Int32, effects = running),
      External(equal, List(CoreType.Text, CoreType.Text), CoreType.Bool, effects = ending),
      External(compare, List(CoreType.Text, CoreType.Text), CoreType.Int32, effects = ending),
      External(copy, List(CoreType.Text), CoreType.Text, effects = running),
      External(join, List(CoreType.Text, CoreType.Text), CoreType.Text, takes = Set(0), effects = ending),
      External(joinCharacter, List(CoreType.Text, CoreType.Int32), CoreType.Text, takes = Set(0), effects = ending),
      External(stop, List(CoreType.Text, CoreType.Text), CoreType.Unit, stops = true),
      External(stopAtIndex, List(CoreType.Text, CoreType.Int32, CoreType.Int32), CoreType.Unit, stops = true),
      External(hashText, List(CoreType.Text), CoreType.Int32, effects = ending),
      External(longHashText, List(CoreType.Text), CoreType.Int64, effects = ending)
    )

  /** What the names of functions from CORE-MATH start with. */
  val exact = "cr_"

  /** What the names of functions in `vector.c` start with. */
  val vector = "jez_vector_"

  /** Types with more parts than this come from a definition that uses itself with ever larger types. */
  private[lower] val largestType = 300

  /** The parameter that tells a function of the library from where in the program it was called. */
  private[lower] val placeParam = ".place"

  /** A function value that is known while the program is compiled. `fields` are
    * the locals that hold what it uses from outside, and `uses` describes them.
    */
  private[lower] final case class KnownFunction(name: String, tpe: Type.Function, fields: List[core.Param], uses: List[Use])

  /** Code that must not use changeable data from outside, because several threads
    * could then change it. `kind` says what it is for. For a `use`, `result` is
    * what leaves the `Shared`.
    */
  private[lower] final case class Isolated(kind: Isolation, work: KnownFunction, result: Option[Type], span: Span)

  private[lower] enum Isolation(val subject: String):
    case InFuture extends Isolation("a Future")
    case InTask extends Isolation("a task of a Scope")
    case ForShared extends Isolation("the start of a Shared")
    case InUse extends Isolation("a 'use' of a Shared")
    case InParallel extends Isolation("the work of 'parallel'")
    // The library would find these mistakes too, but only in its own code.
    case InRoute extends Isolation("a route of a Server")
    case InServe extends Isolation("the work of a Listener")
    /** The steps of a stream can run in other futures. */
    case InStream extends Isolation("a step of a Stream")

  /** The first number of a range, the last one that can be in it, the step, and
    * whether there are any. A range ends before it gets past the last number.
    */
  private[lower] final case class RangeParts(start: Core, last: Core, step: Core, isFilled: Core, tpe: Type)

  /** The columns for the values of a type. The fields of records and tuples
    * have columns of their own, also if they are in another record.
    */
  private[lower] enum Columns:
    case One(index: Int, tpe: Type)
    case Several(tpe: Type.Data, parts: List[Columns])

  /** A row of some columns. Both parts can be read several times. */
  private[lower] final case class RowPlace(columns: Core, index: Core)

  /** The steps of a chain, as `this` of a method that goes through their results. */
  private[lower] final case class Chain(source: Source, steps: List[Step]):
    /** The values that the steps use, for the parameters of a function. */
    def params: List[core.Param] = source.params ++ steps.flatMap(_.fields)
    def name: String = source.name + steps.map(step => s" ${step.name}").mkString

  private[lower] enum Source:
    case Items(tpe: Type, place: core.Param, shown: String)

    /** The numbers from `start` until `end`. */
    case Numbers(start: core.Param, end: core.Param)

    def params: List[core.Param] = this match
      case Items(_, place, _)  => List(place)
      case Numbers(start, end) => List(start, end)
    def name: String = this match
      case Items(_, _, shown) => shown
      case Numbers(_, _)      => "until"

  /** A method in the middle of a chain. */
  private[lower] enum Step:
    case Apply(kind: Known, work: KnownFunction)

    /** `take` and `drop`. `count` is a value that can be read at any time. */
    case Count(kind: Known, count: Core)

    /** `zipWithIndex` and `enumerate`, which make pairs of this type. `start` is the first index. */
    case Number(kind: Known, pair: Type.Data, start: Core)

    /** `zip` with these `others`, which makes pairs of this type. They come from a collection of the type `from`. */
    case Zip(pair: Type.Data, others: Core, from: Type, tpe: core.Type, size: Core)

    def name: String = this match
      case Apply(_, work)                                 => s"${method.name} ${work.name}"
      case Number(_, _, start) if start != Core.Int32Const(0) => s"${method.name} from"
      case _                                              => method.name

    def givesOneAtMost: Boolean = this match
      case Apply(kind, _) => kind != Known.FlatMap && kind != Known.Flatten
      case _              => true

    /** The method of the library that it stands for. */
    def method: Known = this match
      case Apply(kind, _) => kind
      case Count(kind, _) => kind
      case Number(kind, _, _) => kind
      case _: Zip             => Known.Zip

    def function: Option[KnownFunction] = this match
      case Apply(_, work) => Some(work)
      case _              => None

    /** The values that it needs, with their types. */
    def values: List[(Core, core.Type)] = this match
      case Apply(_, work)  => work.fields.map(field => Core.Local(field.name) -> field.tpe)
      case Count(_, count) => List(count -> core.Type.Int32)
      case Number(_, _, Core.Int32Const(0)) => Nil
      case Number(_, _, start)              => List(start -> core.Type.Int32)
      case Zip(_, others, _, tpe, _)        => List(others -> tpe)

    def fields: List[core.Param] = values.map {
      case (Core.Local(name), tpe) => core.Param(name, tpe)
      case (_, tpe)                => core.Param("value", tpe)
    }

    /** The same step with values from parameters that start with `prefix`. */
    def renamed(prefix: String): Step = this match
      case Apply(kind, work) => Apply(kind, work.copy(fields = work.fields.zipWithIndex.map((field, i) => core.Param(s"$prefix.$i", field.tpe))))
      case Count(kind, _)    => Count(kind, Core.Local(s"$prefix.0"))
      case Number(kind, pair, start) => Number(kind, pair, if values.isEmpty then start else Core.Local(s"$prefix.0"))
      case step: Zip                 => step.copy(others = Core.Local(s"$prefix.0"))

    /** Whether it only puts something next to each element. */
    def isPairing: Boolean = this match
      case _: (Number | Zip) => true
      case _                 => false

    /** Whether each element gives exactly one. */
    def keepsSize: Boolean = this match
      case Apply(kind, _) => kind == Known.Map
      case Count(_, _)    => false
      case _: Number      => true
      case _: Zip         => false

    /** Whether nothing gets through any more after some element. */
    def endsEarly: Boolean = this match
      case Apply(kind, _) => kind == Known.TakeWhile
      case Count(kind, _) => kind == Known.Take
      case _: Number      => false
      case _: Zip         => true

  /** What the name of a function starts with that gives an answer from the end of the lowering. */
  private[lower] val answerName = ".answer "

  /** A mistake in the program that only shows here. */
  private[lower] final class Mistake(val error: SourceError) extends Exception(error.message, null, false, false)

  private[lower] final class Unsupported(message: String) extends Exception(message, null, false, false)

/** Something that a function value uses from the code around it. */
private final case class Use(name: String, tpe: Type, isInLibrary: Boolean)

private final class Lowering(private[lower] val mode: BuildMode, private[lower] val sources: Sources, private[lower] val stops: Stops, private[lower] val without: Set[Pass], private[lower] val report: Option[Report] = None, private[lower] val notes: Option[Notes] = None, private[lower] val session: Option[core.Session] = None):
  import Lowering.*

  private lazy val json = JsonCode(keyOf)
  private lazy val sql = SqlCode(json)
  private lazy val components = JsonSchemas.Components()

  private[lower] val functions = List.newBuilder[core.Function]
  private val requested = mutable.Set.empty[String]

  /** The functions that come from the program, and not from the library. */
  private[lower] val ofProgram = mutable.Set.empty[String]

  /** The functions of the program by the names of their copies. */
  private val signatures = mutable.LinkedHashMap.empty[String, Signature]

  /** Where the places are that a debugger gets. */
  private[lower] val spans = mutable.Map.empty[core.Place, Span]
  private val waiting = mutable.Queue.empty[() => core.Function]
  private[lower] val dataTypes = DataTypes()
  private[lower] val layouts = Layouts(this)
  private[lower] val debugging = DebugTypes(this)
  private[lower] val arrays = ArrayCode(this)
  private[lower] val collecting = Collecting(this)
  private[lower] val chains = ChainLoops(this)
  private[lower] val repeats = Repeats(this)
  private[lower] val isolations = Isolations(this)
  private[lower] val functionValues = FunctionValues(this)
  private[lower] val patterns = PatternTests(this)
  private[lower] val comparisons = Comparisons(this)
  private[lower] val printing = Printing(this)
  private[lower] val numbers = Arithmetic(this)
  private var temporaries = 0

  /** Functions that look at every case of a function type or a trait, so they
    * can only be finished when all cases are known.
    */
  private val overCases = mutable.LinkedHashMap.empty[String, () => core.Function]

  /** The types behind each trait, and the lambdas behind each function type, in the order of their cases. */
  private[lower] val typesBehind = mutable.Map.empty[String, Vector[Type]]
  private[lower] val lambdasBehind = mutable.Map.empty[String, Vector[String]]

  /** What the lambdas behind each function type use. */
  private[lower] val usesBehind = mutable.Map.empty[String, Vector[List[Use]]]

  /** To be checked once all types and functions are known. */
  private[lower] val isolated = mutable.ListBuffer.empty[Isolated]

  /** The collections that `parallel` stands after. */
  private[lower] val spread = mutable.ListBuffer.empty[(Type, Span)]

  /** Functions that say whether several threads can do something, once all types and functions are known. */
  private[lower] val answers = mutable.ListBuffer.empty[(String, Answers => Boolean)]
  private val decisions = mutable.LinkedHashMap.empty[String, Boolean]

  /** What to tell about chains of steps, once the functions are known. */
  private[lower] val chainNotes = mutable.ListBuffer.empty[Answers => Option[(core.Place, String)]]

  /** Whether the code that is being lowered runs, for a chain whose steps may not share a loop with what follows. */
  private[lower] var isUsed: Answers => Boolean = _ => true

  /** Whether that is a chain without its last step, which the note about the whole one covers already. */
  private[lower] var isPart = false

  /** What each `Channel` or `Topic` takes from one `Future` to another, and where. */
  private[lower] val sent = mutable.ListBuffer.empty[(String, Type, Span)]

  /** The function that is being lowered. */
  private[lower] var current = ""
  private[lower] var lambdas = 0

  /** In a session, names can't depend on what else the program has. So each function counts its own. */
  private val countedIn = mutable.Map.empty[String, Int].withDefaultValue(0)
  private[lower] def nextIn(function: String): Int =
    countedIn(function) += 1
    countedIn(function)

  /** Whether that function belongs to the library, where whole numbers always wrap around. */
  private[lower] var isInLibrary = false

  /** The values outside of functions that the program reads. */
  private[lower] val fileValues = mutable.LinkedHashMap.empty[FileValue, core.Global]

  /** What the functions with `choosing` do for each case of the layout that they look at. */
  private[lower] val choices = mutable.Map.empty[String, (String, Seq[Core])]

  /** The parameters of the current copy that stand for known functions. */
  private[lower] var knownFunctions = Map.empty[Variable, KnownFunction]

  /** The variable of the current copy that stands for the results of a chain. */
  private[lower] var knownChain = Option.empty[(Variable, Chain)]
  private[lower] val collectionMethods = Chains.Methods()

  /** The functions of lambdas in chains, which can be lowered twice, with the function around them and the values that they use. */
  private[lower] val chained = java.util.IdentityHashMap[Expr.Lambda, (String, List[Core], KnownFunction)]

  /** The function that runs the work of a `Future`, if the program has one. */
  private var taskRunner = Option.empty[String]

  /** The functions of the library that are written in C. */
  private val natives = mutable.LinkedHashMap.empty[String, core.External]

  private[lower] def externals: List[core.External] = (Runtime.all ++ natives.values).distinctBy(_.name)

  /** What the type parameters of the current copy stand for. */
  private[lower] var typeParams = Map.empty[TypeParam, Type]
  private[lower] val names = mutable.Map.empty[Variable, String]
  private[lower] var named = 0
  /** Tells functions inside functions with the same name apart. */
  private val localNumbers = mutable.Map.empty[Signature, String]

  /** What functions inside functions use from the code around them. */
  private val capturedBy = mutable.Map.empty[Signature, List[Variable]]
  private val mutableNames = mutable.Set.empty[String]

  def program(main: Signature, others: List[(Signature, List[Type])] = Nil, values: List[FileValue] = Nil): core.Program =
    val entry = request(main, Nil)
    val all = others.map((function, types) => request(function, types))
    for value <- values; tpe <- value.tpe do fileValue(value, tpe): Unit
    // Going over the cases can ask for functions, and those can add cases.
    var finished = List.empty[core.Function]
    var before = -1
    while waiting.nonEmpty || before != progress do
      while waiting.nonEmpty do functions += waiting.dequeue()()
      before = progress
      finished = overCases.values.toList.map(_())
    val written = functions.result() ++ finished
    val found = Answers(this, written)
    isolations.checkIsolation(found)
    val globals = ordered(written)
    for (name, answer) <- answers do decisions(name) = answer(found)
    for report <- report; note <- chainNotes; (place, text) <- note(found) do report.add(place, text)
    val used = decided(written, entry :: all ++ globals.map(_.start) ++ taskRunner)
    // This can add layouts, so it comes first.
    val described = this.debugging.described()
    core.Program(used, entry, dataTypes.layouts, dataTypes.arrays.toList, externals, globals, taskRunner, sourceTypes = described, shownCases = layouts.shownCases, session = session.map(withCases))

  private def withCases(session: core.Session): core.Session =
    val ofTraits = typesBehind.map((layout, types) => layout -> types.map(keyOf).toList)
    val weak = layouts.weakTraits.map(layout => layout -> ("nothing" :: typesBehind.getOrElse(layout.stripSuffix(Lowering.weakMark), Vector.empty).map(keyOf).toList))
    val channels = layouts.dataOfLayouts.collect { case (layout, data) if data.definition.isChannel => layout }
    session.copy(cases = (ofTraits ++ weak ++ lambdasBehind.map((layout, functions) => layout -> functions.toList)).toMap, refused = channels.toSet)

  def brokenPromises(program: core.Program): List[SourceError] =
    val promises = core.Promises(program)
    // Small arrays can be in the memory of a function. Every build puts them there.
    lazy val unpacked = core.Promises(core.Unpacking.unpack(core.Inlining.inline(program)))
    val errors =
      for
        (name, function) <- signatures.toList
        promise <- function.promises
        broken <- core.Promises.remaining(promises.broken(promise, name), unpacked.broken(promise, name))
        error <- explained(promise, function, broken, program.shownCases)
      yield (promise.annotation, broken.reason == core.Promises.Reason.Unknown, error)
    // One reason for each place is enough, and each copy of a generic function finds the same ones.
    errors.sortBy((_, isUnknown, error) => (error.span.start, isUnknown)).distinctBy((annotation, _, error) => (annotation, error.span)).map(_._3)

  private def explained(promise: core.Promise, function: Signature, broken: core.Promises.Broken, shown: Map[String, List[(String, List[String])]]): Option[SourceError] =
    import core.Promises.Reason
    // Behind such a function, the place can be in code that has nothing to do with this.
    val (direct, others) = broken.way.span(call => !overCases.contains(call.function))
    for place <- direct.flatMap(_.place).lastOption; span <- spans.get(place) yield
      val reason = broken.reason match
        case Reason.NewArray => "makes a new Array"
        case Reason.Grows    => "adds to an Array, which can need more memory"
        case Reason.NewText  => "makes a new String"
        case Reason.NewWeak  => "makes a weak reference, which needs memory"
        case Reason.Locks    => "waits for the lock of a Shared"
        case Reason.Waits    => "can wait for other work"
        case Reason.Unknown  => if promise == core.Promise.NoAllocation then "calls code in C, which can ask for memory" else "calls code in C, which can wait, for example for a file or the network"
        case Reason.NewObject(layout, index) =>
          shown.get(layout).flatMap(_.lift(index)).map(_._1) match
            case Some(name) if name.contains("a function in ")      => "makes a function value, which needs memory for what it uses"
            case Some(name) if name.nonEmpty && !name.startsWith("*") => s"creates '$name' on the heap"
            case _                                                  => "creates an object"
      val what =
        if others.isEmpty then s"this $reason"
        else
          val at = others.flatMap(_.place).lastOption.filter(_ != place).fold("")(place => s" ($place)")
          s"this calls a function value or the method of a trait. One of those that it can stand for $reason$at"
      val between = direct.map(_.function).flatMap(signatures.get).filter(_ ne function).map(one => s"'${one.name}'").distinct
      val way = if between.isEmpty then "" else s". It gets here through ${between.mkString(" and ")}"
      SourceError(s"$what, but '${function.name}' has '@${promise.annotation}'$way", span)

  /** Puts in what `later` has asked for. Only the functions that something still uses stay. */
  private def decided(functions: List[core.Function], roots: List[String]): List[core.Function] =
    def fill(expr: Core): Core = expr match
      case Core.If(Core.Call(name, _), yes, no) if decisions.contains(name) => fill(if decisions(name) then yes else no)
      case Core.Call(name, _) if decisions.contains(name)                   => Core.BoolConst(decisions(name))
      case other                                                            => other.mapParts(fill)
    val byName = functions.map(function => function.name -> function).toMap
    val used = mutable.LinkedHashMap.empty[String, core.Function]
    val waiting = mutable.Queue.from(roots)
    def visit(expr: Core): Unit =
      expr match
        case Core.Call(name, _) => waiting += name
        case _                  => ()
      expr.parts.foreach(visit)
    while waiting.nonEmpty do
      val name = waiting.dequeue()
      for function <- byName.get(name) if !used.contains(name) do
        val finished = function.copy(body = fill(function.body))
        used(name) = finished
        visit(finished.body)
    functions.flatMap(function => used.get(function.name))

  /** The values outside of functions, each after those that it needs. Otherwise, they keep the order of the source. */
  private def ordered(functions: List[core.Function]): List[core.Global] =
    val needs = Needs(functions, choices.toMap, fileValues.values.map(global => global.name -> global.start).toMap)
    val result = mutable.LinkedHashSet.empty[core.Global]
    val bySource = fileValues.toList.sortBy(_._1.span.start)
    val needed = bySource.map((_, global) => global.name -> needs.of(global)).toMap
    for (value, global) <- bySource if needed(global.name)(global.name) do
      throw Mistake(SourceError(s"'${value.name}' can't get a value, because it needs itself for that", value.span))
    def add(global: core.Global): Unit =
      if !result(global) then
        for (_, other) <- bySource if needed(global.name)(other.name) do add(other)
        result += global
    for (_, global) <- bySource do add(global)
    result.toList

  /** Reads a value outside of functions. */
  private def fileValue(value: FileValue, tpe: Type): Core = value.expr match
    // A written value is the same everywhere.
    case _: (Expr.WholeNumber | Expr.DecimalNumber | Expr.Bool | Expr.Character | Expr.Text) => expr(value.expr)
    case _ =>
      val global = fileValues.getOrElseUpdate(value, {
        val name = (if value.isLibrary then "jez." else "") + prefix(value.origin) + value.name
        val found = coreType(tpe)
        val start = requestOnce(s"$name (value)") {
          typeParams = Map.empty
          isInLibrary = value.isLibrary
          core.Function(s"$name (value)", Nil, found, expr(value.expr))
        }
        // Such a value of the library, like the generator behind 'Random.int', is not for the program to share.
        val isOwn = value.isLibrary && (tpe match
          case Type.Data(data, _) => data.isChangeable || layouts.storedFields(data).exists(_.mutable)
          case _                  => false)
        core.Global(name, found, start, isOwn)
      })
      Core.Global(global.name, global.tpe)

  private def progress: Int =
    requested.size + overCases.size + typesBehind.values.map(_.length).sum + lambdasBehind.values.map(_.length).sum

  // Functions. Names in jez can't have dots, brackets or spaces in them, so the ones made here are free.

  /** Asks for a function once, and returns its name. */
  private[lower] def requestOnce(name: String)(make: => core.Function): String =
    if requested.add(name) then
      waiting.enqueue { () =>
        current = name
        isInLibrary = false
        knownFunctions = Map.empty
        knownChain = None
        chainPlace = None
        debugging.variables.clear()
        debugging.withOrigin(make)
      }
    name

  /** The same for functions that look at every case of a function type or a trait. */
  private[lower] def requestOver(name: String)(make: => core.Function): String =
    if !overCases.contains(name) then
      overCases(name) = { () =>
        current = name
        isInLibrary = false
        knownFunctions = Map.empty
        knownChain = None
        chainPlace = None
        make
      }
    name

  /** `known` holds the parameters that get a function which is already known. The
    * library's functions have a copy for each one, so that `xs.map(f)` calls `f`
    * directly. What such a function uses from outside are further parameters.
    */
  private[lower] def request(function: Signature, typeArgs: List[Type], known: Map[Variable, KnownFunction] = Map.empty, chain: Option[Chain] = None, usedAt: Option[core.Place] = None): String =
    function.body match
      case Expr.Native(_, effects) =>
        // C has a function for each type.
        val isFloat = typeArgs.exists(_.known == Type.Float)
        val suffix = if isFloat then "f" else ""
        val name = function.name match
          case s"_llvm_$name"  => s"llvm.$name.${if isFloat then "f32" else "f64"}"
          case s"_exact_$name" => s"${Lowering.exact}$name$suffix"
          case s"_c_$name"     => name + suffix
          case name            => s"jez$name$suffix"
        def typeOf(tpe: Type) = coreType(tpe.replace(function.typeParams.zip(typeArgs).toMap))
        natives.getOrElseUpdate(name, {
          val startsTask = effects(Effect.Starts)
          if startsTask || effects(Effect.Limits) then taskRunner = Some(request(Known.RunTask.signature, Nil))
          core.External(name, function.parameters.map(p => typeOf(p.variable.tpe)), typeOf(function.result), takes = if startsTask then Set(0, 1) else Set.empty, effects = effects)
        })
        name
      case body =>
        val all = function.self.toList ++ function.parameters.map(_.variable)
        val inside = all.filter(known.contains).zipWithIndex.map { (param, index) =>
          val function = known(param)
          param -> function.copy(fields = function.fields.zipWithIndex.map((field, i) => core.Param(s"function$index.$i", field.tpe)))
        }.toMap
        val through = chain.map { chain =>
          val source = chain.source match
            case Source.Items(tpe, place, shown) => Source.Items(tpe, place.copy(name = "source.0"), shown)
            case Source.Numbers(start, end)      => Source.Numbers(start.copy(name = "source.0"), end.copy(name = "source.1"))
          Chain(source, chain.steps.zipWithIndex.map((step, i) => step.renamed(s"step$i")))
        }
        val name = nameOf(function, typeArgs) + all.flatMap(known.get).map(f => s" with ${f.name}").mkString + through.fold("")(chain => s" over ${chain.name}")
        if !function.isLibrary then
          ofProgram += name
          signatures(name) = function
        requestOnce(name) {
          typeParams = function.typeParams.zip(typeArgs).toMap
          isInLibrary = function.isLibrary
          knownFunctions = inside
          knownChain = function.self.zip(through)
          chainPlace = usedAt
          val params = through.fold(Nil)(_.params) ++ all.filter(p => through.isEmpty || !function.self.contains(p)).flatMap(p => inside.get(p).fold(List(core.Param(nameFor(p), coreType(p.tpe), p.isLent)))(_.fields)) ++ outside(function).map(p => core.Param(nameFor(p), coreType(p.tpe)))
          val place = if stops.canStop(function) then List(placeOfCall) else Nil
          core.Function(name, params ++ place, coreType(function.result), debugging.placed(body, expr(body)))
        }

  private[lower] def placeOfCall: core.Param = core.Param(placeParam, core.Type.Text)

  /** Where in the program the current code was called from, as the start of a message. */
  private[lower] def callPlace(span: Span): Core = if isInLibrary then Core.Local(placeParam) else Core.TextConst(message("", span))

  /** Calls a function of the library that can't stop the program. */
  private[lower] def callLibrary(known: Known, typeArgs: List[Type], args: Core*): Core =
    Core.Call(request(known.signature, typeArgs), args.toList)

  private[lower] def nameOf(function: Signature, typeArgs: List[Type]): String =
    val place = function.place match
      case Place.File             => prefix(function.origin)
      case Place.Method(owner)    => s"${uniqueName(owner)}."
      case Place.Extended(extension) => s"${prefix(function.origin)}(${keyOf(extension.target)})."
      case Place.Companion(owner) => s"${uniqueName(owner)}.object."
      case Place.Local(_)         => s"(${localNumbers.getOrElseUpdate(function, if session.isEmpty then s"${localNumbers.size}" else s"$current ${nextIn(s"$current ()")}")})."
    (if function.isLibrary && function.owner.isEmpty then "jez." else "") + place + function.name + shown(typeArgs, function.name)

  /** A program can define a type with the name of one in the library, or two with the same name in different files. */
  private def uniqueName(definition: DataType): String =
    if definition.isLibrary then s"jez.${prefix(definition.origin)}${definition.name}" else prefix(definition.origin) + definition.name

  private def prefix(origin: String): String = if origin.isEmpty then "" else s"$origin:"

  private[lower] def keyOf(tpe: Type): String = tpe.shown(uniqueName)

  private[lower] def shown(types: List[Type], user: String): String =
    def size(tpe: Type): Int = tpe match
      case Type.Data(_, args)            => 1 + args.map(size).sum
      case Type.Function(params, result) => 1 + (result :: params).map(size).sum
      case _                             => 1
    if types.map(size).sum > largestType then throw Unsupported(s"'$user' uses itself with endlessly many different types")
    if types.isEmpty then "" else types.map(keyOf).mkString("[", ", ", "]")

  /** Calls the function that evaluates a parameter's default. */
  private[lower] def default(parameter: Parameter, owner: String, params: Map[TypeParam, Type]): Core = parameter.inherited match
    case Some(InheritedDefault(from, function, typeArgs)) =>
      val types = typeArgs.map((param, tpe) => param -> tpe.replace(params))
      default(from, nameOf(function, function.typeParams.map(types)), types)
    case None => ownDefault(parameter, owner, params)

  private def ownDefault(parameter: Parameter, owner: String, params: Map[TypeParam, Type]): Core =
    // Only a default inside a function can use something from around it.
    val used = captured(Nil, parameter.default.get)
    val name = requestOnce(s"$owner.${parameter.name}.default") {
      typeParams = params
      core.Function(s"$owner.${parameter.name}.default", used.map(p => core.Param(nameFor(p), coreType(p.tpe))), coreType(parameter.variable.tpe), expr(parameter.default.get))
    }
    Core.Call(name, used.map(p => expr(Expr.Read(p))))

  // Types

  /** The type without type parameters, for the current copy. */
  private[lower] def actual(tpe: Type): Type = tpe.replace(typeParams)

  private[lower] def coreType(tpe: Type): core.Type = actual(tpe) match
    case whole: Type.Whole => whole.bits match
      case 8  => core.Type.Int8
      case 16 => core.Type.Int16
      case 32 => core.Type.Int32
      case _  => core.Type.Int64
    case Type.Half                        => core.Type.Float16
    case Type.Float                       => core.Type.Float32
    case Type.Double                      => core.Type.Float64
    case Type.Bool                     => core.Type.Bool
    case Type.Unit                        => core.Type.Unit
    case Type.Char                        => core.Type.Int32
    case Type.String                      => core.Type.Text
    case data @ Type.Data(DataType.Array, List(element)) =>
      shown(List(data), current): Unit
      val found = coreType(element)
      dataTypes.arrays += found
      core.Type.Array(found)
    case Type.Data(definition, args) if definition.isTransparent => coreType(definition.cases.head.fieldTypes(args).head)
    case data: Type.Data                  => core.Type.Data(layouts.layoutOf(data))
    case function: Type.Function          => core.Type.Data(layouts.layoutOf(function))
    case _: Type.Param | _: Type.Open | _: Type.Same | _: Type.Measured | Type.Unknown => throw IllegalArgumentException(s"the type $tpe is not known")

  // Expressions

  private[lower] def nameFor(variable: Variable): String =
    val name = names.getOrElseUpdate(variable, {
      named += 1
      s"${variable.name}.$named"
    })
    if variable.mutable then mutableNames += name
    if notes.isDefined then debugging.notice(variable, name)
    name

  /** The variables that a lambda uses from the code around it. */
  private[lower] def captured(lambda: Expr.Lambda): List[Variable] = captured(lambda.params, lambda.body)

  /** The variables from outside that code uses. A function inside a function needs what it uses wherever it is called. */
  private[lower] def captured(params: List[Variable], code: Any): List[Variable] =
    val uses = usesOf(params, code)
    (uses.used ++ uses.calls.flatMap(outside)).distinct.filterNot(uses.own)

  /** What a function inside a function uses from the code around it, which it gets as further parameters. */
  private def outside(function: Signature): List[Variable] = function.place match
    case Place.Local(_) =>
      if !capturedBy.contains(function) then
        // Such functions can call each other in a circle, so this goes on until nothing is added.
        val found = mutable.LinkedHashMap.empty[Signature, Uses]
        def find(one: Signature): Unit =
          if !found.contains(one) then
            val uses = usesOf(one.parameters.map(_.variable), List(one.body, one.parameters.map(_.default)))
            found(one) = uses
            uses.calls.foreach(find)
        find(function)
        val result = mutable.Map.from(found.map((one, uses) => one -> uses.used.filterNot(uses.own)))
        var goesOn = true
        while goesOn do
          goesOn = false
          for (one, uses) <- found do
            val all = (result(one) ++ uses.calls.flatMap(result)).distinct.filterNot(uses.own)
            if all.length > result(one).length then
              result(one) = all
              goesOn = true
        capturedBy ++= result
      capturedBy(function)
    case _ => Nil

  /** The variables that code uses, those that it defines, and the functions inside functions that it calls. */
  private final case class Uses(used: List[Variable], own: Set[Variable], calls: List[Signature])

  private def usesOf(params: List[Variable], code: Any): Uses =
    val used = mutable.LinkedHashSet.empty[Variable]
    val own = mutable.Set.from(params)
    val calls = mutable.LinkedHashSet.empty[Signature]
    def visit(part: Any): Unit = part match
      case Expr.Read(variable) => used += variable
      case Expr.Call(function, _, receiver, args, _) =>
        if function.place.isInstanceOf[Place.Local] then
          calls += function
          // A call can leave out what has a default.
          visit(function.parameters.filter(p => !args.exists(_.parameter eq p)).map(_.default))
        visit(receiver)
        visit(args)
      // A function inside a function can use something from around it in a default.
      case Expr.DefaultArgument(parameter, _, _) => visit(parameter.default)
      case Expr.Assign(variable, value) =>
        used += variable
        visit(value)
      case Statement.Define(variable, value) =>
        own += variable
        visit(value)
      case Expr.ForEach(variable, values, body, goesOn) =>
        own += variable
        visit(values)
        visit(body)
        visit(goesOn)
      case Expr.FillArray(_, size, index, value) =>
        own += index
        visit(size)
        visit(value)
      case Expr.Collected(result, _, size, body) =>
        own += result
        visit(size)
        visit(body)
      case Expr.PassUp(value, _, error, other, _) =>
        own ++= error
        visit(value)
        visit(other)
      case Pattern.Bind(variable, pattern) =>
        own += variable
        visit(pattern)
      case Expr.Lambda(params, body) =>
        own ++= params
        visit(body)
      case Expr.WithRow(row, _, _, body) =>
        own += row
        visit(body)
      case _: (Type | Signature | DataCase | Parameter) => ()
      case parts: Iterable[?] => parts.foreach(visit)
      case part: Product      => part.productIterator.foreach(visit)
      case _                  => ()
    visit(code)
    Uses(used.toList, own.toSet, calls.toList)

  /** The loop of the program that is being lowered right now, but not while its values and its body are. */
  private var loopPlace = Option.empty[core.Place]

  /** Where the program uses the current function, for the steps of a chain in a method of the library. */
  private[lower] var chainPlace = Option.empty[core.Place]

  private[lower] def loop(condition: Core, body: Core): Core = Core.While(condition, body)(loopPlace)

  private[lower] def placeAt(span: Span): Option[core.Place] = report.map { _ =>
    val (file, line, column) = sources.position(span)
    core.Place(file, line, column)
  }

  private def placeOfLoop(tree: Expr): Option[core.Place] = tree match
    case _ if report.isEmpty       => None
    case loop: Expr.ForEach        => if isInLibrary then chainPlace else loop.span.flatMap(placeAt)
    case loop: Expr.While          => if isInLibrary then chainPlace else loop.span.flatMap(placeAt)
    case collected: Expr.Collected => placeOfLoop(collected.body)
    case _                         => None

  private[lower] def expr(tree: Expr): Core =
    val around = loopPlace
    loopPlace = placeOfLoop(tree)
    try
      tree match
        // Only what runs code of its own needs a place.
        case _: (Expr.Call | Expr.CallValue | Expr.Create | Expr.Print | Expr.PassUp | Expr.Arithmetic | Expr.ChangeElement | Expr.ChangeObject | Expr.Assign) if notes.isDefined => debugging.placed(tree, lowered(tree))
        case _ => lowered(tree)
    finally loopPlace = around

  private def lowered(tree: Expr): Core = tree match
    case Expr.WholeNumber(value, tpe)   => whole(value, tpe)
    case Expr.DecimalNumber(value, tpe) =>
      tpe.known match
        case Type.Half  => Core.Convert(Core.Float32Const(value.toFloat), core.Type.Float16)
        case Type.Float => Core.Float32Const(value.toFloat)
        case _          => Core.Float64Const(value)
    case Expr.Bool(value)               => Core.BoolConst(value)
    case Expr.Character(codePoint)      => Core.Int32Const(codePoint)
    case Expr.Text(value)               => Core.TextConst(value)
    case Expr.FileBytes(value)          => arrays.makeBytes(value)
    case Expr.UnitValue                 => Core.UnitConst
    case Expr.Read(variable)            => knownFunctions.get(variable).fold(Core.Local(nameFor(variable)))(functionValues.functionValue)
    case Expr.ReadValue(value, tpe)     => fileValue(value, tpe)
    case Expr.Assign(variable, value)   => Core.Assign(nameFor(variable), expr(value))

    case repeats.OnRepeated(again) => expr(again)

    case chains.OnChain(made) => made

    case chains.InParts(call) => directCall(call)

    case chains.ByParts(call) => directCall(call)

    case call: Expr.Call => directCall(call)

    case Expr.Create(dataCase, typeArgs, args, span) =>
      val types = typeArgs.map(actual)
      val data = Type.Data(dataCase.definition, types)
      val params = dataCase.definition.typeParams.zip(types).toMap
      withArguments(dataCase.parameters, args)(default(_, s"${keyOf(data)}.object.${dataCase.name}", params)) { values =>
        if data.definition.isTransparent then values.head
        else if data.definition.isClass then Core.Call(constructor(data), values ++ Option.when(stops.canStop(data.definition))(callPlace(span)))
        else if data.definition.isRecord then layouts.makeRecord(data, values, span)
        else Core.Make(layouts.layoutOf(data), dataCase.index, values)
      }

    case Expr.DefaultArgument(parameter, function, typeArgs) =>
      val types = typeArgs.map(actual)
      default(parameter, nameOf(function, types), function.typeParams.zip(types).toMap)
    case Expr.Default(field, dataCase, typeArgs) =>
      val data = Type.Data(dataCase.definition, typeArgs.map(actual))
      default(field, s"${keyOf(data)}.object.${dataCase.name}", dataCase.definition.typeParams.zip(data.args).toMap)

    case Expr.Copy(original, dataCase, args) =>
      once(expr(original)) { record =>
        withArguments(dataCase.parameters, args)(p => Core.Field(record, dataCase.index, dataCase.parameters.indexOf(p))) { values =>
          layouts.makeRecord(dataOf(original.tpe), values, Span(0, 0))
        }
      }

    case collecting.InRow(place, columns)                                                   => collecting.readColumns(columns, place)
    case Expr.WithRow(row, columns, index, body) =>
      val place = RowPlace(Core.Local(nameFor(columns)), Core.Local(nameFor(index)))
      val all = collecting.columnsFor(actual(row.tpe))
      names -= row
      if collecting.needsWhole(row, body) then Core.Let(nameFor(row), collecting.readColumns(all, place), expr(body))
      else
        collecting.rows(row) = (place, all)
        val result = expr(body)
        collecting.rows -= row
        result

    case Expr.Field(target, dataCase, _, _) if dataCase.definition.isTransparent => expr(target)
    case Expr.Field(target, dataCase, index, _) => at(expr(target))(Core.Field(_, dataCase.index, index))
    case Expr.ReadObject(target, field, tpe) =>
      val index = layouts.indexOf(dataOf(target.tpe).definition, field)
      at(expr(target))(layouts.readObject(_, field, index, tpe))
    case Expr.ChangeObject(target, field, value) =>
      val index = layouts.storedFields(dataOf(target.tpe).definition).indexOf(field)
      once(expr(target))(Core.Store(_, 0, index, layouts.stored(expr(value), field, value.tpe)))

    case lambda: Expr.Lambda => functionValues.makeLambda(lambda)
    case Expr.CallValue(Expr.Read(variable), args, _) if knownFunctions.contains(variable) =>
      val found = knownFunctions(variable)
      Core.Call(found.name, found.fields.map(field => Core.Local(field.name)) ++ args.map(expr))
    case Expr.CallValue(function, args, _) =>
      actual(function.tpe) match
        case tpe: Type.Function => Core.Call(functionValues.caller(tpe), expr(function) :: args.map(expr))
        case other              => throw IllegalArgumentException(s"$other is not a function")
    case Expr.AsGeneral(value, tpe) => functionValues.asGeneral(actual(value.tpe), actual(tpe), expr(value))

    case Expr.MakeArray(element, elements)          => arrays.makeArray(element, elements)
    case Expr.FillArray(element, size, index, value) => arrays.fillArray(element, size, index, value)
    case element: Expr.Element                      => arrays.readElement(element)
    case change: Expr.ChangeElement                 => arrays.changeElement(change)
    case Expr.Size(target)                          => at(expr(target))(Core.Length(_))
    case range: Expr.MakeRange                      => makeRange(range)
    case Expr.ForEach(variable, values, body, goesOn) => forEach(variable, values, body, goesOn)
    case collected: Expr.Collected                  => collecting.collect(collected)
    case Expr.Collect(result, value) => Core.Append(nameFor(result), expr(value))
    case Expr.FromArray(array, tpe)  => fromArray(array, actual(tpe))
    case builtin: Expr.Builtin       => this.builtin(builtin)
    case Expr.Native(_, _)           => throw IllegalArgumentException("a function in C has no body")
    case Expr.Format(pieces)         => printing.format(pieces)
    case Expr.Join(left, right)      => printing.join(expr(left), right)

    case negate @ Expr.Negate(operand) =>
      val value = expr(operand)
      // Subtracting from -0.0 instead of 0.0 gives the right sign for zero.
      actual(operand.tpe) match
        case Type.Float  => Core.Binary(BinaryOp.DecimalSub, Core.Float32Const(-0.0f), value)
        case Type.Double => Core.Binary(BinaryOp.DecimalSub, Core.Float64Const(-0.0), value)
        case tpe         => numbers.wholeArithmetic(ArithmeticOp.Subtract, tpe, whole(0, tpe), value, negate.span)

    case Expr.Not(operand) => not(expr(operand))

    case arithmetic @ Expr.Arithmetic(op, left, right) =>
      if op.isShift then Core.Binary(numbers.plainOp(op, left.tpe), expr(left), Core.Convert(expr(right), coreType(left.tpe)))
      else if actual(left.tpe).isWhole then numbers.wholeArithmetic(op, actual(left.tpe), expr(left), expr(right), arithmetic.span)
      else Core.Binary(numbers.decimalOp(op), expr(left), expr(right))

    case Expr.Compare(CompareOp.Equal, left, right)    => comparisons.equal(actual(left.tpe), expr(left), expr(right))
    case Expr.Compare(CompareOp.NotEqual, left, right) => not(comparisons.equal(actual(left.tpe), expr(left), expr(right)))
    case Expr.Compare(op, left, right) => comparisons.compare(op, actual(left.tpe), expr(left), expr(right))

    case Expr.Both(left, right)   => both(expr(left), expr(right))
    case Expr.Either(left, right) => Core.If(expr(left), Core.BoolConst(true), expr(right))
    case convert: Expr.Convert    => numbers.conversion(convert)

    case Expr.Block(statements, result) =>
      val again = repeats.repeatable(statements, result)
      repeats.repeated ++= again
      val parts = statements.filter { case Statement.Define(variable, _) => !again.contains(variable); case _ => true }.map(statement) // in the order of the source
      val made = parts.foldRight(debugging.placed(result, expr(result)))(_(_))
      repeats.repeated --= again.keys
      made

    // Only one of the branches is compiled.
    case Expr.If(Expr.Builtin(Operation.HasRank(tpe), _, _), thenBranch, elseBranch) =>
      expr(if comparisons.hasRank(actual(tpe)) then thenBranch else elseBranch)
    case Expr.If(Expr.Builtin(Operation.IsText(tpe), _, _), thenBranch, elseBranch) =>
      expr(if actual(tpe) == Type.String then thenBranch else elseBranch)
    case Expr.If(Expr.Builtin(Operation.IsPlain(tpe), _, _), thenBranch, elseBranch) =>
      expr(if arrays.holdsReferences(actual(tpe)) then elseBranch else thenBranch)
    case Expr.If(Expr.Builtin(Operation.IsDecimal(tpe), _, _), thenBranch, elseBranch) =>
      expr(if actual(tpe).isDecimal then thenBranch else elseBranch)
    case Expr.If(Expr.Builtin(Operation.IsFloat(tpe), _, _), thenBranch, elseBranch) =>
      expr(if actual(tpe) == Type.Float then thenBranch else elseBranch)
    case Expr.If(condition, thenBranch, elseBranch) => Core.If(debugging.placed(condition, expr(condition)), debugging.placed(thenBranch, expr(thenBranch)), debugging.placed(elseBranch, expr(elseBranch)))
    case pass: Expr.PassUp                          => passUp(pass)
    case Expr.Match(value, cases)                   => once(expr(value))(patterns.matching(_, cases))
    case Expr.While(condition, body)                => loop(debugging.placed(condition, expr(condition)), expr(body))
    case Expr.Print(pieces, endsLine)               => printing.print(pieces, endsLine)
    case Expr.Invalid                               => throw IllegalArgumentException("a program with errors can't be lowered")

  /** A call that evaluates its receiver first. */
  private[lower] def directCall(call: Expr.Call): Core =
    val Expr.Call(function, typeArgs, receiver, _, isExact) = call
    val types = typeArgs.map(actual)
    val name = nameOf(function, types)
    val params = function.typeParams.zip(types).toMap
    // In a function with type parameters, the type is only known here.
    if !isInLibrary then
      for (param, tpe) <- params; needed <- param.requirement; problem <- JsonCode.message(needed.definition, tpe) do throw Mistake(SourceError(problem, call.span))
    val isolation = function.owner.filter(_ => function.isLibrary).flatMap { owner =>
      if Known.MakeFuture.is(function) then Some(Isolation.InFuture)
      else if Known.StartTask.is(function) then Some(Isolation.InTask)
      else if Known.inParallel(function).isDefined then Some(Isolation.InParallel)
      else if !isInLibrary && KnownType.Server.is(owner) then Some(Isolation.InRoute)
      else if !isInLibrary && KnownType.Listener.is(owner) then Some(Isolation.InServe)
      else if !isInLibrary && KnownType.Stream.is(owner) then Option.when(!Known.StreamForeach.is(function) && !Known.StreamFold.is(function))(Isolation.InStream)
      else if Known.MakeShared.is(function) then Some(Isolation.ForShared)
      else Option.when(Known.UseShared.is(function))(Isolation.InUse)
    }
    if Known.MakeChannel.is(function) then sent += (("Channel", types.head, call.span))
    if !isInLibrary && Known.Send.is(function) then sent += (("Topic", types.head, call.span))
    if isolation.contains(Isolation.InStream) && Known.handing.exists(_.is(function)) then
      for tpe <- types do sent += ((s"Stream with '${function.name}'", tpe, call.span))
    // In a lambda, the checks see where a function value comes from.
    def isUnnamed(value: Expr) = !value.isInstanceOf[Expr.Read]
    // For the work of a server, only if that doesn't evaluate anything again for each request.
    val isAgain = isolation.exists(kind => kind == Isolation.InServe || kind == Isolation.InRoute) && call.args.lastOption.exists(arg => isUnnamed(arg.value))
    val args = if !isAgain && isolation.exists(kind => !Set(Isolation.InFuture, Isolation.InTask, Isolation.ForShared)(kind)) then call.args.map(arg => arg.copy(value = functionValues.asLambda(arg.value))) else call.args
    // Behind a trait, the function to call only shows while the program runs.
    val isChosen = !isExact && !function.isPrivate && function.owner.exists(_.isTrait) && types.headOption.exists {
      case data: Type.Data => data.definition.isTrait
      case _               => false
    }
    val known = if function.isLibrary && !isChosen then args.flatMap(arg => functionValues.knownFunction(arg.value).map(arg.parameter -> _)) else Nil
    val others = args.filter(arg => !known.exists(_._1.eq(arg.parameter)))
    for kind <- isolation; (_, work) <- known do
      isolated += Isolated(kind, work, Option.when(Set(Isolation.InFuture, Isolation.InTask, Isolation.InUse)(kind))(types.last), call.span)
    // Each result has only one owner, so it can be changeable. But the elements are used by several threads.
    if isolation.contains(Isolation.InParallel) then spread += actual(receiver.get.tpe) -> call.span
    // The data of a `Shared` can refer to what its functions use from outside, so other threads can reach it.
    val shares = if isolation.exists(kind => kind == Isolation.ForShared || kind == Isolation.InUse) then known.flatMap((_, work) => work.fields.map(field => Core.Share(Core.Local(field.name)))) else Nil
    def complete(self: List[Core]): Core =
      withArguments(function.parameters.filter(p => !known.exists(_._1.eq(p))), others)(default(_, name, params)) { values =>
        val made = callFunction(function, types, self ++ values, known.map((parameter, found) => function.parameters.indexOf(parameter) -> found).toMap, isExact, call.span)
        shares.foldRight(made)(Core.Then(_, _))
      }
    receiver match
      case None                       => complete(Nil)
      case Some(self) if args.isEmpty => complete(List(expr(self)))
      case Some(self)                 => once(expr(self))(value => complete(List(value)))

  private def passUp(pass: Expr.PassUp): Core =
    once(expr(pass.value)) { value =>
      val hasValue = Core.Binary(BinaryOp.Equal, Core.CaseOf(value), Core.Int32Const(pass.dataCase.index))
      val other = pass.error match
        case None => expr(pass.other)
        case Some(error) =>
          names -= error
          bind(error, Core.Field(value, 1 - pass.dataCase.index, 0), expr(pass.other))
      Core.If(hasValue, Core.Field(value, pass.dataCase.index, 0), Core.Return(other, coreType(pass.tpe)))
    }

  /** Returns a function that puts the statement in front of the rest of its block. */
  private def statement(statement: Statement): Core => Core = statement match
    case Statement.Define(variable, collecting.InRow(place, columns: Columns.Several)) if !variable.mutable =>
      // Another name for a row, or for a record in it. `needsWhole` has found that only its fields are used.
      collecting.rows(variable) = (place, columns)
      identity
    // A debugger shows each name, and where its value comes from.
    case Statement.Define(variable, value) if notes.isDefined && !isInLibrary =>
      names -= variable
      val initial = debugging.placed(value, expr(value))
      bindLast(variable, initial, _)
    case Statement.Define(variable, value) =>
      expr(value) match
        // Another name for something that has one. Counting a second reference would be useless.
        case Core.Local(name) if !variable.mutable && !mutableNames(name) =>
          names(variable) = name
          identity
        case initial =>
          // In another copy of a generic function, it can have had the name of something else.
          names -= variable
          bind(variable, initial, _)
    case Statement.Run(value) =>
      val first = debugging.placed(value, expr(value))
      Core.Then(first, _)
    case Statement.TakeApart(pattern, value) =>
      val whole = expr(value)
      rest => once(whole)(patterns.binding(pattern, _, rest))

  private[lower] def bind(variable: Variable, value: Core, rest: Core): Core =
    val (before, last) = split(value)
    before(bindLast(variable, last, rest))

  private def bindLast(variable: Variable, value: Core, rest: Core): Core =
    if variable.mutable then Core.LetMutable(nameFor(variable), value, rest) else Core.Let(nameFor(variable), value, rest)

  private[lower] def nameTemporary(): String =
    temporaries += 1
    s".$temporaries" // can't clash with a name in jez

  private[lower] def dataOf(tpe: Type): Type.Data = actual(tpe) match
    case data: Type.Data => data
    case other           => throw IllegalArgumentException(s"$other is not data")

  private[lower] def both(left: Core, right: Core): Core = (left, right) match
    case (Core.BoolConst(true), other) => other
    case (other, Core.BoolConst(true)) => other
    case _                             => Core.If(left, right, Core.BoolConst(false))

  private[lower] def not(value: Core): Core = Core.If(value, Core.BoolConst(false), Core.BoolConst(true))

  private[lower] def whole(value: Long, tpe: Type): Core =
    tpe.known match
      case Type.Int                 => Core.Int32Const(value.toInt)
      case small if small.onlyStores => Core.Convert(Core.Int32Const(value.toInt), coreType(small))
      case _                        => Core.IntConst(value)

  /** Evaluates `value` once and gives `body` a way to read it several times. */
  private[lower] def once(value: Core)(body: Core => Core): Core =
    val (before, last) = split(value)
    if isFixed(last) then before(body(last))
    else
      val name = nameTemporary()
      before(Core.Let(name, last, body(Core.Local(name))))

  /** Splits a value into what is evaluated before it, such as the check of an
    * index, and the value itself. `jez.core.Counting` can only see that it needs
    * no reference of its own to an element if the name is given to that directly.
    */
  private[lower] def split(value: Core): (Core => Core, Core) = value match
    case Core.Then(first, second) =>
      val (before, last) = split(second)
      (rest => Core.Then(first, before(rest)), last)
    // Only the names made here are never used twice.
    case Core.Let(name, inner, body) if name.startsWith(".") =>
      val (before, last) = split(body)
      (rest => Core.Let(name, inner, before(rest)), last)
    case _ => (identity, value)

  /** Lets `body` read a part of `value`, which can change while it has a name. */
  private[lower] def at(value: Core)(body: Core => Core): Core = value match
    case place: (Core.Local | Core.Global | Core.Field | Core.TextConst) => body(place)
    case _ =>
      val (before, last) = split(value)
      last match
        case place: (Core.Local | Core.Global | Core.Field | Core.TextConst) => before(body(place))
        case _                                                               => once(value)(body)

  /** Whether the value is a constant, or a part of something that has a name and can't change. */
  private def isFixed(value: Core): Boolean = value match
    case Core.Int32Const(_) | Core.IntConst(_) | Core.TextConst(_) | Core.Global(_, _) => true
    case Core.Local(name)       => !mutableNames(name)
    case Core.Field(place, _, _) => isFixed(place)
    case _                      => false

  /** Evaluates the arguments in the order in which they are written, then what `otherwise` gives for the rest. */
  private[lower] def withArguments(params: List[Parameter], args: List[Argument])(otherwise: Parameter => Core)(
      build: List[Core] => Core
  ): Core =
    def evaluate(rest: List[Argument], values: Map[Parameter, Core]): Core = rest match
      case Argument(parameter, value) :: more => once(expr(value))(read => evaluate(more, values.updated(parameter, read)))
      case Nil                                => build(params.map(p => values.getOrElse(p, otherwise(p))))
    if args.map(_.parameter) == params then build(args.map(arg => expr(arg.value))) else evaluate(args, Map.empty)

  // Loops

  private def rangeParts(range: Expr.MakeRange)(use: RangeParts => Core): Core =
    val tpe = range.start.tpe.known
    val (zero, one) = (whole(0, tpe), whole(1, tpe))
    once(expr(range.start)) { start =>
      once(expr(range.end)) { end =>
        once(range.step.fold(one)(expr)) { step =>
          val goesUp = compareWhole(BinaryOp.SignedGreater, step, zero)
          def choose(up: Core, down: Core): Core = goesUp match
            case Core.BoolConst(isUp) => if isUp then up else down
            case test                 => Core.If(test, up, down)
          val isFilled =
            if range.includesEnd then
              choose(Core.Binary(BinaryOp.SignedLessOrEqual, start, end), Core.Binary(BinaryOp.SignedGreaterOrEqual, start, end))
            else choose(Core.Binary(BinaryOp.SignedLess, start, end), Core.Binary(BinaryOp.SignedGreater, start, end))
          // If the range isn't empty, there is a number before the end, so this can't get too big.
          val last =
            if range.includesEnd then end
            else choose(Core.Binary(BinaryOp.WrappingSub, end, one), Core.Binary(BinaryOp.WrappingAdd, end, one))
          val complete = once(last)(last => use(RangeParts(start, last, step, isFilled, tpe)))
          step match
            case Core.Int32Const(value) if value != 0 => complete
            case Core.IntConst(value) if value != 0   => complete
            case _ => numbers.stopIf(Core.Binary(BinaryOp.Equal, step, zero), "the step of a range can't be 0", range.span)(complete)
        }
      }
    }

  /** Compares two whole numbers, right away if both are constants. */
  private[lower] def compareWhole(op: BinaryOp, left: Core, right: Core): Core = (op, left, right) match
    case (BinaryOp.SignedGreater, Core.Int32Const(a), Core.Int32Const(b)) => Core.BoolConst(a > b)
    case (BinaryOp.SignedGreater, Core.IntConst(a), Core.IntConst(b))     => Core.BoolConst(a > b)
    case _                                                                => Core.Binary(op, left, right)

  private def makeRange(range: Expr.MakeRange): Core =
    val layout = layouts.layoutOf(dataOf(Type.range))
    rangeParts(range) { parts =>
      val none = Core.Make(layout, 0, List(1, 0, 1).map(Core.Int32Const(_)))
      Core.If(parts.isFilled, Core.Make(layout, 0, List(parts.start, parts.last, parts.step)), none)
    }

  private def forEach(variable: Variable, values: Expr, body: Expr, goesOn: Option[Expr]): Core =
    going(goesOn.map(expr)) { and =>
      names -= variable
      // Two ways through a chain have the same body, so that nested loops don't take twice as long to compile.
      lazy val inside = expr(body)
      def passing(value: Core): Core = Core.Let(nameFor(variable), value, inside)
      values match
        case call: Expr.Call if !call.isExact && chains.stepsOf(call).isDefined =>
          chains.started(call)((chain, start, steps) => chains.forEachOf(chain, start, steps, passing, and))
        case Expr.Read(chains.ChainOf(chain)) => chains.overChain(chain, passing, and)
        // The most common loop gets the simplest form.
        case Expr.MakeRange(start, end, false, None) =>
          val tpe = start.tpe.known
          val name = nameTemporary()
          val current = Core.Local(name)
          once(expr(start)) { start =>
            once(expr(end)) { end =>
              val next = Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, current, whole(1, tpe)))
              Core.LetMutable(name, start, loop(and(Core.Binary(BinaryOp.SignedLess, current, end)), Core.Then(passing(current), next)))
            }
          }
        case range: Expr.MakeRange => rangeParts(range)(chains.overRange(_, passing, and))
        case _                     => overElements(actual(values.tpe), expr(values), passing, and)
    }

  /** Gives `body` a way to add the condition of a loop in the library to another one. */
  private def going(condition: Option[Core])(body: (Core => Core) => Core): Core =
    body(test => condition.fold(test)(both(test, _)))

  private[lower] def overElements(tpe: Type, values: Core, body: Core => Core, and: Core => Core): Core =
    /** Goes through elements whose number can change. */
    def upTo(size: Core)(body: Core => Core): Core =
      val name = nameTemporary()
      val position = Core.Local(name)
      val next = Core.Assign(name, Core.Binary(BinaryOp.WrappingAdd, position, Core.Int32Const(1)))
      Core.LetMutable(name, Core.Int32Const(0), loop(and(Core.Binary(BinaryOp.SignedLess, position, size)), Core.Then(once(position)(body), next)))
    /** Reads the array in a field of an object. */
    def inField(place: Core, index: Int)(use: Core => Core): Core = at(Core.Load(place, 0, index))(use)
    def reading(place: Core, field: Int, index: Core): Core = inField(place, field)(Core.Element(_, index)())

    tpe match
      case Type.String | Type.Data(DataType.Text, _) => once(values)(chains.overText(_, body, and))
      case Type.Data(definition @ (DataType.Range | DataType.LongRange), _) =>
        val number = if definition eq DataType.Range then Type.Int else Type.Long
        once(values) { range =>
          val List(start, last, step) = List.tabulate(3)(Core.Field(range, 0, _))
          val goesUp = Core.Binary(BinaryOp.SignedGreater, step, whole(0, number))
          val isFilled = Core.If(goesUp, Core.Binary(BinaryOp.SignedLessOrEqual, start, last), Core.Binary(BinaryOp.SignedGreaterOrEqual, start, last))
          chains.overRange(RangeParts(start, last, step, isFilled, number), body, and)
        }
      case Type.Data(definition @ (DataType.Array | DataType.Vector | DataType.Items), _) =>
        once(values)(array => once(Core.Length(array))(size => upTo(size)(index => body(Core.Element(array, index)(definition eq DataType.Vector)))))
      case Type.Data(DataType.MtVector, _) =>
        once(values)(vector => upTo(inField(vector, 0)(Core.Length(_)))(index => body(reading(vector, 0, index))))
      // The table of these two never changes, so its arrays only have to be read once.
      case Type.Data(DataType.Set, _) =>
        once(values)(table => once(Core.Load(table, 0, 1))(keys => once(Core.Length(keys))(size => upTo(size)(index => body(Core.Element(keys, index)(true))))))
      case Type.Data(DataType.Map, args) =>
        val pair = layouts.layoutOf(Type.tuple(args))
        once(values) { table =>
          once(Core.Load(table, 0, 1)) { keys =>
            once(Core.Load(table, 0, 2)) { all =>
              once(Core.Length(keys)) { size =>
                upTo(size)(index => once(Core.Element(keys, index)(true))(key => once(Core.Element(all, index)(true))(value => body(Core.Make(pair, 0, List(key, value))))))
              }
            }
          }
        }
      case Type.Data(DataType.MtSet, _) =>
        once(values)(table => upTo(inField(table, 1)(Core.Length(_)))(index => body(reading(table, 1, index))))
      case Type.Data(DataType.MtMap, args) =>
        val pair = layouts.layoutOf(Type.tuple(args))
        once(values) { table =>
          upTo(inField(table, 1)(Core.Length(_))) { index =>
            once(reading(table, 1, index))(key => once(reading(table, 2, index))(value => body(Core.Make(pair, 0, List(key, value)))))
          }
        }
      case Type.Data(DataType.List, _) =>
        val name = nameTemporary()
        val rest = Core.Local(name)
        val isCons = Core.Binary(BinaryOp.Equal, Core.CaseOf(rest), Core.Int32Const(0))
        once(values) { list =>
          Core.LetMutable(name, list, loop(and(isCons), Core.Then(body(Core.Field(rest, 0, 0)), Core.Assign(name, Core.Field(rest, 0, 1)))))
        }
      case Type.Data(DataType.Option, _) =>
        // Nothing holds on to a value while the loop waits for the next one.
        val name = nameTemporary()
        val current = Core.Local(name)
        val none = Core.Make(layouts.layoutOf(dataOf(tpe)), 1, Nil)
        val isSome = Core.Binary(BinaryOp.Equal, Core.CaseOf(current), Core.Int32Const(0))
        val value = nameTemporary()
        val round = Core.Let(value, Core.Field(current, 0, 0), Core.Then(Core.Assign(name, none), body(Core.Local(value))))
        // Taking another value can change something, such as a channel, so the condition of the loop comes first.
        Core.LetMutable(name, none, loop(both(and(Core.BoolConst(true)), Core.Then(Core.Assign(name, values), isSome)), round))
      case Type.Data(DataType.MtList, args) =>
        val name = nameTemporary()
        val next = Core.Local(name)
        val isNode = Core.Binary(BinaryOp.Equal, Core.CaseOf(next), Core.Int32Const(0))
        once(values) { list =>
          val round = once(Core.Field(next, 0, 0))(node => Core.Then(body(Core.Load(node, 0, 0)), Core.Assign(name, Core.Load(node, 0, 1))))
          Core.LetMutable(name, Core.Load(list, 0, 0), loop(and(isNode), round))
        }
      case Type.Data(DataType.Lazy, args) =>
        val current = nameTemporary()
        val none = Core.Make(layouts.layoutOf(Type.option(args.head).asInstanceOf[Type.Data]), 1, Nil)
        once(callLibrary(Known.Started, args, values)) { next =>
          val found = Core.Then(Core.Assign(current, callLibrary(Known.NextOf, args, next)), Core.Binary(BinaryOp.Equal, Core.CaseOf(Core.Local(current)), Core.Int32Const(0)))
          val value = nameTemporary()
          val round = Core.Let(value, Core.Field(Core.Local(current), 0, 0), Core.Then(Core.Assign(current, none), body(Core.Local(value))))
          // The steps must not run for another element if the loop has all that it needs.
          Core.LetMutable(current, none, loop(both(and(Core.BoolConst(true)), found), round))
        }
      case data @ Type.Data(definition, _) if definition.isCollection =>
        // The loop holds the array, so the collection can change meanwhile.
        once(callMethod(data, Known.ToArray, values))(array => once(Core.Length(array))(size => upTo(size)(index => body(Core.Element(array, index)()))))
      case other => throw IllegalArgumentException(s"$other has no elements")

  // What the library is made of

  private[lower] def isArray(tpe: Type): Boolean = actual(tpe) match
    case Type.Data(DataType.Array | DataType.Vector | DataType.Items, _) => true
    case _                                                               => false

  /** Makes a collection from an array that nothing else uses. */
  private[lower] def fromArray(array: Expr, tpe: Type): Core = tpe match
    case Type.String => callLibrary(Known.TextOf, Nil, expr(array))
    case Type.Data(DataType.List, args) =>
      array match
        case Expr.MakeArray(_, elements) =>
          val layout = layouts.layoutOf(dataOf(tpe))
          def evaluate(rest: List[Expr], values: List[Core]): Core = rest match
            case value :: others => once(expr(value))(read => evaluate(others, read :: values))
            case Nil             => values.foldLeft(Core.Make(layout, 1, Nil))((list, value) => Core.Make(layout, 0, List(value, list)))
          evaluate(elements, Nil)
        case _ => callLibrary(Known.ListOf, args, expr(array))
    case Type.Data(DataType.MtVector, _) => Core.Call(constructor(dataOf(tpe)), List(expr(array)))
    case Type.Data(DataType.MtList, args) => callLibrary(Known.MtListOf, args, expr(array))
    case Type.Data(DataType.Dataset, args) => callLibrary(Known.DatasetOf, args, expr(array))
    case Type.Data(DataType.Map, args)    => callLibrary(Known.MapOf, args, expr(array))
    case Type.Data(DataType.MtMap, args)  => callLibrary(Known.MtMapOf, args, expr(array))
    case Type.Data(DataType.Set, args)    => callLibrary(Known.SetOf, args, expr(array))
    case Type.Data(DataType.MtSet, args)  => callLibrary(Known.MtSetOf, args, expr(array))
    case Type.Data(DataType.Lazy, args)      => callLibrary(Known.LazyOf, args, expr(array))
    case Type.Data(DataType.SortedMap, args) => callLibrary(Known.SortedMapOf, args, expr(array))
    case Type.Data(DataType.SortedSet, args) => callLibrary(Known.SortedSetOf, args, expr(array))
    case _                                => expr(array) // an array, or a vector, which is stored as one

  private def builtin(builtin: Expr.Builtin): Core =
    def arg(index: Int): Expr = builtin.args(index)
    def onElement(use: (Core, Core) => Core): Core =
      val index = expr(arg(1))
      if arrays.changesNothing(index) then at(expr(arg(0)))(use(_, index)) else once(expr(arg(0)))(use(_, index))
    def changing(use: (Core, Core, Core) => Core): Core =
      once(expr(arg(0)))(array => once(expr(arg(1)))(index => once(expr(arg(2)))(use(array, index, _))))
    builtin.operation match
      case Operation.Get    => onElement(Core.Element(_, _)())
      case Operation.Take   => onElement(Core.Take(_, _))
      case Operation.Set    => changing(Core.SetElement(_, _, _))
      case Operation.Put    => changing(Core.Put(_, _, _))
      case Operation.Vacate => onElement(Core.Vacate(_, _))
      case Operation.Resize => onElement(Core.Resize(_, _))
      case Operation.Room =>
        val core.Type.Array(element) = coreType(builtin.tpe): @unchecked
        once(expr(arg(0)))(size => Core.NewArray(element, size, isFull = false))
      case Operation.Push =>
        val Expr.ReadObject(target, field, _) = arg(0): @unchecked
        val index = layouts.storedFields(dataOf(target.tpe).definition).indexOf(field)
        once(expr(target))(place => Core.AppendTo(place, 0, index, expr(arg(1))))
      case Operation.IsOnly =>
        expr(arg(0)) match
          case place: (Core.Local | Core.Field) => Core.IsOnly(place)
          case value =>
            // No longer than necessary, because the name could count as another reference.
            val name = s"only${nameTemporary()}"
            Core.Let(name, value, Core.IsOnly(Core.Local(name)))
      case Operation.Share => at(expr(arg(0)))(Core.Share(_))
      case Operation.Less => once(expr(arg(0)))(left => once(expr(arg(1)))(right => comparisons.isBefore(actual(arg(0).tpe), left, right)))
      case Operation.IsSafe =>
        val work = functionValues.knownFunction(arg(0)).getOrElse(functionValues.functionOf(functionValues.asLambda(arg(0)).asInstanceOf[Expr.Lambda]))
        isolations.later(_.isSafe(work))
      case Operation.CanShare(tpe) =>
        // What windows know about the rows is in arrays, one for each of them.
        val parts = actual(tpe) match
          case Type.Data(definition, List(found)) if KnownType.Windows.is(definition) =>
            (found match
              case Type.Data(all, args) if all.isTuple => args
              case one                                 => List(one)
            ).flatMap(isolations.elementTypes)
          case other => List(other)
        isolations.later(answers => parts.forall(answers.canShare))
      case Operation.SameValue => comparisons.sameValue(actual(arg(0).tpe), expr(arg(0)), expr(arg(1)))
      case Operation.Hash => comparisons.hash(actual(arg(0).tpe), expr(arg(0)))
      case Operation.LongHash => comparisons.longHash(actual(arg(0).tpe), expr(arg(0)))
      case Operation.HasRank(tpe) => Core.BoolConst(comparisons.hasRank(actual(tpe)))
      case Operation.UnitName(tpe) =>
        actual(tpe) match
          case Type.Measured(jez.syntax.Units.nothing, _) => Core.TextConst("")
          case Type.Measured(powers, _)                   => Core.TextConst(jez.syntax.Units.show(powers))
          case _                                          => Core.TextConst("")
      case Operation.IsText(tpe) => Core.BoolConst(actual(tpe) == Type.String)
      case Operation.AsText      => expr(arg(0))
      // The order of a sum can also matter for a `Decimal`, if it has too many digits.
      case Operation.IsPlain(tpe)   => Core.BoolConst(!arrays.holdsReferences(actual(tpe)))
      case Operation.IsDecimal(tpe) => Core.BoolConst(actual(tpe).isDecimal || actual(tpe).isExact)
      case Operation.IsFloat(tpe)   => Core.BoolConst(actual(tpe) == Type.Float)
      case Operation.Wraps          => Core.BoolConst(mode == BuildMode.Release)
      case Operation.TooBig(tpe) =>
        if mode == BuildMode.Release then Core.UnitConst
        else Core.Call(Runtime.stop, List(Core.Local(placeParam), Core.TextConst(numbers.tooBig(actual(tpe)))))
      case Operation.Rank         => comparisons.rank(actual(arg(0).tpe), expr(arg(0)))
      case Operation.WrappingAdd => Core.Binary(if actual(builtin.tpe).isWhole then BinaryOp.WrappingAdd else BinaryOp.DecimalAdd, expr(arg(0)), expr(arg(1)))
      case Operation.Add =>
        actual(builtin.tpe) match
          case tpe @ Quantities.Of(_, number) =>
            def inside(value: Core) = Core.Field(value, 0, 0)
            once(expr(arg(0)))(left => once(expr(arg(1)))(right => Core.Make(layouts.layoutOf(dataOf(tpe)), 0, List(numbers.adding(number, inside(left), inside(right))))))
          case tpe => numbers.adding(tpe, expr(arg(0)), expr(arg(1)))
      case Operation.Zero =>
        actual(builtin.tpe) match
          case tpe @ Quantities.Of(_, number) => Core.Make(layouts.layoutOf(dataOf(tpe)), 0, List(numbers.zero(number)))
          case tpe                            => numbers.zero(tpe)
      case Operation.Stop   => Core.Call(Runtime.stop, List(Core.Local(placeParam), expr(arg(0))))
      case Operation.StopAt => Core.Call(Runtime.stopAtIndex, List(Core.Local(placeParam), expr(arg(0)), expr(arg(1))))
      case Operation.Fail =>
        val tpe = actual(builtin.tpe)
        // This is never reached. The call gives the result a type.
        val name = s"no ${keyOf(tpe)}"
        requestOnce(name)(core.Function(name, Nil, coreType(tpe), Core.Then(Core.Stop("this can't be reached"), Core.Call(name, Nil))))
        Core.Then(Core.Call(Runtime.stop, List(Core.Local(placeParam), expr(arg(0)))), Core.Call(name, Nil))
      case Operation.ToChar => expr(arg(0))
      case Operation.SqlFields(tpe)   => expr(sql.fields(actual(tpe)))
      case Operation.ReadRow(tpe)     => expr(sql.read(actual(tpe), arg(0)))
      case Operation.SqlTable(tpe)    => expr(sql.table(actual(tpe)))
      case Operation.SqlValues(tpe)   => expr(sql.values(actual(tpe), arg(0)))
      case Operation.WriteRow(tpe)    => expr(sql.write(actual(tpe), arg(0)))
      case Operation.SqlValue(tpe)    => expr(sql.value(actual(tpe), arg(0)))
      case Operation.WriteJson(tpe)   => expr(json.write(actual(tpe), arg(0), arg(1)))
      case Operation.ReadJson(tpe)    => expr(json.read(actual(tpe), arg(0)))
      case Operation.CheckJson(tpe)   => expr(json.check(actual(tpe), arg(0), arg(1)))
      case Operation.ReadJsonKey(tpe) => expr(json.readKey(actual(tpe), arg(0)))
      case Operation.MakeJson(tpe)    => expr(json.make(actual(tpe), arg(0)))
      case Operation.AddRoutes(tpe) =>
        Routes.adding(dataOf(tpe), arg(0), arg(1), arg(2)).fold(error => throw Mistake(error), expr)
      case Operation.TakeJson(tpe)    => expr(json.take(actual(tpe), arg(0)))
      case Operation.AbsentJson(tpe)  => expr(json.absent(actual(tpe)))
      case Operation.SchemaPart(tpe)  => expr(Expr.Text(components.part(actual(tpe))))
      case Operation.ShapeJson(tpe)   => expr(Expr.Text(TypeShapes.of(actual(tpe))))
      case Operation.SchemaJson(tpe)  => expr(Expr.Text(JsonSchemas.of(actual(tpe))))
      case Operation.SchemaAvro(tpe, columns) => expr(Expr.Text(AvroSchemas.of(actual(tpe), columns.map((name, tpe) => name -> actual(tpe)))))
      case Operation.Matches =>
        once(expr(arg(0)))(array => once(expr(arg(1)))(index => once(expr(arg(2)))(Core.MatchingBytes(array, index, _))))
      case Operation.FirstMatch => Core.FirstMatch(expr(arg(0)))
      case Operation.Zeros => Core.TrailingZeros(expr(arg(0)))
      case Operation.MakeColumns =>
        val found = collecting.columnTypes(collecting.columnsFor(dataOf(builtin.tpe).args.head)).map(tpe => coreType(tpe))
        once(expr(arg(0)))(size => Core.Make(layouts.layoutOf(dataOf(builtin.tpe)), 0, found.map(Core.NewArray(_, size, isFull = false))))
      case Operation.Row =>
        onElement((columns, index) => once(index)(index => collecting.readColumns(collecting.columnsFor(dataOf(arg(0).tpe).args.head), RowPlace(columns, index))))
      case Operation.PutRow =>
        changing { (columns, index, row) =>
          def put(part: Columns, value: Core): List[Core] = part match
            case Columns.One(column, _)      => List(Core.Put(Core.Field(columns, 0, column), index, value))
            case Columns.Several(_, parts) => parts.zipWithIndex.flatMap((part, field) => put(part, Core.Field(value, 0, field)))
          comparisons.inOrder(put(collecting.columnsFor(dataOf(arg(0).tpe).args.head), row))
        }
      case Operation.ResizeColumns =>
        val count = collecting.columnTypes(collecting.columnsFor(dataOf(arg(0).tpe).args.head)).length
        onElement((columns, size) => once(size)(size => comparisons.inOrder(List.tabulate(count)(i => Core.Resize(Core.Field(columns, 0, i), size)))))
      case Operation.CopyTexts =>
        val types = collecting.columnTypes(collecting.columnsFor(dataOf(arg(0).tpe).args.head))
        if !types.exists(actual(_) == Type.String) then expr(arg(0))
        else
          onElement { (columns, size) =>
            once(size) { size =>
              Core.Make(layouts.layoutOf(dataOf(builtin.tpe)), 0, types.zipWithIndex.map { (tpe, column) =>
                val from = Core.Field(columns, 0, column)
                if actual(tpe) != Type.String then from
                else
                  once(Core.NewArray(core.Type.Text, size, isFull = false)) { array =>
                    val copy = arrays.counting(size)(i => Core.Put(array, i, once(Core.Element(from, i)())(text => Core.Call(Runtime.copy, List(text)))))
                    Core.Then(copy, Core.Then(Core.Resize(array, size), array))
                  }
              })
            }
          }
      case Operation.SecondColumns =>
        val Columns.Several(_, parts) = collecting.columnsFor(dataOf(arg(0).tpe).args.head): @unchecked
        val before = collecting.columnTypes(parts.head).length
        val count = collecting.columnTypes(parts.last).length
        once(expr(arg(0)))(columns => Core.Make(layouts.layoutOf(dataOf(builtin.tpe)), 0, List.tabulate(count)(i => Core.Field(columns, 0, before + i))))
      case Operation.PairColumns =>
        def fill(rest: List[(Type, Core, Core)], size: Core, made: List[Core]): Core = rest match
          case Nil => Core.Make(layouts.layoutOf(dataOf(builtin.tpe)), 0, made.reverse)
          case (tpe, from, rows) :: others =>
            once(Core.NewArray(coreType(tpe), size, isFull = false)) { array =>
              val copy = arrays.counting(size)(i => Core.Put(array, i, Core.Element(from, Core.Element(rows, i)())()))
              Core.Then(copy, Core.Then(Core.Resize(array, size), fill(others, size, array :: made)))
            }
        def side(index: Int, from: Core, rows: Core) =
          collecting.columnTypes(collecting.columnsFor(dataOf(arg(index).tpe).args.head)).zipWithIndex.map((tpe, column) => (tpe, Core.Field(from, 0, column), rows))
        once(expr(arg(0))) { left =>
          once(expr(arg(1))) { leftRows =>
            once(expr(arg(2))) { right =>
              once(expr(arg(3)))(rightRows => once(Core.Length(leftRows))(fill(side(0, left, leftRows) ++ side(2, right, rightRows), _, Nil)))
            }
          }
        }
      case Operation.CopyRows | Operation.MoveRows =>
        val count = collecting.columnTypes(collecting.columnsFor(dataOf(arg(0).tpe).args.head)).length
        def all(args: List[Expr], values: List[Core]): Core = args match
          case first :: others => once(expr(first))(value => all(others, values :+ value))
          case Nil =>
            val (from, rows, List(start, size, to, target)) = values match
              case from :: rows :: rest if rest.length == 4 => (from, Some(rows), rest)
              case from :: rest                            => (from, None, rest)
              case Nil                                     => throw IllegalArgumentException("nothing to copy")
            def plus(left: Core, right: Core) = Core.Binary(BinaryOp.WrappingAdd, left, right)
            comparisons.inOrder(List.tabulate(count) { column =>
              arrays.counting(size) { i =>
                val row = rows.fold(plus(start, i))(Core.Element(_, plus(start, i))())
                val source = Core.Field(from, 0, column)
                Core.Put(Core.Field(to, 0, column), plus(target, i), if builtin.operation == Operation.MoveRows then Core.Take(source, row) else Core.Element(source, row)())
              }
            })
        all(builtin.args, Nil)

  // Classes

  /** The function that creates an object, or a record with values in its body. */
  private[lower] def constructor(data: Type.Data): String =
    requestOnce(s"${keyOf(data)} (new)") {
      val definition = data.definition
      val constructor = definition.constructor.get
      isInLibrary = definition.isLibrary
      typeParams = definition.typeParams.zip(data.args).toMap
      val params = definition.cases.head.parameters.map(_.variable)
      val before = constructor.before.map(statement)
      val values = layouts.storedFields(definition).map { field =>
        val variable = constructor.values(field)
        layouts.stored(expr(Expr.Read(variable)), field, variable.tpe)
      }
      val self = nameFor(constructor.self.get)
      val after = constructor.after.map(statement)
      val fields =
        if definition.isRecord then params.map(p => Core.Local(nameFor(p))) ++ values
        else if values.isEmpty then List(Core.UnitConst)
        else values
      val made = Core.Let(self, Core.Make(layouts.layoutOf(data), 0, fields), after.foldRight(Core.Local(self): Core)(_(_)))
      core.Function(
        s"${keyOf(data)} (new)",
        params.map(p => core.Param(nameFor(p), coreType(p.tpe))) ++ Option.when(stops.canStop(definition))(placeOfCall),
        coreType(data),
        before.foldRight(made: Core)(_(_))
      )
    }

  // Calls with values that are lowered already

  /** Calls a function. For a trait's method, this finds the one that the type of the receiver has. */
  private[lower] def callFunction(function: Signature, typeArgs: List[Type], args: List[Core]): Core =
    callFunction(function, typeArgs, args, Map.empty, isExact = false, Span(0, 0))

  /** `known` holds the functions for the parameters with these indexes, which `args` leaves out. */
  private[lower] def callFunction(
      function: Signature,
      typeArgs: List[Type],
      args: List[Core],
      known: Map[Int, KnownFunction],
      isExact: Boolean,
      span: Span
  ): Core =
    def direct(function: Signature, typeArgs: List[Type]): Core =
      val functions = known.map((index, found) => function.parameters(index).variable -> found)
      val name = request(function, typeArgs, functions)
      val ownCount = function.self.size
      // The values that a known function uses take the place of its parameter.
      val others = args.drop(ownCount).iterator
      val complete = args.take(ownCount) ++ function.parameters.indices.flatMap { index =>
        known.get(index).fold(List(others.next()))(_.fields.map(field => Core.Local(field.name)))
      }
      Core.Call(name, complete ++ outside(function).map(p => expr(Expr.Read(p))) ++ Option.when(stops.canStop(function))(callPlace(span)))
    function.place match
      case Place.Method(DataType.Ordered) if !typeArgs.head.isInstanceOf[Type.Data] =>
        once(args.head)(left => once(args.last)(comparisons.order(typeArgs.head, left, _)))
      case Place.Method(owner) if owner.isTrait && !function.isPrivate && !isExact =>
        val own = typeArgs.takeRight(function.ownTypeParams.length)
        def ofType =
          val (found, ofOwner) = Members.implementation(typeArgs.head, owner, function.name)
            .getOrElse(throw Unsupported(s"${typeArgs.head.show} has no '${function.name}' of ${owner.name}"))
          direct(found, ofOwner ++ own)
        /** The type can extend the trait with other arguments, as a `Source[Circle]` for a `Source[Shape]`. */
        def adapted(result: => Core): Core =
          val needed = typeArgs.slice(1, 1 + owner.typeParams.length)
          val found = Members.as(typeArgs.head, owner).fold(needed)(_.args)
          if needed == found then result
          else
            val inside = typeArgs.head :: found ++ own
            val (outer, inner) = (function.typeParams.zip(typeArgs).toMap, function.typeParams.zip(inside).toMap)
            val params = function.parameters.indices.filterNot(known.contains).map(function.parameters(_).variable.tpe)
            val inputs = params.zip(args.tail).map((tpe, arg) => functionValues.asGeneral(tpe.replace(outer), tpe.replace(inner), arg))
            functionValues.asGeneral(function.result.replace(inner), function.result.replace(outer), callFunction(function, inside, args.head :: inputs.toList, known, isExact, span))
        typeArgs.head match
         case receiver: Type.Data if receiver.definition.isTrait =>
          val name = s"${nameOf(function, typeArgs)} (any)"
          val passesPlace = stops.canStopBehind(function)
          requestOver(name) {
            isInLibrary = passesPlace // so that the calls below get the place that this function gets
            val types = function.typeParams.zip(typeArgs).toMap
            val self = Core.Local("self")
            val params = core.Param("self", coreType(receiver)) :: functionValues.numbered(function.parameters.map(_.variable.tpe.replace(types))) ++ Option.when(passesPlace)(placeOfCall)
            val inputs = functionValues.locals(params.slice(1, 1 + function.parameters.length))
            val choices = functionValues.behind(receiver).zipWithIndex.map((tpe, index) => callFunction(function, tpe :: typeArgs.tail, Core.Field(self, index, 0) :: inputs))
            core.Function(name, params, coreType(function.result.replace(types)), functionValues.choosing(self, choices, name, params))
          }
          Core.Call(name, args ++ Option.when(passesPlace)(callPlace(span)))
         // A field can't fill what only an extension of the program gives to a type of the library.
         case receiver: Type.Data if !receiver.definition.isLibrary || Members.ancestors(receiver).exists(_.definition eq owner) =>
          adapted(Members.fieldFor(receiver, function.name).fold(ofType)(field => at(args.head)(functionValues.readField(receiver, field, _))))
         case _ => adapted(ofType)
      case _ => direct(function, typeArgs)

  /** Calls a method of a collection that can't stop the program. */
  private[lower] def callMethod(data: Type.Data, known: Known, args: Core*): Core =
    val found = Members.method(data, known.name).get
    val ofOwner = if found.owner.definition.isTrait then data :: found.owner.args else found.owner.args
    Core.Call(request(found.signature, ofOwner), args.toList)

  private[lower] def perCase(data: Type.Data, place: Core)(body: DataCase => Core): Core =
    data.definition.cases.map(one => one -> body(one)).reduceRight { case ((one, result), (last, others)) =>
      val test = Core.Binary(BinaryOp.Equal, Core.CaseOf(place), Core.Int32Const(one.index))
      last -> Core.If(test, result, others)
    }._2

  // Messages

  private[lower] def message(what: String, span: Span): String =
    s"${if isInLibrary then Library.place(span) else sources.place(span)}: $what"

