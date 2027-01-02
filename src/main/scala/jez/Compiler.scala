package jez

import java.nio.file.Path

import jez.core.{Cancelling, Checker, Counting, Exits, Inlining, Leftovers, Loops, Pass, Program, Report, Session, Unpacking, Views}
import jez.llvm.{Clang, Emitter, MathCode, Threads, UnicodeCode, ZoneCode}
import jez.lower.{BuildMode, Lowering}
import jez.syntax.SourceError
import jez.typed.{DatabaseQuery, Notes, Test, Typer}

/** The path from source text to a native executable. With `checkMemory`, the
  * program reports data that it didn't free when it ends. `options` are for clang.
  * With `verifies`, it also looks at the internal tree after each step.
  * `report` gets what it did to make the program faster. With `debugs`, a debugger knows the lines and the variables of the program.
  */
final class Compiler(
    clang: Clang = Clang(),
    checkMemory: Boolean = false,
    options: List[String] = Nil,
    threads: Threads = Threads.default,
    without: Set[Pass] = Pass.leftOut,
    verifies: Boolean = sys.env.contains("JEZ_VERIFY"),
    report: Option[Report] = None,
    debugs: Boolean = false
):
  // The steps that only make programs faster would leave a debugger with nothing to show.
  private val leftOut: Set[Pass] = if debugs then Pass.values.toSet else without


  /** Compiles a source file, and what it uses from `packages`. `file` is its name in messages, and `path` its package. Returns the errors as text if there are any. */
  def compile(file: String, source: String, mode: BuildMode, executable: Path, packages: Packages = Packages.none, path: List[String] = Nil): Either[String, Unit] =
    clang.prepare()
    lowered(file, source, mode, packages, path).flatMap(compile(_, executable, Nil, splits = mode == BuildMode.Development))

  /** Finds the errors of a program without making an executable. */
  def check(file: String, source: String, packages: Packages, path: List[String]): Either[String, Unit] =
    lowered(file, source, BuildMode.Development, packages, path).map(_ => ())

  /** Finds the errors in all files of these packages. That includes those which only show when the
    * functions become machine code, such as changeable data that two `Future`s share.
    */
  def checkFiles(packages: Packages, paths: List[List[String]]): Either[String, Unit] =
    val loaded = Loader.loadAll(packages, paths)
    loaded.files.flatMap(Typer.checkFiles(_)) match
      case Left(errors)   => Left(shown(errors, loaded))
      case Right(program) =>
        keepsPromises(program, loaded, Typer.checkFiles(_, _)).flatMap(_ => Lowering.lower(program, BuildMode.Development, loaded.sources, leftOut)).flatMap { lowered =>
          val problems = Checker.check(lowered)
          if problems.isEmpty then Right(()) else Left(problems.mkString("\n"))
        }

  /** Finds the queries for a database in these files. */
  def queriesIn(loaded: Loaded): Either[String, List[DatabaseQuery]] = loaded.files.flatMap(Typer.queriesIn).left.map(shown(_, loaded))

  /** Tells what the calls of `inject` in these files create. */
  def injectionsIn(loaded: Loaded): Either[String, List[String]] =
    loaded.files.flatMap(Typer.injectionsIn).left.map(shown(_, loaded))
      .map(_.map(one => (s"${loaded.sources.place(one.span)}: ${one.lines.head}" :: one.lines.tail).mkString("\n")))

  /** Makes an executable out of all tests in these files. With an index as its argument, it runs that one. */
  def compileTests(loaded: Loaded, executable: Path): Either[String, List[Test]] =
    val notes = Option.when(debugs)(Notes(locates = true))
    clang.prepare()
    for
      (program, tests) <- loaded.files.flatMap(Typer.checkTests(_, notes)).left.map(shown(_, loaded))
      _ <- keepsPromises(program, loaded, Typer.checkTests(_, _).map(_._1))
      lowered <- if tests.isEmpty then Right(None) else Lowering.lower(program, BuildMode.Development, loaded.sources, leftOut, notes = notes).map(Some(_))
      _ <- lowered.fold(Right(()))(compile(_, executable, if tests.exists(_.isSimulated) then List("-DJEZ_SIMULATES") else Nil, splits = true))
    yield tests

  /** Makes the program for an entry of `jez repl` and the ones before it. It gets the values with the names in `saved`
    * from the last program, all but the `code`, which it only has because other data came from there.
    */
  private[jez] def compileEntry(loaded: Loaded, program: jez.typed.Program, code: Set[String], saved: Set[String], executable: Path): Either[String, Program] =
    clang.prepare()
    for
      lowered <- Lowering.lower(program, BuildMode.Development, loaded.sources, leftOut, session = Some(Session(code)))
      known = lowered.session.map(_.copy(loaded = lowered.globals.filter(!_.isOwn).map(_.name).filter(name => saved(name) && !code(name)).toSet))
      result = lowered.copy(session = known)
      _ <- compile(result, executable, Nil, splits = true)
    yield result

  /** Finds what is wrong with an entry that only defines something. */
  private[jez] def checkEntry(loaded: Loaded, program: jez.typed.Program): Either[String, Unit] =
    Lowering.lower(program, BuildMode.Development, loaded.sources, leftOut).map(_ => ())

  private def shown(errors: List[SourceError], loaded: Loaded): String = errors.map(loaded.sources.render).mkString("\n\n")

  private def lowered(file: String, source: String, mode: BuildMode, packages: Packages, path: List[String]): Either[String, Program] =
    val loaded = Loader.load(file, source, packages, path)
    val notes = Option.when(debugs)(Notes(locates = true))
    loaded.files.flatMap(Typer.checkAll(_, notes)) match
      case Left(errors)   => Left(shown(errors, loaded))
      case Right(program) =>
        keepsPromises(program, loaded, Typer.checkAll(_, _)).flatMap(_ => Lowering.lower(program, mode, loaded.sources, leftOut, report, notes))

  /** Whether all functions with `@noAllocation` and the like do what they say. Only a program with one has to be checked a
    * second time, now with the places of its code, which would make the program itself slower.
    */
  private def keepsPromises(program: jez.typed.Program, loaded: Loaded, check: (List[jez.typed.ProgramFile], Option[Notes]) => Either[List[SourceError], jez.typed.Program]): Either[String, Unit] =
    if program.promising.isEmpty then Right(())
    else
      val notes = Notes(locates = true)
      loaded.files.flatMap(check(_, Some(notes))).left.map(shown(_, loaded)).flatMap(Lowering.brokenPromises(_, loaded.sources, notes))

  /** Compiles the internal tree. */
  def compile(program: Program, executable: Path): Either[String, Unit] = compile(program, executable, Nil, splits = false)

  private def compile(program: Program, executable: Path, forTests: List[String], splits: Boolean): Either[String, Unit] =
    Checker.check(program) match
      case Nil =>
        // Only a program with a `Future` or a `Dataset` has to pay for several threads.
        val threads = if program.taskRunner.isDefined && this.threads.isOne then Threads.Several else this.threads
        val all = threads.options ++ Option.when(checkMemory)("-DJEZ_CHECK_MEMORY") ++ forTests ++ options
        val counted = Compiler.steps(leftOut, report).foldLeft[Either[String, Program]](Right(program)) { (before, step) =>
          before.flatMap { program =>
            val changed = step.change(program)
            val problems = if verifies then step.check(changed) else Nil
            if problems.isEmpty then Right(changed) else Left(problems.map(problem => s"after ${step.name}: $problem").mkString("\n"))
          }
        }
        counted.flatMap { counted =>
          report.foreach(_.addCounting(counted))
          val text = Emitter.emit(counted, checkMemory, threads, sanitizer = options.collectFirst { case s"-fsanitize=$name" => name }, reuses = !leftOut(Pass.Reuse), verifies = verifies, locates = report.isDefined, debugs = debugs)
          clang.link(text, executable, all, Compiler.sourcesInC(program), report.map(report => report.addRecord), debugs, splits)
        }
      case problems => Left(problems.mkString("\n"))

object Compiler:
  /** A change of the internal tree, and what has to hold after it. */
  final case class Step(name: String, change: Program => Program, check: Program => List[String] = Checker.check)

  /** The C code that only some programs need. `program` is what comes out of `Lowering`. */
  def sourcesInC(program: Program): Map[String, Array[Byte]] = MathCode.of(program) ++ ZoneCode.of(program) ++ UnicodeCode.of(program) ++ program.parts()

  /** What happens between `Lowering` and `Emitter`, in this order. */
  def steps(without: Set[Pass] = Pass.leftOut, report: Option[Report] = None): List[Step] = List(
    Step("Inlining", if without(Pass.Inlining) then identity else Inlining.inline),
    Step("Unpacking", if without(Pass.Unpacking) then identity else Unpacking.unpack),
    Step("Views", if without(Pass.Views) then identity else Views.insert),
    Step("Loops", if without(Pass.Loops) then identity else Loops.simplify(_, report)),
    Step("Cancelling", Cancelling.insert),
    Step("Exits", Exits.remove, program => Checker.check(program) ++ Leftovers.returns(program)),
    Step("Counting", Counting.insert, program => Checker.check(program) ++ Leftovers.borrowed(program))
  )
