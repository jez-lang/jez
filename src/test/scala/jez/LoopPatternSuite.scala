package jez

/** Loops over optionals and results, patterns of collections, parameters that are taken apart and names in backticks. */
class LoopPatternSuite extends ProgramChecks:

  testProgram(
    "loops, patterns and names",
    """import jez.json.toJson
      |record Point(x: Int, y: Int)
      |record User(`type`: String, `first name`: String, `e-mail`: String+ = None)
      |enum `Odd kind` { case `very odd`(n: Int); case Plain }
      |trait Problem { fn why: String }
      |record Missing(why: String) extends Problem
      |
      |fn find(id: Int): Int+ = if (id > 0) Some(id * 10) else None
      |fn parse(text: String): Result[Int, Problem] = text.toInt.toResult(Missing("no number: $text"))
      |fn strict(n: Int): Result[Int, Missing] = if (n > 100) Err(Missing("too large")) else Ok(n)
      |fn both(a: String, b: String): Result[Int, Problem] = for (x : parse(a), y : parse(b), z : strict(x + y)) yield z * 2
      |
      |fn describe(xs: List[Int]): String = xs match {
      |  case List()            => "none"
      |  case List(1, _)        => "one and another"
      |  case List(a)           => "just $a"
      |  case List(a, b, rest*) => "$a $b $rest"
      |}
      |fn vector(xs: Vector[Point+]): String = xs match {
      |  case Vector(Some(Point(x, _)), None) => "a point at $x and none"
      |  case Vector(_, _, more*)             => "more: $more"
      |  case all @ Vector(Some(p))           => "$p of ${all.size}"
      |  case Vector(rest*)                   => "else ${rest.size}"
      |}
      |fn array(xs: Array[String]): String = xs match {
      |  case Array(a, rest*) if rest.size > 1 => "$a${rest.size}"
      |  case Array("x", _*) => "x first"
      |  case _ => "other"
      |}
      |fn unit(u: Unit): Int = u match { case () => 5 }
      |
      |fn main(): Unit = {
      |  print(for (a : find(1), b : find(2)) yield a + b)
      |  print(for (a : find(1), b : find(0)) yield a + b)
      |  print(for (a : find(1) if a > 10) yield a)
      |  print(for ((a, b) : Some((1, "x")), c : find(a) if c == 10) yield "$b$c")
      |  for (a : find(3)) print("found $a")
      |  for (a : find(-3)) print("found $a")
      |  print(both("1", "2"))
      |  print(both("1", "b").mapErr(_.why))
      |  print(both("99", "2").mapErr(_.why))
      |  vl wide: Result[Double, String] = for (x : Ok(1), y : Ok(2)) yield x.toDouble + 0.5 * y.toDouble
      |  print(wide)
      |  print(List(((1, 2), 3), ((4, 5), 6)).map(((a, b), c) => a * b + c))
      |  print(List(Point(1, 2)).map((Point(x, y)) => x + y))
      |  print(List((Point(1, 2), "q")).map { (Point(x, _), s) =>
      |    vl z = x + 1
      |    "$z$s"
      |  })
      |  vl f: ((Int, Int), Int) => Int = ((a, b), _) => a - b
      |  print(f((5, 3), 1))
      |  for (xs : List(List(), List(1, 2), List(7), List(2, 3, 4, 5))) print(describe(xs))
      |  print(vector(Vector(Some(Point(1, 2)), None)))
      |  print(vector(Vector(Some(Point(1, 2)))))
      |  print(vector(Vector(None, None, None)))
      |  print(vector(Vector(None)))
      |  print(array(Array("a", "b", "c")))
      |  print(array(Array("x")))
      |  print(array(Array()))
      |  print(MtVector(1, 2, 3) match { case MtVector(a, more*) => "$a $more"; case _ => "" })
      |  print(unit(()))
      |  vl user = User("admin", `first name` = "Ann")
      |  print(user.`first name` + user.`type`)
      |  print(user.toJson())
      |  vl `val` = `Odd kind`.`very odd`(3)
      |  print(`val`)
      |  mt counter = 0
      |  vl made = for (x : Some(3)) yield { counter += x; counter }
      |  print(made)
      |}""".stripMargin
  )(
    "Some(30)",
    "None",
    "None",
    "Some(x10)",
    "found 30",
    "Ok(6)",
    "Err(no number: b)",
    "Err(too large)",
    "Ok(2.0)",
    "List(5, 26)",
    "List(3)",
    "List(2q)",
    "2",
    "none",
    "one and another",
    "just 7",
    "2 3 List(4, 5)",
    "a point at 1 and none",
    "Point(1, 2) of 1",
    "more: Vector(None)",
    "else 1",
    "a2",
    "x first",
    "other",
    "1 Vector(2, 3)",
    "5",
    "Annadmin",
    "{\"type\":\"admin\",\"first name\":\"Ann\",\"e-mail\":null}",
    "very odd(3)",
    "Some(3)"
  )

  testMistakes(
    "wrong loops and patterns",
    """fn f(): Int+ = Some(1)
      |fn r(): Result[Int, String] = Ok(1)
      |fn q(): Result[Int, Int] = Ok(1)
      |record P(a: Int)
      |fn collect[T](m: Map[Int, T]): Unit = { vl x = for (e : m) yield e[1] }
      |fn main(): Unit = {
      |  for (a : f(), b : r()) yield a
      |  for (a : r(), b : f()) yield a
      |  for (a : r(), b : List(1)) yield a
      |  for (a : List(1), b : f()) yield a
      |  for (a : r(), b : q()) yield a
      |  for (a : r() if a > 1) yield a
      |  for (a : r()) print(a)
      |  for (Some(x) : Some(f())) yield x
      |  List(1) match { case P(x*) => 1; case List(1, y*) => y }
      |  Vector(1) match { case Vector(1, "a") => 1 }
      |  1 match { case Vector(a) => 1; case _ => 2 }
      |  vl Vector(z) = Vector(1)
      |  List((1, 2)).map(((a, b, c)) => a)
      |  Set(1) match { case Set(a) => a }
      |}""".stripMargin
  )(
    "test.jez:5:48: nothing says which collection holds values of the type parameter 'T' from Map[Int, T]. Use 'toVector' first",
    "test.jez:7:21: this loop goes through Int+, so it can't go through Result[Int, String] too. Convert it with '.toOption'",
    "test.jez:8:21: this loop goes through Result[Int, String], so it can't go through Int+ too. Convert it with '.toResult(error)'",
    "test.jez:9:21: this loop goes through Result[Int, String], so it can't go through List[Int] too",
    "test.jez:10:25: 'for' can't go through Int+ in a loop over a collection. Use 'match' or 'getOrElse' inside the loop",
    "test.jez:11:21: the errors of this loop are String, but this one is Int. Convert it with '.mapErr(…)'",
    "test.jez:12:19: a loop over results can't have an 'if', because nothing says which error to give",
    "test.jez:13:12: a loop without 'yield' would lose the error of a Result. Use 'match'",
    "test.jez:14:8: this pattern doesn't fit every value",
    "test.jez:15:3: the cases of this 'match' have different types, Int and List[Int]",
    "test.jez:15:24: this pattern fits P, but the value is List[Int]",
    "test.jez:15:26: only the pattern of a List, a Vector, an MtVector or an Array can take the remaining elements",
    "test.jez:16:36: this pattern fits String, but the value is Int",
    "test.jez:17:18: this pattern fits Vector[_], but the value is Int",
    "test.jez:18:6: this pattern doesn't fit every value. Use 'match'",
    "test.jez:19:21: this pattern fits (_, _, _), but the value is (Int, Int)",
    "test.jez:20:23: 'Set' can't be taken apart by a pattern"
  )
