package jez

import jez.lower.BuildMode

/** `jez.process`, with programs that every system has. */
class ProcessSuite extends WorkerChecks:

  /** A file that every system has. */
  private val noProgram = if Platform.isWindows then "C:/Windows/win.ini" else "/etc/hosts"

  private def check(name: String, body: String)(output: String*)(using munit.Location): Unit = test(name) {
    val source = s"""|import jez.io.*
                     |import jez.process.*
                     |import jez.stream.*
                     |import jez.time.*
                     |fn sh(text: String): Command = Command("sh", "-c", text)
                     |fn main(): Result[Unit, Error] = {
                     |${body.linesIterator.map("  " + _).mkString("\n")}
                     |  Ok(())
                     |}
                     |""".stripMargin
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 4)) do assertEquals(outcome, Outcome(0, output.map(_ + "\n").mkString, ""), s"$mode")
  }

  check(
    "output, input and status",
    """|print(Command("echo", "a b", "$" + "HOME", "żółw", "*").run()?.output.trim)
       |vl long = (1 to 300000).toVector.map(i => "é").join("")
       |print(Command("cat").run(input = long)?.output == long)
       |print(sh("cat; cat >&2").run(input = long)?.output == long)
       |// It doesn't read its input.
       |print(Command("true").run(input = long).isOk)
       |print(Command("cat").run()?.bytes.size)
       |print(sh("echo out; echo bad >&2; exit 3").run().mapErr(e => e.message))
       |vl done = sh("echo out; echo bad >&2; exit 3").finish()?
       |print("${done.status} ${done.output.trim} ${done.errors.trim}")
       |print(sh("kill -9 $$").run().mapErr(e => e.message))
       |print(sh("printf 'a\\377b'").run()?.output)
       |print(Command("pwd").run(folder = "/usr")?.output.trim)
       |print(sh("echo $JEZ_A $JEZ_B").run(variables = Map("JEZ_A" -> "1=2", "JEZ_B" -> "x y"))?.output.trim)""".stripMargin.replace("$JEZ", "\\$JEZ").replace("$$\"", "\\$\\$\"").replace("\"$\" + \"HOME\"", "\"\\$HOME\"")
      // A program of Git has its own names for folders, and Windows knows no signals.
      .replace("\"/usr\"", if Platform.isWindows then "\"C:/Windows\"" else "\"/usr\"").linesIterator.filterNot(Platform.isWindows && _.contains("kill -9")).mkString("\n")
  )(
    (List("a b $HOME żółw *", "true", "true", "true", "0", "Err('sh -c echo out; echo bad >&2; exit 3' ended with 3: bad)", "3 out bad") ++
      Option.when(!Platform.isWindows)("Err('sh -c kill -9 $$' ended with 137)") ++ List("a\uFFFDb", if Platform.isWindows then "/c/Windows" else "/usr", "1=2 x y"))*
  )

  check(
    "programs that can't start",
    """|print(Command("no-such-program").run().mapErr(e => e.message))
       |print(Command("").run().isErr)
       |print(Command("NO-PROGRAM").run().mapErr(e => e.message))
       |print(Command("ls").run(folder = "/no/such").mapErr(e => e.message))
       |print(Command("ls", "a\u0000b").run().mapErr(e => e.message))
       |print(Command("ls").run(variables = Map("a=b" -> "c")).mapErr(e => e.message))
       |print(Command("no-such-program").lines().toVector().mapErr(e => e.message))""".stripMargin.replace("NO-PROGRAM", noProgram)
  )(
    "Err(can't run 'no-such-program': No such file or directory)", "true", s"Err(can't run '$noProgram': Permission denied)", "Err(can't run 'ls': the folder doesn't exist)",
    "Err(can't run 'ls': a text for it has a character 0 inside)", "Err(can't run 'ls': a variable can't have the name 'a=b')", "Err(can't run 'no-such-program': No such file or directory)"
  )

  // A program that is killed can't write the file any more. A busy computer can take more than half a second to kill it.
  check(
    "time limits, cancelling and streams that end early",
    """|Folder.temporary(place => {
       |  vl late = "sleep 2; echo x > "
       |  vl files = (0 until 4).toVector.map(i => place.file("$i").path)
       |  vl watch = Stopwatch()
       |  print(sh("$late${files[0]}").run(timeout = 100.milliseconds).mapErr(e => e.message.split("'").last))
       |  print(sh("sleep 5 | cat").run(timeout = 100.milliseconds).isErr)
       |  vl work = Future { sh("$late${files[1]}").run() }
       |  sleep(100.milliseconds)
       |  work.cancel()
       |  print(sh("echo a; $late${files[2]}").lines().take(1).toVector())
       |  vl started = sh("$late${files[3]}").start()?
       |  started.kill()
       |  print(started.await())
       |  print(watch.elapsed < 4.seconds)
       |  sleep(2500.milliseconds)
       |  print(files.map(f => File(f).exists))
       |  Ok(())
       |})?""".stripMargin
  )("Err( took longer than PT0.1S)", "true", "Ok(Vector(a))", "137", "true", "Vector(false, false, false, false)")

  check(
    "programs to talk with",
    """|vl cat = Command("cat").start()?
       |vl answers = cat.output.lines()
       |cat.write("one\n")?
       |print(answers.take(1).toVector()?)
       |cat.writeBytes("two\n".toBytes)?
       |cat.endInput()
       |print(cat.output.lines().toVector()?)
       |print("${cat.await()} ${cat.await()} ${cat.id > 1}")
       |print(cat.write("three").isErr)
       |vl waits = Command("sleep", "30").start()?
       |waits.stop()
       |print(waits.await())
       |print(sh("echo a; echo b; echo why >&2; exit 2").lines().foreach(l => print(l)).mapErr(e => e.message.split("ended").last))
       |print("before")
       |Command("echo", "shown").show()?
       |print(Command("false").show().isErr)""".stripMargin
  )("Vector(one)", "Vector(two)", "0 0 true", "true", "143", "a", "b", "Err( with 2: why)", "before", "shown", "true")

  check(
    "many at once",
    """|vl all = (1 to 100).toVector.map(i => Future { sh("sleep 0.05; echo $i").run().map(o => o.output.trim.toInt.getOrElse(0)) })
       |print(all.map(f => f.await().getOrElse(0)).sum)
       |mt sum = 0
       |for (i : 1 to 100) sum += Command("echo", "$i").run()?.output.trim.toInt.getOrElse(0)
       |print(sum)""".stripMargin
  )("5050", "5050")

  for name <- List("thread", "address") do
    test(s"many at once, some of which are cancelled, with the $name sanitizer") {
      val source =
        """|import jez.process.*
           |import jez.stream.*
           |import jez.time.*
           |fn main(): Unit = {
           |  vl all = (1 to 30).toVector.map(i => Future { Command("sh", "-c", "sleep 0.0$i; cat").run(input = "$i").map(o => o.output.toInt.getOrElse(0)) })
           |  for (i : 0 until 10) all[i * 3].cancel()
           |  vl late = (1 to 5).toVector.map(i => Future { Command("sleep", "5").run(timeout = 30.milliseconds).isErr })
           |  print((0 until 30).toVector.filter(i => i % 3 != 0).map(i => all[i].await().getOrElse(0)).sum)
           |  print(late.forall(f => f.await()))
           |  print(Command("yes").lines().take(5).toVector().map(l => l.size))
           |}""".stripMargin
      assertEquals(runWith(source, BuildMode.Release, List(4), options = List(s"-fsanitize=$name")), List(Outcome(0, "320\ntrue\nOk(5)\n", "")))
    }

  test("a server that is asked to end finishes its work first") {
    val source = """|import jez.http.*
                    |import jez.process.*
                    |import jez.stream.*
                    |import jez.time.*
                    |fn serve(): Result[Unit, Error] = {
                    |  vl server = Server(port = 0)
                    |  server.get("/slow") { () => { sleep(500.milliseconds); "done" } }
                    |  print(server.open()?.port)
                    |  server.run(Some(20.seconds))?
                    |  print("clean")
                    |  Ok(())
                    |}
                    |fn main(args: Array[String]): Result[Unit, Error] = if (args.size > 0) serve() else {
                    |  vl server = Command("./program", "serve").start()?
                    |  vl lines = server.output.lines()
                    |  vl port = lines.take(1).toVector()?[0]
                    |  vl slow = Future { Client().get("http://127.0.0.1:$port/slow").map(r => r.text).mapErr(e => e.message) }
                    |  sleep(200.milliseconds)
                    |  server.stop()
                    |  print(slow.await())
                    |  print(server.output.lines().toVector()?)
                    |  print(server.await())
                    |  Ok(())
                    |}""".stripMargin
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 4)) do assertEquals(outcome, Outcome(0, "Ok(Ok(done))\nVector(clean)\n0\n", ""), s"$mode")
  }

  test("no process outlives the program") {
    val marker = s"0.7${System.nanoTime() % 1000000}"
    val source = s"import jez.process.*\nfn main(): Unit = { vl p = Command(\"sleep\", \"3$marker\").start(); print(p.isOk); vl none = Array(1); print(none[none[0]]) }"
    for mode <- BuildMode.values do
      val outcome = runWith(source, mode, List(1)).head
      assertEquals(outcome.output, "true\n")
      assertEquals(outcome.status, 1)
    Thread.sleep(100)
    assert(!ProcessHandle.allProcesses.anyMatch(_.info.commandLine.orElse("").contains(s"3$marker")))
  }
