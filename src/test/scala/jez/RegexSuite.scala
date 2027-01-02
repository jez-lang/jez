package jez

/** Checks `jez.regex`. */
class RegexSuite extends ProgramChecks:

  private val quotes = "\"" * 3

  testProgram("regular expressions", """import jez.regex.*
    |fn main(): Unit = {
    |  vl date = Regex(@@@(?<year>\d{4})-(\d\d)(?:-(\d\d))?@@@)
    |  vl text = "żółw am 2027-01 und 2026-12-31"
    |  for (m : date.findAll(text)) print("$m ${m.start} ${m.end} ${m[1]} ${m[3]} ${m.groups} ${m.named("year")}")
    |  print("${date.matches("2027-01")} ${date.matches("2027-01x")} ${date.isIn("x2027-01x")} ${date.find("nothing")}")
    |  print("${date.replace(text, "DATE")} ${date.replaceBy(text, m => m.text.size.toString)}")
    |  print("${Regex(@@@\s*,\s*@@@).split("a , b,c ,,d")} ${Regex("").split("żab")} ${Regex("x*").replace("abc", "-")} ${Regex(",").split("")}")
    |  print("${Regex(@@@<.+?>@@@).findAll("<a><b>")} ${Regex(@@@<.+>@@@).findAll("<a><b>")} ${Regex("a|ab").find("ab")} ${Regex("(a*)*").find("aab")} ${Regex("(a|ab)(c|bcd)(d*)").find("abcd").map(_.groups)}")
    |  print("${Regex("straße|ŻÓŁW", ignoreCase = true).findAll("STRAßE Żółw")} ${Regex("[^a-z]+", ignoreCase = true).find("abC1D")} ${Regex("^b", eachLine = true).findAll("a\nb\nb").size} ${Regex("^b").isIn("a\nb")}")
    |  print("${Regex.parse("(a")} ${Regex.parse("a**")} ${Regex.parse(@@@(a)\1@@@)} ${Regex.parse("(?=a)")} ${Regex(Regex.escaped("1+1=(2)")).matches("1+1=(2)")} ${Regex("a") == Regex("a")}")
    |  print("${Regex(@@@\bto\b@@@).findAll("to tomato to").map(_.start)} ${Regex(@@@\p{Lu}@@@).find("ab Żc")} ${Regex("(a{2,3}?)(a*)").find("aaaaa").map(_.groups)} ${Regex(@@@(x+x+)+y@@@).isIn("x" + Vector("x").join.replace("x", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"))}")
    |}""".stripMargin.replace("@@@", quotes))(
    "2027-01 8 15 Some(2027) None Vector(Some(2027), Some(01), None) Some(2027)", "2026-12-31 20 30 Some(2026) Some(31) Vector(Some(2026), Some(12), Some(31)) Some(2026)",
    "true false true None", "żółw am DATE und DATE żółw am 7 und 10",
    "Vector(a, b, c, , d) Vector(ż, a, b) -a-b-c- Vector()", "Vector(<a>, <b>) Vector(<a><b>) Some(a) Some(aa) Some(Vector(Some(a), Some(bcd), Some()))",
    "Vector(STRAßE, Żółw) Some(1) 2 false",
    "Err(RegexError(a '(' has no ')')) Err(RegexError(there is nothing to repeat)) Err(RegexError(a number after '\\' isn't supported)) Err(RegexError(looking ahead or back with '(?' isn't supported)) true true",
    "Vector(0, 10) Some(Ż) Some(Vector(Some(aa), Some(aaa))) false")

  test("random patterns find the same as in Java") {
    val random = scala.util.Random(5)
    def one(depth: Int): String = random.nextInt(if depth > 2 then 6 else 9) match
      case 0 | 1 | 2 => random.nextInt(3) match { case 0 => "a"; case 1 => "b"; case _ => "ż" }
      case 3         => "[ab]"
      case 4         => "[^a]"
      case 5         => "."
      case 6         => s"(${many(depth + 1)}|${many(depth + 1)})"
      case 7         => s"(?:${many(depth + 1)}|a)"
      case _         => s"(${many(depth + 1)})"
    // Each part needs at least one character. What a group in a repetition keeps after an empty round differs between languages.
    def many(depth: Int): String = List.fill(1 + random.nextInt(3))(one(depth) + List("", "", "+", "+?", "{1,2}", "{2}")(random.nextInt(6))).mkString
    val cases = List.fill(300) {
      val pattern = many(0) + List("", "a*", "b*?a", "$", "(a)?")(random.nextInt(5))
      (pattern, List.fill(random.nextInt(12))("abżB"(random.nextInt(4))).mkString)
    }
    def show(text: String) = if text == null then "-" else text
    val expected = cases.map { (pattern, text) =>
      val matcher = java.util.regex.Pattern.compile(pattern).matcher(text)
      Iterator.continually(matcher).takeWhile(_.find()).map(m => s"${m.start},${m.end}:${(1 to m.groupCount).map(i => show(m.group(i))).mkString(",")}").mkString(";")
    }
    val calls = cases.map((pattern, text) => s"  show($quotes${pattern.replace("$", "\\$")}$quotes, \"$text\")").mkString("\n")
    val outcome = run(s"""import jez.regex.*
      |fn show(pattern: String, text: String): Unit = print(Regex(pattern).findAll(text).map(m => "$${m.start},$${m.end}:$${m.groups.map(_.getOrElse("-")).join(",")}").join(";"))
      |fn main(): Unit = {
      |$calls
      |}
      |""".stripMargin, jez.lower.BuildMode.Development)
    assertEquals((outcome.status, outcome.errors), (0, ""))
    // With -1, empty lines at the end count too.
    val found = outcome.output.split("\n", -1).toList
    for (((pattern, text), wanted), found) <- cases.zip(expected).zip(found) do assertEquals(found, wanted, s"$pattern in '$text'")
    assertEquals(outcome.output, lines(expected))
  }

  test("a pattern with a mistake stops the program") {
    val outcome = run("import jez.regex.*\nfn main(): Unit = print(Regex(\"[\"))\n", jez.lower.BuildMode.Development)
    assert(outcome.errors.contains("the pattern '[' has a mistake: a '[' has no ']'"), outcome.errors)
  }
