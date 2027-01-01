package jez

import java.nio.charset.StandardCharsets.UTF_8
import java.text.Normalizer

import jez.lower.BuildMode

/** Checks `jez.text`. */
class TextSuite extends ProgramChecks:

  test("normal forms are those of Java") {
    // Later versions of Unicode only add characters.
    val known = (1 to 0x10FFFF).filter(c => Character.isDefined(c) && (c < 0xD800 || c > 0xDFFF) && c != '\n' && c != '\r')
    val special = known.filter { c =>
      val kind = Character.getType(c)
      kind == Character.NON_SPACING_MARK || kind == Character.COMBINING_SPACING_MARK || !Normalizer.isNormalized(Character.toString(c), Normalizer.Form.NFKD) && (c < 0xAC00 || c % 50 == 0)
    }
    val random = scala.util.Random(3)
    val texts = known.grouped(200).map(_.map(Character.toString(_)).mkString(" ")) ++
      Iterator.fill(3000)((0 until random.between(1, 30)).map(_ => Character.toString(if random.nextInt(4) == 0 then 'a' + random.nextInt(26) else special(random.nextInt(special.length)))).mkString) ++
      Iterator.fill(5)((0 until 400).map(_ => Character.toString(Array(0x301, 0x323, 0x345, 0x5B0)(random.nextInt(4)))).mkString("a", "", "b"))
    val lines = texts.toList
    val source =
      """import jez.text.*
        |fn main(): Unit = {
        |  mt line = input()
        |  while (line.nonEmpty) {
        |    for (text : line) for (form : List(NormalForm.Nfc, NormalForm.Nfd, NormalForm.Nfkc, NormalForm.Nfkd)) print(text.normalized(form))
        |    line = input()
        |  }
        |}""".stripMargin
    val outcome = run(source, BuildMode.Development, input = lines.map(_ + "\n").mkString.getBytes(UTF_8))
    assertEquals(outcome.errors, "")
    val expected = lines.flatMap(line => List(Normalizer.Form.NFC, Normalizer.Form.NFD, Normalizer.Form.NFKC, Normalizer.Form.NFKD).map(Normalizer.normalize(line, _)))
    for (found, wanted) <- outcome.output.split("\n", -1).toList.zip(expected) do assertEquals(found, wanted)
    assertEquals(outcome.output.count(_ == '\n'), expected.length)
  }

  testProgram("what a reader sees as one character", """import jez.text.*
    |fn show(text: String): Unit = print(text.graphemes.map(_.size).join(" ") + " ${text.graphemeCount == text.graphemes.size} ${text.graphemes.join("") == text}")
    |fn main(): Unit = {
    |  show("")
    |  show("abc")
    |  show("a\r\nb\n\rc")
    |  show("e\u0301\u0323x\u0301")
    |  show("\u0301a")
    |  show("🇵🇱🇩🇪🇫")
    |  show("👩‍👩‍👧👍🏽❤️")
    |  show("👩\u200D\u0301\u200D👩a\u200D👩")
    |  show("한국어\u1112\u1161\u11AB\u11AB\u1100")
    |  show("क्षि क्‍ष กำ")
    |  show("ab\u0000\u0301")
    |}""".stripMargin)(" true true", "1 1 1 true true", "1 2 1 1 1 1 true true", "3 2 true true", "1 1 true true", "2 2 1 true true", "5 2 2 true true", "4 1 2 1 true true",
    "1 1 1 4 1 true true", "4 1 4 1 2 true true", "1 1 1 1 true true")

  testProgram("a rope is the same as a String", """import jez.random.Random
    |import jez.text.Rope
    |fn main(): Unit = {
    |  vl random = Random(7)
    |  vl parts = List("a\nżó", "xyz", "\r\n", "😀b")
    |  mt wrong = 0
    |  for (round : 0 until 60) {
    |    mt text = ""
    |    mt rope = Rope()
    |    for (step : 0 until 60) {
    |      vl start = random.int(0 until text.size + 1)
    |      vl end = start + (if (random.int(0 until 3) == 0) random.int(0 until text.size - start + 1) else 0)
    |      vl length = if (random.int(0 until 5) == 0) random.int(0 until 5000) else random.int(0 until 20)
    |      mt added = ""
    |      while (added.size < length) added += parts[random.int(0 until 4)]
    |      vl before = rope
    |      vl old = text
    |      text = text.take(start) + added + text.drop(end)
    |      rope = rope.replaced(start, end, added)
    |      if (before.toString != old || rope.size != text.size || rope.lineCount != text.split("\n").size) wrong += 1
    |    }
    |    if (rope.toString != text || rope != Rope.from(text) || rope.pieces.exists(_.size > 1024)) wrong += 1
    |    vl from = random.int(0 until text.size + 1)
    |    vl to = random.int(0 until text.size + 1)
    |    if (rope[from:to].toString != text[from:to] || rope[-to:].toString != text[-to:] || rope.part(from, to) != text[from:to]) wrong += 1
    |    if (rope.take(from) + rope.drop(from) != rope) wrong += 1
    |    if (text.size > 0 && rope[from % text.size] != text[from % text.size]) wrong += 1
    |    for (part : List("b\r", "żóx", "😀b😀b", text[from:from + 2000], "nowhere")) {
    |      if (rope.indexOf(part) != text.indexOf(part)) wrong += 1
    |      if (rope.indexOf(part, from) != text.drop(from).indexOf(part).map(_ + from)) wrong += 1
    |    }
    |    vl lines = text.split("\n")
    |    mt position = 0
    |    for (i, line : lines.enumerate()) {
    |      if (rope.lineStart(i) != position || rope.lineAt(position) != i || rope.lineAt(position + line.size) != i) wrong += 1
    |      if (rope.line(i) != (if (line.endsWith("\r") && i < lines.size - 1) line.take(line.size - 1) else line)) wrong += 1
    |      position += line.size + 1
    |    }
    |  }
    |  print(wrong)
    |}""".stripMargin)("0")

  testProgram("steps through a rope", """import jez.text.*
    |fn main(): Unit = {
    |  vl parts = List("a", "👩‍👩‍👧", "🇵🇱", "\r\n", "é", "क्षि", "ż", "한국", "🇩🇪🇫🇷", "\n")
    |  mt text = ""
    |  for (i : 0 until 2000) text += parts[i * i % 97 % 10]
    |  for (_ : 0 until 1500) text += "🇵🇱"
    |  for (_ : 0 until 1500) text += "e\u0301"
    |  vl rope = Rope.from(text)
    |  vl stops = MtVector(0)
    |  for (one : text.graphemes) stops.add(stops[-1] + one.size)
    |  mt at = 0
    |  mt wrong = 0
    |  for (i : 1 until stops.size) {
    |    if (rope.graphemeAfter(at) != stops[i] || rope.graphemeBefore(stops[i]) != at) wrong += 1
    |    at = stops[i]
    |  }
    |  print("$wrong ${at == rope.size} ${rope.graphemeAfter(at) == at} ${rope.graphemeBefore(0)}")
    |  vl family = Rope.from("a👩‍👩‍👧b")
    |  print("${family.graphemeBefore(4)} ${family.graphemeAfter(4)}")
    |}""".stripMargin)("0 true true 0", "1 6")

  testProgram("what a rope shows", """import jez.text.Rope
    |fn main(): Unit = {
    |  vl rope = Rope.from("one\r\ntwo\nthree\n")
    |  print(rope.lines)
    |  print("${rope.lineCount} ${rope.line(0)} ${rope.line(1)} ${rope.line(3).size} ${Rope().lineCount}")
    |  printil(rope.replaced(5, 8, "2"))
    |  print(rope[::-1].size)
    |  print(Map(rope -> 1).get(Rope.from("one\r\n") + Rope.from("two\nthree\n")))
    |  print("${rope.indexOf("")} ${Rope().indexOf("")} ${Rope().indexOf("a")} ${rope[-2]}")
    |}""".stripMargin)("Vector(one, two, three, )", "4 one two 0 1", "one\r", "2", "three", "15", "Some(1)", "Some(0) Some(0) None e")
