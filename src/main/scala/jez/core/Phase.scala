package jez.core

/** What a part of the compiler reads or makes. */
enum Form:
  case Text, Syntax, Typed, Core, Llvm, Executable

/** All that happens between a source text and an executable, in this order. This is the only list of it: `Compiler`,
  * the playground and the measurements go through it, and so does what else looks at a program between two phases.
  *
  * `pass` is what `JEZ_WITHOUT` calls it. Programs have to do the same without it. All others always run, because the
  * next ones rely on them. After each phase that makes or changes `Core`, `Checker` has to find nothing.
  */
enum Phase(val from: Form, val to: Form, val pass: Option[Pass] = None):
  /** Finds the files of a program, and turns them into syntax trees. */
  case Loading extends Phase(Form.Text, Form.Syntax)

  /** Finds the types and most mistakes. */
  case Typing extends Phase(Form.Syntax, Form.Typed)

  /** Makes a copy of each generic function for its types, and one loop for the steps of a chain. Only this last part is the pass. */
  case Lowering extends Phase(Form.Typed, Form.Core, Some(Pass.Fusion))

  /** Looks for mistakes of the compiler itself. */
  case Checking extends Phase(Form.Core, Form.Core)
  case Inlining extends Phase(Form.Core, Form.Core, Some(Pass.Inlining))
  case Unpacking extends Phase(Form.Core, Form.Core, Some(Pass.Unpacking))
  case Views extends Phase(Form.Core, Form.Core, Some(Pass.Views))
  case Loops extends Phase(Form.Core, Form.Core, Some(Pass.Loops))

  /** Lets calls that wait end early when their work is cancelled. */
  case Cancelling extends Phase(Form.Core, Form.Core)

  /** Removes each `Return`. */
  case Exits extends Phase(Form.Core, Form.Core)

  /** Adds what counts references. From here on, the tree says who owns what. */
  case Counting extends Phase(Form.Core, Form.Core)

  /** Lets new data take the memory of old data. Only this one needs to know how large data is in memory. */
  case Reuse extends Phase(Form.Core, Form.Core, Some(Pass.Reuse))
  case Emitting extends Phase(Form.Core, Form.Llvm)

  /** All that `clang` does, which also compiles the parts in C. */
  case Linking extends Phase(Form.Llvm, Form.Executable)

/** Sees each phase while it runs, for example to measure its time or to keep its result. */
trait Watch:
  def around[A](phase: Phase)(work: => A): A

object Watch:
  val none: Watch = new Watch:
    def around[A](phase: Phase)(work: => A): A = work

/** One of the phases that change `Core`, and what has to hold after it. */
final case class Step(phase: Phase, change: Program => Program, check: Program => List[String] = Checker.check):
  def name: String = phase.toString

object Step:
  /** The number of bytes that a case of a layout takes on the heap, or nothing if it isn't there. */
  type Sizes = (String, Int) => Option[Int]

  /** The steps between `Lowering` and `Emitting`. Without `sizesOf`, there is no `Reuse`, because only machine code has sizes. */
  def all(without: Set[Pass] = Pass.leftOut, report: Option[Report] = None, sizesOf: Option[Program => Sizes] = None): List[Step] =
    val steps = List(
      Step(Phase.Inlining, Inlining.inline),
      Step(Phase.Unpacking, Unpacking.unpack),
      Step(Phase.Views, Views.insert),
      Step(Phase.Loops, Loops.simplify(_, report)),
      Step(Phase.Cancelling, Cancelling.insert),
      Step(Phase.Exits, Exits.remove, program => Checker.check(program) ++ Leftovers.returns(program)),
      Step(Phase.Counting, counted(_, report), program => Checker.check(program) ++ Leftovers.borrowed(program))
    ) ++ sizesOf.map(sizesOf => Step(Phase.Reuse, program => Reuse.insert(program, sizesOf(program)), Leftovers.rooms))
    steps.filterNot(_.phase.pass.exists(without))

  private def counted(program: Program, report: Option[Report]): Program =
    val result = Counting.insert(program)
    report.foreach(_.addCounting(result))
    result

  /** Does these steps one after the other. With `verifies`, it looks at the tree after each, and gives the first mistake of the compiler. */
  def run(program: Program, steps: List[Step], verifies: Boolean = false, watch: Watch = Watch.none): Either[String, Program] =
    steps.foldLeft[Either[String, Program]](Right(program)) { (before, step) =>
      before.flatMap { program =>
        val changed = watch.around(step.phase)(step.change(program))
        val problems = if verifies then step.check(changed) else Nil
        if problems.isEmpty then Right(changed) else Left(problems.map(problem => s"after ${step.name}: $problem").mkString("\n"))
      }
    }
