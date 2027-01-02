package jez

import jez.core.{Expr, Function, Leftovers, Param, Pass, Program, Type}
import jez.lower.BuildMode

/** What a program does can't depend on the steps of the compiler that make it faster. Set
  * `JEZ_WITHOUT=all` to run any other suite without them.
  */
class PassSuite extends ProgramChecks, WorkerChecks:

  private val choices: List[Set[Pass]] = Set.empty[Pass] :: Pass.values.toSet :: Pass.values.toList.map(Set(_))

  /** Runs a program with each choice of steps, and expects the same each time. */
  private def testChoices(name: String, source: String, error: String = "")(expected: String*): Unit = test(name) {
    val outcome = if error.isEmpty then Outcome(0, lines(expected), "") else Outcome(1, lines(expected), s"$error\n")
    for mode <- BuildMode.values; without <- choices do
      val found = run(source, mode, without = without)
      // A program that stops doesn't free what it has.
      val message = if error.isEmpty then found.errors else found.errors.linesIterator.filterNot(line => line.endsWith(" objects not freed") || line.startsWith("  ")).map(_ + "\n").mkString
      assertEquals(found.copy(errors = message), outcome, s"$mode without $without")
  }

  private val say = "fn say[T](what: String, x: T): T = { print(what); x }\n"

  testChoices(
    "arguments, defaults and the object come in their order",
    say +
      """class Box(mt x: Int) { fn plus(a: Int, b: Int = say("default", 100)): Int = x + a + b }
        |fn text(a: Int, b: => Int): String = if (a > 0) "$a" else "$b $b"
        |fn main(): Unit = {
        |  print(say("object", Box(1)).plus(a = say("a", 2)))
        |  print(say("object", Box(1)).plus(b = say("b", 2), a = say("a", 3)))
        |  mt x = 1
        |  vl triple = (x, { x = 5; x }, x)
        |  print(triple)
        |  vl array = Array(1, 2)
        |  array[say("index", 1)] = say("value", 7)
        |  print(array[0] + { array[0] = 9; array[0] })
        |  print(text(1, say("never", 1)) + text(0, say("twice", 2)))
        |  print(say("left", false) && say("right", true))
        |  print(say("left", true) || say("right", true))
        |}""".stripMargin
  )("object", "a", "default", "103", "object", "b", "a", "6", "(1, 5, 5)", "index", "value", "10", "twice", "twice", "12 2", "left", "false", "left", "true")

  testChoices(
    "steps of collections, eager and lazy",
    say +
      """fn main(): Unit = {
        |  print(Vector(1, 2).map(x => say("a$x", x)).filter(x => say("b$x", x > 1)).sum)
        |  print(Vector(1, 2).lazy.map(x => say("a$x", x)).filter(x => say("b$x", x > 1)).sum)
        |  print(Vector(1, 2, 3).lazy.map(x => say("c$x", x)).exists(x => x == 2))
        |  mt count = 0
        |  for (x : Vector(1, 2).map(x => say("d$x", x))) { count += 1; print("$x is $count") }
        |}""".stripMargin
  )("a1", "a2", "b1", "b2", "2", "a1", "b1", "a2", "b2", "2", "c1", "c2", "true", "d1", "d2", "1 is 1", "2 is 2")

  testChoices(
    "collections of numbers that keep some of their elements",
      """fn f(xs: Vector[Int], k: Int): Unit = {
        |  print(xs.filter(x => x > k))
        |  print(xs.filter(x => x != 0).map(x => 100 / x))
        |  print(xs.filter(x => x > k).map(x => x * k + 1).filter(x => x % 2 == 0))
        |  print(xs.map(x => x.toDouble / 2.0).filter(x => x > 1.0))
        |  print(xs.filter(x => x > 100).size)
        |  print(for (x : xs if x > 1 if x < 5) yield x.toLong)
        |  print(xs.filter(x => x > 1).take(2))
        |  print(xs.drop(1).filter(x => x > 1).toVector)
        |  print(xs.takeWhile(x => x > 0).filter(x => x > 1).map(x => x > 3))
        |  print("héllo wörld".filter(c => c > 'l'))
        |  print(Set(1, 2, 3).filter(x => x > 1).map(x => x * 2))
        |  vl a = Array(3, 0, 1, 2)
        |  print((for (x : a if x > 0) yield a[x]).toVector)
        |  print(Vector("a", "b", "").filter(x => x.size > 0))
        |  print(xs.enumerate().filter((i, x) => i > 1).map((i, x) => x))
        |  mt n = 0
        |  print(for (x : xs if x > 1) yield { n += 1; n })
        |}
        |fn main(): Unit = {
        |  f(Vector(5, 6, 0, 7, 1, -3, 2, 2), 3)
        |  f(Vector(), 1)
        |  vl big = (0 until 100000).toVector.filter(x => x % 1000 == 0)
        |  print("${big.size} ${big.sum}")
        |}""".stripMargin
  )("Vector(5, 6, 7)", "Vector(20, 16, 14, 100, -33, 50, 50)", "Vector(16, 22)", "Vector(2.5, 3.0, 3.5)", "0", "Vector(2, 2)", "Vector(5, 6)", "Vector(6, 7, 2, 2)", "Vector(true, true)", "éowör", "Set(4, 6)", "Vector(2, 0, 1)", "Vector(a, b)", "Vector(0, 7, 1, -3, 2, 2)", "Vector(1, 2, 3, 4, 5)", "Vector()", "Vector()", "Vector()", "Vector()", "0", "Vector()", "Vector()", "Vector()", "Vector()", "éowör", "Set(4, 6)", "Vector(2, 0, 1)", "Vector(a, b)", "Vector()", "Vector()", "100 4950000")

  testChoices(
    "objects that nothing else needs",
      """class Counter(mt n: Int) {
        |  fn add(k: Int): Unit = n += k
        |  fn twice(): Int = n * 2
        |}
        |class Pair(vl a: Int, vl b: String) {
        |  print("made $b")
        |  fn text(): String = "$b$a"
        |}
        |fn half(x: Int): Int+ = if (x % 2 == 0) Some(x / 2) else None
        |fn early(x: Int): Int+ = {
        |  vl c = Counter(x)
        |  vl h = half(c.n)?
        |  c.add(h)
        |  Some(c.twice())
        |}
        |fn kept(all: MtVector[Counter], k: Int): Unit = { vl c = Counter(k); c.add(1); all.add(c); c.add(1) }
        |fn choose(b: Bool): Int = {
        |  vl c = if (b) Counter(1) else Counter(10)
        |  c.add(5)
        |  c.n
        |}
        |fn same(): Bool = { vl a = Counter(1); vl b = a; b.add(1); a.n == 2 }
        |fn main(): Unit = {
        |  vl p = Pair(3, "x")
        |  print(p.text())
        |  print("${early(4)} ${early(3)}")
        |  vl all = MtVector[Counter]()
        |  kept(all, 5)
        |  print(all[0].n)
        |  print("${choose(true)} ${choose(false)} ${same()}")
        |  mt total = 0
        |  for (i : 0 until 5) { vl c = Counter(i); vl f = (k: Int) => c.add(k); f(2); total += c.n }
        |  print(total)
        |  vl s = Counter(2147483640)
        |  for (i : 0 until 3) s.add(i)
        |  print(s.n)
        |}""".stripMargin
  )("made x", "x3", "Some(12) None", "7", "6 15 true", "20", "2147483643")

  testChoices(
    "elements that are calculated again",
      """fn both(xs: Vector[Int], k: Int): Unit = {
        |  vl ys = xs.map(x => (x ^ k) + 2)
        |  vl zs = ys.map(y => y - 1)
        |  print("${ys[1]} ${ys[-1]} ${ys.size} ${ys.sum} ${ys.max} ${zs.sum} ${zs[0]}")
        |  vl halves = xs.map(x => x.toDouble).map(x => x * 0.5)
        |  print("${halves.sum} ${halves.min} ${halves[0]}")
        |}
        |fn main(): Unit = {
        |  both(Vector(5, 6, 7, 1), 3)
        |  vl ys = Vector(1, 2).map(x => x + 1)
        |  print(ys.sum)
        |  print(ys[5])
        |}""".stripMargin,
    error = "test.jez:12:9: there is no element 5, because the size is 2"
  )("7 4 4 25 8 21 7", "9.5 0.5 2.5", "5")

  testChoices(
    "products that are calculated again for a single pass",
      """fn once(xs: Vector[Int], k: Int, i: Int): Int = {
        |  vl ys = xs.map(x => x * k + 1)
        |  ys[i] + ys.sum
        |}
        |fn twice(xs: Vector[Int], k: Int): Int = {
        |  vl ys = xs.map(x => x * k)
        |  ys.sum - ys.max
        |}
        |fn main(): Unit = {
        |  print("${once(Vector(1, 2, 3), 5, -1)} ${twice(Vector(1, 2, 3), 5)} ${Vector[Int]().map(x => x * 3).sum}")
        |  vl large = (0 until 1000).toVector
        |  print(once(large, 3, 999))
        |  print(once(Vector(1, 2), 3, 2))
        |}""".stripMargin,
    error = "test.jez:3:3: there is no element 2, because the size is 2"
  )("49 15 0", "1502498")

  testChoices(
    "work in parts",
      """fn main(): Unit = {
        |  vl xs = (0 until 3000).toVector
        |  print("${xs.parallel.map(x => x % 7).sum} ${xs.parallel.filter(x => x % 7 == 3).size} ${xs.parallel.filter(x => x > 2990).sum}")
        |  vl none = Vector[Int]()
        |  print("${none.parallel.map(x => x + 1).sum} ${none.parallel.filter(x => x > 1).size} ${none.parallel.map(x => x + 1)}")
        |  print("${Set(1, 2, 3).parallel.map(x => x / 2).sum} ${Set(1, 2, 3).parallel.filter(x => x > 1).size}")
        |  print("${xs.parallel.map(x => x * 2)[2999]} ${xs.parallel.map(x => x.toDouble)[7]} ${xs.parallel.map(x => "n$x")[8]}")
        |  print("${xs.parallel.map(x => x.toLong * 3000000000).sum} ${xs.parallel.map(x => (x, x + 1))[5]}")
        |}""".stripMargin
  )("8994 429 26955", "0 0 Vector()", "1 2", "5998 7.0 n8", "13495500000000000 (5, 6)")

  testChoices(
    "loops with steps",
      """fn walk(a: Array[Int], from: Int, end: Int): Unit = {
        |  mt s = 0
        |  for (i : from until end by 3) s = s * 10 + a[i]
        |  for (i : end to from by -2) s = s * 10 + a[i - 1]
        |  print(s)
        |}
        |fn main(): Unit = {
        |  vl a = Array(1, 2, 3, 4, 5, 6, 7)
        |  walk(a, 1, 6)
        |  walk(a, 5, 5)
        |  walk(a, -3, 0)
        |  for (i : 0 until 9 by 4) print(a[i])
        |}""".stripMargin,
    error = "test.jez:12:34: there is no element 8, because the size is 7"
  )("25642", "5", "575", "1", "5")

  testChoices(
    "texts that are joined",
      """fn main(): Unit = {
        |  vl name = "é"
        |  print("ab" + "cd" + name + "" + "x" + "y😀" + "!")
        |  print(("a" + "b").size + ("" + "").size)
        |  print("a" + ("b" + "c") == "ab" + "c")
        |}""".stripMargin
  )("abcdéxy😀!", "2", "true")

  testChoices(
    "sorting by keys of several parts",
      """fn main(): Unit = {
        |  vl xs = Vector((2, "b", 1), (1, "b", 2), (2, "a", 3), (1, "b", 4), (2, "b", 5), (1, "a", 6), (2, "", 7))
        |  print(xs.sorted((n, t, i) => (n, t)).map((n, t, i) => i))
        |  print(xs.sorted((n, t, i) => (n, t), reverse = true).map((n, t, i) => i))
        |  print(xs.sorted((n, t, i) => (n, t)).reversed.map((n, t, i) => i))
        |  print(xs.sorted((n, t, i) => (n, t), reverse = true).reversed.map((n, t, i) => i))
        |  print(xs.sorted((n, t, i) => (t, n)).map((n, t, i) => i))
        |  print(xs.sorted((n, t, i) => (t.size, n, 0 - i)).map((n, t, i) => i))
        |  print(xs.sorted((n, t, i) => ((n, t), i)).map((n, t, i) => i))
        |  vl nan = 0.0 / 0.0
        |  vl ds = Vector((0.0, 3), (nan, 1), (-0.0, 2), (-1.0, 9), (nan, 0), (0.0, 1))
        |  print(ds.sorted((d, i) => (d, i)))
        |  print(ds.sorted((d, i) => (d, 0 - i), reverse = true))
        |  print(ds.sorted)
        |  vl many = (0 until 3000).toVector.map(i => (i * 7919 % 13, "t${i * 31 % 50}", i))
        |  vl a = many.sorted((a, t, i) => (a, t))
        |  mt wrong = 0
        |  for (i : 1 until a.size) { vl (x, y) = (a[i - 1], a[i]); if (x[0] > y[0] || x[0] == y[0] && (x[1] > y[1] || x[1] == y[1] && x[2] > y[2])) wrong += 1 }
        |  print("$wrong ${a[0]} ${a[2999]}")
        |  vl none = Vector[Int]()
        |  print(none.sorted(x => (x, x)))
        |}""".stripMargin
  )("Vector(6, 2, 4, 7, 3, 1, 5)", "Vector(1, 5, 3, 7, 2, 4, 6)", "Vector(5, 1, 3, 7, 4, 2, 6)", "Vector(6, 4, 2, 7, 3, 5, 1)", "Vector(7, 6, 3, 2, 4, 1, 5)", "Vector(7, 6, 4, 2, 5, 3, 1)", "Vector(6, 2, 4, 7, 3, 1, 5)", "Vector((-1.0, 9), (0.0, 1), (-0.0, 2), (0.0, 3), (NaN, 0), (NaN, 1))", "Vector((NaN, 0), (NaN, 1), (0.0, 1), (-0.0, 2), (0.0, 3), (-1.0, 9))", "Vector((-1.0, 9), (0.0, 1), (-0.0, 2), (0.0, 3), (NaN, 0), (NaN, 1))", "0 (0, t0, 0) (12, t9, 2489)", "Vector()")

  testChoices(
    "the first of two failures",
    "fn main(): Unit = print(Vector(1, 0).map(x => 10 / x).map(x => Array(1)[x]).sum)",
    error = "test.jez:1:47: division by zero"
  )()

  testChoices(
    "a failure in the middle of a loop over an array",
    """fn main(): Unit = {
      |  vl a = Array(1, 2, 3)
      |  for (i : 0 until 5) { a[i] = a[i] * 2; print(a[i]) }
      |}""".stripMargin,
    error = "test.jez:3:32: there is no element 3, because the size is 3"
  )("2", "4", "6")

  testChoices(
    "values that change while others hold them",
    """record Item(name: String, tags: Vector[Int])
      |enum Tree {
      |  case Leaf
      |  case Node(left: Tree, key: Int, right: Tree)
      |}
      |fn insert(t: Tree, k: Int): Tree = t match {
      |  case Leaf          => Node(Leaf, k, Leaf)
      |  case Node(l, x, r) => if (k < x) Node(insert(l, k), x, r) else if (k > x) Node(l, x, insert(r, k)) else t
      |}
      |fn keys(t: Tree): List[Int] = t match {
      |  case Leaf          => Nil
      |  case Node(l, x, r) => keys(l) + (x :: keys(r))
      |}
      |fn main(): Unit = {
      |  mt one = Item("a", Vector(1, 2))
      |  vl old = one
      |  for (i : 0 until 3) one = one.copy(tags = one.tags.append(i))
      |  print((old, one))
      |  mt tree: Tree = Leaf
      |  for (k : Vector(5, 2, 8)) tree = insert(tree, k)
      |  vl before = tree
      |  for (k : Vector(1, 3, 8, 9)) tree = insert(tree, k)
      |  print((keys(before), keys(tree)))
      |}""".stripMargin
  )("(Item(a, Vector(1, 2)), Item(a, Vector(1, 2, 0, 1, 2)))", "(List(2, 5, 8), List(1, 2, 3, 5, 8, 9))")

  testChoices(
    "weak references live as long as variables",
    """class Node(vl name: String) { weak mt parent: Node+ = None }
      |fn inside(child: Node): Unit = {
      |  vl root = Node("root")
      |  child.parent = Some(root)
      |  print(child.parent.map(p => p.name))
      |}
      |fn main(): Unit = {
      |  vl child = Node("child")
      |  inside(child)
      |  print(child.parent.map(p => p.name))
      |}""".stripMargin
  )("Some(root)", "None")

  testChoices(
    "work in Futures",
    """fn main(): Unit = {
      |  vl c = Channel[Int](2)
      |  vl job = Future { for (i : 1 to 5) c.send(i); c.close(); "sent" }
      |  mt sum = 0
      |  mt next = c.receive()
      |  while (next.nonEmpty) { sum += next.getOrElse(0); next = c.receive() }
      |  print((sum, job.await(), (1 to 1000).toVector.parallel.map(x => x * 2).sum))
      |}""".stripMargin
  )("(15, sent, 1001000)")

  /** Some of these arrays can be in the memory of a function, and others are still needed after it. */
  private val smallArrays =
    """record Point(x: Int, y: Double)
      |class Box(mt kept: Vector[Int])
      |
      |fn say(x: Int): Int = { print("say $x"); x }
      |fn pair(x: Int): Vector[Int] = Vector(x, x * 10)
      |fn deep(n: Int): Int = if (n == 0) 0 else { mt sum = 0; for (x : Vector(n, n + 1)) sum += x + deep(n - 1); sum }
      |
      |fn main() {
      |  vl xs = Vector(1, 2, 3)
      |  print(xs.flatMap(x => Vector(x, -x)))
      |  print(xs.flatMap(x => Vector(say(x), say(x + 10))).sum)
      |  print(xs.flatMap(x => pair(x)).map(_ + 1).sum)
      |  print(xs.flatMap(x => Vector(Point(x, 0.5), Point(-x, 1.5))).map(p => p.x.toDouble * p.y).sum)
      |  print(xs.flatMap(x => Vector("a$x", "b")).join(","))
      |  print(xs.map(x => Vector(x, x + 1)))
      |  vl box = Box(Vector[Int]())
      |  for (x : xs) { vl own = Vector(x, x + 1); if (own[1] == 3) box.kept = own }
      |  print(box.kept)
      |  mt last = Vector(0, 0)
      |  for (x : xs) { vl next = Vector(last[1], x); print(next[0] + next[1]); last = next }
      |  print(last)
      |  vl array = Array(3, 1, 2)
      |  array[0] += 5
      |  for (i : 0 until array.size) printil("${array[i]} ")
      |  print(array.size)
      |  vl functions = xs.map(x => { vl own = Vector(x, x * 2); (i: Int) => own[i] })
      |  print(functions.map(f => f(1)))
      |  print(deep(3))
      |  print(xs.flatMap(x => Vector(x, x + 1)).count(_ % 2 == 0))
      |  print(Vector(Vector(1, 2), Vector(3, 4)).flatten().sum)
      |  print(xs.sorted(x => (x % 2, -x)))
      |  vl bytes = Vector(1.toByte, 2.toByte, 3.toByte)
      |  print(bytes[1] + bytes[2])
      |}
      |""".stripMargin
  private val smallArraysShown = List("Vector(1, -1, 2, -2, 3, -3)", "say 1", "say 11", "say 2", "say 12", "say 3", "say 13", "42", "72", "-6.0", "a1,b,a2,b,a3,b", "Vector(Vector(1, 2), Vector(2, 3), Vector(3, 4))", "Vector(2, 3)", "1", "3", "5", "Vector(2, 3)", "8 1 2 3", "Vector(2, 4, 6)", "29", "3", "10", "Vector(2, 3, 1)", "5")

  testChoices("small arrays that only the code around them uses, and others", smallArrays)(smallArraysShown*)

  test("small arrays in the memory of functions, with sanitizers and threads") {
    for (threads, options) <- List((List(4), List("-fsanitize=address")), (List(4), List("-fsanitize=thread"))); outcome <- runWith(smallArrays, BuildMode.Release, threads, options) do
      assertEquals(outcome, Outcome(0, lines(smallArraysShown), ""), options)
  }

  test("circles that are never freed, and those with a weak side") {
    def left(field: String) =
      s"""class Button(mt action: (() => Unit)+ = None) { mt count = 0 }
         |class Child(vl name: String) { $field mt parent: Parent+ = None }
         |class Parent(vl child: Child) { child.parent = Some(this) }
         |fn main(): Unit = {
         |  vl button = Button()
         |  button.action = Some(() => button.count += 1)
         |  Parent(Child("a"))
         |  print(button.count)
         |}""".stripMargin
    // The function value is a part of the button.
    assertEquals(run(left(""), BuildMode.Development), Outcome(0, "0\n", "3 objects not freed\n  Button.action -> Button\n  Child.parent -> Parent.child -> Child\n"))
    assertEquals(run(left("weak"), BuildMode.Development), Outcome(0, "0\n", "1 objects not freed\n  Button.action -> Button\n"))
  }

  test("the types in circles of objects") {
    val source =
      """class Node(vl name: String) {
        |  mt parent: Node+ = None
        |  mt children: List[Node] = Nil
        |  fn add(child: Node): Unit = {
        |    children = child :: children
        |    child.parent = Some(this)
        |  }
        |}
        |class Ring { mt next: Ring+ = None }
        |class Pair[T](vl value: T) { mt others: Vector[Pair[T]] = Vector() }
        |class Holder { mt tree: Tree = Tree.Leaf }
        |enum Tree {
        |  case Leaf
        |  case Branch(size: Int, owner: Holder)
        |}
        |trait Shape
        |class Room extends Shape { mt inside: Shape+ = None }
        |class Items { mt list: List[Cell] = Nil }
        |class Cell { vl state: Shared[Items] = Shared(Items()) }
        |class Page(vl a: String, vl b: String, vl c: Int, vl d: Int) {
        |  mt run: (() => Unit)+ = None
        |  mt stop: (() => Unit)+ = None
        |  fn start(x: Int, y: Int, s: String): Unit = {
        |    run = Some(() => print("$a $b $c $x $y $s"))
        |    stop = Some(() => print(d))
        |  }
        |}
        |fn root(): Node = Node("root")
        |fn main(): Unit = {
        |  for (i : 1 to 3) {
        |    vl root = Node("root")
        |    for (j : 1 to i) root.add(Node("child$j"))
        |  }
        |  vl first = Ring()
        |  mt last = first
        |  for (i : 1 to 100000) {
        |    vl next = Ring()
        |    last.next = Some(next)
        |    last = next
        |  }
        |  last.next = Some(first)
        |  vl pair = Pair((1, "x"))
        |  pair.others = Vector(pair, Pair((2, "y")))
        |  vl holder = Holder()
        |  holder.tree = Tree.Branch(1, holder)
        |  vl room = Room()
        |  room.inside = Some(room)
        |  vl cell = Cell()
        |  cell.state.use(items => items.list = List(cell))
        |  Page("a", "b", 1, 2).start(1, 2, "x")
        |  root().add(Node("b"))
        |}""".stripMargin
    val shown = run(source, BuildMode.Development).errors.linesIterator.toList
    assertEquals(shown.tail, List(
      "Holder.tree -> Holder",
      "Items.list -> Cell.state -> Items",
      "Node.parent -> Node.children -> Node (4 times)",
      "Page.run -> a function in Page.start -> Page",
      "Pair[(Int, String)].others -> Pair[(Int, String)]",
      "Ring.next -> Ring",
      "Room.inside -> Room"
    ).map("  " + _))
  }

  test("a program that stops because of a mistake shows no circles") {
    val source =
      """class Ring { mt next: Ring+ = None }
        |fn main(): Unit = {
        |  vl ring = Ring()
        |  ring.next = Some(ring)
        |  stopping(ring)
        |}
        |fn stopping(ring: Ring): Unit = print(Vector(1)[if (ring.next == None) 0 else 1])""".stripMargin
    val outcome = run(source, BuildMode.Development)
    assertEquals(outcome.status, 1)
    assert(outcome.errors.endsWith(" objects not freed\n"), outcome.errors)
  }

  private def program(body: Expr, result: Type = Type.Int64, params: List[Param] = Nil): Program =
    Program(List(Function("main", params, result, body)), "main")

  test("what a step leaves behind") {
    val one = Expr.IntConst(1)
    assertEquals(Leftovers.returns(program(Expr.If(Expr.BoolConst(true), Expr.Return(one, Type.Int64), one))), List("function 'main' still has a 'Return'"))
    def opened(body: Expr) = Leftovers.rooms(program(Expr.Open("data", 0, Nil, body, Some("...1"))))
    val free = Expr.Then(Expr.FreeRoom("...1", 16), one)
    assertEquals(opened(free), Nil)
    assertEquals(opened(Expr.If(Expr.BoolConst(true), free, free)), Nil)
    assertEquals(opened(one), List("in function 'main': '...1' is used up 0 times"))
    assertEquals(opened(Expr.Then(free, free)), List("in function 'main': '...1' is used up 2 times"))
    assertEquals(opened(Expr.If(Expr.BoolConst(true), free, one)), List("in function 'main': only one branch uses up '...1'"))
    assertEquals(opened(Expr.Then(Expr.While(Expr.BoolConst(true), free)(), free)), List("in function 'main': a loop uses up '...1'"))
  }

  test("whole numbers that get too big, against exact ones") {
    val random = scala.util.Random(3)
    for (name, low, high) <- List(("Int", BigInt(Int.MinValue), BigInt(Int.MaxValue)), ("Long", BigInt(Long.MinValue), BigInt(Long.MaxValue))) do
      val special = List(low, low + 1, high, high - 1, BigInt(0), BigInt(1), BigInt(-1), BigInt(2), high / 2 + 1)
      def any() = if random.nextInt(3) == 0 then BigInt(high.bitLength + 1, random) + low else special(random.nextInt(special.size))
      val pairs = (for a <- special; b <- special yield (a, b)) ++ List.fill(200)((any(), any()))
      val expected = pairs.map { (a, b) =>
        List(a + b, a - b, a * b).map { exact =>
          val wrapped = if name == "Int" then BigInt(exact.toInt) else BigInt(exact.toLong)
          s"$wrapped ${if wrapped == exact then s"Some($exact)" else "None"} ${exact.max(low).min(high)}"
        }.mkString(" ")
      }
      val shown = List("Add", "Subtract", "Multiply").flatMap(op => List("wrapping", "checked", "saturating").map(kind => s"$${$kind$op(a, b)}")).mkString(" ")
      val source =
        s"""import jez.math.*
           |fn main(): Unit = for (i : 0 until ${pairs.size}) {
           |  vl p = input().getOrElse("").split(" ").map(t => t.to$name.getOrElse(0))
           |  vl (a, b) = (p[0], p[1])
           |  print("$shown")
           |  if (checkedAdd(a, b).nonEmpty && !(a + b == wrappingAdd(a, b) && Vector(a, b).sum == a + b)) print("another sum")
           |}""".stripMargin
      for mode <- BuildMode.values do
        assertEquals(run(source, mode, input = pairs.map((a, b) => s"$a $b\n").mkString.getBytes), Outcome(0, lines(expected), ""), s"$name $mode")
      // A calculation of the program, one that the library does, and one with a function value
      for what <- List("a + b", "Vector(a, b).sum", "Vector(a, b).reduce((x, y) => x + y)") do
        val source = s"fn main(): Unit = {\n  vl (a, b): ($name, $name) = ($high, 1)\n  print($what)\n}"
        assertEquals(run(source, BuildMode.Release), Outcome(0, s"$low\n", ""), what)
        val stopped = run(source, BuildMode.Development)
        assert(stopped.status == 1 && stopped.errors.startsWith("test.jez:3:") && stopped.errors.contains(s"the result doesn't fit in $name"), stopped)
  }
