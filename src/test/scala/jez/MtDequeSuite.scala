package jez

import scala.collection.mutable

import jez.lower.BuildMode

class MtDequeSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.MtDeque\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "both ends and indexes",
    """vl q = MtDeque[Int]()
      |print("$q ${q.size} ${q.isEmpty} ${q.headOption} ${q.removeHeadOption()} ${q.removeLastOption()}")
      |q.add(2)
      |q.addFirst(1)
      |q.add(3)
      |q.addFirst(0)
      |print("$q ${q.head} ${q.last} ${q.headOption} ${q.size} ${q.isEmpty}")
      |print("${q[0]} ${q[1]} ${q[2]} ${q[-1]} ${q[-2]} ${q[-4]}")
      |q[-4] = 10
      |q[1] = 11
      |q[-2] = 12
      |q[3] = 13
      |print(q)
      |print("${q.removeHead()} ${q.removeLast()} ${q.removeLastOption()} ${q.removeHeadOption()}")
      |print(q)
      |q.addFirst(7)
      |print("${q.head} ${q.last} ${q.removeLast()} $q")
      |q.add(8)
      |print("${q.head} ${q.last} ${q.removeHead()} $q")""".stripMargin
  )(
    "MtDeque() 0 true None None None",
    "MtDeque(0, 1, 2, 3) 0 3 Some(0) 4 false",
    "0 1 2 3 2 0",
    "MtDeque(10, 11, 12, 13)",
    "10 13 Some(12) Some(11)",
    "MtDeque()",
    "7 7 7 MtDeque()",
    "8 8 8 MtDeque()"
  )

  testBody(
    "texts around the end of the memory",
    """vl q = MtDeque[String]()
      |for (i : 0 until 6) q.add("a$i")
      |for (i : 0 until 5) q.removeHead()
      |// These go on at the start of the memory, and then it has to grow.
      |for (i : 0 until 5) q.add("b$i")
      |print(q)
      |for (i : 0 until 20) q.add("c$i")
      |print("${q.size} ${q.head} ${q[1]} ${q[5]} ${q[6]} ${q.last}")
      |for (i : 0 until 24) q.removeHead()
      |for (i : 0 until 3) q.addFirst("d$i")
      |print(q)
      |q.clear()
      |for (i : 0 until 3) q.addFirst("e$i")
      |print("$q ${q.size}")
      |vl few = MtDeque[Vector[String]](limit = 3)
      |for (i : 0 until 8) few.add(Vector("f$i"))
      |print("$few ${few[0]} ${few[-1]}")
      |for (i : 0 until 4) few.addFirst(Vector("g$i"))
      |print(few)""".stripMargin
  )(
    "MtDeque(a5, b0, b1, b2, b3, b4)",
    "26 a5 b0 b4 c0 c19",
    "MtDeque(d2, d1, d0, c18, c19)",
    "MtDeque(e2, e1, e0) 3",
    "MtDeque(Vector(f5), Vector(f6), Vector(f7)) Vector(f5) Vector(f7)",
    "MtDeque(Vector(g3), Vector(g2), Vector(g1))"
  )

  testBody(
    "bounded deques",
    """vl q = MtDeque[String](limit = 2)
      |q.add("a")
      |q.add("b")
      |q.add("c")
      |print(q)
      |q.addFirst("d")
      |q.addFirst("e")
      |print("$q ${q.limit}")
      |q.clear()
      |q.add("f")
      |print("$q ${q.limit}")
      |vl one = MtDeque[Int](1)
      |one.add(1)
      |one.add(2)
      |print(one)
      |one.addFirst(3)
      |one.addFirst(4)
      |print(one)
      |print(one.removeHead())
      |print(one.removeLastOption())""".stripMargin
  )("MtDeque(b, c)", "MtDeque(e, d) 2", "MtDeque(f) 2", "MtDeque(2)", "MtDeque(4)", "4", "None")

  testBody(
    "use it as a collection",
    """vl q = MtDeque.from(List(1, 2, 3))
      |q.addFirst(0)
      |vl vector = q.toVector
      |vl array = q.toArray
      |vl other = MtDeque.from(q)
      |q[-1] = 9
      |q.add(4)
      |print(q.map(_ * 2))
      |print("${q.foldLeft(0, (a, b) => a + b)} ${q.exists(_ == 9)} ${q.take(2)}")
      |for (x : q) {
      |  printil("$x ")
      |  q.removeHead()
      |  q.add(5)
      |}
      |print()
      |print(q)
      |q.clear()
      |array[0] = 7
      |print("$vector $array $other $q")
      |vl copy = MtDeque.from(array)
      |array[1] = 8
      |copy[0] = 9
      |print("$copy $array ${MtDeque.from(Vector[Int]())}")
      |print(MtDeque.from(Set(5)))""".stripMargin
  )(
    "Vector(0, 2, 4, 18, 8)",
    "16 true Vector(0, 1)",
    "0 1 2 9 4 ",
    "MtDeque(5, 5, 5, 5, 5)",
    "Vector(0, 1, 2, 3) Array(7, 1, 2, 3) MtDeque(0, 1, 2, 3) MtDeque()",
    "MtDeque(9, 1, 2, 3) Array(7, 8, 2, 3) MtDeque()",
    "MtDeque(5)"
  )

  testProgram(
    "move strings and objects between the ends",
    """import jez.collections.MtDeque
      |class Item(vl name: String)
      |fn main(): Unit = {
      |  vl words = MtDeque[String]()
      |  vl items = MtDeque[Item]()
      |  mt correct = true
      |  for (round : 0 until 30) {
      |    vl saved = Item("saved$round")
      |    for (i : 0 until 101) {
      |      vl name = "$round:$i"
      |      if (round % 2 == 0) {
      |        words.add(name)
      |        items.add(Item(name))
      |      }
      |      else {
      |        words.addFirst(name)
      |        items.addFirst(Item(name))
      |      }
      |    }
      |    items[50] = saved
      |    words[-51] = saved.name
      |    for (i : 0 until 50) {
      |      vl a = if (round % 2 == 0) i else 100 - i
      |      vl b = 100 - a
      |      correct = correct && words.removeHead() == "$round:$a"
      |      correct = correct && items.removeHead().name == "$round:$a"
      |      correct = correct && words.removeLast() == "$round:$b"
      |      correct = correct && items.removeLast().name == "$round:$b"
      |    }
      |    correct = correct && words.removeHead() == saved.name && items.removeLast() == saved
      |    correct = correct && words.isEmpty && items.isEmpty
      |  }
      |  print("$correct ${words.size} ${items.size}")
      |}""".stripMargin
  )("true 0 0")

  test("empty ends, bad indexes and bad limits stop the program") {
    val programs = List(
      "print(MtDeque[Int](0))" -> "the limit of an MtDeque must be at least 1",
      "print(MtDeque[Int](-1))" -> "the limit of an MtDeque must be at least 1",
      "print(MtDeque[Int]().head)" -> "'head' needs at least one element",
      "print(MtDeque[Int]().last)" -> "'last' needs at least one element",
      "print(MtDeque[Int]().removeHead())" -> "'removeHead' needs at least one element",
      "print(MtDeque[Int]().removeLast())" -> "'removeLast' needs at least one element",
      "print(MtDeque.from(Vector(1, 2))[2])" -> "there is no element 2, because the size is 2",
      "print(MtDeque.from(Vector(1, 2))[-3])" -> "there is no element -3, because the size is 2",
      "vl q = MtDeque.from(Vector(1, 2)); q[2] = 3" -> "there is no element 2, because the size is 2",
      "vl q = MtDeque.from(Vector(1, 2)); q[-3] = 3" -> "there is no element -3, because the size is 2"
    )
    for mode <- BuildMode.values; (code, message) <- programs do
      val outcome = run(program(code), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  test("random operations, compared with ArrayDeque in Scala") {
    val random = scala.util.Random(1)
    for limit <- List(2147483647, 7, 1) do
      val now = mutable.ArrayDeque.empty[Int]
      val expected = mutable.ArrayBuffer.empty[String]
      val steps = (1 to 600).toList.map { _ =>
        val value = random.nextInt(100)
        val code = random.nextInt(16) match
          case 0 if now.nonEmpty =>
            expected += now.removeHead().toString
            "print(q.removeHead())"
          case 1 if now.nonEmpty =>
            expected += now.removeLast().toString
            "print(q.removeLast())"
          case 2 =>
            expected += now.removeHeadOption().fold("None")(v => s"Some($v)")
            "print(q.removeHeadOption())"
          case 3 =>
            expected += now.removeLastOption().fold("None")(v => s"Some($v)")
            "print(q.removeLastOption())"
          case 4 | 5 if now.nonEmpty =>
            val position = random.nextInt(now.size)
            val index = if random.nextBoolean() then position else position - now.size
            expected += now(position).toString
            s"print(q[$index])"
          case 6 | 7 if now.nonEmpty =>
            val position = random.nextInt(now.size)
            val index = if random.nextBoolean() then position else position - now.size
            now(position) = value
            s"q[$index] = $value"
          case 8 =>
            now.clear()
            "q.clear()"
          case 9 | 10 | 11 =>
            if now.size == limit then
              val _ = now.removeLast()
            val _ = now.prepend(value)
            s"q.addFirst($value)"
          case _ =>
            if now.size == limit then
              val _ = now.removeHead()
            val _ = now.append(value)
            s"q.add($value)"
        expected += now.mkString("MtDeque(", ", ", ")")
        expected += (if now.isEmpty then "0 true None" else s"${now.size} false Some(${now.head}) ${now.head} ${now.last}")
        s"""$code
           |print(q)
           |if (q.isEmpty) print("$${q.size} $${q.isEmpty} $${q.headOption}")
           |else print("$${q.size} $${q.isEmpty} $${q.headOption} $${q.head} $${q.last}")""".stripMargin
      }
      val parts = steps.grouped(50).toList.zipWithIndex.map { (some, index) =>
        s"fn part$index(q: MtDeque[Int]): Unit = {\n${some.mkString("\n")}\n}"
      }
      val source =
        s"""import jez.collections.MtDeque
           |${parts.mkString("\n")}
           |fn main(): Unit = {
           |vl q = MtDeque[Int]($limit)
           |${parts.indices.map(index => s"part$index(q)").mkString("\n")}
           |}""".stripMargin
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected.toList), ""), s"$mode, limit $limit")
  }
