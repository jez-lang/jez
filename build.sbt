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
