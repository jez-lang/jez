package jez

import java.nio.file.attribute.FileTime
import java.nio.file.{Files, Path}
import java.time.Instant
import java.time.temporal.ChronoUnit.DAYS

import scala.util.Using

import jez.core.{Expr, Function, Program, Type}
import jez.llvm.{Clang, ObjectCache}
import jez.lower.BuildMode

/** The compiled C files that builds share. */
class ObjectCacheSuite extends munit.FunSuite:

  // One of them compiles all the C code twice, which is slow on a busy computer.
  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")

  private val folder = FunFixture[Path](
    setup = _ => Files.createTempDirectory("jez-cache"),
    teardown = folder => Using.resource(Files.walk(folder))(_.sorted(java.util.Comparator.reverseOrder).forEach(Files.delete(_)))
  )

  private val key = ObjectCache.key(List("a".getBytes))
  private val content = Array.tabulate[Byte](1000)(_.toByte)

  private def files(folder: Path): List[Path] = Using.resource(Files.list(folder))(_.toArray(Array.ofDim[Path](_)).toList.sorted).filterNot(_.endsWith("cleaned"))

  test("keys differ for parts that only look the same together") {
    assertNotEquals(ObjectCache.key(List("ab".getBytes, "c".getBytes)), ObjectCache.key(List("a".getBytes, "bc".getBytes)))
  }

  folder.test("a file comes back as it was") { folder =>
    val cache = ObjectCache(folder.resolve("new/folder"))
    assertEquals(cache.get(key), None)
    cache.put(key, content)
    assertEquals(cache.get(key).map(_.toList), Some(content.toList))
    assertEquals(files(folder.resolve("new/folder")).length, 1)
  }

  folder.test("damaged files count as missing") { folder =>
    val cache = ObjectCache(folder)
    cache.put(key, content)
    val file = files(folder).head
    val bytes = Files.readAllBytes(file)
    for damaged <- List(bytes.updated(500, 77.toByte), bytes.take(600), bytes.take(10), Array.empty[Byte]) do
      Files.write(file, damaged)
      assertEquals(cache.get(key), None)
  }

  folder.test("only our files that nothing used for a month go away") { folder =>
    var now = Instant.now().minus(40, DAYS)
    val cache = ObjectCache(folder, now = () => now)
    val keys = List("used", "old", "new").map(name => ObjectCache.key(List(name.getBytes)))
    val other = Files.createFile(folder.resolve("notes.txt"))
    keys.take(2).foreach(cache.put(_, content))
    for file <- files(folder) do Files.setLastModifiedTime(file, FileTime.from(now))
    now = Instant.now()
    assert(cache.get(keys.head).isDefined)
    cache.put(keys.last, content)
    assertEquals(keys.map(cache.get(_).isDefined), List(true, false, true))
    assert(Files.exists(other))
  }

  folder.test("the folder is cleaned once a day, and after a mistake of the clock") { folder =>
    var now = Instant.now()
    val cache = ObjectCache(folder, now = () => now)
    def key(name: String) = ObjectCache.key(List(name.getBytes))
    /** Whether an old file goes away when somebody stores another one. */
    def cleans(): Boolean =
      cache.put(key("old"), content)
      val old = folder.resolve(s"${key("old")}.o")
      Files.setLastModifiedTime(old, FileTime.from(now.minus(40, DAYS)))
      // Another build has an object of its own for the same folder.
      ObjectCache(folder, now = () => now).put(key("new"), content)
      !Files.exists(old)
    assertEquals(cleans(), false)
    for (hours, expected) <- List(23 -> false, 2 -> true, 1 -> false, -72 -> true) do
      now = now.plus(hours, java.time.temporal.ChronoUnit.HOURS)
      // The first `put` of a new day cleans before the file is old, so that one comes first here.
      val marker = Files.getLastModifiedTime(folder.resolve("cleaned"))
      val was = cleans()
      assertEquals(was || Files.getLastModifiedTime(folder.resolve("cleaned")) != marker, expected, hours)
  }

  test("a part depends on the folders that it includes") {
    val files = Map(
      "a/a.c" -> "#include \"a.h\"\n#include <stdio.h>\n",
      "a/a.h" -> "// include \"b/b.c\"\n",
      "b/b.c" -> "  #  include \"c/c.h\"\n",
      "c/c.h" -> "",
      "d/d.c" -> "#include \"../a/a.h\"\n",
      "e/e.c" -> "#define NAME \"c/c.h\"\n#include NAME\n"
    ).view.mapValues(_.getBytes).toMap
    def used(text: String) = Clang.usedBy(text.getBytes, files).map(_._1)
    assertEquals(used("#include \"a/a.c\"\n"), List("a/a.c", "a/a.h"))
    assertEquals(used("#include \"b/b.c\"\n"), List("b/b.c", "c/c.h"))
    assertEquals(used("int x;\n"), Nil)
    assertEquals(used("#include \"e/e.c\"\n"), List("c/c.h", "e/e.c"))
    // This one can lead to any other.
    assertEquals(used("#include \"d/d.c\"\n"), files.keys.toList.sorted)
  }

  folder.test("a large program is compiled once, until it changes") { folder =>
    def program(result: Int) = Program(
      Function("start", Nil, Type.Int64, Expr.IntConst(result)) :: List.tabulate(6000)(i => Function(s"other$i", Nil, Type.Int64, Expr.IntConst(i))),
      "start"
    )
    val executable = folder.resolve("program")
    val cache = folder.resolve("cache")
    for (result, kept) <- List(42 -> 1, 42 -> 1, 43 -> 2, 42 -> 2) do
      assertEquals(Compiler(Clang(cache = Some(ObjectCache(cache)))).compile(program(result), executable), Right(()))
      assertEquals(ProcessBuilder(executable.toString).start().waitFor(), result)
      assertEquals(files(cache.resolve("programs")).length, kept)
  }

  folder.test("a change of a large program compiles only the parts that differ") { folder =>
    val source =
      """enum Shape {
        |  case Circle(radius: Double)
        |  case Box(name: String, sides: List[Int])
        |}
        |vl kept = Shared(MtSet("a"))
        |fn shapes(n: Int): Vector[Shape] = (1 to n).toVector.map(i => if (i % 2 == 0) Circle(i.toDouble) else Box("box $i", List(i, i + 1)))
        |fn total(all: Vector[Shape]): Int = all.map(one => one match {
        |  case Circle(radius)  => radius.toInt
        |  case Box(name, more) => name.size + more.sum
        |}).sum
        |fn main(): Unit = {
        |  vl task = Future { total(shapes(10)) }
        |  kept.use(set => set.add("b"))
        |  print("${task.await()} ${kept.use(set => set.size)} ${shapes(3)}")
        |}
        |""".stripMargin
    val executable = folder.resolve("program")
    val cache = folder.resolve("cache")
    def build(source: String, mode: BuildMode = BuildMode.Development): (String, Int) =
      val before = if Files.exists(cache.resolve("programs")) then files(cache.resolve("programs")).toSet else Set.empty
      assertEquals(Compiler(Clang(cache = Some(ObjectCache(cache)), splitsFrom = 0), checkMemory = true).compile("a.jez", source, mode, executable), Right(()))
      val process = ProcessBuilder(executable.toString).redirectErrorStream(true).start()
      (String(process.getInputStream.readAllBytes(), "UTF-8").trim, (files(cache.resolve("programs")).toSet -- before).size)
    val shown = "Vector(Box(box 1, List(1, 2)), Circle(2.0), Box(box 3, List(3, 4)))"
    val (output, all) = build(source)
    assertEquals(output, s"110 2 $shown")
    assert(all >= 4, all)
    assertEquals(build(source), (output, 0))
    // A line above moves the places in messages, and a new text the numbers of the others.
    for (changed, expected) <- List(
        source.replace("name.size", "name.size * 2") -> s"135 2 $shown",
        source.replace("fn main", "fn unused(): Unit = print(\"new\")\n\nfn main") -> output
      ) do
      val (result, compiled) = build(changed)
      assertEquals(result, expected)
      assert(compiled < all, s"$compiled of $all")
    // A release build stays whole.
    assertEquals(build(source, BuildMode.Release)._1, output)
  }

  folder.test("builds work without a usable folder, and use one that works") { folder =>
    val program = Program(List(Function("start", Nil, Type.Int64, Expr.IntConst(42))), "start")
    val executable = folder.resolve("program")
    val unusable = Files.createFile(folder.resolve("file"))
    val cache = folder.resolve("cache")
    for place <- List(unusable, cache, cache) do
      assertEquals(Compiler(Clang(cache = Some(ObjectCache(place)))).compile(program, executable), Right(()))
      assertEquals(ProcessBuilder(executable.toString).start().waitFor(), 42)
    assertEquals(files(cache).length, 1)
  }
