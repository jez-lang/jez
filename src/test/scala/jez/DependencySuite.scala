package jez

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import jez.lower.BuildMode

/** Packages from folders, from Git and from the index. The repositories are folders on this computer. */
class DependencySuite extends munit.FunSuite:

  // Computers of CI can be slow, and run several suites at once.
  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")

  test("versions") {
    val sorted = List("0.9.0", "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0", "1.2.0", "1.10.0", "2.0.0")
    assertEquals(sorted.reverse.map(Version.parse(_).get).sorted.map(_.toString), sorted)
    assertEquals(List("1", "1.2", "1.2.3.4", "a.b.c", "1.2.x").flatMap(Version.parse), Nil)
    def fitting(requirement: String) =
      val found = Requirement.parse(requirement).get
      List("0.3.9", "0.4.0", "0.4.7", "0.5.0", "1.0.0", "1.2.0", "1.2.5", "1.3.0-rc.1", "1.9.0", "2.0.0").filter(text => found.fits(Version.parse(text).get)).mkString(" ")
    assertEquals(fitting("0.4"), "0.4.0 0.4.7")
    assertEquals(fitting("1"), "1.0.0 1.2.0 1.2.5 1.9.0")
    assertEquals(fitting("1.2.1"), "1.2.5 1.9.0")
    assertEquals(fitting("=1.3.0-rc.1"), "1.3.0-rc.1")
    assertEquals(List("0", "=1.2", "1.2.0-rc.1", "^1.2", "").flatMap(Requirement.parse), Nil)
    // Each version has one spelling.
    assertEquals(List("01.2.3", "1.02.3", "1.2.03", "1.0.0-", "1.0.0-rc..1", "1.0.0-.rc", "1.0.0-rc.", "1.0.0-rc.01", "1.0.0-01").flatMap(Version.parse), Nil)
    for text <- List("0.0.0", "1.0.0-0", "1.0.0-rc.0", "1.0.0-0a.-", "1.0.0-01a", "10.20.30-x-y.7") do assertEquals(Version.parse(text).map(_.toString), Some(text))
    assertEquals(List("01", "1.02", "=01.2.3").flatMap(Requirement.parse), Nil)
  }

  private final class Place(val folder: Path):
    val shop: Path = folder.resolve("shop")

    def write(name: String, text: String): Unit =
      Files.createDirectories(folder.resolve(name).getParent)
      Files.writeString(folder.resolve(name), text): Unit

    def read(name: String): String = Files.readString(folder.resolve(name))

    def url(name: String): String = s"file://${if Platform.isWindows then "/" else ""}${Platform.written(folder.resolve(name))}"

    def git(name: String, command: String*): String =
      val settings = List("-c", "user.name=a", "-c", "user.email=a@example.org", "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false", "-c", "init.defaultBranch=main")
      val process = ProcessBuilder(("git" :: settings ++ command)*).directory(folder.resolve(name).toFile).redirectErrorStream(true).start()
      val output = String(process.getInputStream.readAllBytes())
      assertEquals(process.waitFor(), 0, output)
      output.trim

    /** Publishes a version of a package. */
    def publish(name: String, version: String, code: String, dependencies: String = ""): Unit =
      val isNew = !Files.exists(folder.resolve(name))
      write(s"$name/project.jp", s"name = $name\nversion = $version\n$dependencies\n")
      write(s"$name/src/$name.jez", code)
      if isNew then git(name, "init", "--quiet"): Unit
      commit(name)
      git(name, "tag", "-a", "-m", "version", s"v$version"): Unit

    def commit(name: String): Unit =
      git(name, "add", ".")
      git(name, "commit", "--quiet", "--allow-empty", "-m", "change"): Unit

    def project(dependencies: String, code: String): Unit =
      write("shop/project.jp", s"name = shop\n$dependencies\n")
      write("shop/src/main.jez", code)

    def modules(isOffline: Boolean = false, isLocked: Boolean = false, updated: String => Boolean = _ => false, cache: String = "cache"): Either[String, Modules] =
      Project.read(shop).flatMap(project => Dependencies(project, GitCache(folder.resolve(cache), isOffline), url("index"), isLocked, updated).modules()).left.map(short)

    /** Messages without the folder of this test. */
    def short(message: String): String = message.replace(s"file:///${Platform.written(folder)}", "file://").replace(Platform.written(folder), "").replace(Platform.written(folder.toRealPath()), "")

    /** What the program prints, or the errors. */
    def run(modules: Either[String, Modules] = modules()): String =
      modules.flatMap { modules =>
        val executable = folder.resolve("program")
        val main = shop.resolve("src/main.jez")
        Compiler().compile("main.jez", Files.readString(main), BuildMode.Development, executable, modules.files(withTests = false)).map { _ =>
          val process = ProcessBuilder(executable.toString).redirectErrorStream(true).start()
          val output = String(process.getInputStream.readAllBytes()).trim
          process.waitFor()
          output
        }
      }.fold(short, identity)

    def locked: String = read("shop/project.lock").linesIterator.filter(line => line.contains("name =") || line.contains("version =")).map(_.split('=').last.trim).grouped(2).map(_.mkString(" ")).mkString(", ")

  private val place = FunFixture[Place](
    setup = _ => Place(Files.createTempDirectory("jez-packages").toRealPath()),
    teardown = place => Using.resource(Files.walk(place.folder))(_.iterator.asScala.toList).reverse.foreach(Platform.delete)
  )

  place.test("a folder") { place =>
    place.write("tools/project.jp", "name = tools\ndependencies { shop { folder = ../shop }, text { folder = ../text } }")
    place.write("tools/src/a.jez", "import inner.secret\nimport shop.shopName\nfn tool(): String = \"tool of ${shopName()} ${secret()}\"\nprivate fn hidden(): Int = 1\n")
    place.write("tools/src/inner/a.jez", "import text.shout\nfn secret(): String = shout(\"a\")\n")
    place.write("text/project.jp", "name = text")
    place.write("text/src/a.jez", "fn shout(text: String): String = \"$text!\"\n")
    place.project("dependencies.my-tools.folder = ../tools", "import `my-tools`.tool\nimport `my-tools`.inner\nfn main(): Unit = print(\"${tool()} ${inner.secret()}\")\n")
    place.write("shop/src/name.jez", "fn shopName(): String = \"shop\"\n")
    assertEquals(place.run(), "tool of shop a! a!")
    assert(!Files.exists(place.shop.resolve("project.lock")))
    // The same name twice.
    place.write("tools/src/b.jez", "record Shop(id: Int)\nfn made(): Shop = Shop(1)\n")
    place.write("shop/src/main.jez", "import `my-tools`.made\nrecord Shop(id: Int)\nfn main(): Unit = {\n  vl a: Shop = made()\n}\n")
    assertEquals(place.run().linesIterator.next(), "main.jez:4:16: expected another Shop, found Shop")
    // Only what a project names itself can be used.
    place.write("shop/src/main.jez", "import text.shout\nfn main(): Unit = print(shout(\"a\"))\n")
    assertEquals(place.run().linesIterator.next(), "main.jez:1:1: there is no package 'text'")
    place.write("shop/src/main.jez", "import `my-tools`.{hidden, other}\nfn main(): Unit = print(1)\n")
    assertEquals(place.run().linesIterator.filter(_.startsWith("main")).toList, List("main.jez:1:20: 'hidden' is private in the package 'tools'", "main.jez:1:28: the package 'tools' has no 'other'"))
  }

  place.test("a Result that nothing looks at is only an error in the project itself") { place =>
    val save = "fn save(): Result[Int, String] = Err(\"full\")\n"
    place.write("tools/project.jp", "name = tools")
    place.write("tools/src/a.jez", s"${save}fn all(): Unit = save()\nfn each[T](xs: List[T]): Unit = for (x : xs) save()\n")
    place.project("dependencies.tools.folder = ../tools", "import tools.{all, each}\nfn main(): Unit = {\n  all()\n  each(List(1))\n  print(1)\n}\n")
    assertEquals(place.run(), "1")
    place.project("dependencies.tools.folder = ../tools", "import tools.save\nfn main(): Unit = {\n  save()\n  print(1)\n}\n")
    assert(place.run().startsWith("main.jez:3:3: nothing looks at this Result"))
  }

  place.test("two tags of one version, and how the lock file is written") { place =>
    place.publish("money", "1.0.0", "fn which(): String = \"with v\"\n")
    place.write("money/src/money.jez", "fn which(): String = \"without v\"\n")
    place.commit("money")
    place.git("money", "tag", "1.0.0")
    place.git("money", "tag", "1.01.0")
    place.project(s"dependencies.money { git = \"${place.url("money")}\", version = \"1.0\" }", "import money.which\nfn main(): Unit = print(which())\n")
    assertEquals(place.run(), "with v")
    assertEquals(place.locked, "money 1.0.0")
    val lock = place.shop.resolve("project.lock")
    // Others can read it, as any other file of the project, and nothing else stays.
    if !Platform.isWindows then assertEquals(Files.getPosixFilePermissions(lock), Files.getPosixFilePermissions(place.shop.resolve("project.jp")))
    def names = Using.resource(Files.list(place.shop))(_.iterator.asScala.map(_.getFileName.toString).toList.sorted)
    assertEquals(names, List("project.jp", "project.lock", "src"))
    // What is right already isn't written again.
    val old = java.nio.file.attribute.FileTime.fromMillis(1000000000000L)
    Files.setLastModifiedTime(lock, old)
    assertEquals(place.run(), "with v")
    assertEquals(Files.getLastModifiedTime(lock), old)
    // A link stays one.
    val text = Files.readString(lock)
    Files.move(lock, place.folder.resolve("kept.lock"))
    Files.createSymbolicLink(lock, place.folder.resolve("kept.lock"))
    Files.writeString(lock, "")
    assertEquals(place.run(), "with v")
    assert(Files.isSymbolicLink(lock))
    assertEquals(place.read("kept.lock"), text)
    assertEquals(names, List("project.jp", "project.lock", "src"))
  }

  place.test("Git, with several lines of versions and a lock file") { place =>
    place.publish("money", "1.0.0", "record Amount(cents: Int)\nfn show(a: Amount): String = \"one ${a.cents}\"\n")
    place.publish("money", "1.1.0", "record Amount(cents: Int)\nfn show(a: Amount): String = \"one.one ${a.cents}\"\n")
    place.publish("money", "2.0.0", "record Amount(euros: Int)\nfn show(a: Amount): String = \"two ${a.euros}\"\n")
    place.publish("bank", "0.4.0", "import money.{Amount, show}\nfn balance(): String = show(Amount(5))\n", s"dependencies { money { git = \"${place.url("money")}.git\", version = \"1.0\" } }")
    place.project(
      s"dependencies {\n  money { git = \"${place.url("money")}/\", version = \"2.0\" }\n  bank { git = \"${place.url("bank")}\", version = \"0.4\" }\n}",
      "import money.*\nimport bank.balance\nfn main(): Unit = print(\"${show(Amount(3))}, ${balance()}\")\n"
    )
    assertEquals(place.run(), "two 3, one.one 5")
    assertEquals(place.locked, "bank 0.4.0, money 1.1.0, money 2.0.0")

    // New versions don't change anything until `jez update`.
    place.publish("money", "1.2.0", "record Amount(cents: Int)\nfn show(a: Amount): String = \"one.two ${a.cents}\"\n")
    place.publish("money", "2.1.0", "record Amount(euros: Int)\nfn show(a: Amount): String = \"two.one ${a.euros}\"\n")
    assertEquals(place.run(), "two 3, one.one 5")
    assertEquals(place.run(place.modules(isOffline = true)), "two 3, one.one 5")
    // The same on another computer.
    assertEquals(place.run(place.modules(cache = "other", isLocked = true)), "two 3, one.one 5")
    assertEquals(place.modules(isOffline = true, cache = "third").left.getOrElse("").linesIterator.next(), s"/shop/project.jp:3:3: file:///money has no version 2.0.0 any more, but project.lock names it")
    assertEquals(place.run(place.modules(updated = _ == "bank")), "two 3, one.one 5")
    assertEquals(place.run(place.modules(updated = _ == "money")), "two.one 3, one.two 5")
    assertEquals(place.locked, "bank 0.4.0, money 1.2.0, money 2.1.0")
  }

  place.test("files that a package embeds") { place =>
    place.publish("money", "0.9.0", "fn names(): String = \"\"\n")
    place.write("money/src/names/a.txt", "euro")
    place.publish("money", "1.0.0", "import jez.io.*\nfn names(): String = embedText(\"names/a.txt\")\n")
    place.project(s"dependencies.money { git = \"${place.url("money")}\", version = \"1.0\" }", "import money.names\nfn main(): Unit = print(names())\n")
    assertEquals(place.run(), "euro")
    val copies = place.folder.resolve("cache/packages")
    val copy = Using.resource(Files.list(copies))(_.iterator.asScala.toList).head
    Files.writeString(copy.resolve("src/names/a.txt"), "zloty")
    assert(place.run().startsWith("/shop/project.jp:2:1: the files of 'money' 1.0.0 aren't those that project.lock names."), place.run())
  }

  place.test("the newest version that fits all") { place =>
    for version <- List("1.0.0", "1.1.0", "1.2.0", "1.3.0-rc.1") do place.publish("money", version, s"fn version(): String = \"$version\"\n")
    val money = place.url("money")
    place.publish("bank", "1.0.0", "import money.version\nfn used(): String = version()\n", s"dependencies { money { git = \"$money\", version = \"=1.1.0\" } }")
    def using(version: String) = place.project(
      s"dependencies { money { git = \"$money\", version = \"$version\" }, bank { git = \"${place.url("bank")}\", version = \"1\" } }",
      "import money.version\nimport bank.used\nfn main(): Unit = print(\"${version()} ${used()}\")\n"
    )
    using("1.0")
    assertEquals(place.run(), "1.1.0 1.1.0")
    using("1.2")
    assertEquals(place.modules(isLocked = true).isLeft, true)
    assertEquals(place.run().linesIterator.next(), "/shop/project.jp:2:16: 'money' has no version that fits \"1.2\" and \"=1.1.0\", which this project needs at the same time")
    using("3")
    assertEquals(place.run().linesIterator.next(), "/shop/project.jp:2:16: 'money' has no version that fits \"3\". The newest one is 1.3.0-rc.1")
    place.project(s"dependencies.money { git = \"$money\", version = \"=1.3.0-rc.1\" }", "import money.version\nfn main(): Unit = print(version())\n")
    assertEquals(place.modules(isLocked = true).left.getOrElse(""), "project.lock doesn't fit project.jp, and '--locked' doesn't change it")
    assertEquals(place.run(), "1.3.0-rc.1")
    place.project("", "fn main(): Unit = print(1)\n")
    assertEquals(place.run(), "1")
    assert(!Files.exists(place.shop.resolve("project.lock")))
  }

  place.test("someone changes a version") { place =>
    place.publish("money", "1.0.0", "fn version(): String = \"a\"\n")
    place.project(s"dependencies.money { git = \"${place.url("money")}\", version = \"1.0\" }", "import money.version\nfn main(): Unit = print(version())\n")
    assertEquals(place.run(), "a")
    place.write("money/src/money.jez", "fn version(): String = \"b\"\n")
    place.commit("money")
    place.git("money", "tag", "-f", "v1.0.0")
    assertEquals(place.run(), "a")
    assertEquals(place.run(place.modules(cache = "other")).linesIterator.next(), "/shop/project.jp:2:1: the tag 'v1.0.0' of file:///money isn't the commit that project.lock names. Someone has moved it")
    val copies = place.folder.resolve("cache/packages")
    val copy = Using.resource(Files.list(copies))(_.iterator.asScala.toList).head
    Files.writeString(copy.resolve("src/money.jez"), "fn version(): String = \"c\"\n")
    assert(place.run().startsWith("/shop/project.jp:2:1: the files of 'money' 1.0.0 aren't those that project.lock names. They are in /cache/packages/"))
  }

  place.test("the index, and changes of project.jp") { place =>
    place.publish("money", "1.0.0", "fn version(): String = \"1.0.0\"\n")
    place.publish("money", "2.3.1", "fn version(): String = \"2.3.1\"\n")
    place.write("index/packages/money.conf", s"git = \"${place.url("money")}\"\ndescription = \"Amounts\"\n")
    place.git("index", "init", "--quiet")
    place.commit("index")
    place.write("tools/project.jp", "name = tools")
    place.project("# what it needs\ndependencies {\n  money = \"1.0\" # old\n}", "import money.version\nfn main(): Unit = print(version())\n")
    assertEquals(place.run(), "1.0.0")
    assert(place.read("shop/project.lock").contains("index = \"money\""))
    // The lock file has the address.
    assertEquals(place.run(place.modules(cache = "other", isOffline = false)), "1.0.0")

    def project = Project.read(place.shop).toOption.get
    val cache = GitCache(place.folder.resolve("cache"), isOffline = false)
    def entry(what: String) = ProjectEditor.entry(what, project, cache, place.url("index")).left.map(place.short)
    assertEquals(entry("money"), Right("money" -> "\"2.3\""))
    assertEquals(entry("money@1"), Right("money" -> "\"1\""))
    assertEquals(entry("money@3"), Left("file:///money has no version that fits '3'"))
    assertEquals(entry(place.url("money") + "@=1.0.0"), Right("money" -> s"{ git = \"${place.url("money")}\", version = \"=1.0.0\" }"))
    assertEquals(entry(place.folder.resolve("tools").toString).map(_._1), Right("tools"))
    assert(entry("nothing").left.getOrElse("").startsWith("the index has no package 'nothing'."))
    assertEquals(entry("No Name").left.getOrElse(""), "'No Name' is neither a folder with a project.jp, nor an address, nor a name in the index")

    place.write("index/packages/late.conf", s"git = \"${place.url("money")}\"")
    place.commit("index")
    assertEquals(entry("late"), Right("late" -> "\"2.3\""))

    def checked(names: String*) = PackageIndex.check(place.folder.resolve("index"), names.toList, cache).map(place.short)
    assertEquals(checked(), List("packages/late.conf: the package at file:///money is called 'money'"))
    assertEquals(checked("money"), Nil)
    assertEquals(checked("nothing"), List("packages/nothing.conf: there is no such file"))
    place.write("index/packages/bad.conf", "url = x")
    assertEquals(checked("bad"), List("packages/bad.conf: bad.conf:1:1: an entry of the index has no 'url'. It can have 'git' and 'description'\nurl = x\n^"))

    place.project("dependencies { late = \"1\", other = \"1\" }", "")
    assert(place.modules().left.getOrElse("").startsWith("/shop/project.jp:2:28: the index has no package 'other'."))
  }

  for (before, name, added, removed) <- List(
      ("", "a", "name = x\n\ndependencies {\n  a = \"1\"\n}\n", "name = x\n\ndependencies {\n}\n"),
      ("dependencies {}\n", "a", "name = x\ndependencies {\n  a = \"1\"\n}\n", "name = x\ndependencies {\n}\n"),
      ("dependencies {\n    b = \"2\" # c\n}\nversion = 1.0.0\n", "a", "name = x\ndependencies {\n    b = \"2\" # c\n    a = \"1\"\n}\nversion = 1.0.0\n", "name = x\ndependencies {\n    b = \"2\" # c\n}\nversion = 1.0.0\n"),
      ("dependencies { b = \"2\" }", "a", "name = x\ndependencies {\n  b = \"2\"\n  a = \"1\"\n}", "name = x\ndependencies {\n  b = \"2\"\n}"),
      ("dependencies.b = \"2\"\n", "a", "name = x\ndependencies.b = \"2\"\ndependencies.a = \"1\"\n", "name = x\ndependencies.b = \"2\"\n"),
      ("dependencies {\n  a { git = \"https://b/a\"\n    version = \"3\" }\n  b = \"2\"\n}\n", "a", "name = x\ndependencies {\n  b = \"2\"\n  a = \"1\"\n}\n", "name = x\ndependencies {\n  b = \"2\"\n}\n")
    )
  do
    test(s"add and remove: ${before.replace("\n", "; ")}") {
      def project(text: String) = Project.parse(Path.of("/project"), text).fold(error => fail(error.message + "\n" + text), identity)
      val start = project(s"name = x\n$before")
      val text = ProjectEditor.add(start, name, "\"1\"").fold(fail(_), identity)
      assertEquals(text, added)
      assertEquals(ProjectEditor.remove(project(text), name), Right(removed))
      assertEquals(ProjectEditor.remove(project(removed), name), Left(s"the project 'x' has no dependency '$name'"))
    }

  test("the form of an entry with several parts") {
    val project = Project.parse(Path.of("/project"), "name = x\n").toOption.get
    assertEquals(ProjectEditor.add(project, "a", "{ folder = \"../a\" }"), Right("name = x\n\ndependencies {\n  a { folder = \"../a\" }\n}\n"))
  }

  test("remove one of several on a line") {
    def removed(name: String) = ProjectEditor.remove(Project.parse(Path.of("/project"), "name = x\ndependencies { a = \"1\", b = \"2\", c = \"3\" }").toOption.get, name)
    assertEquals(removed("a"), Right("name = x\ndependencies { b = \"2\", c = \"3\" }"))
    assertEquals(removed("c"), Right("name = x\ndependencies { a = \"1\", b = \"2\" }"))
  }

  for (text, error) <- List(
      "a = \"x\"" -> "2:20: this isn't a version. \"2.1\" means at least 2.1 and below 3, and \"=2.1.3\" only that one",
      "a = \"0\"" -> "2:20: this isn't a version. \"2.1\" means at least 2.1 and below 3, and \"=2.1.3\" only that one",
      "a {}" -> "2:18: 'a' needs a 'git' address or a 'folder'",
      "a { git = \"https://a/b\" }" -> "2:18: a package from Git needs a version, as in 'version = \"1.2\"'",
      "a { git = \"ext::sh\", version = \"1\" }" -> "2:26: this isn't the address of a Git repository. It starts with 'https://', 'ssh://' or 'git@'",
      "a { git = \"--upload-pack=x\", version = \"1\" }" -> "2:26: this isn't the address of a Git repository. It starts with 'https://', 'ssh://' or 'git@'",
      "a { folder = x, version = \"1\" }" -> "2:42: a folder has only one version, so this can't choose one",
      "a { branch = x }" -> "2:20: 'a' has no 'branch'. It can have 'git', 'version' and 'folder'",
      "jez = \"1\"" -> "2:16: 'jez' is the library",
      "A = \"1\"" -> "2:16: a name has small letters, digits, '-' and '_', and starts with a letter"
    )
  do
    test(s"error: $text") {
      val source = s"name = x\ndependencies { $text }"
      assertEquals(Project.parse(Path.of("/project"), source).left.map(_.render("project.jp", source).linesIterator.next()), Left(s"project.jp:$error"))
    }
