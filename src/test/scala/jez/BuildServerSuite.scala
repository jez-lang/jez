package jez

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

import scala.concurrent.{Await, Future}
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Runs the command itself, as only that asks a server. */
class BuildServerSuite extends munit.FunSuite:
  override def munitIgnore: Boolean = Platform.isWindows

  /** Each command starts Java and compiles the runtime, next to other suites. */
  override val munitTimeout: Duration = 5.minutes

  private val jars = List(classOf[BuildServerSuite], Main.getClass, classOf[Option[?]], classOf[scala.deriving.Mirror])
    .map(one => Path.of(one.getProtectionDomain.getCodeSource.getLocation.toURI).toString).distinct

  // The name of a socket can't be long.
  private val place = FunFixture[Path](
    setup = _ => Files.createTempDirectory(Path.of("/tmp"), "jez").toRealPath(),
    teardown = { folder =>
      jez(folder, "stop"): Unit
      Using.resource(Files.walk(folder))(_.iterator.asScala.toList).reverse.foreach(Files.deleteIfExists(_))
    }
  )

  private def jez(folder: Path, args: String*): (Int, String) = jezWith(folder, Map.empty, "")(args*)

  /** Returns the status and all output. */
  private def jezWith(folder: Path, variables: Map[String, String], input: String)(args: String*): (Int, String) =
    val here = Files.createDirectories(folder.resolve("work"))
    // Without an archive of Java, no server starts.
    val archive = Files.write(folder.resolve("archive"), Array.emptyByteArray)
    val command = List(Path.of(sys.props("java.home"), "bin", "java").toString, "-XX:TieredStopAtLevel=1", s"-Djez.archive=$archive",
      "-Xshare:auto", "-Xlog:disable", "-cp", jars.mkString(java.io.File.pathSeparator), "jez.Main") ++ args
    val builder = ProcessBuilder(command*).directory(here.toFile).redirectErrorStream(true)
    builder.environment.remove("CI")
    builder.environment.remove("JEZ_SERVER")
    builder.environment.put("JEZ_CACHE", folder.resolve("cache").toString)
    variables.foreach(builder.environment.put(_, _))
    val process = builder.start()
    Using.resource(process.getOutputStream)(_.write(input.getBytes(UTF_8)))
    val output = String(process.getInputStream.readAllBytes(), UTF_8)
    assert(process.waitFor(120, TimeUnit.SECONDS))
    (process.exitValue, output)

  private def write(folder: Path, name: String, text: String): Unit =
    val file = folder.resolve("work").resolve(name)
    Files.createDirectories(file.getParent)
    Files.writeString(file, text): Unit

  private def servers(folder: Path): List[String] =
    val all = folder.resolve("cache").resolve("servers")
    if !Files.isDirectory(all) then Nil
    else Using.resource(Files.list(all))(_.iterator.asScala.map(_.getFileName.toString).filter(_.endsWith(".sock")).toList)

  /** Starts a server, and waits until it is done with its own program. */
  private def start(folder: Path): Unit =
    write(folder, "start.jez", "fn main(): Unit = print(1)\n")
    assertEquals(jez(folder, "check", "start.jez"), (0, ""))
    val end = System.nanoTime() + 120_000_000_000L
    while !isUsed(folder) do
      assert(System.nanoTime() < end, "no server answers")
      Thread.sleep(100)

  /** Whether a server answers a command, which changes the time of its lock. */
  private def isUsed(folder: Path): Boolean =
    val all = folder.resolve("cache").resolve("servers")
    def times = Using.resource(Files.list(all))(_.iterator.asScala.filter(_.toString.endsWith(".lock")).map(Files.getLastModifiedTime(_)).toList)
    servers(folder).nonEmpty && {
      val before = times
      jez(folder, "check", "start.jez") == (0, "") && times != before
    }

  place.test("a program, its input, its errors and its status") { folder =>
    start(folder)
    write(folder, "a.jez", "fn main(args: Array[String]): Unit = {\n  print(args.size)\n  for (line : input()) print(line)\n  print(1 / (args.size - 2))\n}\n")
    def both(input: String)(args: String*) =
      val result = jezWith(folder, Map.empty, input)(args*)
      assertEquals(result, jezWith(folder, Map("JEZ_SERVER" -> "off"), input)(args*))
      result
    val (status, output) = both("hello\n")("run", "a.jez", "x", "--release")
    assertEquals(status, 1)
    assert(output.startsWith("2\nhello\n") && output.contains("zero"), output)
    write(folder, "a.jez", "fn main(): Unit = prnt(1)\n")
    assert(both("")("run", "a.jez")._2.contains("'prnt' is not defined"))
    write(folder, "a.jez", "@test(\"one\")\nfn one(): Unit = check(1 == 1)\n@test(\"two\")\nfn two(): Unit = check(1 == 2)\nfn main(): Unit = print(1)\n")
    val (failed, tests) = both("")("test", "a.jez")
    assertEquals(failed, 1)
    assert(tests.contains("1 passed, 1 failed"), tests)
    assertEquals(servers(folder).length, 1)
  }

  place.test("changed files, also of a native package") { folder =>
    start(folder)
    def native(number: Int): Unit =
      write(folder, "tally/project.jp", "name = tally\nversion = 1.0.0\nnative = 1\n")
      write(folder, "tally/src/tally.jez", s"fn tally(): Int = _tally() + $number\nprivate fn _tally(): Int = _native(\"local\")\n")
      write(folder, "tally/src/tally.c", s"#include \"jez.h\"\nint32_t jez_tally(void) { return $number; }\n")
    write(folder, "shop/project.jp", "name = shop\nmain = src/main.jez\ndependencies { tally { folder = ../tally } }\n")
    write(folder, "shop/src/main.jez", "import tally.tally\nfn main(): Unit = print(tally())\n")
    for number <- 1 to 3 do
      native(number * 1000)
      assertEquals(jez(folder, "run", "shop/src/main.jez"), (0, s"${number * 2000}\n"))
  }

  place.test("who gets no server, and the end of all") { folder =>
    write(folder, "a.jez", "fn main(): Unit = print(1)\n")
    for variables <- List(Map("JEZ_SERVER" -> "off"), Map("CI" -> "true")) do
      assertEquals(jezWith(folder, variables, "")("run", "a.jez"), (0, "1\n"))
      assertEquals(servers(folder), Nil)
    start(folder)
    // Another environment gets a server of its own.
    assertEquals(jezWith(folder, Map("CPATH" -> "/nowhere"), "")("run", "a.jez"), (0, "1\n"))
    val end = System.nanoTime() + 120_000_000_000L
    while servers(folder).length < 2 && System.nanoTime() < end do Thread.sleep(50)
    assertEquals(servers(folder).length, 2)
    assertEquals(jez(folder, "stop"), (0, ""))
    while servers(folder).nonEmpty && System.nanoTime() < end do Thread.sleep(50)
    assertEquals(servers(folder), Nil)
  }

  place.test("a server that still has work ends too") { folder =>
    write(folder, "a.jez", "fn main(): Unit = print(1)\n")
    // The server starts at the beginning of the command.
    val command = Future(jez(folder, "run", "a.jez"))
    val end = System.nanoTime() + 60_000_000_000L
    def pause(): Unit =
      assert(System.nanoTime() < end, "the server doesn't end")
      Thread.sleep(5)
    while servers(folder).isEmpty do pause()
    // It now compiles a program of its own. It sleeps until something has asked it to end.
    val server = Using.resource(ProcessHandle.allProcesses)(_.iterator.asScala.find { one =>
      val line = one.info.commandLine.orElse("")
      line.contains("jez.BuildServer") && line.contains(folder.toString)
    }).get
    def signal(name: String) = assertEquals(ProcessBuilder("kill", s"-$name", server.pid.toString).start().waitFor(), 0)
    signal("STOP")
    try assertEquals(jez(folder, "stop"), (0, ""))
    finally signal("CONT")
    while server.isAlive do pause()
    assertEquals(Await.result(command, 2.minutes), (0, "1\n"))
    assertEquals(servers(folder), Nil)
  }
