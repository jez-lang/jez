package jez

import java.nio.file.{Files, Path}

import jez.lower.BuildMode
import jez.syntax.SourceError
import jez.typed.DatabaseQueries

/** The commands `jez sql`. A package has the driver, so they compile a small program that uses it. */
object DatabaseTools:
  private val program = "import driver.SqlTools\n\nfn main(): Result[Unit, Error] = SqlTools.run()\n"

  private def failure(message: String): Int =
    Console.err.println(message)
    1

  /** The address of the database, and the package for it. */
  private def address(project: Project): Either[String, (String, String)] =
    sys.env.get("DATABASE_URL").filter(_.nonEmpty).orElse(project.database) match
      case None => Left(s"'jez sql' needs the address of a database, in the variable DATABASE_URL or as 'sql.database = \"postgres://...\"' in ${Project.fileName}")
      case Some(address) => driverFor(address).map(address -> _)

  /** Runs the program, and returns its status and what it has printed. Its errors go to the terminal. */
  private def run(project: Project, modules: Modules, command: String, data: Path): Either[String, (Int, List[String])] =
    address(project).flatMap { (address, name) =>
      modules.driver(name).toRight(s"'jez sql' needs the driver of the database. Add it to the project with 'jez add $name'").flatMap { driver =>
        val executable = Files.createTempFile("jez-sql", Platform.programEnd)
        try
          Compiler().compile("sql.jez", program, BuildMode.Release, executable, driver).map { _ =>
            val builder = ProcessBuilder(executable.toString).directory(project.folder.toFile).redirectError(ProcessBuilder.Redirect.INHERIT)
            builder.environment.put("DATABASE_URL", address)
            builder.environment.put("JEZ_SQL_COMMAND", command)
            builder.environment.put("JEZ_SQL_DATA", data.toString)
            val process = builder.start()
            process.getOutputStream.close()
            val lines = String(process.getInputStream.readAllBytes(), "UTF-8").linesIterator.toList
            (process.waitFor(), lines)
          }
        finally Files.deleteIfExists(executable): Unit
      }
    }

  /** The package for an address. An error doesn't show the address, because it can have a password. */
  private def driverFor(address: String): Either[String, String] = address.takeWhile(_ != ':') match
    case "postgres" | "postgresql" => Right("postgres")
    case "mysql" | "mariadb"       => Right("mysql")
    case "sqlite"                  => Right("sqlite")
    case _                         => Left("the address of the database has to start with 'postgres://', 'mysql://' or 'sqlite:'")

  def migrate(project: Project, modules: Modules): Int =
    val folder = project.migrations.getOrElse(project.folder.resolve("migrations"))
    run(project, modules, "migrate", project.folder.relativize(folder)).fold(failure, { (status, lines) =>
      lines.foreach(println)
      status
    })

  /** Each query of these files as JSON, with its index in `places`, in the form of a database with this dialect. */
  private[jez] def queriesIn(loaded: Loaded, dialect: Int): Either[String, (DatabaseQueries, List[(Int, String)])] =
    val executable = Files.createTempFile("jez-queries", Platform.programEnd)
    try
      Compiler().queriesIn(loaded, dialect, executable).flatMap { found =>
        if found.places.isEmpty then Right((found, Nil))
        else
          val process = ProcessBuilder(executable.toString).redirectError(ProcessBuilder.Redirect.INHERIT).start()
          process.getOutputStream.close()
          val lines = String(process.getInputStream.readAllBytes(), "UTF-8").linesIterator.toList
          if process.waitFor() != 0 then Left("could not put the queries of the project together")
          else Right((found, lines.map(_.split(" ", 2)).collect { case Array(index, query) => index.toInt -> query }))
      }
    finally Files.deleteIfExists(executable): Unit

  def check(project: Project, modules: Modules): Int =
    val loaded = Loader.loadAll(modules.files(withTests = true), project.files.map(_._2).distinct)
    address(project).flatMap((_, name) => queriesIn(loaded, dialects(name))) match
      case Left(errors) => failure(errors)
      case Right((found, queries)) =>
        val note = if found.open == 0 then "" else s". ${counted(found.open)} put together while the program runs, so nobody can check ${if found.open == 1 then "it" else "them"} before"
        if queries.isEmpty then
          println(s"no queries to check$note")
          0
        else
          val data = Files.createTempFile("jez-sql", ".json")
          try
            Files.writeString(data, queries.map(_._2).mkString("[", ",\n", "]"))
            run(project, modules, "check", data).fold(failure, { (status, lines) =>
              val problems = lines.flatMap(line => line.split(" ", 2) match
                case Array(index, message) => index.toIntOption.flatMap(queries.lift).map((place, _) => SourceError(message, found.places(place)))
                case _                     => None
              ).distinct
              if problems.nonEmpty then failure(problems.map(loaded.sources.render).mkString("\n\n"))
              else if status != 0 then status
              else
                println(s"${counted(found.places.length)} fine$note")
                0
            })
          finally Files.deleteIfExists(data): Unit

  /** How each driver writes queries, as in `_Driver` of `jez.sql`. */
  private val dialects = Map("postgres" -> 0, "sqlite" -> 1, "mysql" -> 2)

  private def counted(count: Int): String = if count == 1 then "1 query is" else s"$count queries are"
