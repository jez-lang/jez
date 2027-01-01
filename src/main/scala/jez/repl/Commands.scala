package jez.repl

/** What starts with a colon. `ends` says how to end the REPL, and `searches` whether it can search in earlier lines. */
private[jez] final class Commands(session: Session, out: String => Unit, failed: String => Unit, ends: Option[String], searches: Boolean):
  val names: List[String] = List(":type", ":names", ":reset", ":help") ++ ends.map(_ => ":quit")

  private val help =
    s"""An entry is an expression, a 'vl' or 'mt', a definition or an import. An entry that
       |isn't complete goes on in the next line, and an empty line ends it. 'it' is the last
       |result, and an entry such as '.map(…)' goes on with the last value. An entry that
       |stops changes nothing. The tab key completes names${if searches then ", and Ctrl-R searches in earlier\nlines." else "."}
       |
       |  :type 1 + 2    print the type of an expression, without running it
       |  :names         print what the entries have defined
       |  :reset         forget all of it
       |  :help          print this""".stripMargin + ends.fold("")(how => s"\n  :quit          $how")

  def run(line: String): Unit = line.trim.span(!_.isWhitespace) match
    case (":help" | ":h", _)  => out(help)
    case (":reset", _)        => session.reset()
    case (":type" | ":t", text) if text.trim.nonEmpty => session.typeOf(text.trim)
    case (":names", _) =>
      for one <- session.definitions do out(one)
      for (name, tpe) <- session.variables.sorted do out(s"$name: $tpe")
    case (other, _) => failed(s"there is no command '$other'. ':help' prints all of them")

  /** What could stand before the cursor, which is at the index `at` of a line. `before` are the lines above it. */
  def completed(before: String, line: String, at: Int, exports: => Map[List[String], List[String]]): (Int, List[String]) =
    val start = line.length - line.stripLeading.length
    if before.nonEmpty || !line.startsWith(":", start) then session.completed(before + line, before.length + at, exports)
    else
      val word = line.substring(start, at.max(start))
      if !word.exists(_.isWhitespace) then (word.length, names.filter(_.startsWith(word)))
      else if word.startsWith(":t") then
        val from = start + word.indexWhere(_.isWhitespace)
        session.completed(line.substring(from), at - from, exports)
      else (0, Nil)
