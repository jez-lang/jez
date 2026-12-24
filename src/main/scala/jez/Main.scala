package jez

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{FileSystemException, Files, Path}

import jez.lower.BuildMode
import jez.syntax.Parser

/** The command line. */
object Main:

  private val usage =
    """Usage:
      |  jez run [--release] file.jez ... compile the program and run it with these arguments
      |  jez build [--release] file.jez   write the executable to the current folder
      |  jez tree file.jez                print the syntax tree
      |  jez help                         print this
      |
      |The program can use the other files in the folder of file.jez, and import
      |packages from the folders below it.
      |
      |Without --release, whole numbers that get too big stop the program.
      |With it, they wrap around.""".stripMargin

  def main(args: Array[String]): Unit =
    // Trees are walked by recursion, and long functions make deep trees.
    var status = 0
    val thread = Thread(null, () => status = command(args.toList), "jez", 1L << 29)
    thread.start()
    thread.join()
    sys.exit(status)

  private def command(args: List[String]): Int =
    // What follows the file belongs to the program.
    val (own, others) = if args.headOption.contains("run") then args.splitAt(args.indexWhere(!_.startsWith("--"), 1) + 1) else (args, Nil)
    val mode = if own.contains("--release") then BuildMode.Release else BuildMode.Development
    own.filterNot(_ == "--release") match
      case List("run", file)                                     => withSource(file)(run(file, _, mode, others))
      case List("build", file)                                   => withSource(file)(build(file, _, mode))
      case List("tree", file) if mode == BuildMode.Development => withSource(file)(printTree(file, _))
      case List("help" | "--help" | "-h")                        =>
        println(usage)
        0
      case _                                                     => failure(usage)

  private def failure(message: String): Int =
    Console.err.println(message)
    1

  private def withSource(file: String)(action: String => Int): Int =
    if !file.endsWith(".jez") then failure(s"$file: the name of a source file ends in .jez")
    else
      val source =
        try Right(Files.readString(Path.of(file)))
        catch case e: IOException => Left(s"could not read $file: $e")
      source.fold(failure, action)

  private def run(file: String, source: String, mode: BuildMode, arguments: List[String]): Int =
    val executable = Files.createTempFile("jez-run", "")
    executable.toFile.deleteOnExit() // also after Ctrl-C
    try
      compile(file, source, mode, executable) match
        case Left(errors) => failure(errors)
        case Right(())    => ProcessBuilder((executable.toString :: arguments)*).inheritIO().start().waitFor()
    finally Files.deleteIfExists(executable): Unit

  private def build(file: String, source: String, mode: BuildMode): Int =
    val executable = Path.of(Path.of(file).getFileName.toString.stripSuffix(".jez")).toAbsolutePath
    compile(file, source, mode, executable) match
      case Left(errors) => failure(errors)
      case Right(())    => 0

  private def compile(file: String, source: String, mode: BuildMode, executable: Path): Either[String, Unit] =
    try Compiler().compile(file, source, mode, executable, Packages.around(Path.of(file)))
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
