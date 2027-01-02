package jez

import jez.lower.BuildMode

/** `jez.terminal`. Python makes the terminal in which somebody types. */
class TerminalSuite extends WorkerChecks:

  /** Types the parts one after another, as soon as the program reads single keys. Shows what the terminal does before and after that. */
  private val typing =
    """import fcntl, os, pty, select, signal, struct, subprocess, sys, termios, time
      |master, slave = pty.openpty()
      |fcntl.ioctl(slave, termios.TIOCSWINSZ, struct.pack("HHHH", 30, 90, 0, 0))
      |os.setsid()
      |fcntl.ioctl(slave, termios.TIOCSCTTY, 0)
      |signal.signal(signal.SIGINT, lambda *_: None)
      |def mode():
      |    # The system itself sets PENDIN when something is left to read.
      |    all = termios.tcgetattr(slave)
      |    all[3] &= ~0x20004000
      |    return all
      |before = mode()
      |program = subprocess.Popen([sys.argv[1]], stdin=slave, stdout=slave, stderr=slave)
      |out, end = b"", time.time() + 15
      |def read(seconds):
      |    global out
      |    if select.select([master], [], [], seconds)[0]: out += os.read(master, 4096)
      |while mode() == before and program.poll() is None and time.time() < end: read(0.01)
      |for part in sys.argv[2:]:
      |    os.write(master, bytes.fromhex(part))
      |    until = time.time() + 0.15
      |    while time.time() < until: read(0.02)
      |while program.poll() is None and time.time() < end: read(0.05)
      |if program.poll() is None: program.kill()
      |read(0.1)
      |sys.stdout.buffer.write(out.replace(b"\r\n", b"\n"))
      |print("status", program.wait(), "as before" if mode() == before else "changed")
      |""".stripMargin

  private def typed(source: String, keys: List[String], several: Boolean = false, checkMemory: Boolean = true): String =
    assume(!Platform.isWindows, "Python has no terminals on Windows")
    inFolder { folder =>
      val program = folder.resolve("program")
      Compiler(checkMemory = checkMemory, options = if several then List("-fsanitize=thread") else Nil, verifies = true)
        .compile("test.jez", source, BuildMode.Development, program, Packages.none).left.foreach(problems => fail("\n" + problems))
      val parts = keys.map(_.getBytes("UTF-8").map(byte => f"${byte & 0xff}%02x").mkString)
      val process = ProcessBuilder((List("python3", "-I", "-c", typing, program.toString) ++ parts)*).redirectErrorStream(true).start()
      val output = String(process.getInputStream.readAllBytes(), "UTF-8")
      process.waitFor()
      output
    }

  private def program(body: String): String = s"import jez.terminal.*\nimport jez.time.*\nfn main(): Unit = {\n$body\n}\n"

  private val escape = "\u001b"

  test("every kind of key") {
    val source = program("""  print("${Terminal.isThere} ${Terminal.size}")
      |  print(Terminal.keys(keys => {
      |    mt goesOn = true
      |    while (goesOn) keys.next() match {
      |      case Some(Letter('q')) => goesOn = false
      |      case Some(key)         => print(key)
      |      case None              => print("the end")
      |    }
      |    print(Terminal.keys(more => Ok(1)).mapErr(e => e.message))
      |    Ok("done")
      |  }))
      |  print(input("name? "))""".stripMargin)
    val keys = List("a", "ż😀", escape, s"$escape[A", s"${escape}OP$escape[1;5C$escape[3~", s"$escape[24~", "\u0004", "\u001a", "\r", "\t\u007f", s"${escape}x", s"$escape[Z", s"$escape[200~", s"$escape[D$escape[5~", "\u0000", "q", "Ann\n")
    val expected = List("true Some(TerminalSize(90, 30))", "Letter(a)", "Letter(ż)", "Letter(😀)", "Escape", "Up", "Function(1)", "Right", "Delete", "Function(12)", "Control(d)", "Control(z)",
      "Enter", "Tab", "Backspace", "Alt(x)", "BackTab", "Other", "Left", "PageUp", "Control( )", "Err(can't read keys: something else already reads its keys)", "Ok(done)", "name? Ann", "Some(Ann)", "status 0 as before")
    assertEquals(typed(source, keys), lines(expected))
  }

  test("the terminal works as before after Ctrl-C, a mistake and the end of the time") {
    val waiting = program("  print(Terminal.keys(keys => Ok(keys.next())).isOk)")
    assertEquals(typed(waiting, List("\u0003")), "status -2 as before\n")
    val mistake = program("  print(Terminal.keys(keys => Ok(List[Int]()[if (keys.next().isEmpty) 1 else 0])))")
    assertEquals(typed(mistake, List("a"), checkMemory = false), "test.jez:4:34: there is no element 0, because the size is 0\nstatus 1 as before\n")
    val late = program("  print(Terminal.keys(keys => Ok(\"${keys.next(50.milliseconds)} ${keys.next(Duration.zero)}\")))")
    assertEquals(typed(late, Nil), "Ok(None None)\nstatus 0 as before\n")
  }

  test("other work goes on while it waits for a key, and waiting can be cancelled") {
    val source = program("""  vl ticks = Shared(MtVector[Int]())
      |  print(Terminal.keys(keys => {
      |    vl clock = Future { while (true) { sleep(5.milliseconds); ticks.use(all => all.add(1)) } }
      |    vl key = keys.next()
      |    clock.cancel()
      |    vl waiting = Future { keys.next() }
      |    sleep(20.milliseconds)
      |    waiting.cancel()
      |    Ok(key)
      |  }))
      |  print(ticks.use(all => all.size) >= 2)""".stripMargin)
    for several <- List(false, true) do assertEquals(typed(source, List("", "x"), several), "Ok(Some(Letter(x)))\ntrue\nstatus 0 as before\n")
  }

  test("without a terminal") {
    val source = program("""  print("${Terminal.isThere} ${Terminal.size}")
      |  print(Terminal.keys(keys => Ok(keys.next())).mapErr(e => e.message))
      |  print(input())""".stripMargin)
    for mode <- BuildMode.values do
      assertEquals(run(source, mode, input = "x\n".getBytes), Outcome(0, "false None\nErr(can't read keys: the input is no terminal)\nSome(x)\n", ""))
  }
