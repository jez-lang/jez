package jez

import java.io.ByteArrayOutputStream
import java.nio.file.{Files, Path}

/** Runs the commands `jez sql` in a project of a test. */
trait DatabaseCommands extends munit.FunSuite:

  protected val project = FunFixture[Path](setup = _ => Files.createTempDirectory("jez-sql"), teardown = folder => delete(folder.toFile))
  private def delete(file: java.io.File): Unit =
    Option(file.listFiles).foreach(_.foreach(delete))
    file.delete(): Unit

  protected def write(folder: Path, name: String, text: String): Unit =
    Files.createDirectories(folder.resolve(name).getParent)
    Files.writeString(folder.resolve(name), text): Unit

  /** What a command prints. */
  protected def shown(folder: Path)(command: (Project, Modules) => Int): (Int, String) =
    val out = ByteArrayOutputStream()
    val project = Project.read(folder).fold(fail(_), identity)
    val modules = Dependencies(project, GitCache(folder.resolve("cache"), true), "", false).modules().fold(fail(_), identity)
    val status = Console.withOut(out)(Console.withErr(out)(command(project, modules)))
    (status, out.toString("UTF-8").replace("\r\n", "\n").trim.replace(Platform.written(folder) + "/", "").replace(Platform.written(folder.toRealPath()) + "/", ""))

  /** Migrations and checks with a database that isn't PostgreSQL. */
  protected def checkCommands(folder: Path, address: String, key: String, mistakes: List[String])(using munit.Location): Unit =
    assume(sys.env.get("DATABASE_URL").isEmpty, "DATABASE_URL would win over the project")
    // With several drivers in a project, the address says which one it is.
    val dependencies = NativePackages.names.map(name => s"$name { folder = \"${Platform.written(NativePackages.folder(name).getParent.toAbsolutePath)}\" }").mkString("\n")
    write(folder, "project.jp", s"name = shop\nsql { database = \"$address\" }\ndependencies { $dependencies }\n")
    val source =
      """import jez.sql.*
        |
        |@table("shop_users")
        |record User(id: Int, name: String, age: Int+)
        |fn right(db: Database, name: String, ids: List[Int]): Result[Unit, Error] = {
        |  db.all[User]("select * from shop_users where name = $name and id in ($ids) and name <> $name")?
        |  db.from[User].where(age.isEmpty).count()?
        |  Ok(())
        |}
        |""".stripMargin
    write(folder, "src/main.jez", source)
    write(folder, "migrations/001_users.sql", s"create table shop_users (id $key, name varchar(50) not null, age int);\ninsert into shop_users (name) values ('Ann');\n")
    write(folder, "migrations/2_more.sql", "alter table shop_users add column city varchar(50);\n")
    assertEquals(shown(folder)(DatabaseTools.migrate), (0, "applied 001_users.sql\napplied 2_more.sql"))
    assertEquals(shown(folder)(DatabaseTools.migrate), (0, "nothing to do"))
    assertEquals(shown(folder)(DatabaseTools.check), (0, "2 queries are fine"))
    write(folder, "src/main.jez", source + "fn wrong(db: Database): Result[Unit, Error] = {\n  db.first[(Int, Int, Int)](\"select id, name from shop_users\")?\n  db.run(\"update shop_users set nam = 1\")?\n  Ok(())\n}\n")
    val (status, problems) = shown(folder)(DatabaseTools.check)
    assertEquals(status, 1)
    assertEquals(problems.linesIterator.filter(_.startsWith("src/")).toList, mistakes)
    // Numbered parameters are a rendering for PostgreSQL. Quoted names must stay as written.
    write(folder, "src/main.jez", """import jez.sql.*
                                    |record Named(@name("col\$1") value: Int)
                                    |fn read(db: Database, n: Int): Result[Unit, Error] = {
                                    |  db.one[Named]("select $n as \"col\$1\"")?
                                    |  db.one[String]("select '\$10' where $n in ($n,$n,$n,$n,$n,$n,$n,$n,$n)")?
                                    |  Ok(())
                                    |}""".stripMargin)
    assertEquals(shown(folder)(DatabaseTools.check), (0, "2 queries are fine"))
    // A file with a mistake
    write(folder, "migrations/3_wrong.sql", "create table shop_other (id int); create tabel x;")
    assert(shown(folder)(DatabaseTools.migrate)._1 != 0)

  /** A number says which migration it is, whatever the rest of its name. The database must have no migrations yet. */
  protected def checkRenames(folder: Path, address: String)(using munit.Location): Unit =
    assume(sys.env.get("DATABASE_URL").isEmpty, "DATABASE_URL would win over the project")
    val dependencies = NativePackages.names.map(name => s"$name { folder = \"${Platform.written(NativePackages.folder(name).getParent.toAbsolutePath)}\" }").mkString("\n")
    def projectOf(name: String, migrations: String): Path =
      write(folder, s"$name/project.jp", s"name = shop\nsql { database = \"$address\", migrations = \"$migrations\" }\ndependencies { $dependencies }\n")
      folder.resolve(name)
    // Both use the same database, also if that is a file in the folder of the project.
    val shop = projectOf("shop", "one")
    def migrate() = shown(shop)(DatabaseTools.migrate)
    def rename(from: String, to: String): Unit = Files.move(shop.resolve(s"one/$from"), shop.resolve(s"one/$to")): Unit
    val add = "insert into shop_log values (1);"
    write(shop, "one/001_first.sql", "create table shop_log (n int);")
    write(shop, "one/002_add.sql", add)
    assertEquals(migrate(), (0, "applied 001_first.sql\napplied 002_add.sql"))
    for name <- List("002_renamed.sql", "2_add.sql") do
      rename("002_add.sql", name)
      assertEquals(migrate(), (1, ""), name)
      rename(name, "002_add.sql")
    // The check fails if one of them ran again. Another number with the same text is a new one.
    write(shop, "one/3_verify.sql", "create table shop_once (n int check (n = 1)); insert into shop_once select count(*) from shop_log;")
    write(shop, "one/4_again.sql", add)
    assertEquals(migrate(), (0, "applied 3_verify.sql\napplied 4_again.sql"))
    // Older versions could leave two names with one number.
    write(shop, "one/5_history.sql", "insert into jez_migrations (name, checksum) values ('0002_old.sql', 'x');")
    assertEquals(migrate(), (0, "applied 5_history.sql"))
    assertEquals(migrate(), (0, "nothing to do"))
    write(shop, "one/6_more.sql", add)
    assertEquals(migrate(), (0, "applied 6_more.sql"))
    write(shop, "one/05_other.sql", add)
    assertEquals(migrate(), (1, ""))
    Files.delete(shop.resolve("one/05_other.sql"))
    // Two programs at once, one of which knows the file by another name.
    Files.walk(shop.resolve("one")).filter(Files.isRegularFile(_)).forEach(file => write(shop, s"two/${file.getFileName}", Files.readString(file)))
    write(shop, "one/7_same.sql", add)
    write(shop, "two/007_same.sql", add)
    val modules = List("one", "two").map { migrations =>
      projectOf("shop", migrations)
      val project = Project.read(shop).fold(fail(_), identity)
      (project, Dependencies(project, GitCache(folder.resolve("cache"), true), "", false).modules().fold(fail(_), identity))
    }
    val results = modules.map((project, modules) => java.util.concurrent.CompletableFuture.supplyAsync(() => Console.withOut(ByteArrayOutputStream())(Console.withErr(ByteArrayOutputStream())(DatabaseTools.migrate(project, modules))))).map(_.get())
    assertEquals(results.sorted, List(0, 1))
    projectOf("shop", if results.head == 0 then "one" else "two"): Unit
    write(shop, s"${if results.head == 0 then "one" else "two"}/8_verify.sql", "create table shop_twice (n int check (n = 4)); insert into shop_twice select count(*) from shop_log;")
    assertEquals(migrate(), (0, "applied 8_verify.sql"))
