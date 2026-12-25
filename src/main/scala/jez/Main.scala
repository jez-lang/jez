package jez

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{FileSystemException, Files, Path}

import jez.lower.BuildMode
import jez.syntax.Parser
import jez.typed.Test

/** The command line. */
object Main:

  private val usage =
    """Usage:
      |  jez new shop                     start a project in the new folder 'shop'
      |  jez run [--release] [-- ...]     compile the project and run it with these arguments
      |  jez build [--release]            write the executable of the project to its folder 'build'
      |  jez check                        look for errors in all files of the project
      |  jez test [name]                  run the tests of the project, or those with this in their name
      |
      |  jez run [--release] file.jez ... compile a program and run it with these arguments
      |  jez build [--release] file.jez   write the executable to the current folder
      |  jez check file.jez               look for errors in a program
      |  jez test file.jez                run the tests in this file
      |  jez tree file.jez                print the syntax tree
      |  jez help                         print this
      |
      |A project is a folder with the file project.jp. A program outside of one can
      |use the other files in the folder of file.jez, and import packages from the
      |folders below it.
      |
      |Without --release, whole numbers that get too big stop the program.
      |With it, they wrap around.
      |
      |Tests run at the same time. With 'jez test --sequential', one follows another.""".stripMargin

  def main(args: Array[String]): Unit =
    // Trees are walked by recursion, and long functions make deep trees.
    var status = 0
    val thread = Thread(null, () => status = command(args.toList), "jez", 1L << 29)
    thread.start()
    thread.join()
    sys.exit(status)

  private def command(args: List[String]): Int =
    // What follows the file, or a '--', belongs to the program.
    val (own, others) = args match
      case "run" :: rest =>
        rest.indexWhere(arg => arg == "--" || !arg.startsWith("--")) match
          case -1                       => (args, Nil)
          case at if rest(at) == "--" => (args.take(at + 1), rest.drop(at + 1))
          case at                       => (args.take(at + 2), rest.drop(at + 1))
      case _ => (args, Nil)
    val mode = if own.contains("--release") then BuildMode.Release else BuildMode.Development
    own.filterNot(_ == "--release") match
      case List("new", folder) if mode == BuildMode.Development  => Project.create(Path.of(folder)).fold(failure, _ => 0)
      case List("run")                                           => withProject((_, source) => run(source, mode, others))
      case List("build")                                         => withProject(build(_, _, mode))
      case List("check") if mode == BuildMode.Development       => inProject(check)
      case List("test")                                          => testProject("", isSequential = false)
      case List("test", "--sequential")                          => testProject("", isSequential = true)
      case List("test", name)                                    => test(name, isSequential = false)
      case List("test", "--sequential", name)                    => test(name, isSequential = true)
      case List("run", file)                                     => withSource(file)(run(_, mode, others))
      case List("build", file) =>
        withSource(file)(build(_, mode, Path.of(Path.of(file).getFileName.toString.stripSuffix(".jez")).toAbsolutePath))
      case List("check", file) if mode == BuildMode.Development =>
        withSource(file)(one => finished(safely(Compiler().check(one.name, one.text, one.packages, one.path))))
      case List("tree", file) if mode == BuildMode.Development => withSource(file)(one => printTree(one.name, one.text))
      case List("help" | "--help" | "-h")                        =>
        println(usage)
        0
      case _                                                     => failure(usage)

  private def failure(message: String): Int =
    Console.err.println(message)
    1

  /** The main file of a program, with what it can use. */
  private final case class Source(name: String, text: String, packages: Packages, path: List[String])

  private def withSource(file: String)(action: Source => Int): Int =
    if !file.endsWith(".jez") then failure(s"$file: the name of a source file ends in .jez")
    else
      val path = Path.of(file)
      val found =
        for
          text <- try Right(Files.readString(path)) catch case e: IOException => Left(s"could not read $file: $e")
          project <- Project.around(Option(path.toAbsolutePath.getParent).getOrElse(path)).fold(Right(None))(Project.read(_).map(Some(_)))
        yield
          val full = path.toAbsolutePath.normalize
          project match
            case Some(project) if full.startsWith(project.source) => sourceIn(project, full, text)
            case Some(project) if full.startsWith(project.test) =>
              Source(Project.shown(full), text, project.packages(withTests = true), Project.packageOf(project.test, full))
            case _ => Source(file, text, Packages.around(path), Nil)
      found.fold(failure, action)

  private def sourceIn(project: Project, file: Path, text: String): Source =
    Source(Project.shown(file), text, project.packages(), Project.packageOf(project.source, file))

  private def inProject(action: Project => Int): Int =
    Project.around(Path.of("")) match
      case None         => failure(s"there is no ${Project.fileName} here or in a folder above. Start a project with 'jez new shop', or name a file")
      case Some(folder) => Project.read(folder).fold(failure, action)

  /** Reads the main file of the project. */
  private def withProject(action: (Project, Source) => Int): Int = inProject { project =>
    project.main match
      case None => failure(s"the project '${project.name}' has no program. Add 'main = src/main.jez' to ${Project.fileName}")
      case Some(file) =>
        try action(project, sourceIn(project, file, Files.readString(file)))
        catch case e: IOException => failure(s"could not read ${Project.shown(file)}: $e")
  }

  private def run(source: Source, mode: BuildMode, arguments: List[String]): Int =
    val executable = Files.createTempFile("jez-run", "")
    executable.toFile.deleteOnExit() // also after Ctrl-C
    try
      compile(source, mode, executable) match
        case Left(errors) => failure(errors)
        case Right(())    => ProcessBuilder((executable.toString :: arguments)*).inheritIO().start().waitFor()
    finally Files.deleteIfExists(executable): Unit

  private def build(source: Source, mode: BuildMode, executable: Path): Int = finished(compile(source, mode, executable))

  private def build(project: Project, source: Source, mode: BuildMode): Int =
    Files.createDirectories(project.executable.getParent)
    build(source, mode, project.executable)

  /** Checks all files, and then the program for what only shows when everything is known. */
  private def check(project: Project): Int =
    val packages = project.packages(withTests = true)
    val files = Project.files(project.source) ++ Project.files(project.test)
    if files.isEmpty then failure(s"the project '${project.name}' has no files in '${Project.shown(project.source)}'")
    else
      val ofProgram = project.main.filter(Files.isRegularFile(_)).map(file => sourceIn(project, file, Files.readString(file)))
      finished(safely(Compiler().checkFiles(packages, files.map(_._2).distinct).flatMap { _ =>
        ofProgram.fold(Right(()))(one => Compiler().check(one.name, one.text, one.packages, one.path))
      }))

  /** `name` is a file, or a part of the names of tests. */
  private def test(name: String, isSequential: Boolean): Int =
    if !name.endsWith(".jez") then testProject(name, isSequential)
    else
      withSource(name) { one =>
        val folder = Option(Path.of(name).toAbsolutePath.getParent).getOrElse(Path.of(""))
        runTests(Loader.load(one.name, one.text, one.packages, one.path), folder, isSequential, _.file == one.name)
      }

  private def testProject(name: String, isSequential: Boolean): Int = inProject { project =>
    val files = Project.files(project.source) ++ Project.files(project.test)
    if files.isEmpty then failure(s"the project '${project.name}' has no files in '${Project.shown(project.source)}'")
    else
      val loaded = Loader.loadAll(project.packages(withTests = true), files.map(_._2).distinct)
      runTests(loaded, project.folder, isSequential, test => name.isEmpty || s"${test.fullName}: ${test.text}".contains(name))
  }

  private def runTests(loaded: Loaded, folder: Path, isSequential: Boolean, isChosen: Test => Boolean): Int =
    val executable = Files.createTempFile("jez-test", "")
    executable.toFile.deleteOnExit()
    try
      Compiler().compileTests(loaded, executable) match
        case Left(errors) => failure(errors)
        case Right(all) =>
          val chosen = all.zipWithIndex.filter((test, _) => isChosen(test))
          if chosen.isEmpty then failure(if all.isEmpty then "there are no tests. A test is a function with '@test' before it" else "there is no such test")
          else
            var failed = 0
            TestRunner.run(executable, chosen, folder, isSequential) { outcome =>
              if !outcome.isPassed then failed += 1
              println(TestRunner.show(outcome))
            }
            println(s"\n${chosen.length - failed} passed, $failed failed")
            if failed == 0 then 0 else 1
    finally Files.deleteIfExists(executable): Unit

  private def finished(result: Either[String, Unit]): Int = result.fold(failure, _ => 0)

  private def compile(source: Source, mode: BuildMode, executable: Path): Either[String, Unit] =
    safely(Compiler().compile(source.name, source.text, mode, executable, source.packages, source.path))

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
