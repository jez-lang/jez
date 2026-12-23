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
