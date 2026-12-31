package jez

import java.io.{BufferedInputStream, BufferedOutputStream, DataInputStream, DataOutputStream, EOFException, File, IOException, OutputStream, PrintStream}
import java.net.{StandardProtocolFamily, UnixDomainSocketAddress}
import java.nio.channels.{Channels, FileChannel, SelectionKey, Selector, ServerSocketChannel, SocketChannel}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.StandardOpenOption.{CREATE, WRITE}
import java.nio.file.attribute.{BasicFileAttributes, FileTime, PosixFilePermissions}
import java.nio.file.{Files, Path}
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

import jez.llvm.ObjectCache
import jez.lower.BuildMode
import jez.typed.{Library, Test}

/** What a command does after the compiler: it runs a program or tests, in the terminal of the user. */
enum Next:
  case Run(executable: Path, arguments: List[String])
  case RunTests(executable: Path, tests: List[(Test, Int)], folder: Path, settings: TestRunner.Settings)

/** A compiler that waits in the background, because most of the time for a small program goes into starting Java and
  * checking the library. It compiles for commands in the same folder, with the same environment and the same version
  * of jez, and ends when nobody has asked it for a while. A command that gets no answer does the work itself, so
  * nothing depends on a server.
  */
object BuildServer:
  /** The answer to a command. `output` has what it printed, each part with whether it is for errors. */
  final case class Answer(output: List[(Boolean, Array[Byte])], status: Int, next: Option[Next])

  private val served = Set("run", "build", "check", "test")
  private val minutesIdle = 10L
  /** After this time without work, the server gives memory back. */
  private val millisUntilRest = 5000L
  private val mostServers = 3
  private val mostMemory = 400L << 20
  private val millisForStart = 10000L

  /** Differs from terminal to terminal, and says nothing to the compiler. */
  private def isOfTerminal(variable: String): Boolean =
    Set("PWD", "OLDPWD", "SHLVL", "_", "COLUMNS", "LINES", "WINDOWID", "STY")(variable) ||
      List("TERM", "ITERM_", "TMUX", "KITTY_", "WEZTERM_", "ZELLIJ", "ALACRITTY_", "GHOSTTY_").exists(variable.startsWith)

  /** Lets a server do the work of a command. If there is none, this starts one for the next command, and doesn't wait for it. */
  def ask(args: List[String]): Option[Answer] =
    if !args.headOption.exists(served) || !isWanted then None
    else
      try
        for
          folder <- ownFolder
          socket = folder.resolve(s"$name.sock")
          channel <- connected(socket).orElse {
            if canStart && !isStarting(socket) then start(socket)
            None
          }
          answer <- Using.resource(channel)(request(_, args))
        yield answer
      catch case NonFatal(_) => None

  /** Ends all servers of this user. */
  def stopAll(): Unit =
    for folder <- ownFolder; socket <- sockets(folder) do stop(socket)

  /** Windows couldn't replace the files of jez while a server uses them. */
  private def isWanted: Boolean =
    !Platform.isWindows && !sys.env.get("JEZ_SERVER").contains("off") && !sys.env.get("CI").exists(value => value.nonEmpty && value != "false")

  /** The first command of all writes Java's archive, and needs everything of the compiler in it. */
  private def canStart: Boolean = Runtime.version.feature < 19 || archive.exists(Files.isRegularFile(_))

  private def archive: Option[Path] = sys.props.get("jez.archive").map(Path.of(_))

  /** The folder of the sockets. Only this user can open it, as who reaches a server can let it write files. */
  private def ownFolder: Option[Path] = ObjectCache.folder.map(_.resolve("servers")).filter { folder =>
    val onlyOwn = PosixFilePermissions.fromString("rwx------")
    if !Files.isDirectory(folder) then
      Files.createDirectories(folder.getParent)
      try Files.createDirectory(folder, PosixFilePermissions.asFileAttribute(onlyOwn)): Unit
      catch case _: IOException => () // another command was faster
    Files.isDirectory(folder) && Files.getOwner(folder).getName == sys.props("user.name") && Files.getPosixFilePermissions(folder) == onlyOwn
  }

  /** Stands for all that a server can't change after its start. */
  private def name: String =
    val here = Path.of("").toAbsolutePath
    val jars = sys.props("java.class.path").split(File.pathSeparatorChar).toList.map { file =>
      val attributes = Files.readAttributes(Path.of(file), classOf[BasicFileAttributes])
      s"$file ${attributes.size} ${attributes.lastModifiedTime.toMillis}"
    }
    // A new folder can have the name of an old one.
    val place = List(here.toString, Files.readAttributes(here, classOf[BasicFileAttributes]).fileKey.toString)
    val variables = sys.env.toList.filterNot((name, _) => isOfTerminal(name)).sorted.map((name, value) => s"$name=$value")
    ObjectCache.key((List(sys.props("java.home"), sys.props("java.io.tmpdir")) ++ place ++ jars ++ variables).map(_.getBytes(UTF_8))).take(24)

  private def connected(socket: Path): Option[SocketChannel] =
    if !Files.exists(socket) then None
    else
      val channel = SocketChannel.open(StandardProtocolFamily.UNIX)
      try
        channel.connect(UnixDomainSocketAddress.of(socket)): Unit
        Some(channel)
      catch case _: IOException =>
        channel.close()
        None

  /** Whether another command has just started this server. */
  private def isStarting(socket: Path): Boolean =
    try System.currentTimeMillis() - Files.getLastModifiedTime(lockOf(socket)).toMillis < millisForStart
    catch case _: IOException => false

  private def start(socket: Path): Unit =
    Files.write(lockOf(socket), Array.emptyByteArray)
    val java = Path.of(sys.props("java.home"), "bin", "java").toString
    val shared = archive.toList.map(file => s"-XX:SharedArchiveFile=$file")
    // Ctrl+C and the end of the terminal are for the command, not for the server. The shell ends at once, because Java
    // takes 0.3 seconds longer to end while a process that it has started still runs.
    val command = List("/bin/sh", "-c", "trap '' HUP INT QUIT TSTP TTIN TTOU; \"$@\" &", "jez", java, "-XX:+IgnoreUnrecognizedVMOptions") ++ shared ++
      List("-Xlog:disable", "-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=30",
        "-cp", sys.props("java.class.path"), "jez.BuildServer", socket.toString)
    ProcessBuilder(command*).redirectInput(File("/dev/null"))
      .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start(): Unit

  // How the two talk. Both are always the same version.

  private def request(channel: SocketChannel, args: List[String]): Option[Answer] =
    val output = DataOutputStream(BufferedOutputStream(Channels.newOutputStream(channel)))
    writeAll(output, args)(writeText(output, _))
    output.flush()
    val input = DataInputStream(BufferedInputStream(Channels.newInputStream(channel)))
    if input.readBoolean() then Some(readAnswer(input)) else None

  private def writeText(output: DataOutputStream, text: String): Unit = writeBytes(output, text.getBytes(UTF_8))

  private def writeBytes(output: DataOutputStream, bytes: Array[Byte]): Unit =
    output.writeInt(bytes.length)
    output.write(bytes)

  private def writeAll[A](output: DataOutputStream, all: List[A])(write: A => Unit): Unit =
    output.writeInt(all.length)
    all.foreach(write)

  private def readBytes(input: DataInputStream): Array[Byte] =
    val length = input.readInt()
    val bytes = input.readNBytes(length)
    if bytes.length < length then throw EOFException()
    bytes

  private def readText(input: DataInputStream): String = String(readBytes(input), UTF_8)

  private def readAll[A](input: DataInputStream)(read: => A): List[A] = List.fill(input.readInt())(read)

  private def writeAnswer(output: DataOutputStream, answer: Answer): Unit =
    writeAll(output, answer.output) { (isError, bytes) =>
      output.writeBoolean(isError)
      writeBytes(output, bytes)
    }
    output.writeInt(answer.status)
    answer.next match
      case None => output.writeByte(0)
      case Some(Next.Run(executable, arguments)) =>
        output.writeByte(1)
        writeText(output, executable.toString)
        writeAll(output, arguments)(writeText(output, _))
      case Some(Next.RunTests(executable, tests, folder, settings)) =>
        output.writeByte(2)
        writeText(output, executable.toString)
        writeAll(output, tests) { (test, index) =>
          writeText(output, test.name)
          writeText(output, test.text)
          writeAll(output, test.path)(writeText(output, _))
          writeText(output, test.file)
          output.writeBoolean(test.hasInputs)
          output.writeBoolean(test.isSimulated)
          output.writeInt(index)
        }
        writeText(output, folder.toString)
        output.writeBoolean(settings.isSequential)
        output.writeInt(settings.runs)
        writeAll(output, settings.seed.toList)(output.writeLong(_))

  private def readAnswer(input: DataInputStream): Answer =
    val output = readAll(input)((input.readBoolean(), readBytes(input)))
    val status = input.readInt()
    val next = input.readByte() match
      case 0 => None
      case 1 => Some(Next.Run(Path.of(readText(input)), readAll(input)(readText(input))))
      case _ =>
        val executable = Path.of(readText(input))
        val tests = readAll(input)((Test(readText(input), readText(input), readAll(input)(readText(input)), readText(input), input.readBoolean(), input.readBoolean()), input.readInt()))
        Some(Next.RunTests(executable, tests, Path.of(readText(input)), TestRunner.Settings(input.readBoolean(), input.readInt(), readAll(input)(input.readLong()).headOption)))
    Answer(output, status, next)

  // The server

  def main(args: Array[String]): Unit =
    val socket = Path.of(args.head)
    val lock = FileChannel.open(lockOf(socket), CREATE, WRITE)
    if lock.tryLock() != null then
      // What is still there belongs to one that couldn't delete it.
      Files.deleteIfExists(socket): Unit
      Using.resource(ServerSocketChannel.open(StandardProtocolFamily.UNIX)) { server =>
        server.bind(UnixDomainSocketAddress.of(socket)): Unit
        try serve(server, socket)
        finally
          Files.deleteIfExists(socket): Unit
          Files.deleteIfExists(lockOf(socket)): Unit
      }
    // Even if a thread still waits for a command that doesn't go on.
    sys.exit(0)

  private def lockOf(socket: Path): Path = socket.resolveSibling(socket.getFileName.toString.stripSuffix(".sock") + ".lock")

  private def serve(server: ServerSocketChannel, socket: Path): Unit =
    val selector = Selector.open()
    server.configureBlocking(false)
    server.register(selector, SelectionKey.OP_ACCEPT)
    val isBusy = AtomicBoolean(true)
    @volatile var isOver = false
    // Something has asked for the end while there was work, which comes first.
    @volatile var isEnding = false
    var isRested = false
    var lastUse = System.nanoTime()
    def work(action: => Boolean): Unit =
      val thread = Thread(null, () =>
        try if !action then isOver = true
        catch case _: Throwable => isOver = true
        finally
          isBusy.set(false)
          if isOver || isEnding then selector.wakeup(): Unit
      , "jez", 1L << 29)
      thread.setDaemon(true)
      thread.start()
    work {
      prepare()
      endOthers(socket)
      true
    }
    while !isOver && (!isEnding || isBusy.get) do
      val left = minutesIdle * 60000 - (System.nanoTime() - lastUse) / 1000000
      selector.select(if isRested then left.max(1) else millisUntilRest)
      selector.selectedKeys.clear()
      val channel = server.accept()
      if channel != null then
        channel.configureBlocking(true)
        lastUse = System.nanoTime()
        isRested = false
        // One compiler works on one program at a time.
        if !isBusy.compareAndSet(false, true) then refuse(channel)
        else work(answer(channel))
      else if !isOver && !isBusy.get then
        if !isRested then
          isRested = true
          System.gc()
          val runtime = Runtime.getRuntime
          if runtime.totalMemory - runtime.freeMemory > mostMemory then isOver = true
        else if System.nanoTime() - lastUse >= minutesIdle * 60000 * 1000000 then isOver = true
      try Files.setLastModifiedTime(lockOf(socket), FileTime.from(Instant.now())): Unit
      catch case _: IOException => isEnding = true // `stop` or somebody else has deleted it

  /** Compiles a small program, so that the library is checked and Java has loaded everything. */
  private def prepare(): Unit =
    val executable = Files.createTempFile("jez-server", "")
    try Compiler().compile("start.jez", "fn main(): Unit = print(\"\")\n", BuildMode.Development, executable, Packages.none, Nil): Unit
    finally Files.deleteIfExists(executable): Unit

  private def refuse(channel: SocketChannel): Unit =
    try Using.resource(channel)(_ => Channels.newOutputStream(channel).write(0))
    catch case _: IOException => ()

  /** Returns whether the server can go on. */
  private def answer(channel: SocketChannel): Boolean = Using.resource(channel) { _ =>
    val args =
      val input = DataInputStream(BufferedInputStream(Channels.newInputStream(channel)))
      readAll(input)(readText(input))
    if args.isEmpty then false
    else
      var next = Option.empty[Next]
      val parts = mutable.ListBuffer.empty[(Boolean, Array[Byte])]
      try
        val status = printing(parts)(Main.command(args, isServer = true, { found => next = Some(found); 0 }))
        val output = DataOutputStream(BufferedOutputStream(Channels.newOutputStream(channel)))
        output.writeBoolean(true)
        writeAnswer(output, Answer(parts.toList, status, next))
        output.flush()
        Library.forgetOld()
        true
      catch case _: Throwable =>
        // Nobody else deletes it if the command is gone. It does the work itself if it isn't.
        next.foreach {
          case Next.Run(executable, _)            => Files.deleteIfExists(executable)
          case Next.RunTests(executable, _, _, _) => Files.deleteIfExists(executable)
        }
        // The state of the compiler could be broken.
        false
  }

  /** Collects what `action` prints. */
  private def printing(parts: mutable.ListBuffer[(Boolean, Array[Byte])])(action: => Int): Int =
    def stream(isError: Boolean) =
      val bytes = new OutputStream:
        override def write(byte: Int): Unit = write(Array(byte.toByte), 0, 1)
        override def write(all: Array[Byte], from: Int, count: Int): Unit =
          if count > 0 then parts.synchronized(parts += isError -> all.slice(from, from + count)): Unit
      PrintStream(bytes, true, UTF_8)
    Console.withOut(stream(false))(Console.withErr(stream(true))(action))

  private def sockets(folder: Path): List[Path] = Using.resource(Files.list(folder))(_.iterator.asScala.filter(_.toString.endsWith(".sock")).toList)

  /** Each server takes memory, so those that were used last stay. */
  private def endOthers(own: Path): Unit =
    try
      def lastUse(socket: Path) = try Files.getLastModifiedTime(lockOf(socket)).toMillis catch case _: IOException => 0L
      sockets(own.getParent).filter(_ != own).sortBy(-lastUse(_)).drop(mostServers - 1).foreach(stop)
    catch case NonFatal(_) => ()

  /** A server that has no time to read this sees that its lock is gone. */
  private def stop(socket: Path): Unit =
    try
      Files.deleteIfExists(lockOf(socket)): Unit
      connected(socket) match
        case Some(channel) => Using.resource(channel)(_ => Channels.newOutputStream(channel).write(new Array[Byte](4)))
        // The server was killed.
        case None => Files.deleteIfExists(socket): Unit
    catch case _: IOException => ()
