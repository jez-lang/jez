// The compiler as JavaScript, for the playground of the documentation. It is a build of its own, so that the
// compiler itself needs nothing of this.

enablePlugins(ScalaJSPlugin)

scalaVersion := "3.9.0"
name := "jez-web"

scalacOptions ++= Seq("-deprecation", "-feature", "-Werror", "-Wunused:all")

// Everything between the source text and the tree that `Emitter` turns into machine code. What reads files or starts
// programs stays out. `web/src` has the few things that take its place.
Compile / unmanagedSources := {
  val compiler = baseDirectory.value / ".." / "src" / "main" / "scala" / "jez"
  val onlyForFiles = Set("NativePackage.scala", "LibraryFiles.scala")
  val shared = Seq("core", "lower", "typed", "syntax").flatMap(folder => (compiler / folder * "*.scala").get()).filterNot(file => onlyForFiles(file.getName))
  (shared ++ Seq("Loader.scala", "Half.scala", "lsp/Analysis.scala", "lsp/Exports.scala", "repl/Session.scala", "repl/Machine.scala", "repl/Commands.scala", "repl/Colors.scala").map(compiler / _) ++ (baseDirectory.value / "src" * "*.scala").get()).map(_.getCanonicalFile)
}

scalaJSLinkerConfig ~= { _.withModuleKind(ModuleKind.CommonJSModule).withESFeatures(_.withESVersion(org.scalajs.linker.interface.ESVersion.ES2018)) }

// It makes the compiler half as large, and needs a module of CommonJS. `build.mjs` turns that into one of a browser.
Compile / fullLinkJS / scalaJSLinkerConfig ~= { _.withClosureCompiler(true) }
