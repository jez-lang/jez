package jez

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import jez.lower.BuildMode
import jez.typed.{BrokenPackage, Library}

/** Packages that use C and private declarations of the library. */
class NativePackageSuite extends munit.FunSuite:

  private val place = FunFixture[Path](
    setup = _ => Files.createTempDirectory("jez-native").toRealPath(),
    teardown = folder => Using.resource(Files.walk(folder))(_.iterator.asScala.toList).reverse.foreach(Platform.delete)
  )

  private def write(folder: Path, name: String, text: String): Unit =
    Files.createDirectories(folder.resolve(name).getParent)
    Files.writeString(folder.resolve(name), text): Unit

  private def modules(folder: Path, name: String = "shop"): Either[String, Modules] =
    Project.read(folder.resolve(name)).flatMap(project => Dependencies(project, GitCache(folder.resolve("cache"), false), "").modules()).left.map(_.replace(s"$folder/", ""))

  /** What the program prints, or the errors. */
  private def run(folder: Path): String = modules(folder).flatMap { modules =>
    val main = folder.resolve("shop/src/main.jez")
    val executable = folder.resolve("program")
    Compiler(checkMemory = true, verifies = true).compile("main.jez", Files.readString(main), BuildMode.Development, executable, modules.files(withTests = false)).map { _ =>
      val process = ProcessBuilder(executable.toString).redirectErrorStream(true).start()
      val output = String(process.getInputStream.readAllBytes(), UTF_8).trim
      process.waitFor()
      output
    }
  }.merge

  private def tally(folder: Path, name: String = "tally", version: Int = 1): Unit =
    write(folder, s"$name/project.jp", s"name = tally\nversion = 1.0.0\nnative = $version\n")
    write(folder, s"$name/src/tally.jez", "import jez.json.Json\n\nrecord Tally(_all: Array[Int]) {\n  fn sum: Int = _tally_sum(_all)\n}\nfn tally(all: Int*): Tally = {\n  mt room = _room[Int](0)\n  for (one : all) _push(room, one)\n  Tally(room)\n}\nfn shout(text: String): String = _tally_shout(text)\n\nprivate fn _tally_sum(all: Array[Int]): Int = _native(\"local\")\nprivate fn _tally_shout(text: String): String = _native(\"local\")\n")
    write(folder, s"$name/src/tally.c", "#include \"jez.h\"\n#include \"parts/shout.c\"\n\nint32_t jez_tally_sum(const Array *all) {\n  int32_t sum = 0;\n  for (int32_t i = 0; i < all->length; i++) sum += ((const int32_t *)(all + 1))[i];\n  return sum;\n}\n")
    write(folder, s"$name/src/parts/shout.c", "Text *jez_tally_shout(const Text *text) {\n  jez_begin_text();\n  put(text->bytes, (size_t)text->length);\n  put_char('!');\n  return jez_end_text();\n}\n")

  private def shop(folder: Path, code: String, dependencies: String = "count { folder = ../tally }"): Unit =
    write(folder, "shop/project.jp", s"name = shop\ndependencies { $dependencies }\n")
    write(folder, "shop/src/main.jez", code)

  place.test("a package with C") { folder =>
    tally(folder)
    shop(folder, "import count.*\n\nfn main(): Unit = print(\"${tally(1, 2, 3).sum} ${shout(\"hé\")}\")\n")
    assertEquals(run(folder), "6 hé!")
    // Another version of the files is another package.
    write(folder, "tally/src/parts/shout.c", Files.readString(folder.resolve("tally/src/parts/shout.c")).replace("'!'", "'?'"))
    assertEquals(run(folder), "6 hé?")
    // The program itself still can't use what is private.
    shop(folder, "import count.*\n\nfn main(): Unit = print(tally(1)._all)\n")
    assert(run(folder).contains("Tally has no field or method '_all'") || run(folder).contains("_all"), run(folder))
    shop(folder, "import count.tele\n\nfn main(): Unit = ()\n")
    assertEquals(Dependencies.shown(run(folder)).linesIterator.next(), "main.jez:1:14: the package 'tally' has no 'tele'")
  }

  place.test("a check doesn't read the code in C") { folder =>
    tally(folder)
    shop(folder, "import count.*\n\nfn main(): Unit = print(tally(1, 2).sum)\n")
    val inC = folder.resolve("tally/src/tally.c")
    assume(!Platform.isWindows, "Java can't take the right to read away there")
    Files.setPosixFilePermissions(inC, java.util.Set.of())
    assume(!Files.isReadable(inC), "root can read everything")
    val main = folder.resolve("shop/src/main.jez")
    assertEquals(modules(folder).flatMap(all => Compiler().check("main.jez", Files.readString(main), all.files(withTests = false), Nil)), Right(()))
  }

  place.test("mistakes in a package") { folder =>
    tally(folder)
    shop(folder, "import count.*\n\nfn main(): Unit = print(broken())\n")
    write(folder, "tally/src/more.jez", "fn broken(): Int = \"a\"\n")
    val message = intercept[BrokenPackage](run(folder)).getMessage
    assert(message.contains("tally/src/more.jez:1:20: "), message)
    write(folder, "tally/src/more.jez", "import other.*\nfn broken(): Int = 1\n")
    assertEquals(Dependencies.shown(intercept[BrokenPackage](run(folder)).getMessage), "'tally' imports 'other', which isn't a package of the library")
  }

  place.test("trying a broken package again and again keeps nothing of it") { folder =>
    tally(folder)
    shop(folder, "import count.*\n\nfn main(): Unit = print(other())\n")
    // Other suites can read and give up packages at the same time, so this only looks at the files of this one.
    def kept = Library.readSources.groupBy(_.name).map { (name, all) =>
      if name.endsWith("tally/src/again.jez") then all.length else if name.contains("polynomial") then all.length - 1 else 0
    }.sum
    def failure(text: String): String =
      write(folder, "tally/src/again.jez", text)
      val message = intercept[BrokenPackage](run(folder)).getMessage
      Library.forgetOld()
      message
    assert(run(folder).contains("other"), run(folder))
    // Two that can't be parsed, one of them after another file, and one with a mistake in a type. The last one has a
    // mistake that only shows when a program uses the function, so its one version stays like one without mistakes.
    for (text, expected) <- List("fn broken(\n" + " " * 10000 -> 0, "import jez.math.polynomial.*\nfn other(: Int = 1\n" -> 0, "fn other(a: Nothing2): Int = 1\n" -> 0, "fn other(): Int = \"a\"\n" -> 1) do
      val first = failure(text)
      assert(first.contains("tally/src/again.jez:"), first)
      for _ <- 1 to 30 do assertEquals(failure(text), first)
      assert(kept <= expected, text.take(40))
    // The repaired package works, and its places are right.
    write(folder, "tally/src/again.jez", "fn other(): Int = 12\n")
    assertEquals(run(folder), "12")
    assert(Library.readSources.sliding(2).forall(pair => pair.head.next <= pair.last.start))
  }

  place.test("a compiler that goes on for long keeps no more and no more") { folder =>
    val projects = List("one", "two").map(folder.resolve)
    val packages = List("math.polynomial", "math.complex", "logging", "units", "graph", "text", "regex", "time", "net")
    for project <- projects do tally(project)
    def kept: (Int, Int, Int) =
      val own = Library.readSources.filter(_.name.contains("tally/src/"))
      (own.length, own.map(_.text.length).sum, Library.readSources.last.next)
    def edit(number: Int): Unit =
      val project = projects(number % 2)
      val imports = (0 until packages.length).filter(bit => (number * 37 >> bit & 1) == 1).map(bit => s"import jez.${packages(bit)}.*\n").mkString
      shop(project, s"import count.*\n${imports}\nfn main(): Unit = print(edited())\n")
      val code = if number % 3 == 0 then "fn edited(: Int = 1\n" else s"fn edited(): Int = $number\n"
      write(project, "tally/src/edited.jez", s"// ${"x" * (number % 50 * 200)}\n$code")
      val main = project.resolve("shop/src/main.jez")
      try assertEquals(modules(project).flatMap(all => Compiler().check("main.jez", Files.readString(main), all.files(withTests = false), Nil)), Right(()))
      catch case _: BrokenPackage => assertEquals(number % 3, 0)
      Library.forgetOld()
    (1 to 50).foreach(edit)
    val before = kept
    (51 to 200).foreach(edit)
    val after = kept
    assert(after._1 <= before._1 + 4 && after._2 < 200000 && after._3 < before._3 + 200000, s"$before, $after")
  }

  place.test("what a native package can't have") { folder =>
    def problem(text: String): String =
      write(folder, "a/project.jp", s"name = a\n$text\n")
      Project.read(folder.resolve("a")).fold(_.linesIterator.next().replaceAll(".*project.jp", "project.jp"), _ => "")
    assertEquals(problem("native = 1\nmain = src/a.jez"), "project.jp:3:8: a native package can't have 'main'")
    assertEquals(problem("native = 1\ndependencies { b = \"1.0\" }"), "project.jp:3:14: a native package can't have 'dependencies'")
    assertEquals(problem("native = yes"), "project.jp:2:10: this needs the version of the native interface, as in 'native = 1'")
    tally(folder, version = 99)
    shop(folder, "fn main(): Unit = ()\n")
    assert(modules(folder).left.toOption.get.contains("'tally' 1.0.0 needs version 99 of the native interface, and this jez has 1 and 2. Use another version of either"))
    tally(folder)
    tally(folder, "other")
    shop(folder, "fn main(): Unit = ()\n", "a { folder = ../tally }, b { folder = ../other }")
    assert(modules(folder).left.toOption.get.contains("a program can only have one version of 'tally', because it is a native package"))
  }

  test("where native packages can come from") {
    val right = List("https://github.com/jez-lang/postgres", "git@github.com:jez-lang/avro", "ssh://git@github.com/jez-lang/avro", "file:///home/ann/avro")
    val wrong = List("https://github.com/ann/avro", "https://github.com/jez-lang2/avro", "https://github.com.example.org/jez-lang/avro", "https://example.org/github.com/jez-lang/avro", "https://github.com/jez-lang/../ann/avro", "https://ann@github.com/jez-lang/avro")
    assertEquals((right ++ wrong).filter(Dependencies.isTrusted), right)
    // Anybody can write one with 'c = 1', but the user has to trust it.
    def project(text: String) = Project.parse(Path.of("/a"), text).toOption.get
    val zip = project("name = zip\nc = 1")
    val needed = Dependencies.distrust(project("name = shop\nallow-c = [\"https://a.b/c.git\"]"), zip, "https://a.b/zip")
    assert(needed.get.endsWith("add this to the project.jp of your project: allow-c = [\"https://a.b/c\", \"https://a.b/zip\"]"), needed)
    for allowed <- List(project("name = shop\nallow-c = [\"https://a.b/zip\"]") -> "https://a.b/zip", project("name = shop") -> "file:///zip") do
      assertEquals(Dependencies.distrust(allowed._1, zip, allowed._2), None)
    assertEquals(Dependencies.distrust(project("name = shop"), project("name = plain"), "https://a.b/plain"), None)
    def problem(text: String) = Project.parse(Path.of("/a"), text).left.toOption.get.message
    assertEquals(problem("name = jez-zip\nc = 1"), "a project with C can't have a name that starts with 'jez', because such names in C belong to jez")
    assertEquals(problem("name = a\nallow-c = yes"), "'allow-c' needs the addresses of packages, as in 'allow-c = [\"https://github.com/ann/zip\"]'")
    assertEquals(problem("name = a\nc = 1\nnative = 1"), "a native package can't have 'c'")
  }

  /** A project that isn't a part of the library, with functions in C. */
  private def zip(folder: Path, code: String, inC: String, more: String = ""): Unit =
    write(folder, "zip/project.jp", s"name = zip-it\nc = 1\n$more")
    write(folder, "zip/src/zip.jez", code)
    write(folder, "zip/src/zip.c", "#include <stdlib.h>\n#include \"jez-c.h\"\n" + inC)

  place.test("functions in C of others") { folder =>
    zip(folder, """import jez.native.Handle
        |
        |class Counter(private vl _at: Handle) {
        |  fn next(by: Int): Long = add(_at, by)
        |  fn stop(): Unit = _at.close()
        |  fn isEmpty: Bool = _at.isEmpty
        |}
        |fn counter(start: Long): Counter = Counter(open(start))
        |private fn open(start: Long): Handle = _native
        |private fn add(counter: Handle, by: Int): Long = _native
        |fn sum(all: Vector[Double], isHalf: Bool): Double = _native
        |fn twice(all: Vector[Int]): Vector[Int] = _native
        |fn reversed(all: Vector[Byte]): Vector[Byte] = _native
        |fn greet(name: String): String = _native
        |fn narrow(x: Float): Float = _native
        |fn say(): Unit = _native
        |fn broken(): Vector[Long] = _native
        |""".stripMargin, """#include <stdio.h>
        |#include <string.h>
        |typedef struct { int64_t at; } Counter;
        |static void end(void *value) { printf("ended at %lld\\n", (long long)((Counter *)value)->at); fflush(stdout); free(value); }
        |JezNewHandle *zip_it_open(int64_t start) {
        |  if (start < 0) return NULL;
        |  Counter *made = malloc(sizeof(Counter));
        |  made->at = start;
        |  return jez_c_new_handle(made, end);
        |}
        |int64_t zip_it_add(const JezHandle *counter, int32_t by) {
        |  Counter *found = jez_c_handle_value(counter);
        |  if (found == NULL) jez_c_fail("the counter is closed");
        |  return found->at += by;
        |}
        |double zip_it_sum(const JezVector *all, bool is_half) {
        |  const double *at = jez_c_vector_start(all);
        |  double sum = 0;
        |  for (int64_t i = 0; i < jez_c_vector_size(all); i++) sum += at[i];
        |  return is_half ? sum / 2 : sum;
        |}
        |JezNewVector *zip_it_twice(const JezVector *all) {
        |  int64_t size = jez_c_vector_size(all);
        |  JezNewVector *made = jez_c_new_vector(size, sizeof(int32_t));
        |  int32_t *to = jez_c_new_vector_start(made);
        |  for (int64_t i = 0; i < size; i++) to[i] = 2 * ((const int32_t *)jez_c_vector_start(all))[i];
        |  return made;
        |}
        |JezNewVector *zip_it_reversed(const JezVector *all) {
        |  int64_t size = jez_c_vector_size(all);
        |  JezNewVector *made = jez_c_new_vector(size, 1);
        |  for (int64_t i = 0; i < size; i++) ((int8_t *)jez_c_new_vector_start(made))[i] = ((const int8_t *)jez_c_vector_start(all))[size - 1 - i];
        |  return made;
        |}
        |JezText *zip_it_greet(const JezText *name) {
        |  char *copy = jez_c_text_to_c(name);
        |  char all[100];
        |  int size = snprintf(all, sizeof all, "Hi %s, %lld\\xff", copy, (long long)jez_c_text_size(name));
        |  free(copy);
        |  return jez_c_new_text(all, size);
        |}
        |float zip_it_narrow(float x) { return x / 2; }
        |void zip_it_say(void) { fputs("said\\n", stdout); fflush(stdout); }
        |JezNewVector *zip_it_broken(void) { return jez_c_new_vector(4, 4); }
        |""".stripMargin.replace("\\\\", "\\"))
    val needed = "zip { folder = ../zip }"
    shop(folder, """import zip.*
        |fn main(): Unit = {
        |  vl one = counter(5L)
        |  one.next(1)
        |  vl last = one.next(2)
        |  print("$last ${sum(Vector(1.5, 2.5), true)} ${sum(Vector(), false)} ${twice(Vector(1, -2, 3))} ${twice(Vector())}")
        |  print("${reversed(Vector(1, 2, 3))} ${greet("żuk")} ${narrow(3.0f)} ${counter(-1L).isEmpty}")
        |  say()
        |  one.stop()
        |  print(one.isEmpty)
        |  counter(1L).next(1)
        |  print("done")
        |}""".stripMargin, needed)
    assertEquals(run(folder), "8 2.0 0.0 Vector(2, -4, 6) Vector()\nVector(3, 2, 1) Hi żuk, 4\ufffd 1.5 true\nsaid\nended at 8\ntrue\nended at 2\ndone")
    shop(folder, "import zip.*\nfn main(): Unit = {\n  vl one = counter(1L)\n  one.stop()\n  print(one.next(1))\n}", needed)
    assert(run(folder).startsWith("ended at 1\nthe counter is closed"), run(folder))
    shop(folder, "import zip.*\nfn main(): Unit = print(broken())", needed)
    assert(run(folder).contains("C returned a vector whose elements have another size"), run(folder))
    // Two threads can't use one.
    shop(folder, "import zip.*\nfn main(): Unit = {\n  vl one = counter(1L)\n  vl work = Future { one.next(1) }\n  print(one.next(1) + work.await())\n}", needed)
    assert(run(folder).contains("can change"), run(folder))
  }

  place.test("what is wrong with a function in C") { folder =>
    def problem(code: String, inC: String = "", more: String = "") =
      zip(folder, code, inC, more)
      shop(folder, "import zip.*\nfn main(): Unit = print(f(1))", "zip { folder = ../zip }")
      run(folder)
    def says(code: String, message: String) = assert(problem(code).contains(message), problem(code))
    says("fn f(x: Short): Int = _native", "a function in C can't get a value of the type Short. It knows Int,")
    says("fn f(x: Int): Int+ = _native", "a function in C can't return a value of the type")
    says("fn f[T](x: T): Int = _native", "a function in C has no type parameters")
    says("fn f(x: Int): Vector[String] = _native", "can't return a value of the type Vector[String]")
    // Another type in C, and no such function.
    assert(problem("fn f(x: Int): Int = _native", "int64_t zip_it_f(int32_t x) { return x; }").contains("conflicting types for 'zip_it_f'"), problem("fn f(x: Int): Int = _native", "int64_t zip_it_f(int32_t x) { return x; }"))
    val missing = problem("fn f(x: Int): Int = _native", "")
    assert(missing.contains("no file in C of 'zip-it' has this function: int32_t zip_it_f(int32_t);"), missing)
    // The headers of the runtime aren't for everyone.
    assert(problem("fn f(x: Int): Int = _native", "#include \"jez.h\"\nint32_t zip_it_f(int32_t x) { return x; }\n").contains("'jez.h' file not found"))
    shop(folder, "fn f(x: Int): Int = _native\nfn main(): Unit = print(f(1))", "")
    assert(run(folder).contains("only a project with 'c = 1' in its 'project.jp' can have functions in C"), run(folder))
    // A program can have its own.
    write(folder, "shop/project.jp", "name = shop\nc = 1\n")
    write(folder, "shop/src/f.c", "#include \"jez-c.h\"\nint32_t shop_f(int32_t x) { return x + 1; }\n")
    assertEquals(run(folder), "2")
    write(folder, "zip/project.jp", "name = zip\nc = 7\n")
    shop(folder, "fn main(): Unit = ()", "zip { folder = ../zip }")
    assert(modules(folder).left.toOption.get.contains("'zip' 0.1.0 needs version 7 of 'jez-c.h', and this jez has 1"), modules(folder))
  }

  place.test("the tests of a native package") { folder =>
    tally(folder)
    write(folder, "tally/test/a.jez", "import tally.*\n\n@test\nfn sums(): Unit = check(tally(1, 2).sum == 3)\n")
    val own = modules(folder, "tally").fold(fail(_), identity)
    val project = Project.read(folder.resolve("tally")).fold(fail(_), identity)
    val loaded = Loader.loadAll(own.files(withTests = true), project.files.map(_._2).distinct)
    assertEquals(Compiler().compileTests(loaded, folder.resolve("tests")).map(_.map(_.name)), Right(List("sums")))
    assertEquals(ProcessBuilder(folder.resolve("tests").toString, "0").start().waitFor(), 0)
  }

  test("without the packages") {
    def errorOf(body: String) = Compiler().check("a.jez", s"fn main(): Result[Unit, Error] = {\n  $body\n  Ok(())\n}\n", Packages.none, Nil).left.toOption.get.linesIterator.next()
    val hint = "needs the package 'avro'. Add it with 'jez add avro', and write 'import avro.*'"
    assertEquals(errorOf("Dataset.readAvro[Int](\"a\")?"), s"a.jez:2:3: 'readAvro' $hint")
    assertEquals(errorOf("List(1).toDataset.writeAvro(\"a\")?"), s"a.jez:2:3: 'writeAvro' $hint")
  }

  test("s3 and grpc have the same code for transfers") {
    assertEquals(Files.mismatch(NativePackages.folder("s3").resolve("transfer.h"), NativePackages.folder("grpc").resolve("transfer.h")), -1L)
  }

  test("all code of the packages is right") {
    for name <- NativePackages.names do Library.standard.checkAll(NativePackages.paths(name))
  }

  /** What the packages use of the library, which only they can see. If this changes, those that are already published
    * could stop to work. Then `NativePackage.versions` needs a new version, and this list the new number.
    */
  test("the native interface") {
    val file = Path.of("packages/interface-2.txt")
    // JEZ_UPDATE writes the list again.
    if sys.env.contains("JEZ_UPDATE") then Files.writeString(file, NativeInterface.show()): Unit
    else assertNoDiff(NativeInterface.show(), Files.readString(file))
  }

  /** Packages that are already published say `native = 1`, and need all of this. */
  test("version 1 of the native interface") {
    val known = NativeInterface.all
    val lines = Files.readString(Path.of("packages/interface-1.txt")).linesIterator.toList
    val lost = lines.filterNot(line => line.isEmpty || line.startsWith("#") || line.startsWith("compiler: ") || line.contains("JEZ_NATIVE") || known(line))
    assertEquals(lost, Nil)
  }
