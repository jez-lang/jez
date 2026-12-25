package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** Types inside functions, patterns in front of values, ranges of `Long` and inherited defaults. */
class LocalTypeSuite extends ProgramChecks:

  private def testErrors(name: String, source: String)(expected: String*)(using munit.Location): Unit =
    test(s"error: $name") {
      val executable = Files.createTempFile("jez-test", "")
      val errors =
        try Compiler().compile("test.jez", source, BuildMode.Development, executable, Packages.none).left.getOrElse("")
        finally Files.deleteIfExists(executable): Unit
      assertEquals(errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")), expected.toList)
    }

  testProgram(
    "types in functions, patterns in front of values, ranges of Long",
    """vl (a, b) = (1, "x")
      |vl Pt(px, _) = Pt(3, 4)
      |record Pt(x: Int, y: Int)
      |vl all @ (q, (r, s)) = (1, (2.5, true))
      |
      |class C(n: Int) {
      |  vl (lo, hi) = (n - 1, n + 1)
      |  mt (m, k) = (lo, "k")
      |  fn both: Int = { m += 1; lo + hi + m }
      |}
      |
      |fn area(n: Int): Int = {
      |  record Box(w: Int, h: Int = 2) { fn size: Int = w * h }
      |  enum Kind { case Big(b: Box); case Small }
      |  type Boxes = List[Box]
      |  trait Named { fn name: String }
      |  class Thing(vl id: Int) extends Named { fn name: String = "thing $id" }
      |  fn kind(b: Box): Kind = if (b.size > 5) Kind.Big(b) else Kind.Small
      |  vl boxes: Boxes = List(Box(n), Box(1, 1))
      |  for (x : boxes) kind(x) match {
      |    case Kind.Big(Box(w, _)) => print("big $w ${kind(x)}")
      |    case Kind.Small => print(Thing(4).name)
      |  }
      |  if (n > 0) { record Box(s: String); print(Box("inner")) }
      |  boxes.map(_.size).sum
      |}
      |fn other(): String = { record Box(z: Double); "${Box(1.5)}" }
      |
      |fn main(): Unit = {
      |  print("$a $b $px $q $r $s $all")
      |  vl c = C(5)
      |  print("${c.both} ${c.lo} ${c.k}")
      |  print("${area(4)} ${other()}")
      |  vl g = 1L to 10L by 3L
      |  print("$g ${g.size} ${g.map(_ * 2L)} ${g[1]} ${g.toList} ${g.sum}")
      |  vl big = 9223372036854775806L to 9223372036854775807L
      |  print("${big.toVector} ${big.lazy.map(_ - 1L).toList} ${(5L until 5L).isEmpty} ${(5L to 1L by -2L).toList} ${(5L to 1L by -2L).lazy.toList}")
      |  for (x : g if x > 4L) print(x)
      |}
      |""".stripMargin
  )(
    "1 x 3 1 2.5 true (1, (2.5, true))",
    "15 4 k",
    "big 4 Big(Box(4, 2))",
    "thing 4",
    "Box(inner)",
    "9 Box(1.5)",
    "LongRange(1, 4, 7, 10) 4 Vector(2, 8, 14, 20) 4 List(1, 4, 7, 10) 22",
    "Vector(9223372036854775806, 9223372036854775807) List(9223372036854775805, 9223372036854775806) true List(5, 3, 1) List(5, 3, 1)",
    "7",
    "10"
  )

  testProgram(
    "defaults of a trait's method also count for the one that replaces it",
    """trait Shape[A] { fn area(x: Int = 2, y: List[A] = Nil): Int = x + y.size; fn grow[B](n: Int = 7, o: B+ = None): Int }
      |trait Mid extends Shape[Int] { override fn area(x: Int, y: List[Int]): Int = x * 10 }
      |class K extends Shape[String] { override fn area(x: Int, y: List[String]): Int = x * 100; fn grow[C](n: Int, o: C+): Int = n }
      |record M(a: Int) extends Mid { override fn area(x: Int, y: List[Int]): Int = x * 1000 + a; fn grow[C](n: Int, o: C+): Int = n }
      |fn main(): Unit = {
      |  print("${K().area()} ${K().area(y = List("a"))} ${K().grow[Int]()} ${M(1).area()}")
      |  vl s: Shape[Int] = M(2)
      |  vl m: Mid = M(3)
      |  print("${s.area()} ${m.area()} ${m.grow[String](1)}")
      |}
      |""".stripMargin
  )(
    "200 200 7 2001",
    "2002 2003 1"
  )

  testErrors(
    "wrong types and patterns",
    """vl (b, Some(c)) = (1, Some(2))
      |vl (d, e): (Int, Int) = (1, "x")
      |vl (d, f) = (1, 2)
      |vl (y, z) = nothing
      |trait T { fn f(x: Int = 1): Int = x }
      |class K extends T { override fn f(x: Int = 2): Int = x; weak vl (o, p) = (1, 2) }
      |fn g[A](n: Int): Int = {
      |  vl local = 1
      |  record R(x: A) { fn m: Int = local + n }
      |  record R(y: Int)
      |  extension (i: Int) { fn dbl: Int = i * 2 }
      |  R(5).nope
      |}
      |fn main(): Unit = { vl r: R = 1; vl k = (1L to 3L)[7]; print(b + d + y + f + z) }""".stripMargin
  )(
    "test.jez:1:4: this pattern doesn't fit every value. Use 'match'",
    "test.jez:2:29: expected Int, found String",
    "test.jez:3:1: 'd' is defined twice",
    "test.jez:4:13: 'nothing' is not defined",
    "test.jez:6:21: a default for 'f' has to stand in 'T', so that every call uses the same one",
    "test.jez:6:57: a value that is taken apart can't be 'weak'",
    "test.jez:9:15: a type inside a function can't use 'A' of the function. Give it a field for that",
    "test.jez:9:32: a type inside a function can't use 'local' of the function. Give it a field for that",
    "test.jez:9:40: a type inside a function can't use 'n' of the function. Give it a field for that",
    "test.jez:10:3: 'R' is defined twice",
    "test.jez:11:3: an extension has to stand outside of functions",
    "test.jez:12:3: R has no member 'nope'",
    "test.jez:14:27: there is no type 'R'"
  )

  test("a range that is too long for 'size'") {
    val outcome = run("fn main(): Unit = { vl r = 0L to 9000000000L; print(r.isEmpty); print(r.size) }", BuildMode.Release)
    assertEquals(outcome, Outcome(1, "false\n", "test.jez:1:71: this range has too many numbers for 'size', which is an Int\n"))
  }
