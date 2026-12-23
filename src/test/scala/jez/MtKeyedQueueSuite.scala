package jez

import jez.lower.BuildMode

class MtKeyedQueueSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.MtKeyedQueue\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "add, change and remove priorities",
    """vl q = MtKeyedQueue[String, Int]()
      |print("$q ${q.size} ${q.isEmpty} ${q.headOption} ${q.removeHeadOption()} ${q.get("a")}")
      |q["a"] = 10
      |q["b"] = 50
      |q["b"] = 1
      |print("$q ${q.head} ${q.headOption} ${q["a"]} ${q.get("b")} ${q.size}")
      |q["c"] = 20
      |q["b"] = 100
      |print(q.removeHead())
      |q.remove("c")
      |print("$q ${q.contains("a")} ${q.contains("c")} ${q.get("c")}")
      |q.remove("missing")
      |print(q.removeHeadOption())
      |print(q.removeHeadOption())
      |q["a"] = -1
      |q.clear()
      |q["b"] = 2
      |print("$q ${q.size} ${q.isEmpty}")""".stripMargin
  )(
    "MtKeyedQueue() 0 true None None None",
    "MtKeyedQueue(a -> 10, b -> 1) (b, 1) Some((b, 1)) 10 Some(1) 2",
    "(a, 10)",
    "MtKeyedQueue(b -> 100) false false None",
    "Some((b, 100))",
    "None",
    "MtKeyedQueue(b -> 2) 1 false"
  )

  testBody(
    "use it as a collection",
    """vl q = MtKeyedQueue[Int, Int]()
      |q[1] = 4
      |q[2] = 5
      |q[3] = 4
      |vl saved = q.toVector
      |print(q.map((key, priority) => key * priority).sorted)
      |print("${q.foldLeft(0, (a, pair) => a + pair[1])} ${q.exists(_[0] == 3)}")
      |vl other = MtKeyedQueue[Int, Int]()
      |other[1] = 4
      |other[2] = 5
      |other[3] = 4
      |vl same = q
      |print("${q == other} ${q == same}")
      |for ((key, priority) : q) {
      |  q.remove(key)
      |  q[key + 10] = priority + 1
      |}
      |print(saved.sorted(x => x))
      |print(q.toVector.sorted(x => x))
      |print(q.removeHead()[1])
      |print(q.removeHead()[1])
      |print(q.removeHead()[1])
      |q.clear()
      |print("${q == same} $q")""".stripMargin
  )(
    "Vector(4, 10, 12)", "13 true", "false true",
    "Vector((1, 4), (2, 5), (3, 4))", "Vector((11, 5), (12, 6), (13, 5))",
    "5", "5", "6", "true MtKeyedQueue()"
  )

  testBody(
    "reverse and different priority types",
    """vl q = MtKeyedQueue[String, Int](reverse = true)
      |q["low"] = 1
      |q["high"] = 10
      |q["low"] = 20
      |print(q.head)
      |q["low"] = -1
      |print(q.removeHead())
      |print(q.removeHead())
      |vl words = MtKeyedQueue[Int, String]()
      |words[1] = "zebra"
      |words[2] = "apple"
      |words[1] = "aardvark"
      |print(words.removeHead())
      |print(words.removeHead())
      |vl pairs = MtKeyedQueue[Int, (Int, String)]()
      |pairs[1] = (2, "a")
      |pairs[2] = (1, "z")
      |pairs[3] = (1, "a")
      |while (pairs.nonEmpty) print(pairs.removeHead())""".stripMargin
  )("(low, 20)", "(high, 10)", "(low, -1)", "(1, aardvark)", "(2, apple)", "(3, (1, a))", "(2, (1, z))", "(1, (2, a))")

  testBody(
    "numbers that are not numbers",
    """vl q = MtKeyedQueue[Int, Double]()
      |vl nan = 0.0 / 0.0
      |q[1] = nan
      |q[2] = 2.5
      |q[3] = 1.5
      |q[4] = nan
      |q[1] = -1.5
      |q[3] = nan
      |q.remove(4)
      |while (q.nonEmpty) print(q.removeHead())
      |vl floats = MtKeyedQueue[Int, Float]()
      |floats[1] = 0f / 0f
      |floats[2] = 1f
      |while (floats.nonEmpty) print(floats.removeHead())""".stripMargin
  )("(1, -1.5)", "(2, 2.5)", "(3, NaN)", "(2, 1.0)", "(1, NaN)")

  testProgram(
    "priorities of a class with Ordered",
    """import jez.collections.MtKeyedQueue
      |class Job(vl name: String, vl rank: Int) extends Ordered[Job] {
      |  fn compare(other: Job): Int = rank - other.rank
      |}
      |fn main(): Unit = {
      |  vl q = MtKeyedQueue[String, Job]()
      |  vl saved = Job("saved", 10)
      |  q["a"] = saved
      |  q["b"] = Job("first", 5)
      |  q["c"] = Job("last", 30)
      |  q["c"] = Job("earlier", 1)
      |  print(q.removeHead()[1].name)
      |  q.remove("b")
      |  print(q.removeHead()[1] == saved)
      |  print(q.isEmpty)
      |}""".stripMargin
  )("earlier", "true", "true")

  test("missing keys and empty heads stop the program") {
    val programs = List(
      "print(MtKeyedQueue[String, Int]()[\"missing\"])" -> "there is no key 'missing'",
      "print(MtKeyedQueue[Int, Int]().head)" -> "'head' needs at least one element",
      "print(MtKeyedQueue[Int, Int]().removeHead())" -> "'removeHead' needs at least one element"
    )
    for mode <- BuildMode.values; (code, message) <- programs do
      val outcome = run(program(code), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  test("random operations, compared with a map in Scala") {
    val random = scala.util.Random(1)
    var now = Map.empty[Int, Int]
    def head: Option[(Int, Int)] = now.minByOption(_._2)
    def pair(entry: (Int, Int)): String = s"(${entry._1}, ${entry._2})"
    def option(entry: Option[(Int, Int)]): String = entry.fold("None")(p => s"Some(${pair(p)})")
    val steps = (1 to 900).toList.map { step =>
      val key = random.nextInt(128)
      // Different keys have different priorities, so the removed keys can be compared too.
      val priority = (random.nextInt(100) - 50) * 128 + key
      val operation = random.nextInt(16)
      val (action, printed) = (if step <= 100 then 15 else if step == 450 then 4 else operation) match
        case 0 if now.nonEmpty =>
          val entry = head.get
          now -= entry._1
          (0, List(pair(entry)))
        case 1 =>
          val entry = head
          entry.foreach(p => now -= p._1)
          (1, List(option(entry)))
        case 2 | 3 =>
          now -= key
          (2, Nil)
        case 4 if step == 450 =>
          now = Map.empty
          (3, Nil)
        case _ =>
          now += (key -> priority)
          (4, Nil)
      val expected = printed ++ List(
        s"${now.size} ${now.isEmpty} ${option(head)}",
        now.toList.sorted.map(pair).mkString("Vector(", ", ", ")"),
        s"${now.contains(key)} ${now.get(key).fold("None")(p => s"Some($p)")}"
      )
      s"($action, $key, $priority)" -> expected
    }
    val parts = steps.map(_._1).grouped(50).toList.zipWithIndex.map { (some, index) =>
      s"fn part$index(q: MtKeyedQueue[Int, Int]): Unit = for (op : Vector(${some.mkString(", ")})) change(q, op)"
    }
    val source =
      s"""import jez.collections.MtKeyedQueue
         |fn change(q: MtKeyedQueue[Int, Int], op: (Int, Int, Int)): Unit = {
         |  vl (action, key, priority) = op
         |  if (action == 0) print(q.removeHead())
         |  else if (action == 1) print(q.removeHeadOption())
         |  else if (action == 2) q.remove(key)
         |  else if (action == 3) q.clear()
         |  else q[key] = priority
         |  print("$${q.size} $${q.isEmpty} $${q.headOption}")
         |  print(q.toVector.sorted(x => x))
         |  print("$${q.contains(key)} $${q.get(key)}")
         |}
         |${parts.mkString("\n")}
         |fn main(): Unit = {
         |vl q = MtKeyedQueue[Int, Int]()
         |${parts.indices.map(index => s"part$index(q)").mkString("\n")}
         |while (q.nonEmpty) print(q.removeHead()[1])
         |print(q.removeHeadOption())
         |}""".stripMargin
    val expected = steps.flatMap(_._2) ++ now.values.toList.sorted.map(_.toString) ++ List("None")
    for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected), ""), mode)
  }
