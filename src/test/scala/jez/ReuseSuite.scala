package jez

import jez.core.{Cancelling, Counting, Exits, Expr, Inlining, Loops, Reuse}
import jez.lower.{BuildMode, Lowering}
import jez.typed.Typer

/** Checks data that takes the place of old data. Development builds also report memory that a program doesn't free. */
class ReuseSuite extends ProgramChecks:

  private val definitions =
    """enum Color { case Red, Black }
      |enum Tree {
      |  case Leaf
      |  case Node(left: Tree, key: Int, right: Tree)
      |}
      |enum Chain[T] {
      |  case Link(head: T, tail: Chain[T])
      |  case End
      |}
      |record Address(city: String, tags: Vector[Int])
      |record User(name: String, address: Address, log: Vector[String], n: Int)
      |fn insert(tree: Tree, key: Int): Tree = tree match {
      |  case Tree.Leaf => Tree.Node(Tree.Leaf, key, Tree.Leaf)
      |  case Tree.Node(left, k, right) =>
      |    if (key < k) Tree.Node(insert(left, key), k, right)
      |    else if (key > k) node(left, k, insert(right, key))
      |    else tree
      |}
      |fn node(left: Tree, key: Int, right: Tree): Tree = Tree.Node(left, key, right)
      |fn mirrored(tree: Tree): Tree = tree match {
      |  case Tree.Leaf => tree
      |  case Tree.Node(left, k, right) => rotated(mirrored(right), k, mirrored(left))
      |}
      |fn rotated(a: Tree, k: Int, b: Tree): Tree = a match {
      |  case Tree.Node(l, x, r) => if (x > k + 5) Tree.Node(l, x, Tree.Node(r, k, b)) else Tree.Node(a, k, b)
      |  case Tree.Leaf => Tree.Node(a, k, b)
      |}
      |fn sum(tree: Tree): Int = tree match {
      |  case Tree.Leaf => 0
      |  case Tree.Node(left, k, right) => sum(left) + k + sum(right)
      |}
      |fn keys(tree: Tree): Vector[Int] = tree match {
      |  case Tree.Leaf => Vector()
      |  case Tree.Node(left, k, right) => keys(left).append(k) + keys(right)
      |}
      |fn turned[T](from: Chain[T], into: Chain[T]): Chain[T] = from match {
      |  case Chain.Link(head, tail) => turned(tail, Chain.Link(head, into))
      |  case Chain.End              => into
      |}
      |fn renamed(user: User, name: String): User = user.copy(name = name, log = user.log.append(user.name))
      |class Holder(mt items: Vector[Int], mt user: User) {
      |  fn total(): Int = items.sum
      |  fn add(x: Int): Unit = { items = items.append(x) }
      |  fn addTotal(): Unit = { items = items.append(total()) }
      |  fn addFrom(other: Holder): Unit = { items = items.append(other.items.size) }
      |  fn addBoth(): Unit = { items = { items = items.append(7); items.append(8) } }
      |  fn log(): Unit = { user = user.copy(address.tags = user.address.tags.append(items.size)) }
      |}
      |""".stripMargin

  private def program(body: String): String = s"${definitions}fn main(): Unit = {\n${body.stripMargin}\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body))(expected*)
    // Development builds take each object from the system, so clang sees everything that reads one too late.
    test(s"$name, with AddressSanitizer") {
      assertEquals(run(program(body), BuildMode.Development, options = List("-fsanitize=address")), Outcome(0, lines(expected), ""))
    }

  testBody(
    "trees with one owner and with several",
    """mt tree = Tree.Leaf
      |vl versions = MtVector[Tree]()
      |for (i : 0 until 200) {
      |  tree = insert(tree, i * 37 % 101)
      |  if (i % 40 == 0) versions.add(tree)
      |}
      |print("${keys(tree) == (0 until 101).toVector} ${sum(tree)}")
      |print(versions.map(keys(_).size).toVector)
      |vl other = mirrored(tree)
      |print("${keys(tree) == (0 until 101).toVector} ${sum(other)} ${keys(other).size}")
      |tree = mirrored(tree)
      |tree = insert(insert(mirrored(tree), 500), -1)
      |print("${sum(tree)} ${sum(other)} ${versions.map(sum(_)).toVector}")"""
  )(
    "true 5050",
    "Vector(1, 41, 81, 101, 101)",
    "true 5050 101",
    s"5549 5050 Vector(${List(0, 40, 80, 120, 160).map(last => (0 to last).map(_ * 37 % 101).distinct.sum).mkString(", ")})"
  )

  testBody(
    "chains of texts",
    """mt chain: Chain[String] = Chain.End
      |for (i : 0 until 4) chain = Chain.Link("t$i", chain)
      |vl kept = chain
      |chain = turned(chain, Chain.End)
      |print("$kept $chain")
      |chain = turned(chain, Chain.Link("end", Chain.End))
      |print("$kept $chain")"""
  )(
    "Link(t3, Link(t2, Link(t1, Link(t0, End)))) Link(t0, Link(t1, Link(t2, Link(t3, End))))",
    "Link(t3, Link(t2, Link(t1, Link(t0, End)))) Link(t3, Link(t2, Link(t1, Link(t0, Link(end, End)))))"
  )

  testBody(
    "records",
    """mt user = User("a", Address("x", Vector()), Vector(), 0)
      |vl first = user
      |for (i : 0 until 3) user = user.copy(address.tags = user.address.tags.append(i), n = user.n + 1)
      |print("$first $user")
      |vl second = user
      |user = renamed(renamed(user, "b"), "c")
      |user = user.copy(name = user.name + user.n.toString + user.address.city, address = second.address.copy(city = user.name))
      |print("$second $user")
      |mt pair = (Vector(1), "p")
      |vl before = pair
      |for (i : 0 until 2) pair = (pair[0].append(pair[0].size), pair[1] + "q")
      |print("$before $pair")
      |pair = (pair[0], pair[1])
      |user = { vl old = user; user = second; old.copy(n = user.n + old.n) }
      |print("$user $pair")
      |print((0 until 5).foldLeft(second, (u, i) => if (i == 2) u else u.copy(log = u.log.append("l$i"))))"""
  )(
    "User(a, Address(x, Vector()), Vector(), 0) User(a, Address(x, Vector(0, 1, 2)), Vector(), 3)",
    "User(a, Address(x, Vector(0, 1, 2)), Vector(), 3) User(c3x, Address(c, Vector(0, 1, 2)), Vector(a, b), 3)",
    "(Vector(1), p) (Vector(1, 1, 2), pqq)",
    "User(c3x, Address(c, Vector(0, 1, 2)), Vector(a, b), 6) (Vector(1, 1, 2), pqq)",
    "User(a, Address(x, Vector(0, 1, 2)), Vector(l0, l1, l3, l4), 3)"
  )

  testBody(
    "fields of objects",
    """vl holder = Holder(Vector(1, 2), User("a", Address("x", Vector()), Vector(), 0))
      |vl before = holder.items
      |holder.add(3)
      |holder.addTotal()
      |holder.addFrom(holder)
      |holder.addBoth()
      |holder.log()
      |vl user = holder.user
      |holder.log()
      |print("$before ${holder.items} $user ${holder.user}")
      |holder.items = holder.items.append({ holder.add(100); holder.total() })
      |print(holder.items)"""
  )(
    "Vector(1, 2) Vector(1, 2, 3, 6, 4, 7, 8) User(a, Address(x, Vector(7)), Vector(), 0) User(a, Address(x, Vector(7, 7)), Vector(), 0)",
    "Vector(1, 2, 3, 6, 4, 7, 8, 131)"
  )

  // More objects than a thread keeps for itself, of several sizes, that other threads free too.
  testBody(
    "large trees that are freed",
    """fn built(n: Int, seed: Int): Tree = {
      |  mt tree = Tree.Leaf
      |  mt key = seed.toLong
      |  for (_ : 0 until n) {
      |    key = key * 48271L % 2147483647L
      |    tree = insert(tree, key.toInt % 20000)
      |  }
      |  tree
      |}
      |vl expected = sum(built(50000, 7))
      |for (round : 0 until 3) {
      |  vl tree = built(50000, 7)
      |  mt chain: Chain[String] = Chain.End
      |  for (i : 0 until 40000) chain = Chain.Link("text $i", chain)
      |  vl trees = (1 to 8).toVector.parallel.map(i => built(9000, i))
      |  vl sums = trees.map(sum(_))
      |  vl again = trees.parallel.map(t => sum(insert(t, 2000000)) - 2000000)
      |  print("${sum(tree) == expected} ${sums == again} ${turned(chain, Chain.End) match { case Chain.Link(head, _) => head; case Chain.End => "" }}")
      |}"""
  )(List.fill(3)("true true text 0")*)

  /** All that the program does with the references of a function, and how often it uses memory again. */
  private def counted(name: String): (Int, Int) =
    val source = program(
      """mt tree = insert(insert(Tree.Leaf, 1), 2)
        |mt user = renamed(User("a", Address("x", Vector()), Vector(), 0), "b")
        |vl holder = Holder(Vector(), user)
        |holder.add(1)
        |holder.addTotal()
        |print("$tree $user ${holder.items}")"""
    )
    val loaded = Loader.load("test.jez", source, Packages.none)
    val lowered = loaded.files.flatMap(Typer.checkAll).left.map(_.toString).flatMap(Lowering.lower(_, BuildMode.Release, loaded.sources)).fold(fail(_), identity)
    val finished = Reuse.insert(Counting.insert(Exits.remove(Cancelling.insert(Loops.simplify(Inlining.inline(lowered))))), (_, _) => Some(32))
    def all(expr: Expr): List[Expr] = expr :: expr.parts.flatMap(all)
    val body = all(finished.functions.find(_.name == name).getOrElse(fail(s"no function $name among ${finished.functions.map(_.name)}")).body)
    (body.count(_.isInstanceOf[Expr.Keep]), body.count(_.isInstanceOf[Expr.MakeIn]))

  test("what is used again") {
    assertEquals(counted("insert"), (0, 2))
    assertEquals(counted("renamed"), (0, 1))
    assertEquals(counted("Holder.add"), (0, 0))
    // 'total' reads the items, so they have to stay where they are.
    assertEquals(counted("Holder.addTotal"), (1, 0))
  }
