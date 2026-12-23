package jez

import scala.collection.mutable

import jez.lower.BuildMode

class PrefixMapSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.PrefixMap\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "find by prefix",
    """vl m = PrefixMap.from(List("ab" -> 2, "a" -> 1, "b" -> 3, "abd" -> 4))
      |print("${m.longestPrefixOf("abc")} ${m.longestPrefixOf("ac")} ${m.longestPrefixOf("abd")} ${m.longestPrefixOf("abde")}")
      |print("${m.longestPrefixOf("")} ${m.longestPrefixOf("c")} ${m.longestPrefixOf("0")} ${m.removed("ab").longestPrefixOf("abc")}")
      |vl rest = m.updated("", 0)
      |print("${rest.longestPrefixOf("")} ${rest.longestPrefixOf("xyz")} ${rest.longestPrefixOf("abc")}")
      |print("${m.startingWith("ab")} ${m.startingWith("abd")} ${m.startingWith("abde")} ${m.startingWith("c")}")
      |print("${m.startingWith("") == m} ${PrefixMap[Int]().startingWith("a")} ${PrefixMap[Int]().longestPrefixOf("a")}")
      |vl words = PrefixMap.from(List("é" -> 1, "éa" -> 2, "è" -> 3, "漢字" -> 4, "漢" -> 5, "😀b" -> 6))
      |print("${words.startingWith("é")} ${words.longestPrefixOf("漢字x")} ${words.longestPrefixOf("漢x")} ${words.longestPrefixOf("ê")} ${words.longestPrefixOf("😀")}")""".stripMargin
  )(
    "Some((ab, 2)) Some((a, 1)) Some((abd, 4)) Some((abd, 4))",
    "None None None Some((a, 1))",
    "Some((, 0)) Some((, 0)) Some((ab, 2))",
    "PrefixMap(ab -> 2, abd -> 4) PrefixMap(abd -> 4) PrefixMap() PrefixMap()",
    "true PrefixMap() None",
    "PrefixMap(é -> 1, éa -> 2) Some((漢字, 4)) Some((漢, 5)) None None"
  )

  testBody(
    "use it as a map",
    """mt m = PrefixMap[Int]().updated("b", 1).append(("a", 2)) + List("c" -> 3, "a" -> 4)
      |vl old = m
      |m = m.removed("b").removed("z").updated("c", 5)
      |print("$m $old ${m.size} ${m["a"]} ${m.get("b")} ${m.contains("c")}")
      |print("${m.keys} ${m.values} ${m.headOption} ${m.last} ${m.toSortedMap}")
      |print("${old.filter(_[1] > 1)} ${old.partition(_[1] > 3)}")
      |print(old.map((key, value) => "$key$value"))
      |print("${m == PrefixMap.from(List("c" -> 5, "a" -> 4))} ${m == old} ${Set(m, old, m + m).size}")
      |vl none = PrefixMap[Int]()
      |print("$none ${none.isEmpty} ${none.headOption}")""".stripMargin
  )(
    "PrefixMap(a -> 4, c -> 5) PrefixMap(a -> 4, b -> 1, c -> 3) 2 4 None true",
    "SortedSet(a, c) Vector(4, 5) Some((a, 4)) (c, 5) SortedMap(a -> 4, c -> 5)",
    "PrefixMap(a -> 4, c -> 3) (PrefixMap(a -> 4), PrefixMap(b -> 1, c -> 3))",
    "Vector(a4, b1, c3)",
    "true false 2",
    "PrefixMap() true None"
  )

  test("missing keys and empty maps stop the program") {
    for (code, message) <- List("PrefixMap[Int]()[\"a\"]" -> "there is no key 'a'", "PrefixMap[Int]().last" -> "'last' needs at least one element")
      mode <- BuildMode.values
    do
      val outcome = run(program(s"print($code)"), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  // Short texts share many prefixes. The longer ones make a tree with several levels.
  for (name, longest, count) <- List(("short texts", 4, 500), ("long texts", 9, 1200)) do
    test(s"random changes, compared with a map in Scala: $name") {
      val random = scala.util.Random(1)
      def text(): String = Vector.fill(random.nextInt(longest + 1))("abé漢"(random.nextInt(4))).mkString
      var now = Map.empty[String, Int]
      val expected = mutable.ArrayBuffer.empty[String]
      val steps = (1 to count).toList.map { value =>
        val (key, asked) = (text(), text())
        val adds = random.nextInt(4) > 0
        // All of these characters have the same order in UTF-16 and in UTF-8.
        now = if adds then now.updated(key, value) else now - now.keys.toVector.sorted.find(_ >= key).getOrElse(key)
        val found = asked.inits.collectFirst { case start if now.contains(start) => s"($start, ${now(start)})" }
        val prefix = asked.take(2)
        expected += s"${now.size} ${found.fold("None")(pair => s"Some($pair)")}"
        expected += now.toVector.filter(_._1.startsWith(prefix)).sorted.map((k, v) => s"$k -> $v").mkString("PrefixMap(", ", ", ")")
        s"""($adds, "$key", $value, "$asked", "$prefix")"""
      }
      val parts = steps.grouped(100).toList
      val source =
        s"""import jez.collections.PrefixMap
           |${parts.zipWithIndex.map((some, i) => s"fn part$i: Vector[(Boolean, String, Int, String, String)] = Vector(${some.mkString(", ")})").mkString("\n")}
           |fn main(): Unit = {
           |  mt now = PrefixMap[Int]()
           |  vl versions = MtVector[(PrefixMap[Int], String, String)]()
           |  for (part : List(${parts.indices.map(i => s"part$i").mkString(", ")})) for ((adds, key, value, asked, prefix) : part) {
           |    now =
           |      if (adds) now.updated(key, value)
           |      else now.toSortedMap.atOrAfter(key) match {
           |        case Some((next, _)) => now.removed(next)
           |        case None            => now.removed(key)
           |      }
           |    versions.add((now, asked, prefix))
           |  }
           |  for ((m, asked, prefix) : versions) {
           |    print("$${m.size} $${m.longestPrefixOf(asked)}")
           |    print(m.startingWith(prefix))
           |  }
           |}""".stripMargin
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected.toList), ""), mode)
    }
