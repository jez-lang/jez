package jez

import java.nio.file.Path

import jez.core.{Checker, Pass, Phase, Program, Report, Session, Step, Watch}
import jez.llvm.{Clang, Emitter, MathCode, Threads, UnicodeCode, ZoneCode}
import jez.lower.{BuildMode, Lowering}
import jez.syntax.SourceError
import jez.typed.{DatabaseQueries, Notes, ProgramFile, Test, Typer}

/** The path from source text to a native executable. `Phase` lists its parts, and `watch` sees each of them. With `checkMemory`, the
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
    debugs: Boolean = false,
    watch: Watch = Watch.none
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
    val loaded = watch.around(Phase.Loading)(Loader.loadAll(packages, paths))
    for
      program <- typesOf(loaded, Typer.checkFiles(_, _), identity, None)
      lowered <- lower(program, BuildMode.Development, loaded)
      _ <- checked(lowered)
    yield ()

  /** Finds the queries in these files for a database with this dialect, and makes the program that prints them. */
  def queriesIn(loaded: Loaded, dialect: Int, executable: Path): Either[String, DatabaseQueries] =
    for
      found <- loaded.files.flatMap(Typer.queriesIn(_, dialect)).left.map(shown(_, loaded))
      _ <- if found.places.isEmpty then Right(()) else lower(found.program, BuildMode.Development, loaded).flatMap(compile(_, executable, Nil, splits = true))
    yield found

  /** Tells what the calls of `inject` in these files create. */
  def injectionsIn(loaded: Loaded): Either[String, List[String]] =
    loaded.files.flatMap(Typer.injectionsIn).left.map(shown(_, loaded))
      .map(_.map(one => (s"${loaded.sources.place(one.span)}: ${one.lines.head}" :: one.lines.tail).mkString("\n")))

  /** Makes an executable out of all tests in these files. With an index as its argument, it runs that one. */
  def compileTests(loaded: Loaded, executable: Path): Either[String, List[Test]] =
    val notes = Option.when(debugs)(Notes(locates = true))
    clang.prepare()
    for
      (program, tests) <- typesOf(loaded, Typer.checkTests(_, _), _._1, notes)
      lowered <- if tests.isEmpty then Right(None) else lower(program, BuildMode.Development, loaded, notes).map(Some(_))
      _ <- lowered.fold(Right(()))(compile(_, executable, if tests.exists(_.isSimulated) then List("-DJEZ_SIMULATES") else Nil, splits = true))
    yield tests

  /** Makes the program for an entry of `jez repl` and the ones before it. It gets the values with the names in `saved`
    * from the last program, all but the `code`, which it only has because other data came from there.
    */
  private[jez] def compileEntry(loaded: Loaded, program: typed.Program, code: Set[String], saved: Set[String], executable: Path): Either[String, Program] =
    clang.prepare()
    for
      lowered <- lower(program, BuildMode.Development, loaded, session = Some(Session(code)))
      known = lowered.session.map(_.copy(loaded = lowered.globals.filter(!_.isOwn).map(_.name).filter(name => saved(name) && !code(name)).toSet))
      result = lowered.copy(session = known)
      _ <- compile(result, executable, Nil, splits = true)
    yield result

  /** Finds what is wrong with an entry that only defines something. */
  private[jez] def checkEntry(loaded: Loaded, program: typed.Program): Either[String, Unit] =
    lower(program, BuildMode.Development, loaded).map(_ => ())

  private def shown(errors: List[SourceError], loaded: Loaded): String = errors.map(loaded.sources.render).mkString("\n\n")

  private def lowered(file: String, source: String, mode: BuildMode, packages: Packages, path: List[String]): Either[String, Program] =
    val loaded = watch.around(Phase.Loading)(Loader.load(file, source, packages, path))
    val notes = Option.when(debugs)(Notes(locates = true))
    typesOf(loaded, Typer.checkAll(_, _), identity, notes).flatMap(lower(_, mode, loaded, notes))

  /** Finds the types with `check`, and whether all functions with `@noAllocation` and the like do what they say. Only a
    * program with one has to be checked a second time, now with the places of its code, which would make the program itself slower.
    */
  private def typesOf[A](loaded: Loaded, check: (List[ProgramFile], Option[Notes]) => Either[List[SourceError], A], programIn: A => typed.Program, notes: Option[Notes]): Either[String, A] =
    def checked(notes: Option[Notes]) = loaded.files.flatMap(check(_, notes)).left.map(shown(_, loaded))
    watch.around(Phase.Typing) {
      checked(notes).flatMap { found =>
        if programIn(found).promising.isEmpty then Right(found)
        else
          val notes = Notes(locates = true)
          checked(Some(notes)).flatMap(found => Lowering.brokenPromises(programIn(found), loaded.sources, notes)).map(_ => found)
      }
    }

  private def lower(program: typed.Program, mode: BuildMode, loaded: Loaded, notes: Option[Notes] = None, session: Option[Session] = None): Either[String, Program] =
    watch.around(Phase.Lowering)(Lowering.lower(program, mode, loaded.sources, leftOut, report, notes, session))

  private def checked(program: Program): Either[String, Program] =
    watch.around(Phase.Checking)(Checker.check(program)) match
      case Nil      => Right(program)
      case problems => Left(problems.mkString("\n"))

  /** Compiles the internal tree. */
  def compile(program: Program, executable: Path): Either[String, Unit] = compile(program, executable, Nil, splits = false)

  private def compile(program: Program, executable: Path, forTests: List[String], splits: Boolean): Either[String, Unit] =
    // Only a program with a `Future` or a `Dataset` has to pay for several threads.
    val threads = if program.taskRunner.isDefined && this.threads.isOne then Threads.Several else this.threads
    val all = threads.options ++ Option.when(checkMemory)("-DJEZ_CHECK_MEMORY") ++ forTests ++ options
    val sanitizer = options.collectFirst { case s"-fsanitize=$name" => name }
    for
      right <- checked(program)
      done <- Step.run(right, Step.all(leftOut, report, Some(Emitter.sizesOf(threads))), verifies, watch)
      text = watch.around(Phase.Emitting)(Emitter.emit(done, checkMemory, threads, sanitizer, locates = report.isDefined, debugs = debugs))
      _ <- watch.around(Phase.Linking)(clang.link(text, executable, all, Compiler.sourcesInC(program), report.map(report => report.addRecord), debugs, splits))
    yield ()

object Compiler:
  /** The C code that only some programs need. `program` is what comes out of `Lowering`. */
  def sourcesInC(program: Program): Map[String, Array[Byte]] = MathCode.of(program) ++ ZoneCode.of(program) ++ UnicodeCode.of(program) ++ program.parts()
