package jez

/** Functions inside functions, and the parameters with `*` and `=>`. */
class LocalFunctionSuite extends ProgramChecks:

  testProgram(
    "functions inside functions",
    """fn count(from: Int): Int = {
      |  fn even(n: Int): Boolean = if (n == 0) true else odd(n - 1)
      |  fn odd(n: Int): Boolean = if (n == 0) false else even(n - 1)
      |  if (even(from)) 1 else 2
      |}
      |fn adder(n: Int): Int => Int = { fn add(x: Int): Int = x + n; add }
      |vl top = { fn square(x: Int): Int = x * x; square(7) }
      |fn main(): Unit = {
      |  fn half(x: Int): Int = x / 2
      |  print(half(9))
      |  print(List(2, 4).map(half))
      |  print(count(101))
      |  print(adder(3)(4))
      |  print(top)
      |  vl base = 10
      |  fn outer(n: Int): Int = if (n == 0) base else {
      |    fn inner(m: Int): Int = outer(m) + n
      |    inner(n - 1)
      |  }
      |  print(outer(3))
      |  print(List(1, 2).map(x => outer(x)))
      |  fn scaled(x: Int, by: Int = base): Int = x * by
      |  print(scaled(2))
      |  print(scaled(by = 3, x = 2))
      |  fn seven: Int = 7
      |  print(seven)
      |}
      |""".stripMargin
  )("4", "List(1, 2)", "2", "7", "49", "16", "List(11, 13)", "20", "6", "7")

  testProgram(
    "a function inside a function reads what can change when it is called",
    """fn main(): Unit = {
      |  mt n = 1
      |  fn seen(): Int = n
      |  vl before = seen
      |  n = 2
      |  print(seen())
      |  print(before())
      |  mt words = List("a")
      |  fn all(): List[String] = words
      |  words = words + List("b")
      |  print(all())
      |  mt all2 = MtList[() => Int]()
      |  for (i : 0 until 3) { fn get(): Int = i; all2 += List(() => get()) }
      |  print(all2.map(f => f()))
      |}
      |""".stripMargin
  )("2", "1", "List(a, b)", "MtList(0, 1, 2)")

  testProgram(
    "type parameters around a function inside a function",
    """fn repeated[T](x: T, n: Int): List[T] = {
      |  fn go(left: Int, found: List[T]): List[T] = if (left == 0) found else go(left - 1, x :: found)
      |  go(n, Nil)
      |}
      |fn hidden[T](x: T): String = {
      |  fn g[T](y: T): String = { fn h[T](z: T): String = "$x $y $z"; h(1.5) }
      |  g(true)
      |}
      |fn largest[T: Ordered](xs: List[T]): T = {
      |  fn larger(a: T, b: T): T = if (a > b) a else b
      |  xs.reduce(larger)
      |}
      |fn main(): Unit = {
      |  print(repeated("q", 2))
      |  print(repeated(1, 3))
      |  print(hidden("s"))
      |  print(largest(List(1, 3, 2)))
      |}
      |""".stripMargin
  )("List(q, q)", "List(1, 1, 1)", "s true 1.5", "3")

  testProgram(
    "functions inside methods",
    """trait Named {
      |  fn name: String
      |  fn greet(times: Int): String = {
      |    fn go(n: Int): String = if (n == 0) "" else name + go(n - 1)
      |    go(times)
      |  }
      |}
      |record Dog(name: String) extends Named
      |record Box[T](value: T) {
      |  fn both[U](other: U): String = {
      |    fn text[V](more: V): String = "$value $other $more"
      |    text(1) + text("z")
      |  }
      |}
      |class Counter(vl start: Int) {
      |  vl next = { fn plus(x: Int): Int = x + start; plus(1) }
      |  mt n = start
      |  fn many(times: Int): Int = {
      |    fn one(by: Int = start): Unit = n += by
      |    for (i : 0 until times) one()
      |    n
      |  }
      |}
      |extension (n: Int) { fn thrice: Int = { fn times(k: Int): Int = n * k; times(3) } }
      |fn main(): Unit = {
      |  print(Dog("rex").greet(2))
      |  print(Box(3).both(true))
      |  print(Counter(2).next)
      |  print(Counter(2).many(3))
      |  print(5.thrice)
      |}
      |""".stripMargin
  )("rexrex", "3 true 13 true z", "3", "8", "15")

  testProgram(
    "'?' and rows of a dataset with functions inside functions",
    """record User(name: String, age: Int)
      |fn scaled(xs: Int*): Int+ = {
      |  fn first(ys: List[Int]): Int+ = { vl found = ys.find(_ > 2)?; Some(found * xs.size) }
      |  first(xs.toList)
      |}
      |fn main(): Unit = {
      |  print(scaled(1, 2, 3))
      |  print(scaled(1))
      |  vl users = List(User("a", 1), User("b", 2)).toDataset
      |  fn older(n: Int): Int = n + 10
      |  print(users.map(older(age)).toList)
      |  print(users.filter(u => older(u.age) > 11).toList)
      |}
      |""".stripMargin
  )("Some(9)", "None", "List(11, 12)", "List(User(b, 2))")

  testProgram(
    "a parameter with '*'",
    """trait Shape { fn area: Double }
      |record Circle(area: Double) extends Shape
      |record Square(side: Double) extends Shape { fn area: Double = side * side }
      |record Team(name: String, people: String*)
      |fn sum(xs: Int*): Int = { mt result = 0; for (x : xs) result += x; result }
      |fn listOf[T](xs: T*): List[T] = xs.toList
      |fn pair[T](first: T, others: T*): (T, Int) = (first, others.size)
      |fn total(shapes: Shape*): Double = { mt t = 0.0; for (s : shapes) t += s.area; t }
      |fn main(): Unit = {
      |  vl more = List(4, 5)
      |  print(sum())
      |  print(sum(1, 2, 3))
      |  print(sum(more*))
      |  print(sum(1, more*, 6, Set(7)*))
      |  print(sum(xs = more*))
      |  print(sum((1 to 4)*))
      |  print(listOf(1, 2.5))
      |  print(listOf("a", "b"))
      |  print(listOf(1, more*))
      |  print(pair(1, 2.5, 3))
      |  print(pair("a"))
      |  print(total(Circle(1), Square(2)))
      |  vl team = Team("A", "x", "y")
      |  print(team.copy(people = team.people + List("z")))
      |  print(Vector(more*, 9))
      |  print(Set(more*, more*))
      |  vl f = sum
      |  print(f(Vector(1, 1)))
      |}
      |""".stripMargin
  )(
    "0", "6", "9", "23", "9", "10", "List(1.0, 2.5)", "List(a, b)", "List(1, 4, 5)", "(1.0, 2)", "(a, 0)", "5.0", "Team(A, Vector(x, y, z))",
    "Vector(4, 5, 9)", "Set(4, 5)", "2"
  )

  testProgram(
    "a parameter with '=>'",
    """fn unless(condition: Boolean, body: => Unit): Unit = if (condition) () else body
      |fn or[T](value: T+, other: => T): T = value match { case Some(x) => x; case None => other }
      |fn twice(x: => Int): Int = x + x
      |fn passed(x: => Int): Int = { fn use(): Int = twice(x); use() }
      |fn within(limit: => Int = { print("default"); 5 }): Int = limit
      |fn main(): Unit = {
      |  unless(true, print("never"))
      |  unless(false) { print("block") }
      |  print(or(Some(1), 1 / 0))
      |  print(or(None, "z"))
      |  print(passed { print("run"); 4 })
      |  print(within())
      |  mt n = 1
      |  print(twice(n))
      |}
      |""".stripMargin
  )("block", "1", "z", "run", "run", "8", "default", "5", "2")
