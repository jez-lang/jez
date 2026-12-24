scalaVersion := "3.9.0" // the current LTS line

name := "jez"
organization := "jez"
version := "0.1.0-SNAPSHOT"

scalacOptions ++= Seq(
  "-deprecation",
  "-feature",
  "-Werror",
  "-Wunused:all",
  "-Wvalue-discard"
)

libraryDependencies += "org.scalameta" %% "munit" % "1.3.7" % Test

// The tests check the documentation. sbt repeats a test only when its inputs
// change, so the pages have to be among them.
Test / unmanagedResourceDirectories += baseDirectory.value / "docs" / "src"

lazy val install = inputKey[Unit]("Installs the jez command in ~/.local, or in the folder that follows")

install := {
  val folder = Def.spaceDelimited("<folder>").parsed.mkString(" ")
  val converter = fileConverter.value
  val jars = (Runtime / fullClasspathAsJars).value.map(jar => converter.toPath(jar.data).toFile)
  val prefix = if (folder.isEmpty) file(sys.props("user.home")) / ".local" else file(folder).getAbsoluteFile
  val library = prefix / "lib" / "jez"
  val command = prefix / "bin" / "jez"
  // Java's archive in there belongs to the old version.
  IO.delete((library * ("*.jar" | "*.jsa")).get())
  for (jar <- jars) IO.copyFile(jar, library / jar.getName)
  val template = IO.read(baseDirectory.value / "src" / "main" / "launcher" / "jez.sh")
  IO.write(command, template.replace("@library@", library.getPath.replace("'", "'\\''")))
  command.setExecutable(true, false)
  streams.value.log.info(s"installed $command")
}
