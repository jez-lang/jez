package jez

/** Comprehensions in constructors, `flatten`, `in`, and comparisons that follow each other. */
class ComprehensionSuite extends ProgramChecks:

  testProgram(
    "comprehensions, flatten, in and chains",
    """import jez.time.*
      |record E(name: String, age: Int, tags: Vector[String] = Vector())
      |fn seen(x: Int): Int = { printil("<$x>"); x }
      |fn seenAll(xs: Vector[Int]): Vector[Int] = { printil("<all>"); xs }
      |fn all(xs: Int*): Int = xs.sum
      |extension (n: Int) { infix fn plus(o: Int): Int = n + o }
      |fn main(): Unit = {
      |  vl elements = Vector(E("Ann", 31, Vector("a", "b")), E("Bob", 7), E("Eve", 45, Vector("b")))
      |  print("${List(e.name for e : elements)} ${Set(i for i: 0 to 10)} ${Map(e.name -> e.age for e: elements)}")
      |  print("${Vector(e.name for e : elements if e.age > 18)} ${Array(x * y for x : 1 to 3, y : 1 to 2)} ${Set(x % 3 for x : 0 until 100)}")
      |  print("${List(t for e : elements for t : e.tags)} ${MtVector("$i$e" for i, e : "ab".enumerate())} ${SortedSet(-x for x : 1 to 3)}")
      |  print("${List(0, x for x : 1 to 2)} ${all(x for x : 1 to 4)} ${List(if (x > 1) x else -x for x : 1 to 2)} ${List((x, y) for (x, y) : Map(1 -> 2))}")
      |  vl longs: Vector[Long] = Vector(1 for _ : 1 to 2)
      |  print("$longs ${Vector[Double](1 for _ : 1 to 2)} ${Map(k -> List(j for j : 0 until k) for k : 1 to 2)} ${MtMap(e.name -> 1 for e : elements).size}")
      |  print("${List(c for c : "żó")} ${List(x for x : Vector[Int]())} ${Set(x for x : 1 to 5 if x % 2 == 0).contains(4)} ${Bytes(b for b : Vector[Byte](1, 2))}")
      |  print("${Vector(Vector(1, 2), Vector(3)).flatten()} ${List(Set(1), Set(1, 2)).flatten()} ${Vector(List(List(1)), List()).flatten()} ${Vector(1 to 2, 5 to 6).flatten().map(_ * 2)}")
      |  print("${elements.map(_.tags).flatten()} ${Vector(Vector(1), Vector(2)).lazy.flatten().toList} ${Set(Vector(1, 2), Vector(2, 3)).flatten()}")
      |  vl a = 5
      |  print("${0 < a < 10} ${0 < a < 5} ${0 <= a <= 5 <= 6} ${1 < seen(2) < seen(3) < seen(1) < seen(9)}")
      |  print("${seen(3) < seen(2) < seen(5)} ${a == 5 == 5} ${a == a == 6} ${"x" == "x" != "y"} ${'a' <= 'q' <= 'z'} ${0.5 < a.toDouble < 5.5}")
      |  print("${0L < a.toLong < 10} ${(1 to 9).filter(3 <= _ < 6)} ${10 > a > 3 && 1 < 2} ${(a == 5) == true} ${1 < 2 == 3 < 4} ${1.0 < 2 < 3}")
      |  vl numbers = Vector(1, 2, 3)
      |  vl names = Set("Andrzej", "Ola")
      |  if (1.in(numbers)) printil("one ")
      |  if ("Andrzej" in names) printil("two ")
      |  if (!(9 in numbers) && a in 1 to 5 && !(a in 1 until 5) && a in 1 to 10 by 2 && !(a.in(2 to 10 by 2))) printil("three ")
      |  if ("b" in Map("b" -> 1) && "bc" in "abcd" && a + 1 in Vector(5, 6) && 'x'.in(Vector('x')) && !("k" in List("a", "b"))) printil("four ")
      |  print("${'ż' in "aż"} ${'b'.in("aż")} ${"" in "a"}")
      |  print("${(1 to 6).filter(_ in numbers)} ${seen(1) in seenAll(numbers)} ${seen(4) in seen(1) to seen(9)} ${1 plus 2} ${1 in Vector[Long](1, 2)} ${elements[1] in elements} ${Some(1).in(Vector(None, Some(1)))}")
      |  vl far = 10 to -2000000000 by -3
      |  print("${7 in far} ${8 in far} ${11 in far} ${5000000000L in 1L to 9000000000L by 7L} ${(2147483647 in 0 to 2147483647)}")
      |  vl noon = DateTime(Date(2026, 7, 1), Time(12, 0))
      |  print("${noon.in(Zone("Europe/Warsaw"))} ${noon in Vector(noon)}")
      |}""".stripMargin
  )(
    "List(Ann, Bob, Eve) Set(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10) Map(Ann -> 31, Bob -> 7, Eve -> 45)",
    "Vector(Ann, Eve) Array(1, 2, 2, 4, 3, 6) Set(0, 1, 2)",
    "List(a, b, b) MtVector(0a, 1b) SortedSet(-3, -2, -1)",
    "List(0, 1, 2) 10 List(-1, 2) List((1, 2))",
    "Vector(1, 1) Vector(1.0, 1.0) Map(1 -> List(0), 2 -> List(0, 1)) 3",
    "List(ż, ó) List() true Vector(1, 2)",
    "Vector(1, 2, 3) List(1, 1, 2) Vector(List(1)) Vector(2, 4, 10, 12)",
    "Vector(a, b, b) List(1, 2) Set(1, 2, 3)",
    "<2><3><1>true false true false",
    "<3><2>false true false true true true",
    "true Vector(3, 4, 5) true true true true",
    "one two three four true false true",
    "<1><all><4><1><9>Vector(1, 2, 3) true true 3 true true true",
    "true false false false true",
    "2026-07-01T12:00+02:00[Europe/Warsaw] true"
  )

  testProgram(
    "the same with datasets",
    """record Row(name: String, age: Int)
      |fn main(): Unit = {
      |  vl ds = Dataset(Row("a", 5), Row("b", 15), Row("c", 25))
      |  vl known = Set("a", "b")
      |  print(ds.filter(4 < age < 20).toVector)
      |  print(ds.filter(4 < age + 1 < 20 && name in known).toVector)
      |  print(ds.filter(age in 5 to 15 && name.in(Vector("b", "c"))).toVector)
      |  print(Dataset(Row("$i", i) for i : 1 to 2).toVector)
      |}""".stripMargin
  )(
    "Vector(Row(a, 5), Row(b, 15))",
    "Vector(Row(a, 5), Row(b, 15))",
    "Vector(Row(b, 15))",
    "Vector(Row(1, 1), Row(2, 2))"
  )

  testMistakes(
    "comprehensions, flatten, in and chains",
    """fn one(x: Int): Int = x
      |fn main(): Unit = {
      |  print(one(x for x : 1 to 2))
      |  print(Vector(1, 2).flatten())
      |  print(Vector("ab").flatten())
      |  print(1 in 5)
      |  print("a" in Vector(1, 2))
      |  print("a" in 1 to 5)
      |  print(1 < "a" < 3)
      |  vl s = Vector("a")
      |  print(3 in s)
      |  print(1.in(s))
      |  print(List(x for x : Some(1)))
      |  print(1.in(2, 3))
      |  print(true < false < true)
      |}""".stripMargin
  )(
    "test.jez:3:13: a comprehension can only fill a collection, such as 'List(x for x : xs)', or a parameter with '*'",
    "test.jez:4:9: 'flatten' needs a collection of collections, and the elements here are Int",
    "test.jez:5:9: 'flatten' needs a collection of collections, and the elements here are String",
    "test.jez:6:9: 'in' needs something with 'contains' on the right, such as a collection or a string, and this is Int",
    "test.jez:7:9: expected Int, found String",
    "test.jez:8:9: expected Int, found String",
    "test.jez:9:9: '<' needs the same type on both sides, but has Int and String",
    "test.jez:9:13: '<' needs the same type on both sides, but has String and Int",
    "test.jez:11:9: expected String, found Int",
    "test.jez:12:9: expected String, found Int",
    "test.jez:13:24: 'for' can't go through Int+",
    "test.jez:14:9: Int has no member 'in'",
    "test.jez:15:9: '<' doesn't work on Bool",
    "test.jez:15:16: '<' doesn't work on Bool"
  )
