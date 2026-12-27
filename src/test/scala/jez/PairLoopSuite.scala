package jez

/** `repeat`, and loops over pairs from `enumerate` and `zip`. */
class PairLoopSuite extends ProgramChecks:

  testProgram(
    "repeat, enumerate and zip",
    """fn noisy[T](name: String, x: T): T = { print(name); x }
      |fn early(xs: Vector[Int+]): Int+ = {
      |  mt sum = 0
      |  for (i, x : xs.enumerate()) { printil("at $i "); sum += x? }
      |  Some(sum)
      |}
      |fn main(): Unit = {
      |  vl xs = Vector("a", "b", "c")
      |  vl ns = Vector(1, 2, 3, 4)
      |  for (i, x : xs.enumerate()) print("$i $x")
      |  for (i, x : xs.enumerate(start = 5)) printil("$i$x ")
      |  for (a, b : xs.zip(ns)) printil("$a$b ")
      |  for (a, b : ns.zip(xs)) printil("$a$b ")
      |  for ((a, b), c : ns.zip(xs).zip(xs.map(_.toUpperCase))) printil("$a$b$c ")
      |  for (i, (a, b) : ns.map(_ * 2).zip(xs).enumerate(noisy("start", 1))) printil("$i$a$b ")
      |  print("")
      |  for (i, c : "zażó".enumerate()) printil("$i$c ")
      |  for (i, (k, v) : Map("a" -> 1, "b" -> 2).enumerate()) printil("$i$k$v ")
      |  for (i, x : Set(5, 3).enumerate(1)) printil("$i$x ")
      |  for (i, x : (10 to 30 by 10).enumerate()) printil("$i:$x ")
      |  for (a, b : (0 until 9).zip(xs)) printil("$a$b ")
      |  for (i, x : MtVector(7, 8).enumerate()) printil("$i$x ")
      |  for (i, x : List(7, 8).enumerate()) printil("$i$x ")
      |  for (i, x : Array(1.5, 2.5).enumerate()) printil("$i$x ")
      |  for (i, x : ns.lazy.map(_ + 1).enumerate(2)) printil("$i$x ")
      |  for (a, b : ns.lazy.zip(xs.lazy)) printil("$a$b ")
      |  for (i, x : xs.enumerate(), j, y : ns.enumerate() if i == j) printil("$x$y ")
      |  print("")
      |  print(for (a, b : ns.zip(ns.map(_ * 10))) yield a * b)
      |  print(for (i, x : xs.enumerate(1)) yield "$i$x")
      |  print(for (i, x : Set(4, 5).enumerate()) yield i * x)
      |  print(for (i, x : ns.enumerate() if i > 1) yield i + x)
      |  print(for (i, c : "abc".enumerate()) yield "$c$i")
      |  print("${xs.enumerate()} ${xs.enumerate(2).map((i, x) => "$x$i")} ${ns.zip(xs).map((a, b) => "$b$a").join("-")} ${"hé".enumerate()}")
      |  print("${ns.zip(ns).filter((a, b) => a > 1).map((a, b) => a * b).sum} ${ns.enumerate().map((i, x) => i * x).sum}")
      |  print("${xs.lazy.enumerate().toVector} ${Map("a" -> 1).enumerate()} ${early(Vector(Some(1), None, Some(3)))} ${xs.zip(Vector[Int]()).size}")
      |  for (a, b : noisy("first", ns).zip(noisy("second", xs))) printil("$a$b ")
      |  print("")
      |  mt n = 2
      |  repeat(n) { n += 1; printil("r") }
      |  repeat(0) print("no")
      |  repeat(-3) print("no")
      |  repeat(2) printil("x")
      |  print("$n ${Lazy.repeat(() => 1).take(2).toVector}")
      |  vl grown = MtVector(1, 2)
      |  for (i, x : grown.enumerate()) { if (i < 3) grown.add(x * 10); printil("$x ") }
      |  print(grown)
      |  vl arr = Array(1, 2, 3)
      |  for (i, x : arr.enumerate()) arr[i] = x * x
      |  print(arr)
      |}""".stripMargin
  )(
    "0 a",
    "1 b",
    "2 c",
    "5a 6b 7c a1 b2 c3 1a 2b 3c 1aA 2bB 3cC start",
    "14a 28b 312c ",
    "0z 1a 2ż 3ó 0a1 1b2 15 23 0:10 1:20 2:30 0a 1b 2c 07 18 07 18 01.5 12.5 22 33 44 55 1a 2b 3c a1 b2 c3 ",
    "Vector(10, 40, 90, 160)",
    "Vector(1a, 2b, 3c)",
    "Set(0, 5)",
    "Vector(5, 7)",
    "Vector(a0, b1, c2)",
    "Vector((0, a), (1, b), (2, c)) Vector(a2, b3, c4) a1-b2-c3 Vector((0, h), (1, é))",
    "29 20",
    "at 0 at 1 Vector((0, a), (1, b), (2, c)) Map(0 -> (a, 1)) None 0",
    "first",
    "second",
    "1a 2b 3c ",
    "rrxx4 Vector(1, 1)",
    "1 2 10 20 100 MtVector(1, 2, 10, 20, 100)",
    "Array(1, 4, 9)"
  )

  testProgram(
    "elements with references and changes meanwhile",
    """record Item(name: String, tags: Vector[String])
      |fn main(): Unit = {
      |  vl items = Vector(Item("a", Vector("x")), Item("b", Vector("y", "z")))
      |  vl names = MtVector("p", "q", "r")
      |  for (item, name : items.zip(names)) { names.add(item.name); names[1] = "s"; printil("${item.name}$name ") }
      |  print(names)
      |  vl kept = MtVector[(Int, Item)]()
      |  for (pair : items.enumerate()) kept.add(pair)
      |  print(kept.map((i, item) => "$i${item.tags.size}"))
      |  print(for (item, name : items.zip(names)) yield Item(name, item.tags))
      |  mt all = Vector[String]()
      |  for (i, x : all.enumerate()) print("never $i $x")
      |  for (i, x : Vector("a", "b").enumerate()) { all = all + Vector("$x$i"); repeat(i) repeat(2) all = all + Vector(x) }
      |  print(all)
      |  vl shared = Array(1, 2, 3)
      |  for (a, b : shared.zip(shared)) shared[2] = a + b
      |  print(shared)
      |}""".stripMargin
  )(
    "ap bq MtVector(p, s, r, a, b)",
    "MtVector(01, 12)",
    "Vector(Item(p, Vector(x)), Item(s, Vector(y, z)))",
    "Vector(a0, b1, b, b)",
    "Array(1, 2, 8)"
  )

  testMistakes(
    "repeat and pairs",
    """fn main(): Unit = {
      |  repeat("a") print("x")
      |  repeat(1L) print("x")
      |  mt n = 0
      |  vl f = () => { repeat(2) n += 1 }
      |  for (a, b : Vector(1, 2)) print(a)
      |  for (a, b, c : Vector(1).enumerate()) print(a)
      |  printch("a")
      |}""".stripMargin
  )(
    "test.jez:2:10: expected Int, found String",
    "test.jez:3:10: expected Int, found Long. Convert it with '.toInt'",
    "test.jez:5:28: a function can't change 'n', because it is defined outside it",
    "test.jez:6:8: this pattern fits (_, _), but the value is Int",
    "test.jez:7:8: this pattern fits (_, _, _), but the value is (Int, Int)",
    "test.jez:8:3: 'printch' is now called 'printil'"
  )
