scalaVersion := "3.9.0" // the current LTS line

name := "jez"
organization := "jez"
version := "0.9.0" // tools/version.py changes it, also for the editors

scalacOptions ++= Seq(
  "-deprecation",
  "-feature",
  "-Werror",
  "-Wunused:all",
  "-Wvalue-discard"
)

// The other one is the server that this one starts.
Compile / mainClass := Some("jez.Main")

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

lazy val archive = taskKey[Unit]("Writes the jez command into an archive that others can download")

archive := Def.uncached {
  val converter = fileConverter.value
  val name = s"jez-${version.value}"
  val results = baseDirectory.value / "target"
  val folder = results / "archive" / name
  IO.delete(folder.getParentFile)
  for (jar <- (Runtime / fullClasspathAsJars).value.map(jar => converter.toPath(jar.data).toFile)) IO.copyFile(jar, folder / "lib" / jar.getName)
  val command = folder / "bin" / "jez"
  IO.write(command, IO.read(baseDirectory.value / "src" / "main" / "launcher" / "jez.sh").replace("@library@", ""))
  command.setExecutable(true, false)
  IO.copyFile(baseDirectory.value / "src" / "main" / "launcher" / "jez.cmd", folder / "bin" / "jez.cmd")
  for (file <- Seq("LICENSE", "RUNTIME-EXCEPTION.md", "THIRD-PARTY.md")) IO.copyFile(baseDirectory.value / file, folder / file)
  IO.copyDirectory(baseDirectory.value / "src" / "main" / "release", folder)
  val result = results / s"$name.tar.gz"
  val status = scala.sys.process.Process(Seq("tar", "-czf", result.getPath, name), folder.getParentFile, "COPYFILE_DISABLE" -> "1").!
  if (status != 0) sys.error("tar failed")
  streams.value.log.info(s"wrote $result")
}
