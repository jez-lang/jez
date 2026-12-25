package jez

import jez.lower.BuildMode

/** Traits for types of the library, and for only some types of a definition. */
class AddedTraitSuite extends ProgramChecks:

  testProgram(
    "traits for types of the library and for some types",
    """trait Describable {
      |  fn describe: String
      |  fn twice: String = describe + " " + describe
      |  fn times(n: Int, separator: String = ", "): String = (for (_ : 0 until n) yield describe).join(separator)
      |}
      |trait Loud extends Describable { override fn twice: String = describe + "!" }
      |
      |record Point(x: Int, y: Int) extends Describable { fn describe: String = "point" }
      |
      |extension (n: Int) extends Describable { fn describe: String = "int ${n + 1}" }
      |extension (s: String) extends Loud { fn describe: String = "'$s'"; fn helper: Int = s.size }
      |extension [T: Describable](xs: List[T]) extends Describable {
      |  fn describe: String = xs.map(_.describe).join("; ")
      |}
      |extension [A, B](pair: (A, B)) extends Describable { fn describe: String = "pair"; override fn times(n: Int, separator: String): String = "no" }
      |extension (b: Bool) extends Describable { fn describe: String = if (b) "yes" else "no" }
      |
      |trait Sized { fn size: Int; fn isBig: Bool = size > 2 }
      |extension (s: String) extends Sized { fn size: Int = s.size }
      |extension [T](xs: Vector[T]) extends Sized { fn size: Int = xs.size }
      |
      |record Box[T](value: T)
      |extension [T: Ordered](b: Box[T]) extends Ordered[Box[T]] { fn compare(other: Box[T]): Int = if (b.value < other.value) -1 else if (other.value < b.value) 1 else 0 }
      |extension (b: Box[Int]) extends Describable { fn describe: String = "box of ${b.value}" }
      |extension (b: Box[String]) extends Describable { fn describe: String = "text box" }
      |
      |fn show[T: Describable](x: T): String = x.twice
      |fn largest[T: Ordered](xs: List[T]): T = xs.sorted.last
      |
      |fn kind(d: Describable): String = d match {
      |  case n: Int if n > 5 => "big $n"
      |  case n: Int => "int $n"
      |  case s: String => "string $s"
      |  case p: Point => "point ${p.x}"
      |  case l: Loud => "loud"
      |  case _ => "other"
      |}
      |
      |fn main(): Unit = {
      |  print(5.describe)
      |  print("a".twice)
      |  print("a".helper)
      |  print(show(3) + show("x") + show(List(1, 2)))
      |  vl all: List[Describable] = List(1, "b", Point(1, 2), List(3), (1, 2), true, Box(4), Box("q"))
      |  for (one : all) print(one.times(2))
      |  print(all.map(kind))
      |  print(kind(9))
      |  print(all)
      |  vl loud: Loud = "z"
      |  print(loud.twice)
      |  vl again: Describable = loud
      |  print(again.times(2, "-"))
      |  print(largest(List(Box(3), Box(5), Box(1))))
      |  print(Box("a") < Box("b"))
      |  print(List(Box(Box(2)), Box(Box(1))).sorted)
      |  print(Box(7).describe)
      |  vl sized: List[Sized] = List("abc", Vector(1))
      |  print(sized.map(_.isBig))
      |  print(all[0] == all[0])
      |  print(Set(all[0], all[1], all[0]).size)
      |}""".stripMargin
  )(
    "int 6",
    "'a'!",
    "1",
    "int 4 int 4'x'!int 2; int 3 int 2; int 3",
    "int 2, int 2",
    "'b', 'b'",
    "point, point",
    "int 4, int 4",
    "no",
    "yes, yes",
    "box of 4, box of 4",
    "text box, text box",
    "List(int 1, string b, point 1, other, other, other, other, other)",
    "big 9",
    "List(1, b, Point(1, 2), List(3), (1, 2), true, Box(4), Box(q))",
    "'z'!",
    "'z'-'z'",
    "Box(5)",
    "true",
    "List(Box(Box(1)), Box(Box(2)))",
    "box of 7",
    "List(true, false)",
    "true",
    "2"
  )

  testMistakes(
    "wrong traits for types of the library",
    """trait S { fn n: Int; fn m: Int = 1 }
      |trait R extends Ordered[Int] { fn q: Int }
      |record Box[T](value: T)
      |extension (i: Int) extends S { fn n: String = ""; fn m: Int = 2; private fn k: Int = 1 }
      |extension (i: Int) extends S { fn n: Int = 1 }
      |extension (i: String) extends S { }
      |extension (i: List[Int]) extends Ordered[Int] { fn compare(o: Int): Int = 1 }
      |extension (i: Long) extends R { fn q: Int = 1 }
      |extension [T](i: T) extends S { fn n: Int = 1 }
      |extension (i: S) extends S { fn n: Int = 1 }
      |extension [T: Ordered](b: Box[T]) extends S { fn n: Int = 1 }
      |extension (b: Box[Int]) extends S { fn n: Int = 2 }
      |fn need[T: S](x: T): Int = x.n
      |fn main(): Unit = {
      |  need(true)
      |  need(Box(true))
      |  need(Box(1))
      |  vl s: S = 1.5
      |  true.n
      |  Box(true).n
      |}""".stripMargin
  )(
    "test.jez:4:32: 'n' doesn't fit 'S', which has 'fn n: Int'",
    "test.jez:4:51: 'm' replaces the one of 'S', so it needs 'override'",
    "test.jez:5:28: Int already gets the trait 'S', and only one extension can say how",
    "test.jez:6:1: the extension of String has to define 'fn n: Int'",
    "test.jez:7:34: List[Int] can't get the trait 'Ordered', because both are part of the library",
    "test.jez:8:29: Long can't get the trait 'R', because 'Ordered', which it extends, is part of the library",
    "test.jez:9:1: an extension can't add a trait to every type",
    "test.jez:10:1: an extension can't add a trait to S. Only a record, an enum, a class or a type of the library can get one",
    "test.jez:12:33: Box[T] already gets the trait 'S', and only one extension can say how",
    "test.jez:15:3: Bool doesn't extend S, which 'T' requires",
    "test.jez:16:3: Box[Bool] doesn't extend S, which 'T' requires",
    "test.jez:18:13: expected S, found Double",
    "test.jez:19:3: Bool has no member 'n'",
    "test.jez:20:3: Box[Bool] has no member 'n'"
  )

  test("a trait of another package, which adds itself to types") {
    val files: Packages = path => if path == List("lib") then List("lib/t.jez" -> """trait Show { fn show: String; fn loud: String = show + "!" }
      |extension (n: Int) extends Show { fn show: String = "$n" }
      |extension [T: Show](o: T+) extends Show { fn show: String = o.map(_.show).getOrElse("-") }
      |record Id[T](t: T)""".stripMargin) else Nil
    val source = """import lib.Show
      |fn main(): Unit = {
      |  print(1.show)
      |  print(Some(2).loud)
      |  vl xs: Vector[Show] = Vector(1, Some(4))
      |  print(xs.map(_.show))
      |}""".stripMargin
    for mode <- BuildMode.values do assertEquals(run(source, mode, files), Outcome(0, "1\n2!\nVector(1, 4)\n", ""), mode)
  }
