package jez

/** Checks comparisons with several values: `any`, `all`, `none`, `atLeast`, `atMost` and `exactly`. */
class QuantifierSuite extends ProgramChecks:

  testProgram(
    "comparisons with several values",
    """fn shout[T](x: T, all: List[T]): Bool = x == any(all)
      |fn five(): Int = { print("five"); 5 }
      |fn main(): Unit = {
      |  vl age = 25
      |  vl limits = List(10, 20, 30)
      |  show(List(age > any(limits), age > all(limits), age == none(limits), age > atLeast(2, limits), age > atMost(1, limits), age > exactly(2, limits)))
      |  show(List(age > any(List(10, 20, 30)), age < all(List(40, 50, 60)), age == none(List(33, 43))))
      |  vl empty = List[Int]()
      |  show(List(age > any(empty), age > all(empty), age > none(empty), age > atLeast(0, empty), age > exactly(0, empty)))
      |  show(List(0 < all(limits) < 100, 10 < any(limits) < 20, any(limits) > 29, 30 <= exactly(1, limits)))
      |  vl long = 5000000000L
      |  show(List(long > all(1, 2, 3), long == any(5000000000, 1), 2.5 > any(List(1, 2)) , 2.5 < all(3, 4)))
      |  show(List(five() < any(five(), 9), five() != all(1, 2), five() == exactly(2, 5, 5, 6)))
      |  show(List("b" > any("a", "c"), 'x' == any('x', 'y'), 3 == any(1 to 5), 3 == none(Set(3)), shout("a", List("b", "a"))))
      |  show(List((1, "a") == any(Map(1 -> "a")), !(age > any(limits)), age > any(limits) && age < all(99, 98)))
      |}
      |fn show(all: List[Bool]): Unit = print(all.toVector.map(b => if (b) 1 else 0).join(" "))""".stripMargin
  )(
    "1 0 1 1 0 1", "1 1 1", "0 1 1 1 1", "1 0 1 1", "1 1 1 1", "five", "five", "five", "five", "1 1 1", "1 1 1 0 1", "1 0 1"
  )

  testProgram(
    "names of the program win, also those of a class",
    """fn all(a: Int): Int = a
      |class Box {
      |  fn none(a: Int): Int = a + 1
      |  fn test: Bool = 3 > none(3)
      |}
      |fn main(): Unit = {
      |  vl any = (n: Int) => n + 1
      |  print("${3 > all(2)} ${3 > any(3)} ${Box().test}")
      |}""".stripMargin
  )("true false false")

  testProgram(
    "other types, and only as many elements as needed",
    """record Point(x: Int, y: Int)
      |fn small[T: Ordered[T]](x: T, all: Vector[T]): Bool = x <= none(all)
      |fn main(): Unit = {
      |  vl prices = List(Decimal("1.50"), Decimal("2"))
      |  print("${Decimal(2) >= all(prices)} ${2 == any(prices)} ${Point(1, 2) == any(Point(2, 1), Point(1, 2))}")
      |  vl seen = MtVector[Int]()
      |  vl numbers = (1 to 10).toVector.lazy.map(n => { seen.add(n); n })
      |  print("${3 <= atLeast(2, numbers)} ${seen.size}")
      |  seen.clear()
      |  print("${3 > atMost(1, numbers)} ${seen.size}")
      |  seen.clear()
      |  print("${3 > all(numbers)} ${seen.size}")
      |  print("${1 == atLeast(0, numbers)} ${1 == atMost(-1, numbers)} ${1 == exactly(-1, numbers)}")
      |  print("${small(2, Vector(1, 1))} ${small("a", Vector("b"))}")
      |  vl users = List((1, 20), (2, 30), (3, 40)).toDataset
      |  vl ids = List(1, 3)
      |  print(users.filter(u => u[0] == any(ids) && u[1] > all(18, 25)).toList)
      |}""".stripMargin
  )("true true true", "true 4", "false 2", "false 3", "true false false", "true false", "List((3, 40))")

  testMistakes(
    "comparisons with several values",
    """fn main(): Unit = {
      |  vl xs = List(1, 2)
      |  vl a = any(xs)
      |  print(3 > any)
      |  print(3 != any(xs))
      |  print(3 != none(xs))
      |  print(any(xs) < all(xs))
      |  print(3 > any())
      |  print(3 > atLeast(2))
      |  print(3 > any(5))
      |  print("a" == any(xs))
      |  print("a" < any(1, 2))
      |  print(3 > any(xs*))
      |  print(3 > atLeast("a", xs))
      |  if (any(xs)) print(1)
      |}""".stripMargin
  )(
    "test.jez:3:10: 'any' only works on one side of a comparison, as in 'x > any(values)'",
    "test.jez:4:13: 'any' only works on one side of a comparison, as in 'x > any(values)'",
    "test.jez:5:14: '!= any' is nearly always true, because one other value is enough. Write '== none' if it should equal none of them",
    "test.jez:6:14: '!= none' is the same as '== all'. Write '== all'",
    "test.jez:7:19: only one side of a comparison can have several values, but this has 'any' and 'all'",
    "test.jez:8:13: 'any' needs a collection or several values, as in 'x > any(values)'",
    "test.jez:9:13: 'atLeast' needs a collection or several values, as in 'x > atLeast(2, values)'",
    "test.jez:10:17: 'any' needs a collection or several values, but this is one Int",
    "test.jez:11:9: expected Int, found String",
    "test.jez:12:9: '<' needs the same type on both sides, but has String and Int",
    "test.jez:13:17: 'any' takes a collection as it is, or several values, as in 'x > any(values)'",
    "test.jez:14:21: expected Int, found String",
    "test.jez:15:7: 'any' only works on one side of a comparison, as in 'x > any(values)'"
  )
