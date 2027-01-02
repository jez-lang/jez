package jez

/** `jez.nearest`: places and similar vectors, compared with looking at all of them. */
class NearestSuite extends ProgramChecks:

  private def program(body: String): String =
    s"import jez.nearest.*\nimport jez.random.Random\nfn main(): Unit = {\n${body.stripMargin}\n}"

  testProgram(
    "the closest places",
    program("""vl shops = SpatialIndex.from(List(("a", 1.0, 2.0), ("b", 4.0, 6.0), ("c", 0.0, 0.0), ("d", 1.0, 2.0)), s => Vector(s[1], s[2]))
      |print("${shops.size} ${shops.nearest(Vector(1.0, 2.0), 3)}")
      |print("${shops.nearest(Vector(4.0, 5.0))} ${shops.nearest(Vector(4.0, 5.0), 0)} ${shops.nearest(Vector(4.0, 5.0), 9).size}")
      |print(shops.within(Vector(1.0, 2.0), 5.0).map(n => n.item[0]))
      |print("${shops.within(Vector(9.0, 9.0), 1.0)} ${shops.within(Vector(1.0, 2.0), 0.0).size} ${shops.within(Vector(1.0, 2.0), -1.0)}")
      |print("${shops.inBox(Vector(0.0, 0.0), Vector(1.0, 2.0))} ${shops.inBox(Vector(2.0, 2.0), Vector(1.0, 1.0))}")
      |vl none = SpatialIndex.from(List[Int](), x => Vector(1.0))
      |print("${none.isEmpty} ${none.nearest(Vector(1.0))} ${none.inBox(Vector(1.0), Vector(2.0))}")""")
  )(
    "4 Vector(Near((a, 1.0, 2.0), 0.0), Near((d, 1.0, 2.0), 0.0), Near((c, 0.0, 0.0), 2.23606797749979))",
    "Vector(Near((b, 4.0, 6.0), 1.0)) Vector() 4",
    "Vector(a, d, c, b)",
    "Vector() 2 Vector()",
    "Vector((a, 1.0, 2.0), (c, 0.0, 0.0), (d, 1.0, 2.0)) Vector()",
    "true Vector() Vector()"
  )

  testProgram(
    "random places give the same as looking at all of them",
    program("""vl random = Random(5L)
      |mt wrong = 0
      |for (round : 0 until 60) {
      |  vl axes = random.int(1 to 4)
      |  // Whole numbers, so that many have the same distance.
      |  vl places = Array.fill(random.int(1 to 300), Array.fill(axes, random.int(0 to 9).toDouble).toVector)
      |  vl index = SpatialIndex.from(0 until places.size, i => places[i])
      |  fn squareTo(i: Int, from: Vector[Double]): Double = (0 until axes).map(k => (places[i][k] - from[k]) * (places[i][k] - from[k])).sum
      |  for (ask : 0 until 10) {
      |    vl from = Array.fill(axes, random.int(0 to 9).toDouble).toVector
      |    vl all = (0 until places.size).map(i => (squareTo(i, from), i)).toVector.sorted
      |    vl count = random.int(1 to 20)
      |    if (index.nearest(from, count).map(n => n.item) != all.take(count).map(p => p[1])) wrong += 1
      |    if (index.within(from, 3.0).map(n => n.item) != all.filter(p => p[0] <= 9.0).map(p => p[1])) wrong += 1
      |    vl to = from.map(x => x + 3.0)
      |    vl inside = (0 until places.size).filter(i => (0 until axes).forall(k => places[i][k] >= from[k] && places[i][k] <= to[k])).toVector
      |    if (index.inBox(from, to) != inside) wrong += 1
      |  }
      |}
      |print(wrong)""")
  )("0")

  testProgram(
    "similar vectors",
    program("""vl index = MtVectorIndex[String](2)
      |index.add("right", Vector(2.0f, 0.0f))
      |index.add("up", Vector(0.0f, 1.0f))
      |index.add("left", Vector(-1.0f, 0.0f))
      |print("${index.nearest(Vector(5.0f, 0.0f))} ${index.size} ${index.contains("up")} ${index.get("right")}")
      |index.add("up", Vector(-1.0f, 0.0f))
      |index.remove("left")
      |index.remove("left")
      |print("${index.nearest(Vector(-1.0f, 0.0f), 1)} ${index.size} ${index.keys.toVector.sorted} ${index.get("left")}")
      |vl straight = MtVectorIndex[Int](2, Likeness.Straight)
      |vl product = MtVectorIndex[Int](2, Likeness.Product)
      |for (i : 1 to 4) {
      |  straight.add(i, Vector(i.toFloat, 0.0f))
      |  product.add(i, Vector(i.toFloat, 0.0f))
      |}
      |print("${straight.nearest(Vector(0.0f, 0.0f), 2)} ${product.nearest(Vector(1.0f, 0.0f), 2)}")
      |print("${MtVectorIndex[Int](3).nearest(Vector(0.0f, 1.0f, 0.0f))} ${straight.nearest(Vector(0.0f, 0.0f), 0)}")""")
  )(
    "Vector(Near(right, 0.0), Near(up, 1.0), Near(left, 2.0)) 3 true Some(Vector(1.0, 0.0))",
    "Vector(Near(up, 0.0)) 2 Vector(right, up) None",
    "Vector(Near(1, 1.0), Near(2, 2.0)) Vector(Near(4, -4.0), Near(3, -3.0))",
    "Vector() Vector()"
  )

  testProgram(
    "many similar vectors, also after removing most of them",
    program("""vl random = Random(3L)
      |fn one(): Array[Float] = Array.fill(16, random.normal().toFloat)
      |vl all = Array.fill(3000, one())
      |for (likeness : List(Likeness.Cosine, Likeness.Straight)) {
      |  vl index = MtVectorIndex[Int](16, likeness)
      |  for (i : 0 until all.size) index.add(i, all[i])
      |  fn isGood(): Bool = {
      |    mt hits = 0
      |    for (q : 0 until 50) {
      |      vl v = one()
      |      vl right = index.exact(v).map(n => n.item).toSet
      |      hits += index.nearest(v, effort = 100).count(n => right.contains(n.item))
      |    }
      |    hits > 490
      |  }
      |  vl before = isGood()
      |  // So that some of those that are gone are still in the way.
      |  for (i : 0 until 1200) index.remove(i)
      |  vl between = isGood()
      |  for (i : 1200 until 2000) index.remove(i)
      |  print("$before $between ${isGood()} ${index.size} ${index.nearest(all[2500], 1)[0].item}")
      |}""")
  )("true true true 1000 2500", "true true true 1000 2500")

  private def failing(body: String, message: String)(using munit.Location): Unit =
    val outcome = run(program(body), jez.lower.BuildMode.Development)
    assertEquals(outcome.status, 1)
    assert(outcome.errors.contains(message), outcome.errors)

  test("places and vectors that don't fit") {
    failing("SpatialIndex.from(List(1, 2), x => if (x == 1) Vector(1.0) else Vector(1.0, 2.0))", "all places need the same count of numbers, and at least one, but got 1 and 2")
    failing("SpatialIndex.from(List(1), x => Vector(1.0)).nearest(Vector(1.0, 2.0))", "a place needs 1 numbers here, but got 2")
    failing("MtVectorIndex[Int](2).add(1, Vector(1.0f))", "a vector needs 2 numbers here, but got 1")
    failing("MtVectorIndex[Int](2).add(1, Vector(0.0f, 0.0f))", "a vector with zeros only has no direction")
  }
