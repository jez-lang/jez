package jez

import java.nio.file.{Files, Path}

import jez.lower.BuildMode

/** `embedText`, `embedBytes` and `embedFolder`, which make files a part of the program. */
class EmbeddingSuite extends ProgramChecks:

  private val place = FunFixture[Path](
    setup = { _ =>
      val folder = Files.createTempDirectory("jez-embed").toRealPath()
      Files.createDirectories(folder.resolve("pages/css"))
      Files.writeString(folder.resolve("a.txt"), "zażółć\n")
      Files.writeString(folder.resolve("empty"), "")
      Files.write(folder.resolve("x.bin"), Array.tabulate[Byte](256)(_.toByte))
      Files.writeString(folder.resolve("pages/index.html"), "<p>\"\\ @object1</p>")
      Files.writeString(folder.resolve("pages/css/main.css"), "body{}")
      Files.writeString(folder.resolve("pages/.hidden"), "no")
      folder
    },
    teardown = folder => scala.util.Using.resource(Files.walk(folder))(_.sorted(java.util.Comparator.reverseOrder).forEach(Files.delete(_)))
  )

  for mode <- BuildMode.values do
    place.test(s"files become a part of the program ($mode)") { folder =>
      val source =
        """import jez.io.*
          |vl pages = embedFolder("pages")
          |fn main(): Unit = {
          |  print(embedText("a.txt").trim)
          |  vl x = embedBytes("x.bin")
          |  print("${x.size} ${x[255]} ${embedText("empty").isEmpty} ${embedBytes("empty").size}")
          |  // The bytes in the program itself never change.
          |  mt y = x
          |  for (i : 0 until 3) y = y.updated(i, 9)
          |  y += Vector(7.toByte)
          |  print("${y[:4]} ${y.size} ${embedBytes("x.bin")[:4]} ${x == embedBytes("x.bin")}")
          |  vl changed = embedBytes("x.bin").updated(0, 1)
          |  print("${changed[0]} ${embedBytes("x.bin")[0]}")
          |  for (name : pages.keys.toVector.sorted) print("$name: ${pages[name].toText.getOrElse("?")}")
          |}
          |""".stripMargin
      val expected = lines(List("zażółć", "256 255 true 0", "Vector(9, 9, 9, 3) 257 Vector(0, 1, 2, 3) true", "1 0", "css/main.css: body{}", "index.html: <p>\"\\ @object1</p>"))
      assertEquals(run(source, mode, name = folder.resolve("main.jez").toString), Outcome(0, expected, ""))
    }

  place.test("what can't be part of a program") { folder =>
    def problem(call: String): String =
      val executable = folder.resolve("program")
      Compiler().compile(folder.resolve("main.jez").toString, s"import jez.io.*\nfn main(): Unit = { vl n = \"a.txt\"; print($call) }", BuildMode.Development, executable, Packages.none)
        .left.getOrElse("").linesIterator.nextOption().getOrElse("").split(": ", 2).last
    def form(name: String, example: String) = s"'$name' needs a name that is written here, as in '$name(\"$example\")', because the compiler reads it"
    assertEquals(problem("embedText(n)"), form("embedText", "page.html"))
    assertEquals(problem("embedBytes(\"$n\")"), form("embedBytes", "logo.png"))
    assertEquals(problem("List(n).map(embedText)"), form("embedText", "page.html"))
    for path <- List("../a.txt", "/etc/hosts", "pages/../../a.txt", "pages//index.html") do
      assertEquals(problem(s"embedText(\"$path\")"), s"'$path' has to be next to this file, or in a folder there")
    assertEquals(problem("embedText(\"pages\")"), "'pages' is a folder. Use 'embedFolder' for it")
    assertEquals(problem("embedText(\"nope\")"), "there is no file 'nope' next to this one")
    assertEquals(problem("embedText(\"x.bin\")"), "'x.bin' isn't text in UTF-8. Use 'embedBytes' for it")
    assertEquals(problem("embedFolder(\"a.txt\")"), "'a.txt' isn't a folder")
    assertEquals(problem("embedFolder(\"nope\")"), "there is no folder 'nope' next to this file")
    if !Platform.isWindows then
      Files.createSymbolicLink(folder.resolve("link"), Path.of("/etc/hosts"))
      assertEquals(problem("embedText(\"link\")"), "'link' has to be next to this file, or in a folder there")
  }

  test("the limit") {
    val folder = Files.createTempDirectory("jez-embed")
    val file = Files.write(folder.resolve("big"), new Array[Byte](3 << 20))
    try assertEquals(Packages.bytesBeside(folder.resolve("main.jez").toString, "big", 2 << 20), Left("'big' has 3 MB, and a program can have at most 2 MB from one call"))
    finally
      Files.delete(file)
      Files.delete(folder)
  }
