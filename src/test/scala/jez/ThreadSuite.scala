package jez

import java.nio.file.Files

import jez.llvm.Threads
import jez.lower.BuildMode

/** Runs the `main` of a program in eight threads at once, which all use the same
  * values outside of functions. Nothing is printed if all is right.
  */
class ThreadSuite extends munit.FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")

  /** Returns the output, the errors and the status. */
  private def runCopies(source: String, threads: Threads, mode: BuildMode, options: List[String] = Nil): (String, String, Int) =
    assume(!Platform.isWindows || !options.exists(_.startsWith("-fsanitize")), "MinGW has no sanitizers")
    val folder = Files.createTempDirectory("jez-threads")
    val copies = folder.resolve("copies.c")
    val (executable, output, errors) = (folder.resolve("program"), folder.resolve("output"), folder.resolve("errors"))
    try
      Files.write(copies, getClass.getResourceAsStream("/jez/copies.c").readAllBytes())
      val compiler = Compiler(checkMemory = mode == BuildMode.Development, options = copies.toString :: options, threads = threads)
      compiler.compile("test.jez", source, mode, executable, Packages.none).left.foreach(problems => fail("\n" + problems))
      val status = ProcessBuilder(executable.toString).directory(folder.toFile).redirectOutput(output.toFile).redirectError(errors.toFile).start().waitFor()
      (Files.readString(output), Files.readString(errors), status)
    finally
      Files.list(folder).forEach(Files.delete(_))
      Files.delete(folder)

  private def testCopies(name: String, source: String): Unit =
    for threads <- List(Threads.Several, Threads.AllShared) do
      test(s"$name ($threads)") {
        for mode <- BuildMode.values do assertEquals(runCopies(source, threads, mode), ("8 copies\n", "", 0), mode)
      }
      test(s"$name has no races ($threads)") {
        assertEquals(runCopies(source, threads, BuildMode.Release, List("-fsanitize=thread")), ("8 copies\n", "", 0))
      }

  testCopies(
    "shared collections",
    """class Tree(vl name: String, vl left: Tree+, vl right: Tree+) {
      |  fn size: Int = 1 + left.map(t => t.size).getOrElse(0) + right.map(t => t.size).getOrElse(0)
      |}
      |fn grown(depth: Int): Tree+ = if (depth == 0) None else Some(Tree("node $depth", grown(depth - 1), grown(depth - 1)))
      |
      |vl words = "one two three four five".split(" ")
      |vl tree = grown(8)
      |vl counts = Map("a" -> Vector(1, 2), "b" -> Vector(3))
      |vl sorted = SortedMap(3 -> "c", 1 -> "a", 2 -> "b")
      |vl names = Set("x", "y", "z")
      |vl greet = (name: String) => "Hello, $name! ${words[0]}"
      |
      |fn check(isRight: Bool, what: String): Unit = if (!isRight) print("wrong: $what")
      |
      |fn main(): Unit = {
      |  mt trees = Vector[Tree+]()
      |  for (i : 1 to 300) {
      |    vl more = words.append("six $i")
      |    check(more.size == 6 && words.size == 5, "words")
      |    check(more[5] == "six $i", "added")
      |    vl changed = counts.updated("a", counts["a"].append(i))
      |    check(changed["a"] == Vector(1, 2, i) && counts["a"] == Vector(1, 2), "counts")
      |    vl later = sorted.updated(i + 3, words[i % 5])
      |    check(later[i + 3] == words[i % 5] && sorted.size == 3, "sorted")
      |    check(names.contains("x") && !names.contains(words[1]), "names")
      |    check(greet("$i") == "Hello, $i! one", "greet")
      |    check(tree.map(t => t.size).getOrElse(0) == 255, "tree")
      |    trees = trees.append(tree)
      |    vl first = words[0]
      |    check(first + "!" == "one!" && first == "one", "text")
      |  }
      |  check(trees.size == 300, "trees")
      |}
      |""".stripMargin
  )

  testCopies(
    "data of each thread",
    """vl start = (1 to 50).map(i => "item $i")
      |
      |fn main(): Unit = {
      |  mt all = start
      |  vl counts = MtMap[String, Int]()
      |  for (round : 1 to 200) {
      |    all = all.map(text => text + "." )
      |    for (text : all) counts[text] = text.size + round
      |    if (round % 20 == 0) all = start
      |  }
      |  if (counts.size != 1000) print("wrong: ${counts.size}")
      |  if (all != start) print("wrong: $all")
      |}
      |""".stripMargin
  )

  testCopies(
    "random numbers",
    """import jez.random.Random
      |
      |fn main(): Unit = {
      |  mt sum = 0
      |  for (i : 1 to 20000) sum += Random.int(1 to 6)
      |  if (sum < 65000 || sum > 75000) print("wrong: $sum")
      |  if (Random(5).int(1 to 1000000) != Random(5).int(1 to 1000000)) print("wrong: seed")
      |}
      |""".stripMargin
  )

  testCopies(
    "time zones and files",
    """import jez.time.*
      |import jez.io.File
      |
      |vl names = "Europe/Warsaw America/New_York Asia/Tokyo Australia/Sydney Europe/London Asia/Kolkata".split(" ")
      |
      |fn main(): Unit =
      |  for (i : 1 to 40) {
      |    for (name : names) {
      |      vl noon = DateTime(Date(2026, 7, i % 28 + 1), Time(12, 0)).in(Zone(name))
      |      if (!"$noon".contains(name)) print("wrong: $noon")
      |    }
      |    vl found = "${File("missing $i").read()}"
      |    if (!found.contains("No such file")) print("wrong: $found")
      |  }
      |""".stripMargin
  )

  test("a race is found") {
    val source = """vl numbers = Array(1, 2, 3)
                   |fn main(): Unit = for (i : 1 to 1000) numbers[0] = numbers[0] + 1
                   |""".stripMargin
    val (_, errors, status) = runCopies(source, Threads.Several, BuildMode.Release, List("-fsanitize=thread"))
    assert(errors.contains("data race"), errors)
    assertNotEquals(status, 0)
  }

  /** Returns the output and the most memory that the program had at once, in megabytes. */
  private def runMeasured(source: String): (String, Long) =
    val folder = Files.createTempDirectory("jez-threads")
    val (measure, executable, output) = (folder.resolve("measure.c"), folder.resolve("program"), folder.resolve("output"))
    try
      Files.writeString(
        measure,
        // Linux counts what the process had before it became this program, for 'getrusage', but not for 'VmHWM'.
        """#include <stdio.h>
          |#ifdef _WIN32
          |#include <windows.h>
          |#include <psapi.h>
          |#else
          |#include <sys/resource.h>
          |#endif
          |__attribute__((destructor)) static void show_most_memory(void) {
          |  long kilobytes = 0;
          |#ifdef __APPLE__
          |  struct rusage usage;
          |  getrusage(RUSAGE_SELF, &usage);
          |  kilobytes = usage.ru_maxrss / 1024;
          |#elif defined _WIN32
          |  PROCESS_MEMORY_COUNTERS usage;
          |  GetProcessMemoryInfo(GetCurrentProcess(), &usage, sizeof usage);
          |  kilobytes = (long)(usage.PeakWorkingSetSize / 1024);
          |#else
          |  char line[256];
          |  FILE *status = fopen("/proc/self/status", "r");
          |  while (status != NULL && fgets(line, sizeof line, status) != NULL && sscanf(line, "VmHWM: %ld", &kilobytes) != 1) {}
          |  if (kilobytes == 0) kilobytes = 1L << 40;
          |#endif
          |  fprintf(stderr, "%ld", kilobytes / 1024);
          |}
          |""".stripMargin
      )
      val errors = folder.resolve("errors")
      val compiler = Compiler(options = List(measure.toString), threads = Threads.Several)
      compiler.compile("test.jez", source, BuildMode.Release, executable, Packages.none).left.foreach(problems => fail("\n" + problems))
      val status = ProcessBuilder(executable.toString).redirectOutput(output.toFile).redirectError(errors.toFile).start().waitFor()
      assertEquals(status, 0, Files.readString(errors))
      (Files.readString(output), Files.readString(errors).toLong)
    finally
      Files.list(folder).forEach(Files.delete(_))
      Files.delete(folder)

  // Each of these creates more than 1 GB in one thread and frees it in another one.
  for (name, body, result) <- List(
      ("texts of parallel work", """for (i : 0 until 200) n += numbers.parallel.map(x => "number $x").size""", "40000000"),
      ("records of parallel work", "for (i : 0 until 200) n += numbers.parallel.map(x => Node(x, None)).size", "40000000"),
      (
        "a Shared that one thread fills and another one empties",
        """vl shared = Shared(Box(Vector[String]()))
          |  for (i : 0 until 200) {
          |    vl filling = Future(shared.use { box => box.texts = (0 until 200000).toVector.map(x => "number $x") })
          |    filling.await()
          |    n += shared.use { box => { vl size = box.texts.size; box.texts = Vector[String](); size } }
          |  }""".stripMargin,
        "40000000"
      ),
      (
        "a list that another thread frees one by one",
        """vl shared = Shared(Chain(None))
          |  for (i : 0 until 400) {
          |    vl filling = Future(shared.use { chain => {
          |      mt first: Node+ = None
          |      for (x : 0 until 100000) first = Some(Node(x, first))
          |      chain.first = first
          |    } })
          |    filling.await()
          |    for (k : 0 until 100000) shared.use { chain => chain.first = chain.first.flatMap(one => one.next) }
          |    if (shared.use(chain => chain.first.isEmpty)) n += 1
          |  }""".stripMargin,
        "400"
      )
    )
  do
    test(s"memory stays the same: $name") {
      val source =
        s"""class Node(vl number: Int, vl next: Node+)
           |class Box(mt texts: Vector[String])
           |class Chain(mt first: Node+)
           |fn main(): Unit = {
           |  vl numbers = (0 until 200000).toVector
           |  mt n = 0
           |  $body
           |  print(n)
           |}
           |""".stripMargin
      val (output, megabytes) = runMeasured(source)
      assertEquals(output, result + "\n")
      assert(megabytes < 200, s"$megabytes MB")
    }
