package jez

import scala.collection.mutable

import jez.lower.BuildMode

class MtLruCacheSuite extends ProgramChecks:

  private def program(body: String): String = s"import jez.collections.MtLruCache\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)

  testBody(
    "use and replace entries",
    """vl c = MtLruCache[String, Int](2)
      |print("$c ${c.size} ${c.isEmpty} ${c.capacity} ${c.get("a")}")
      |c["a"] = 1
      |c["b"] = 2
      |print("${c.contains("a")} ${c.contains("c")} $c")
      |print(c["a"])
      |c["c"] = 3
      |print("$c ${c.get("b")}")
      |print(c.get("a"))
      |print(c)
      |c["c"] = 4
      |print(c)
      |c.remove("b")
      |c.remove("a")
      |print("$c ${c.size} ${c.isEmpty}")
      |c.remove("c")
      |print(c)
      |c["d"] = 5
      |c.clear()
      |c["e"] = 6
      |print(c)""".stripMargin
  )(
    "MtLruCache() 0 true 2 None",
    "true false MtLruCache(a -> 1, b -> 2)",
    "1",
    "MtLruCache(a -> 1, c -> 3) None",
    "Some(1)",
    "MtLruCache(c -> 3, a -> 1)",
    "MtLruCache(a -> 1, c -> 4)",
    "MtLruCache(c -> 4) 1 false",
    "MtLruCache()",
    "MtLruCache(e -> 6)"
  )

  testBody(
    "move entries when removing",
    """vl c = MtLruCache[Int, String](7)
      |for (i : 1 to 5) c[i] = "v$i"
      |print(c[1])
      |c.remove(3)
      |print(c)
      |c.remove(1)
      |print(c)
      |c.remove(2)
      |print(c)
      |c.remove(5)
      |print(c)
      |c.remove(4)
      |print(c)
      |vl big = MtLruCache[Int, Int](1000000000)
      |big[1] = 2
      |print("${big.capacity} $big")""".stripMargin
  )(
    "v1",
    "MtLruCache(2 -> v2, 4 -> v4, 5 -> v5, 1 -> v1)",
    "MtLruCache(2 -> v2, 4 -> v4, 5 -> v5)",
    "MtLruCache(4 -> v4, 5 -> v5)",
    "MtLruCache(4 -> v4)",
    "MtLruCache()",
    "1000000000 MtLruCache(1 -> 2)"
  )

  testBody(
    "use it as a collection",
    """vl c = MtLruCache[String, String](3)
      |c["a"] = "one"
      |c["b"] = "two"
      |c["c"] = "three"
      |vl saved = c.toVector
      |print(c.map((key, value) => "$key:$value"))
      |print(c)
      |for ((key, value) : c) {
      |  print("$key:$value")
      |  c.remove(key)
      |  c["d$key"] = value
      |}
      |print(c)
      |c.clear()
      |print(saved)""".stripMargin
  )(
    "Vector(a:one, b:two, c:three)",
    "MtLruCache(a -> one, b -> two, c -> three)",
    "a:one", "b:two", "c:three",
    "MtLruCache(da -> one, db -> two, dc -> three)",
    "Vector((a, one), (b, two), (c, three))"
  )

  testProgram(
    "make a value only on a miss, even when it uses the cache",
    """import jez.collections.MtLruCache
      |class Calls(mt count: Int = 0)
      |fn fib(cache: MtLruCache[Int, Long], n: Int): Long =
      |  if (n < 2) n.toLong else cache.getOrAdd(n, () => fib(cache, n - 1) + fib(cache, n - 2))
      |fn main(): Unit = {
      |  for (capacity : List(1, 2)) {
      |    vl cache = MtLruCache[Int, Long](capacity)
      |    print("${fib(cache, 12)} $cache")
      |    vl calls = Calls()
      |    vl c = MtLruCache[String, Int](capacity)
      |    c["a"] = 1
      |    if (capacity == 2) c["x"] = 2
      |    print(c.getOrAdd("a", () => { calls.count += 1; 99 }))
      |    print(c)
      |    print(c.getOrAdd("b", () => {
      |      calls.count += 1
      |      c.clear()
      |      c["b"] = 7
      |      if (capacity == 2) c["c"] = 8
      |      9
      |    }))
      |    print("${calls.count} $c")
      |  }
      |}""".stripMargin
  )(
    "144 MtLruCache(12 -> 144)", "1", "MtLruCache(a -> 1)", "9", "1 MtLruCache(b -> 9)",
    "144 MtLruCache(10 -> 55, 12 -> 144)", "1", "MtLruCache(x -> 2, a -> 1)", "9", "1 MtLruCache(c -> 8, b -> 9)"
  )

  test("bad capacities and missing keys stop the program") {
    val programs = List(
      "print(MtLruCache[Int, Int](0))" -> "the capacity of an MtLruCache must be at least 1",
      "print(MtLruCache[Int, Int](-1))" -> "the capacity of an MtLruCache must be at least 1",
      "print(MtLruCache[String, Int](2)[\"a\"])" -> "there is no key 'a'"
    )
    for mode <- BuildMode.values; (code, message) <- programs do
      val outcome = run(program(code), mode)
      assertEquals((outcome.status, outcome.output), (1, ""), code)
      assert(outcome.errors.startsWith("test.jez:3:") && outcome.errors.contains(message), outcome.errors)
  }

  test("random operations, compared with LinkedHashMap in Scala") {
    val random = scala.util.Random(1)
    for capacity <- List(1, 2, 7, 1000) do
      val now = mutable.LinkedHashMap.empty[Int, Int]
      val expected = mutable.ArrayBuffer.empty[String]
      def put(key: Int, value: Int): Unit =
        val _ = now.remove(key)
        now(key) = value
        if now.size > capacity then
          val _ = now.remove(now.head._1)
      def use(key: Int): Option[Int] =
        val value = now.get(key)
        value.foreach(v => put(key, v))
        value
      val steps = (1 to 600).toList.map { _ =>
        val key = random.nextInt(20)
        val value = random.nextInt(100)
        val code = random.nextInt(16) match
          case 0 =>
            now.clear()
            "c.clear()"
          case 1 | 2 =>
            val _ = now.remove(key)
            s"c.remove($key)"
          case 3 =>
            expected += now.contains(key).toString
            s"print(c.contains($key))"
          case 4 | 5 =>
            expected += use(key).fold("None")(v => s"Some($v)")
            s"print(c.get($key))"
          case 6 if now.contains(key) =>
            expected += use(key).get.toString
            s"print(c[$key])"
          case 7 | 8 | 9 =>
            val found = now.getOrElse(key, value)
            put(key, found)
            expected += found.toString
            s"print(c.getOrAdd($key, () => $value))"
          case _ =>
            put(key, value)
            s"c[$key] = $value"
        expected += now.iterator.map((k, v) => s"$k -> $v").mkString("MtLruCache(", ", ", ")")
        expected += now.iterator.map((k, v) => s"($k, $v)").mkString("Vector(", ", ", ")")
        expected += s"${now.size} ${now.isEmpty}"
        s"""$code
           |print(c)
           |print(c.toVector)
           |print("$${c.size} $${c.isEmpty}")""".stripMargin
      }
      val parts = steps.grouped(50).toList.zipWithIndex.map { (some, index) =>
        s"fn part$index(c: MtLruCache[Int, Int]): Unit = {\n${some.mkString("\n")}\n}"
      }
      val source =
        s"""import jez.collections.MtLruCache
           |${parts.mkString("\n")}
           |fn main(): Unit = {
           |vl c = MtLruCache[Int, Int]($capacity)
           |${parts.indices.map(index => s"part$index(c)").mkString("\n")}
           |}""".stripMargin
      for mode <- BuildMode.values do assertEquals(run(source, mode), Outcome(0, lines(expected.toList), ""), s"$mode, capacity $capacity")
  }
