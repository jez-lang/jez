package jez

import java.io.{FileDescriptor, IOException}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{FileSystemException, Files, Path}

import scala.util.Using

import jez.core.Report
import jez.llvm.ObjectCache
import jez.lower.BuildMode
import jez.lsp.LanguageServer
import jez.syntax.{Formatter, Parser}
import jez.typed.{BrokenPackage, Library, Test}

/** The command line. */
object Main:

  private val usage =
    """Usage:
      |  jez new shop                     start a project in the new folder 'shop'
      |  jez run [--release] [-- ...]     compile the project and run it with these arguments
      |  jez debug [-- ...]               the same in a debugger, which is lldb or gdb
      |  jez build [--release]            write the executable of the project to its folder 'build'
      |  jez check                        look for errors in all files of the project
      |  jez test [name]                  run the tests of the project, or those with this in their name
      |  jez add money                    let the project use a package of the index
      |  jez add https://...              the same with one from Git, or with a folder
      |  jez remove money                 undo this
      |  jez update [money]               get the newest versions that fit
      |  jez sql check                    compare the queries of the project with its database
      |  jez sql migrate                  run the new files of the folder 'migrations' on it
      |  jez doc [folder]                 write pages about what others can use, or into this folder
      |  jez index folder [money]         look for errors in the files of an index
      |
      |  jez run [--release] file.jez ... compile a program and run it with these arguments
      |  jez debug file.jez ...           the same in a debugger
      |  jez debug --adapter              lets an editor debug, over the Debug Adapter Protocol
      |  jez build [--release] file.jez   write the executable to the current folder
      |  jez check file.jez               look for errors in a program
      |  jez test file.jez                run the tests in this file
      |  jez repl                         run code line by line, and keep what it defines
      |  jez format [--check] [file.jez]  write the files of the project, or this one, in the style of jez
      |  jez lsp                          answer the questions of an editor
      |  jez tree file.jez                print the syntax tree
      |  jez stop                         end the compilers that wait in the background
      |  jez version                      print the version of jez
      |  jez help                         print this
      |
      |A project is a folder with the file project.jp. A program outside of one can
      |use the other files in the folder of file.jez, and import packages from the
      |folders below it.
      |
      |With 'jez run --memory', the program says at its end how many objects it never
      |freed, and which types and fields keep each other alive in a circle.
      |
      |With 'jez build --report', it also says which loops it could make faster, and
      |what kept it from doing so with the others.
      |
      |With 'jez build --debug', debuggers know its lines, functions and variables,
      |also those of an editor. It is slower than others.
      |
      |With 'jez check --services', it shows what each 'inject' creates, and from what.
      |
      |Without --release, whole numbers that get too big stop the program.
      |With it, they wrap around.
      |
      |With --offline, packages only come from copies on this computer. With
      |--locked, project.lock has to fit project.jp already.
      |
      |The database for 'jez sql' is in the variable DATABASE_URL, or in project.jp
      |as 'sql.database = "postgres://..."'.
      |
      |Tests run at the same time. With 'jez test --sequential', one follows another.
      |A test with parameters gets random values for them, and runs 100 times or as
      |often as '--runs' says. '--seed' gives it the same values again.
      |
      |A compiler waits in the background for ten minutes, so that the next build in
      |the same folder is faster. With JEZ_SERVER=off in the environment, none does.""".stripMargin

  def main(args: Array[String]): Unit =
    // An editor gets the bytes as they are.
    if Platform.isWindows && !args.headOption.contains("lsp") && !args.contains("--adapter") then
      System.setOut(Platform.plain(FileDescriptor.out))
      System.setErr(Platform.plain(FileDescriptor.err))
    // Trees are walked by recursion, and long functions make deep trees.
    // It stays 1 if the compiler itself fails.
    var status = 1
    val thread = Thread(null, () => status = (try finish(args.toList) catch case broken: BrokenPackage => failure(broken.getMessage)), "jez", 1L << 29)
    thread.start()
    thread.join()
    sys.exit(status)

  /** Lets a server compile if there can be one, and does the rest. */
  private def finish(args: List[String]): Int = BuildServer.ask(args) match
    case None => command(args, isServer = false, perform)
    case Some(answer) =>
      answer.next.foreach(executableOf(_).toFile.deleteOnExit())
      for (isError, bytes) <- answer.output do (if isError then System.err else System.out).write(bytes)
      System.out.flush()
      answer.next.fold(answer.status)(perform)

  private def executableOf(next: Next): Path = next match
    case Next.Run(executable, _)            => executable
    case Next.RunTests(executable, _, _, _) => executable

  /** Runs what the compiler made, and deletes it. */
  private def perform(next: Next): Int =
    try
      next match
        case Next.Run(executable, arguments) => ProcessBuilder((executable.toString :: arguments)*).inheritIO().start().waitFor()
        case Next.RunTests(executable, tests, folder, settings) =>
          var failed = 0
          TestRunner.run(executable, tests, folder, settings) { outcome =>
            if !outcome.isPassed then failed += 1
            println(TestRunner.show(outcome))
          }
          println(s"\n${tests.length - failed} passed, $failed failed")
          if failed == 0 then 0 else 1
    finally Files.deleteIfExists(executableOf(next)): Unit

  /** Does all for a command but to run a program that it compiles. `after` gets that, and returns the status. */
  private[jez] def command(args: List[String], isServer: Boolean, after: Next => Int): Int =
    // What follows the file, or a '--', belongs to the program.
    val (own, others) = args match
      case ("run" | "debug") :: rest =>
        rest.indexWhere(arg => arg == "--" || !arg.startsWith("--")) match
          case -1                       => (args, Nil)
          case at if rest(at) == "--" => (args.take(at + 1), rest.drop(at + 1))
          case at                       => (args.take(at + 2), rest.drop(at + 1))
      case _ => (args, Nil)
    val mode = if own.contains("--release") then BuildMode.Release else BuildMode.Development
    given Access = Access(isOffline = own.contains("--offline"), isLocked = own.contains("--locked"), isServer, after)
    own.filterNot(Set("--release", "--offline", "--locked", "--memory", "--report", "--debug")) match
      case command if own.contains("--report") && !command.headOption.contains("build") => failure("'--report' only works with 'jez build'")
      case command if own.contains("--debug") && !command.headOption.contains("build") => failure("'--debug' only works with 'jez build'. 'jez debug' starts a debugger")
      case _ if own.contains("--debug") && (own.contains("--release") || own.contains("--report")) => failure("'--debug' doesn't work together with '--release' or '--report'")
      case command if own.contains("--memory") && !command.headOption.contains("run") => failure("'--memory' only works with 'jez run'")
      case List("new", folder) if mode == BuildMode.Development  => Project.create(Path.of(folder)).fold(failure, _ => 0)
      case List("add", what)                                     => added(what)
      case List("remove", name)                                  => changed(ProjectEditor.remove(_, name))
      case List("update")                                        => inProject(project => finished(resolved(project, _ => true).map(_ => ())))
      case List("update", name)                                  => update(name)
      case "index" :: folder :: names =>
        PackageIndex.check(Path.of(folder), names, summon[Access].cache) match
          case Nil      => 0
          case problems => failure(problems.mkString("\n"))
      case List("doc")                                           => document(None)
      case List("doc", folder)                                   => document(Some(Path.of(folder)))
      case List("sql", "check")                                  => withModules(DatabaseTools.check)
      case List("sql", "migrate")                                => withModules(DatabaseTools.migrate)
      case List("lsp") if mode == BuildMode.Development          => serveEditor()
      case "format" :: rest if mode == BuildMode.Development =>
        rest.filter(_ != "--check") match
          case Nil   => formatProject(isCheck = rest.nonEmpty)
          case files => format(files.map(Path.of(_)), isCheck = files.length < rest.length)
      case List("run")                                           => withProject((_, source) => run(source, mode, others, own.contains("--memory")))
      case List("build")                                         => withProject(build(_, _, mode, own.contains("--report"), own.contains("--debug")))
      case List("check") if mode == BuildMode.Development       => withModules(check)
      case "test" :: rest if testSettings(rest).isDefined =>
        val (settings, name) = testSettings(rest).get
        name.fold(testProject("", settings))(test(_, settings))
      case List("debug", "--adapter") if mode == BuildMode.Development && !isServer => debugForEditor()
      case List("debug") if mode == BuildMode.Development        => withProject((project, source) => debug(source, project.executable.getFileName.toString, others))
      case List("debug", file) if mode == BuildMode.Development  => withSource(file)(debug(_, Path.of(file).getFileName.toString.stripSuffix(".jez") + Platform.programEnd, others))
      case List("run", file)                                     => withSource(file)(run(_, mode, others, own.contains("--memory")))
      case List("build", file) =>
        withSource(file)(build(_, mode, Path.of(Path.of(file).getFileName.toString.stripSuffix(".jez") + Platform.programEnd).toAbsolutePath, own.contains("--report"), own.contains("--debug")))
      case List("check", "--services") if mode == BuildMode.Development => withModules { (project, modules) =>
        services(Loader.loadAll(modules.files(withTests = true), project.files.map(_._2).distinct))
      }
      case List("check", "--services", file) if mode == BuildMode.Development =>
        withSource(file)(one => services(Loader.load(one.name, one.text, one.packages, one.path)))
      case List("check", file) if mode == BuildMode.Development =>
        withSource(file)(one => finished(safely(Compiler().check(one.name, one.text, one.packages, one.path))))
      case List("repl") if mode == BuildMode.Development && !isServer => startRepl()
      case List("tree", file) if mode == BuildMode.Development => withSource(file)(one => printTree(one.name, one.text))
      case List("stop")                                          =>
        BuildServer.stopAll()
        0
      case List("version" | "--version")                         =>
        println(s"jez $version")
        0
      case List("help" | "--help" | "-h")                        =>
        println(usage)
        0
      case _                                                     => failure(usage)

  private def version: String = Option(getClass.getPackage.getImplementationVersion).getOrElse("in development")

  /** The entries can use the packages of the project here, or those in this folder. */
  private def startRepl()(using Access): Int =
    val found: Either[String, Packages] = Project.around(Path.of("")) match
      case None         =>
        // Other programs in the same folder have nothing to do with this.
        val inFolder = Packages.in(List(Path.of("")))
        Right(path => if path.isEmpty then Nil else inFolder.files(path))
      case Some(folder) => Project.read(folder).flatMap(resolved(_)).map(_.files(withTests = false))
    found.fold(failure, jez.repl.Repl.run(version, _))

  private def failure(message: String): Int =
    Console.err.println(message)
    1

  /** Whether packages can come from the network, whether `project.lock` can change, and what happens to a program that has to run. */
  private final case class Access(isOffline: Boolean, isLocked: Boolean, isServer: Boolean, after: Next => Int):
    def cache: GitCache = GitCache(ObjectCache.folder.getOrElse(Path.of(sys.props("java.io.tmpdir"), "jez")), isOffline)
    def index: String = sys.env.get("JEZ_INDEX").filter(_.nonEmpty).getOrElse(PackageIndex.usual)

  /** Finds all packages that the project needs. */
  private def resolved(project: Project, isUpdated: String => Boolean = _ => false)(using access: Access): Either[String, Modules] =
    Dependencies(project, access.cache, Project.address(access.index), access.isLocked, isUpdated).modules()

  /** With `isCheck`, no file changes, and the status is 1 if one would. */
  private def format(files: List[Path], isCheck: Boolean): Int =
    val found = files.map { file =>
      try
        val text = Files.readString(file)
        Formatter.format(text) match
          case Left(error) => Left(error.render(Project.shown(file), text))
          case Right(formatted) =>
            if formatted != text && !isCheck then Files.writeString(file, formatted): Unit
            Right(Option.when(formatted != text)(Project.shown(file)))
      catch case e: IOException => Left(s"could not read ${Project.shown(file)}: $e")
    }
    val changed = found.collect { case Right(Some(name)) => name }
    for name <- changed do println(if isCheck then s"$name isn't formatted" else s"formatted $name")
    for case Left(message) <- found do System.err.println(message)
    if found.exists(_.isLeft) || isCheck && changed.nonEmpty then 1 else 0

  private def formatProject(isCheck: Boolean): Int =
    inProject(project => format((Project.files(project.source) ++ Project.files(project.test)).map(_._1).distinct, isCheck))

  /** Only messages of the server can go to the output, so everything else becomes an error message. */
  private def serveEditor(): Int =
    val output = java.io.BufferedOutputStream(System.out)
    System.setOut(System.err)
    Console.withOut(System.err)(LanguageServer(java.io.BufferedInputStream(System.in), output).run())

  private def update(name: String)(using Access): Int = inProject { project =>
    if !project.dependencies.exists(_.name == name) then failure(s"the project '${project.name}' has no dependency '$name'")
    else finished(resolved(project, _ == name).map(_ => ()))
  }

  /** `what` is a name in the index, an address or a folder. All but a folder can have a version after an '@'. */
  private def added(what: String)(using access: Access): Int =
    inProject(project => ProjectEditor.entry(what, project, access.cache, access.index).fold(failure, (name, value) => changed(ProjectEditor.add(_, name, value))))

  /** Changes `project.jp`, and takes the change back if the packages can't be found. */
  private def changed(change: Project => Either[String, String])(using Access): Int = inProject { project =>
    val file = project.folder.resolve(Project.fileName)
    val result =
      for
        text <- change(project)
        next <- Project.parse(project.folder, text).left.map(_.render(Project.shown(file), text))
        _ <- resolved(next)
      yield Files.writeString(file, text): Unit
    finished(result)
  }

  /** The main file of a program, with what it can use. */
  private final case class Source(name: String, text: String, packages: Packages, path: List[String])

  private def withSource(file: String)(action: Source => Int)(using Access): Int =
    if !file.endsWith(".jez") then failure(s"$file: the name of a source file ends in .jez")
    else
      val path = Path.of(file)
      val found =
        for
          text <- try Right(Files.readString(path)) catch case e: IOException => Left(s"could not read $file: $e")
          project <- Project.around(Option(path.toAbsolutePath.getParent).getOrElse(path)).fold(Right(None))(Project.read(_).map(Some(_)))
          full = path.toAbsolutePath.normalize
          source <- project match
            case Some(project) if full.startsWith(project.source) => resolved(project).map(sourceIn(project, full, text, _))
            case Some(project) if full.startsWith(project.test) =>
              resolved(project).map(modules => Source(Project.shown(full), text, modules.files(withTests = true), Project.packageOf(project.test, full)))
            case _ => Right(Source(file, text, Packages.around(path), Nil))
        yield source
      found.fold(failure, action)

  private def sourceIn(project: Project, file: Path, text: String, modules: Modules): Source =
    Source(Project.shown(file), text, modules.files(withTests = false), Project.packageOf(project.source, file))

  private def inProject(action: Project => Int): Int =
    Project.around(Path.of("")) match
      case None         => failure(s"there is no ${Project.fileName} here or in a folder above. Start a project with 'jez new shop', or name a file")
      case Some(folder) => Project.read(folder).fold(failure, action)

  /** Writes the pages into `build/doc`, unless the command names a folder. */
  private def document(into: Option[Path]): Int = inProject { project =>
    val folder = into.getOrElse(project.folder.resolve("build").resolve("doc"))
    jez.doc.Docs.write(project, folder).fold(failure, { count =>
      println(s"wrote $count pages, starting with ${Project.shown(folder.resolve("index.md"))}")
      0
    })
  }

  private def withModules(action: (Project, Modules) => Int)(using Access): Int = inProject(project => resolved(project).fold(failure, action(project, _)))

  /** Reads the main file of the project. */
  private def withProject(action: (Project, Source) => Int)(using Access): Int = withModules { (project, modules) =>
    project.main match
      case None if project.native.isDefined => failure(s"'${project.name}' is a native package, so it has no program")
      case None => failure(s"the project '${project.name}' has no program. Add 'main = src/main.jez' to ${Project.fileName}")
      case Some(file) =>
        try action(project, sourceIn(project, file, Files.readString(file), modules))
        catch case e: IOException => failure(s"could not read ${Project.shown(file)}: $e")
  }

  private def run(source: Source, mode: BuildMode, arguments: List[String], checkMemory: Boolean)(using Access): Int =
    withExecutable("jez-run")(executable => compile(source, mode, executable, checkMemory).map(_ => Next.Run(executable, arguments)))

  /** Compiles into a new file, which stays only if there is something to run. */
  private def withExecutable(name: String)(action: Path => Either[String, Next])(using access: Access): Int =
    val executable = Files.createTempFile(name, Platform.programEnd)
    // Also after Ctrl-C. A server doesn't know when the program is done, so there the command deletes it.
    if !access.isServer then executable.toFile.deleteOnExit()
    var result: Either[String, Next] = Left("")
    try result = action(executable)
    finally if result.isLeft then Files.deleteIfExists(executable): Unit
    result.fold(failure, access.after)

  /** Compiles into a folder that is gone afterwards, and starts a debugger. */
  private def debug(source: Source, name: String, arguments: List[String]): Int =
    val folder = Files.createTempDirectory("jez-debug").toRealPath()
    try
      val executable = folder.resolve(name)
      compile(source, BuildMode.Development, executable, debugs = true).flatMap(_ => Debugger.run(executable, arguments, folder)).fold(failure, identity)
    finally Using.resource(Files.walk(folder))(_.sorted(java.util.Comparator.reverseOrder).forEach(Files.delete(_)))

  /** The same for an editor, which sends messages to the input and reads the output. */
  private def debugForEditor()(using access: Access): Int =
    val output = System.out
    System.setOut(System.err)
    val folder = Files.createTempDirectory("jez-debug").toRealPath()
    def build(wanted: DebugAdapter.Wanted): Either[String, DebugAdapter.Ready] =
      val errors = java.io.ByteArrayOutputStream()
      var ready: Option[DebugAdapter.Ready] = None
      def compiled(name: String, place: Path)(action: Path => Either[String, List[String]]): Int =
        val executable = folder.resolve(name + Platform.programEnd)
        action(executable).fold(failure, { arguments =>
          ready = Some(DebugAdapter.Ready(executable, arguments, place, Debugger.helper(folder)))
          0
        })
      def program(source: Source, name: String, place: Path): Int =
        compiled(name, place)(executable => compile(source, BuildMode.Development, executable, debugs = true).map(_ => Nil))
      def test(loaded: Loaded, place: Path, name: String): Int = compiled("test", place) { executable =>
        Compiler(debugs = true).compileTests(loaded, executable).flatMap { all =>
          val found = all.indexWhere(one => one.fullName == name || one.fullName.endsWith(s".$name")) match
            case -1 => all.indexWhere(one => s"${one.fullName}: ${one.text}".contains(name))
            case at => at
          if found < 0 then Left(s"there is no test '$name'") else Right(List(found.toString))
        }
      }
      // Paths are relative to the folder in which the editor has started this.
      Console.withErr(errors) {
        (wanted.program, wanted.test) match
          case (Some(file), None) => withSource(file)(program(_, Path.of(file).getFileName.toString.stripSuffix(".jez"), Path.of("").toAbsolutePath))
          case (None, None)       => withProject((project, source) => program(source, project.name, project.folder))
          case (Some(file), Some(name)) =>
            withSource(file)(one => test(Loader.load(one.name, one.text, one.packages, one.path), Option(Path.of(file).toAbsolutePath.getParent).getOrElse(folder), name))
          case (None, Some(name)) =>
            withModules((project, modules) => test(Loader.loadAll(modules.files(withTests = true), project.files.map(_._2).distinct), project.folder, name))
      }: Unit
      ready.toRight(errors.toString(UTF_8))
    try DebugAdapter(System.in, output, build).run(DebugAdapter.debugger)
    finally Using.resource(Files.walk(folder))(_.sorted(java.util.Comparator.reverseOrder).forEach(Files.delete(_)))

  /** `reports` prints what the compiler did to make the program faster, or why it couldn't. */
  private def build(source: Source, mode: BuildMode, executable: Path, reports: Boolean, debugs: Boolean): Int =
    val report = Option.when(reports)(Report())
    val status = finished(compile(source, mode, executable, report = report, debugs = debugs))
    if debugs then Debugger.install(): Unit
    if status == 0 then for one <- report; line <- one.lines do println(line)
    status

  private def build(project: Project, source: Source, mode: BuildMode, reports: Boolean, debugs: Boolean): Int =
    Files.createDirectories(project.executable.getParent)
    build(source, mode, project.executable, reports, debugs)

  /** Checks all files, and then the program for what only shows when everything is known. */
  private def check(project: Project, modules: Modules): Int =
    val packages = modules.files(withTests = true)
    val files = project.files
    if files.isEmpty && project.native.isEmpty then failure(s"the project '${project.name}' has no files in '${Project.shown(project.source)}'")
    else
      val ofProgram = project.main.filter(Files.isRegularFile(_)).map(file => sourceIn(project, file, Files.readString(file), modules))
      if project.native.isDefined then Library.standard.checkAll(packages.pathFor(Nil, List(project.name)))
      if files.isEmpty then 0
      else finished(safely(Compiler().checkFiles(packages, files.map(_._2).distinct).flatMap { _ =>
        ofProgram.fold(Right(()))(one => Compiler().check(one.name, one.text, one.packages, one.path))
      }))

  /** Prints what each call of `inject` creates. */
  private def services(loaded: Loaded): Int = Compiler().injectionsIn(loaded) match
    case Left(errors) => failure(errors)
    case Right(all) =>
      println(if all.isEmpty then "nothing calls 'inject'" else all.mkString("\n\n"))
      0

  /** The settings after `jez test`, and the name if there is one. */
  private def testSettings(args: List[String], settings: TestRunner.Settings = TestRunner.Settings()): Option[(TestRunner.Settings, Option[String])] = args match
    case Nil                                                            => Some((settings, None))
    case "--sequential" :: rest                                         => testSettings(rest, settings.copy(isSequential = true))
    case "--runs" :: count :: rest if count.toIntOption.exists(_ > 0)   => testSettings(rest, settings.copy(runs = count.toInt))
    case "--seed" :: seed :: rest if seed.toLongOption.exists(_ >= 0)   => testSettings(rest, settings.copy(seed = Some(seed.toLong)))
    case name :: rest if !name.startsWith("--")                         => testSettings(rest, settings).filter(_._2.isEmpty).map((found, _) => (found, Some(name)))
    case _                                                              => None

  /** `name` is a file, or a part of the names of tests. */
  private def test(name: String, settings: TestRunner.Settings)(using Access): Int =
    if !name.endsWith(".jez") then testProject(name, settings)
    else
      withSource(name) { one =>
        val folder = Option(Path.of(name).toAbsolutePath.getParent).getOrElse(Path.of(""))
        runTests(Loader.load(one.name, one.text, one.packages, one.path), folder, settings, _.file == one.name)
      }

  private def testProject(name: String, settings: TestRunner.Settings)(using Access): Int = withModules { (project, modules) =>
    val files = project.files
    if files.isEmpty && project.native.isDefined then failure(s"the package '${project.name}' has no tests in '${Project.shown(project.test)}'")
    else if files.isEmpty then failure(s"the project '${project.name}' has no files in '${Project.shown(project.source)}'")
    else
      val loaded = Loader.loadAll(modules.files(withTests = true), files.map(_._2).distinct)
      runTests(loaded, project.folder, settings, test => name.isEmpty || s"${test.fullName}: ${test.text}".contains(name))
  }

  private def runTests(loaded: Loaded, folder: Path, settings: TestRunner.Settings, isChosen: Test => Boolean)(using Access): Int =
    withExecutable("jez-test") { executable =>
      Compiler().compileTests(loaded, executable).flatMap { all =>
        val chosen = all.zipWithIndex.filter((test, _) => isChosen(test))
        if all.isEmpty then Left("there are no tests. A test is a function with '@test' before it")
        else if chosen.isEmpty then Left("there is no such test")
        else Right(Next.RunTests(executable, chosen, folder, settings))
      }
    }

  private def finished(result: Either[String, Unit]): Int = result.fold(failure, _ => 0)

  private def compile(source: Source, mode: BuildMode, executable: Path, checkMemory: Boolean = false, report: Option[Report] = None, debugs: Boolean = false): Either[String, Unit] =
    safely(Compiler(checkMemory = checkMemory, report = report, debugs = debugs).compile(source.name, source.text, mode, executable, source.packages, source.path))

  private def safely(action: => Either[String, Unit]): Either[String, Unit] =
    try action
    catch case e: FileSystemException => Left(s"could not read ${e.getFile}: $e")

  private def printTree(file: String, source: String): Int =
    Parser.parse(source) match
      case Left(error) => failure(error.render(file, source))
      case Right(tree) =>
        val text = indented(tree, "") + "\n"
        System.out.write(text.getBytes(UTF_8))
        System.out.flush()
        0

  /** Puts each part of a node on its own line, unless the node has no parts below it. */
  private def indented(value: Any, margin: String): String =
    def parts(name: String, items: Iterator[Any]): String =
      items.map(item => s"\n$margin  ${indented(item, margin + "  ")}").mkString(name, "", "")
    value match
      case text: String                           => s"\"$text\""
      case Nil                                    => "Nil"
      case list: List[?]                          => parts("List", list.iterator)
      case node: Product if node.productArity > 0 => parts(node.productPrefix, node.productIterator)
      case other                                  => other.toString
