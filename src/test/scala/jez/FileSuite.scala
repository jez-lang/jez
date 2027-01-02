package jez

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import jez.lower.BuildMode

/** `jez.io`. */
class FileSuite extends ProgramChecks:

  private val folder = FunFixture[Path](
    _ => Files.createTempDirectory("jez-files"),
    folder => Using.resource(Files.walk(folder))(_.iterator.asScala.toList).reverse.foreach(Files.delete(_))
  )

  /** Runs the code in `main` with a function that gives the path of a file in the folder. */
  private def testFiles(name: String, body: String)(before: Path => Unit)(expected: String*)(after: Path => Unit)(using munit.Location): Unit =
    folder.test(name) { folder =>
      val source = s"import jez.io.*\nfn at(name: String): String = \"${Platform.written(folder)}/$$name\"\n$body"
      for mode <- BuildMode.values do
        before(folder)
        val outcome = run(source, mode)
        assertEquals(outcome.copy(output = outcome.output.replace(Platform.written(folder), "...")), Outcome(0, lines(expected), ""), mode)
        after(folder)
    }

  private val show = "fn show[T](result: Result[T, Error]): Unit = result match { case Ok(value) => print(\"ok $value\"); case Err(e) => print(e.message) }\n"

  testFiles(
    "a file is copied",
    """fn copy(): Result[Unit, Error] = {
      |  vl text = File(at("a")).read()?
      |  File(at("b")).write(text)?
      |  Ok(())
      |}
      |fn main(): Unit = print(copy().isOk)""".stripMargin
  )(folder => Files.writeString(folder.resolve("a"), "żółw\r\n\u0000🐢"): Unit)("true") { folder =>
    assertEquals(Files.readString(folder.resolve("b")), "żółw\r\n\u0000🐢")
  }

  testFiles(
    "'write' replaces the whole file, and 'append' adds to it",
    s"""${show}fn main(): Unit = {
       |  vl file = File(at("a"))
       |  show(file.read())
       |  for (i : 1 to 3) show(file.write("$$i,"))
       |  show(file.read())
       |  show(file.append("x"))
       |  show(file.appendBytes("y".toBytes))
       |  show(file.read())
       |  show(file.writeBytes(Bytes()))
       |  show(file.read())
       |  print(file.path == Path(at("a")))
       |}""".stripMargin
  ) { folder =>
    Files.writeString(folder.resolve("real"), "old")
    if !Platform.isWindows then Files.setPosixFilePermissions(folder.resolve("real"), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")): Unit
    Files.deleteIfExists(folder.resolve("a"))
    Files.createSymbolicLink(folder.resolve("a"), folder.resolve("real")): Unit
  }("ok old", "ok ()", "ok ()", "ok ()", "ok 3,", "ok ()", "ok ()", "ok 3,xy", "ok ()", "ok ", "true") { folder =>
    // The link and the permissions stay, and no draft is left.
    assert(Files.isSymbolicLink(folder.resolve("a")))
    if !Platform.isWindows then assertEquals(java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve("real"))), "rwx------")
    assertEquals(folder.toFile.list.toList.sorted, List("a", "real"))
  }

  testFiles(
    "errors say which file and why",
    s"""${show}fn main(): Unit = {
       |  show(File(at("none")).read())
       |  show(File("$${at("none")}/x").write("a"))
       |  show(File(at("")).read())
       |  show(File(at("")).write("a"))
       |  show(File(at("bytes")).read())
       |  show(File("").read())
       |  show(File("$${at("bytes")}\\u0000x").read().mapErr(e => e).map(_.size))
       |}""".stripMargin
  )(folder => Files.write(folder.resolve("bytes"), Array[Byte](97, -1)): Unit)(
    "can't read '.../none': No such file or directory",
    "can't write '.../none/x': No such file or directory",
    "can't read '.../': Is a directory",
    "can't write '.../': Is a directory",
    "can't read '.../bytes': it is not text in UTF-8",
    "can't read '': No such file or directory",
    "can't read '.../bytes\u0000x': No such file or directory"
  )(_ => ())

  testProgram(
    "paths",
    """import jez.io.Path
      |fn all(p: Path): String = "${p.normal} ${p.name} ${p.stem} ${p.ending} ${p.parent} ${p.withEnding("z")} ${p.withEnding("")} ${p.isAbsolute} ${p.parts}"
      |fn main(): Unit = {
      |  for (p : List[Path]("a//b/../c.tar.gz", "/", "", ".", "..", ".profile", "/x", "x.", "a/b/")) print(all(p))
      |  print(List(Path("/a/../../b").normal, Path("../x/../..").normal, Path("a/..").normal))
      |  print(List(Path("a") / "b", Path("a/") / "b", Path("a") / "/b", Path("") / "b", Path("a") / "", Path("/") / "b"))
      |  print(List("a/b", "ab", "a/../b", "a", "/a/b", "a/b/../../c").map(p => Path(p).isIn("a")))
      |  print(List(Path("a/b/c").from("./a"), Path("a").from("a"), Path("b").from("a"), Path("/a/b").from("/"), Path("../a").from("."), Path("../a").from("..")))
      |  vl name = "x"
      |  vl chosen: Path = if (name.isEmpty) "none" else name
      |  print("$chosen ${chosen == Path("x")} ${List(Path("b"), Path("a")).sorted}")
      |}""".stripMargin
  )(
    "a/c.tar.gz c.tar.gz c.tar Some(gz) Some(a/b/..) a/b/../c.tar.z a/b/../c.tar false Vector(a, b, .., c.tar.gz)",
    "/   None None / / true Vector()", ".   None None   false Vector()", ". . . None None . . false Vector(.)", ".. .. .. None None .. .. false Vector(..)",
    ".profile .profile .profile None None .profile.z .profile false Vector(.profile)", "/x x x None Some(/) /x.z /x true Vector(x)",
    "x. x. x Some() None x.z x false Vector(x.)", "a/b b b None Some(a) a/b.z a/b false Vector(a, b)",
    "List(/b, ../.., .)", "List(a/b, a/b, /b, b, a, /b)", "List(true, false, false, true, false, false)",
    "List(Some(b/c), Some(.), None, Some(a/b), None, Some(a))", "x true List(a, b)"
  )

  testFiles(
    "folders, copies and streams",
    s"""${show}fn main(): Unit = {
       |  vl root = Folder(at("root"))
       |  vl deep = root.folder("a/b")
       |  show(deep.create())
       |  show(deep.create())
       |  show(deep.file("x.txt").write("one\\ntwo\\r\\nżółw"))
       |  show(deep.file("x.txt").lines().toVector())
       |  show(root.file("z").writeBytes((0 until 300000).toVector.map(i => (i % 251).toByte)))
       |  show(root.file("z").stream().toVector().map(all => (all.map(_.size), all.flatMap(p => p).size)))
       |  show(root.file("z").copyTo(root.path / "y"))
       |  show(root.file("y").readBytes().map(b => b == root.file("z").readBytes().getOrElse(Bytes())))
       |  show(root.file("y").moveTo(deep.path / "y"))
       |  show(root.walk().map(p => p.from(root.path).getOrElse(p)).toVector())
       |  show(root.walk().take(1).toVector().map(all => all.size))
       |  show(root.files().map(all => all.map(f => f.path.name)))
       |  show(root.folders().map(all => all.map(f => f.path.name)))
       |  show(root.file("z").info().map(i => (i.kind, i.size, i.permissions % 512 >= 256)))
       |  print("$${root.file("a").exists} $${root.folder("a").exists} $${root.file("none").exists} $${root.file("z").exists}")
       |  show(root.folder("a").delete())
       |  show(root.file("a").delete())
       |  show(root.folder("z").deleteAll())
       |  show(root.file("none").copyTo(root.path / "z"))
       |  show(root.file("z").copyTo(root.path / "a"))
       |  show(root.file("none").moveTo(root.path / "z"))
       |  show(root.folder("none").entries())
       |  show(root.folder("none").walk().toVector())
       |  show(root.file("z").lines().toVector())
       |  show(root.folder("z/q").create())
       |  show(root.deleteAll())
       |  print(root.exists)
       |}""".stripMargin
  ) { folder =>
    // Links lead out of the folder, and to a folder above. Nothing goes through them.
    Files.createDirectories(folder.resolve("root/a"))
    Files.writeString(folder.resolve("keep"), "k")
    Files.deleteIfExists(folder.resolve("root/a/up"))
    Files.createSymbolicLink(folder.resolve("root/a/up"), folder): Unit
  }(
    "ok ()", "ok ()", "ok ()", "ok Vector(one, two, żółw)", "ok ()", "ok (Vector(65536, 65536, 65536, 65536, 37856), 300000)", "ok ()", "ok true", "ok ()",
    "ok Vector(a, a/b, a/b/x.txt, a/b/y, a/up, z)", "ok 1", "ok Vector(z)", "ok Vector(a)", "ok (File, 300000, true)", "false true false true",
    "can't delete '.../root/a': Directory not empty", "can't delete '.../root/a': Is a directory", "can't delete '.../root/z': Not a directory",
    "can't read '.../root/none': No such file or directory", "can't write '.../root/a': Is a directory",
    "can't move '.../root/none' to '.../root/z': No such file or directory", "can't read '.../root/none': No such file or directory",
    "can't read '.../root/none': No such file or directory", "a line is not a text in UTF-8", "can't create '.../root/z/q': Not a directory", "ok ()", "false"
  )(folder => assertEquals(Files.readString(folder.resolve("keep")), "k"))

  testFiles(
    "temporary files and folders are deleted, also if the work is cancelled or stops",
    s"""import jez.time.*
       |${show}fn main(): Unit = {
       |  vl kept = Shared(MtVector[Path]())
       |  show(Folder.temporary(f => { kept.use(k => k.add(f.path)); f.folder("a/b").create()?; f.file("a/x").write("1")?; f.file("a/x").read() }))
       |  show(File.temporary(f => { kept.use(k => k.add(f.path)); f.write("abc")?; f.read() }))
       |  show(File.temporary(f => { kept.use(k => k.add(f.path)); File("/no/such").read() }))
       |  vl long = Future { Folder.temporary(f => { kept.use(k => k.add(f.path)); f.file("x").write("1")?; sleep(1.minutes); Ok(1) }) }
       |  while (kept.use(k => k.size) < 4) sleep(5.milliseconds)
       |  sleep(50.milliseconds)
       |  long.cancel()
       |  sleep(200.milliseconds)
       |  print(within(20.milliseconds) { File.temporary(f => { kept.use(k => k.add(f.path)); sleep(1.minutes); Ok(1) }) }.isErr)
       |  fn left(): Vector[Bool] = kept.use(k => k.toVector).map(p => File(p).exists || Folder(p).exists)
       |  // On Windows, a scanner for viruses can hold a new file for a while.
       |  vl waiting = Stopwatch()
       |  while (left().exists(x => x) && waiting.elapsed < 5.seconds) sleep(20.milliseconds)
       |  print(left())
       |}""".stripMargin
  )(_ => ())("ok 1", "ok abc", "can't read '/no/such': No such file or directory", "true", "Vector(false, false, false, false, false)")(_ => ())

  testFiles(
    "a path or a file where a table is read and written",
    s"""import jez.json.*
       |record Row(id: Int, name: String)
       |${show}fn main(): Unit = {
       |  vl place = Folder(at("t"))
       |  show(place.create())
       |  vl rows = Vector(Row(1, "a"), Row(2, "b")).toDataset
       |  show(rows.writeCsv(place.path / "a.csv"))
       |  show(rows.writeJsonl(place.file("a.jsonl")))
       |  vl path = place.path / "a.csv"
       |  show(Dataset.readCsv[Row](path).map(d => d.size))
       |  show(Dataset.readCsv[Row](path.text).map(d => d.size))
       |  show(Dataset.readJsonl[Row](place.file("a.jsonl").path).map(d => d.size))
       |  show(place.file("a.json").write("{\\"id\\": 3, \\"name\\": \\"c\\"}"))
       |  show(Json.load[Row](place.path / "a.json").mapErr(e => e).map(r => r.id))
       |  show(place.deleteAll())
       |}""".stripMargin
  )(_ => ())("ok ()", "ok ()", "ok ()", "ok 2", "ok 2", "ok 2", "ok ()", "ok 3", "ok ()")(_ => ())

  folder.test("a temporary folder is deleted if the program stops") { folder =>
    val source = s"import jez.io.*\nfn main(): Unit = {\n  vl _ = Folder.temporary(f => { File(\"${Platform.written(folder)}/last\").write(f.path.text)?; f.file(\"x\").write(\"1\")?; print(Array(1)[f.path.text.size]); Ok(1) })\n}\n"
    for mode <- BuildMode.values do
      assertEquals(run(source, mode).status, 1)
      assert(!Files.exists(Path.of(Files.readString(folder.resolve("last")))))
  }

  test("a file larger than the buffer is read whole") {
    val file = Files.createTempFile("jez", ".txt")
    try
      Files.writeString(file, "ab\n" * 100000)
      val source = s"import jez.io.*\nfn main(): Unit = File(\"${Platform.written(file)}\").read() match { case Ok(text) => print(text.split(\"\\n\").size); case Err(e) => print(e.message) }"
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, "100001\n", ""))
    finally Files.delete(file)
  }

  // The output of the test is a file, which Linux would otherwise open a second time.
  testProgram(
    "what is written to /dev/stdout keeps its place between other output",
    """import jez.io.File
      |fn main(): Unit = {
      |  vl out = File("/dev/stdout")
      |  print("first line")
      |  print(out.write("a\n"))
      |  print(out.write("b\n"))
      |  print("last")
      |}""".stripMargin
  )("first line", "a", "Ok(())", "b", "Ok(())", "last")

  private def testErrors(source: String, expected: String*)(using munit.Location): Unit =
    test(s"error: $source") {
      val executable = Files.createTempFile("jez-test", "")
      try
        val errors = Compiler().compile("test.jez", source, BuildMode.Development, executable).left.getOrElse("")
        assertEquals(errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
      finally Files.deleteIfExists(executable): Unit
    }

  testErrors("fn main(): Unit = print(File(\"a\").path)", "test.jez:1:25: 'File' is not defined")
  testErrors(
    "import jez.io.{Files, _file_size, _file_read as r}\nfn main(): Unit = ()",
    "test.jez:1:16: the package 'jez.io' has no 'Files'",
    "test.jez:1:23: '_file_size' is private in the package 'jez.io'",
    "test.jez:1:35: '_file_read' is private in the package 'jez.io'"
  )
  testErrors("import jez.io.*\nfn main(): Unit = { _file_text(); Folder(1) }", "test.jez:2:21: '_file_text' is not defined", "test.jez:2:42: expected Path, found Int")
  testErrors("import jez.io.File\nrecord File(n: Int)\nfn main(): Unit = ()", "test.jez:1:15: 'File' is already defined in this file")
  testErrors("fn _file_text(): Int = 1\nrecord File(n: Int)\nfn main(): Unit = print(File(_file_text()))", "")
  testErrors(
    "import jez.io.File\nfn main(): Unit = File(\"a\") match { case File(p) => print(p) }",
    "test.jez:2:42: 'File' can't be taken apart, because it isn't a record or a case. Write 'case x: File'"
  )

  testFiles(
    "permissions",
    s"""${show}fn main(): Unit = {
       |  vl file = File(at("a"))
       |  for (p : List("r--r--r--", "444", "0666", "rw", "999", "xwr------", "0o644", "-644")) show(file.setPermissions(p))
       |  show(file.setPermissions("444"))
       |  show(file.info().map(i => i.permissionText.contains("w")))
       |  show(file.setPermissions("666"))
       |  show(file.info().map(i => "$${i.permissionText} $${i.permissions}"))
       |  show(File(at("none")).setPermissions("644"))
       |  show(Folder(at(".")).setPermissions("rwx------"))
       |}""".stripMargin
  )(folder => Files.writeString(folder.resolve("a"), "x"): Unit)(
    List("ok ()", "ok ()", "ok ()") ++ List("rw", "999", "xwr------", "0o644", "-644").map(one => s"can't change the permissions of '.../a': '$one' should look like 'rwxr-xr-x' or '755'") ++
      List("ok ()", "ok false", "ok ()", "ok rw-rw-rw- 438", "can't change the permissions of '.../none': No such file or directory", "ok ()")*
  )(_ => ())

  testFiles(
    "every permission",
    s"""${show}fn main(): Unit = show(File(at("a")).setPermissions("rwxr-x--x").map(_ => File(at("a")).info().map(i => i.permissionText).getOrElse("")))""".stripMargin
  )(folder => Files.writeString(folder.resolve("a"), "x"): Unit)(if Platform.isWindows then "ok rw-rw-rw-" else "ok rwxr-x--x")(_ => ())

  testFiles(
    "locks between Futures",
    s"""import jez.time.*
       |${show}fn main(): Unit = {
       |  vl lock = File(at("lock"))
       |  vl file = File(at("a"))
       |  show(lock.locked(() => {
       |    vl other = Future { lock.locked(() => Ok(1), 20.milliseconds).mapErr(e => e.message) }
       |    Ok(other.await())
       |  }))
       |  vl all = (1 to 8).map(i => Future { lock.locked(() => {
       |    vl before = file.read()?
       |    sleep(2.milliseconds)
       |    file.write("$$before$$i")
       |  }) })
       |  print(all.map(a => a.await()).count(a => a.isOk))
       |  show(file.read().map(t => t.size))
       |  show(lock.locked(() => file.read().flatMap(t => File(at("none")).read())))
       |  show(lock.locked(() => Ok("free again"), Duration.zero))
       |  show(File(at("none/lock")).locked(() => Ok(1)))
       |}""".stripMargin
  )(folder => Files.writeString(folder.resolve("a"), "x"): Unit)(
    "ok Err(can't lock '.../lock': something else still has it after PT0.02S)", "8", "ok 9", "can't read '.../none': No such file or directory", "ok free again", "can't lock '.../none/lock': No such file or directory"
  )(folder => assertEquals(Files.size(folder.resolve("lock")), 0L))

  folder.test("a lock between programs ends with the one that has it") { folder =>
    val executable = folder.resolve(s"program${Platform.programEnd}")
    val source = "import jez.io.*\nimport jez.time.*\nfn main(): Unit = print(File(\"lock\").locked(() => { print(\"has it\"); if (File(\"waits\").exists) sleep(60.seconds); Ok(1) }, 300.milliseconds).isOk)"
    Compiler().compile("test.jez", source, BuildMode.Development, executable, Packages.none).left.foreach(fail(_))
    def start() = ProcessBuilder(executable.toString).directory(folder.toFile).redirectErrorStream(true).start()
    Files.writeString(folder.resolve("waits"), "")
    val first = start()
    assertEquals(first.inputReader.readLine, "has it")
    assertEquals(start().inputReader.lines.toList.asScala.toList, List("false"))
    Files.delete(folder.resolve("waits"))
    first.destroyForcibly().waitFor()
    assertEquals(start().inputReader.lines.toList.asScala.toList, List("has it", "true"))
  }
