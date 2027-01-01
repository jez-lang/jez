package jez

import scala.collection.mutable

import jez.lower.BuildMode

class MtDisjointSetSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.MtDisjointSet\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "long chains",
    """vl d = MtDisjointSet[Int]()
      |// Equal groups join in pairs, which makes the longest ways to a root.
      |mt step = 1
      |while (step < 4096) {
      |  for (i : 0 until 4096 / (2 * step)) d.union(i * 2 * step, i * 2 * step + step)
      |  step *= 2
      |}
      |print("${d.size} ${d.groupCount} ${d.groupSize(4095)}")
      |print((0 until 4096).forall(i => d.connected(i, 4095 - i) && d.representative(i) == d.representative(0)))
      |d.add(5000)
      |print("${d.connected(4095, 5000)} ${d.union(5000, 4095)} ${d.groupSize(5000)} ${d.union(0, 5000)}")
      |d.clear()
      |print("$d ${d.groupCount}")
      |print("${d.union(1, 2)} ${d.groups}")""".stripMargin
  )(
    "4096 1 4096",
    "true",
    "false true 4097 false",
    "MtDisjointSet() 0",
    "true Vector(Vector(1, 2))"
  )

  testBody(
    "empty and unknown elements",
    """vl d = MtDisjointSet[String]()
      |print("$d ${d.size} ${d.groupCount} ${d.isEmpty} ${d.groups}")
      |print("${d.connected("a", "a")} ${d.connected("a", "b")} ${d.representative("a")} ${d.groupSize("a")} ${d.contains("a")}")
      |print("${d.size} ${d.groupCount}")
      |print(d.union("a", "a"))
      |d.add("a")
      |print("${d.size} ${d.groupCount} ${d.isEmpty} ${d.connected("a", "b")}")
      |print(d.union("a", "b"))
      |print(d.union("b", "a"))
      |print("${d.groups} ${d.groupCount} ${d.groupSize("b")} ${d.representative("a") == d.representative("b")}")
      |d.clear()
      |print("$d ${d.size} ${d.groupCount} ${d.isEmpty} ${d.groups}")
      |print(d.union("b", "c"))
      |print(d.groups)""".stripMargin
  )(
    "MtDisjointSet() 0 0 true Vector()",
    "true false a 1 false",
    "0 0",
    "false",
    "1 1 false false",
    "true",
    "false",
    "Vector(Vector(a, b)) 1 2 true",
    "MtDisjointSet() 0 0 true Vector()",
    "true",
    "Vector(Vector(b, c))"
  )

  testBody(
    "group order and representatives",
    """vl d = MtDisjointSet.from(List("a", "b", "c", "d", "e", "b"))
      |print("${d.groups} ${d.groupCount}")
      |print(d.union("c", "e"))
      |vl root = d.representative("e")
      |print(d.union("a", "c"))
      |print("${root == d.representative("a")} ${d.groupSize("e")} ${d.connected("a", "e")}")
      |print(d.union("d", "b"))
      |print("${d.groups} ${d.groupCount} ${d.size}")
      |print(d.union("b", "e"))
      |print("${d.groups} ${d.groupCount} ${d.groupSize("d")} ${d.representative("b") == root}")""".stripMargin
  )(
    "Vector(Vector(a), Vector(b), Vector(c), Vector(d), Vector(e)) 5",
    "true",
    "true",
    "true 3 true",
    "true",
    "Vector(Vector(a, c, e), Vector(b, d)) 2 5",
    "true",
    "Vector(Vector(a, b, c, d, e)) 1 5 true"
  )

  testBody(
    "use it as a collection",
    """vl d = MtDisjointSet.from(Array(3, 5, 3, 2))
      |print(d.union(3, 2))
      |vl groups = d.groups
      |vl vector = d.toVector
      |vl array = d.toArray
      |vl copy = MtDisjointSet.from(d)
      |print("${d.map(_ * 2)} ${d.find(_ < 3)} ${d.foldLeft(0, (a, b) => a + b)}")
      |print("${d.contains(5)} ${copy.groups}")
      |for (x : d) {
      |  printil("$x ")
      |  d.add(x + 10)
      |}
      |print()
      |print(d)
      |d.clear()
      |array[0] = 4
      |print("$groups $vector $array ${copy.groups} $d")""".stripMargin
  )(
    "true",
    "Vector(6, 10, 4) Some(2) 10",
    "true Vector(Vector(3), Vector(5), Vector(2))",
    "3 5 2 ",
    "MtDisjointSet(3, 5, 2, 13, 15, 12)",
    "Vector(Vector(3, 2), Vector(5)) Vector(3, 5, 2) Array(4, 5, 2) Vector(Vector(3), Vector(5), Vector(2)) MtDisjointSet()"
  )

  testBody(
    "join a long chain",
    """vl d = MtDisjointSet[Int]()
      |mt joined = 0
      |for (i : 1 until 100000) if (d.union(i - 1, i)) joined += 1
      |vl root = d.representative(0)
      |mt correct = true
      |for (i : 0 until 100000) {
      |  correct = correct && d.representative(i) == root && d.groupSize(i) == 100000
      |}
      |vl groups = d.groups
      |print("$joined $correct ${d.size} ${d.groupCount} ${groups.size} ${groups[0].size}")
      |print("${groups[0].head} ${groups[0].last} ${d.union(99999, 0)}")""".stripMargin
  )("99999 true 100000 1 1 100000", "0 99999 false")

  testBody(
    "join groups of equal sizes",
    """vl d = MtDisjointSet.from(0 until 1024)
      |mt step = 1
      |while (step < 1024) {
      |  for (i : 0 until 1024 by step * 2) d.union(i, i + step)
      |  step *= 2
      |}
      |print("${d.groupCount} ${d.forall(x => d.connected(x, 0))} ${d.groups == Vector((0 until 1024).toVector)}")
      |print("${d.groupSize(1023)} ${d.representative(1023) == d.representative(0)}")""".stripMargin
  )("1 true true", "1024 true")

  test("random operations, compared with a map in Scala") {
    val random = scala.util.Random(1)
    val now = mutable.LinkedHashMap.empty[Int, Int]
    val expected = mutable.ArrayBuffer.empty[String]
    def add(value: Int): Unit =
      val _ = now.getOrElseUpdate(value, value)
    def representative(value: Int): Int = now.getOrElse(value, value)
    def groupSize(value: Int): Int =
      if now.contains(value) then now.valuesIterator.count(_ == representative(value)) else 1
    val steps = (1 to 600).toList.map { _ =>
      val (a, b) = (random.nextInt(40), random.nextInt(40))
      val code = random.nextInt(24) match
        case 0 =>
          now.clear()
          "d.clear()"
        case n if n < 8 =>
          add(a)
          s"d.add($a)"
        case n if n < 20 =>
          add(a)
          add(b)
          val (first, second) = (representative(a), representative(b))
          if first != second then
            val (larger, smaller) = if groupSize(a) >= groupSize(b) then (first, second) else (second, first)
            for value <- now.keysIterator.filter(value => now(value) == smaller).toList do now(value) = larger
          val _ = expected += (first != second).toString
          s"print(d.union($a, $b))"
        case _ => ""
      val roots = now.valuesIterator.toVector.distinct
      val groups = roots.map(root => now.keysIterator.filter(value => now(value) == root).mkString("Vector(", ", ", ")"))
      val _ = expected += s"${now.size} ${roots.size} ${groups.mkString("Vector(", ", ", ")")}"
      val _ = expected += s"${representative(a)} ${groupSize(a)} ${now.contains(a)} ${representative(a) == representative(b)}"
      s"""$code
         |show(d, $a, $b)""".stripMargin
    }
    val parts = steps.grouped(50).toList.zipWithIndex.map { (some, index) =>
      s"fn part$index(d: MtDisjointSet[Int]): Unit = {\n${some.mkString("\n")}\n}"
    }
    val source =
      s"""import jez.collections.MtDisjointSet
         |fn show(d: MtDisjointSet[Int], a: Int, b: Int): Unit = {
         |  print("$${d.size} $${d.groupCount} $${d.groups}")
         |  print("$${d.representative(a)} $${d.groupSize(a)} $${d.contains(a)} $${d.connected(a, b)}")
         |}
         |${parts.mkString("\n")}
         |fn main(): Unit = {
         |  vl d = MtDisjointSet[Int]()
         |  ${parts.indices.map(index => s"part$index(d)").mkString("\n")}
         |}""".stripMargin
    for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected.toList), ""), mode)
  }
