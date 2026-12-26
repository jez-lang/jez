package jez

import java.nio.file.{Files, Path}

import jez.lower.BuildMode

/** The programs in `README.md` and in those of the packages, each in a project of its own. */
class ReadmeSuite extends DatabaseCommands:

  // SQLite alone takes a slow computer more than half a minute.
  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")

  private def programsIn(page: Path): List[String] =
    Files.readString(page).split("(?m)^```").toList.zipWithIndex.collect { case (block, index) if index % 2 == 1 => block.drop(block.indexOf('\n') + 1) }.filter(_.contains("fn main("))

  /** Builds it as `jez build` does, with the packages that it needs from their folders. */
  private def built(folder: Path, code: String, packages: List[String]): Path =
    val dependencies = packages.map(name => s"$name { folder = \"${NativePackages.folder(name).getParent.toAbsolutePath}\" }").mkString("\n")
    write(folder, "project.jp", s"name = shop\ndependencies { $dependencies }\n")
    write(folder, "src/main.jez", code)
    val modules = Project.read(folder).flatMap(project => Dependencies(project, GitCache(folder.resolve("cache"), true), "", true).modules()).fold(fail(_), identity)
    val executable = folder.resolve("program")
    Compiler(verifies = true).compile("main.jez", code, BuildMode.Development, executable, modules.files(withTests = false)).left.foreach(fail(_))
    executable

  private def printed(folder: Path, executable: Path): String =
    val process = ProcessBuilder(executable.toString).directory(folder.toFile).redirectErrorStream(true).start()
    val output = String(process.getInputStream.readAllBytes(), "UTF-8").trim
    assertEquals(process.waitFor(), 0, output)
    output

  project.test("README.md") { folder =>
    val List(tea, server, fib) = programsIn(Path.of("README.md")): @unchecked
    assertEquals(printed(folder, built(folder, tea, Nil)), "Tea brought in 22.5")
    // This one runs until somebody stops it.
    built(folder, server, Nil): Unit
    assertEquals(printed(folder, built(folder, fib, Nil)), "fib(30) is 832040")
  }

  private def only(name: String): String = programsIn(Path.of("packages", name, "README.md")) match
    case List(code) => code
    case all        => fail(s"${all.size} programs")

  project.test("sqlite") { folder => assertEquals(printed(folder, built(folder, only("sqlite"), List("sqlite"))), "User(1, Ann)") }

  project.test("avro") { folder =>
    val output = printed(folder, built(folder, only("avro"), List("avro")))
    assert(output.contains("Bob") && !output.linesIterator.next().contains("Ann") && output.contains("record"), output)
  }

  // `MysqlSuite` and `SqlSuite` run programs with a server.
  for name <- NativePackages.allNames.filterNot(Set("avro", "sqlite")) do project.test(name) { folder => built(folder, only(name), List(name)): Unit }

  test("every package has a README with a program") {
    assertEquals(NativePackages.allNames.filter(name => programsIn(Path.of("packages", name, "README.md")).size != 1), Nil)
  }
