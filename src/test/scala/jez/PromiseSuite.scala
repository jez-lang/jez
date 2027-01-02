package jez

import jez.core.{Promises, Step}
import jez.lower.{BuildMode, Lowering}
import jez.typed.Typer

/** `@noAllocation` and `@noWaiting`, which the compiler checks. */
class PromiseSuite extends ProgramChecks:

  private val kept =
    """import jez.math.*
      |import jez.time.*
      |record Point(x: Float, y: Float)
      |class Filter(mt last: Float, vl rate: Float) {
      |  @noAllocation @noWaiting
      |  fn next(x: Float): Float = {
      |    last += (x - last) * rate
      |    last
      |  }
      |}
      |fn helper(xs: Array[Float]): Float = xs.sum + sin(xs[0])
      |@noAllocation @noWaiting
      |fn mix(from: Array[Float], to: Array[Float], gain: Float, filter: Filter): Unit =
      |  for (i : 0 until from.size) {
      |    to[i] = filter.next(from[i] * gain) + helper(from)
      |  }
      |@noAllocation
      |fn total(ps: Vector[Point]): Float = ps.map(p => p.x * p.y).sum
      |@noAllocation
      |fn largest(ps: Vector[Point], names: Map[String, Int]): Int = {
      |  mt best = Point(0, 0)
      |  for (p : ps) if (p.x > best.x) best = p
      |  names.get("b").getOrElse(2) + ps.count(p => p.x > 1) + best.x.toInt
      |}
      |@noAllocation
      |fn stops(x: Int): Int = if (x < 0) { x / 0 } else x
      |@noAllocation @noWaiting
      |fn clock(s: Stopwatch): Long = s.elapsed.toMilliseconds
      |@noAllocation
      |fn guarded(s: Shared[Filter]): Float = s.use(f => f.next(1))
      |@noAllocation
      |fn text(a: String, b: String): Bool = a == b && a < b && a.size > 2 && a.startsWith("x")
      |@noAllocation @noWaiting
      |fn swap(xs: Array[Int], i: Int, j: Int): Unit = { vl t = xs[i]; xs[i] = xs[j]; xs[j] = t }
      |@noAllocation
      |fn sortish(xs: Array[Int]): Unit = {
      |  mt i = 1
      |  while (i < xs.size) {
      |    mt k = i
      |    while (k > 0 && xs[k - 1] > xs[k]) { swap(xs, k, k - 1); k -= 1 }
      |    i += 1
      |  }
      |}
      |@noAllocation
      |fn mm(m: MtMap[Int, Int]): Int = { mt n = 0; for ((k, v) : m) n += v; n }
      |@noAllocation
      |fn pick(x: Int+): Int = x.map(y => y + 1).filter(y => y > 2).getOrElse(0)
      |@noAllocation
      |fn parse(s: String): Result[Int, String] = if (s.size > 2) Ok(s.size) else Err("short")
      |@noAllocation
      |fn chars(s: String): Int = { mt n = 0; for (c : s) if (c == 'a') n += 1; n }
      |@noAllocation
      |fn near(x: Int, y: Int): Int = { mt n = 0; for (dx : Vector(-1, 0, 1), dy : Array(-1, 1)) n += (x + dx) * (y + dy); n }
      |@noAllocation
      |fn both(n: Int): Int = (0 until n).flatMap(x => Vector(x, -x)).count(_ > 0)
      |fn main(): Unit = {
      |  vl filter = Filter(0, 0.5)
      |  vl to = Array.fill(3, 0.0f)
      |  mix(Array(1.0f, 2, 3), to, 2, filter)
      |  print("${to[0].toInt} ${total(Vector(Point(1, 2), Point(3, 4)))} ${largest(Vector(Point(1, 2), Point(3, 4)), Map("b" -> 5))}")
      |  vl xs = Array(3, 1, 2)
      |  sortish(xs)
      |  print("$xs ${stops(3)} ${clock(Stopwatch()) >= 0} ${guarded(Shared(Filter(0, 0.5)))} ${text("a", "b")}")
      |  print("${mm(MtMap(1 -> 2))} ${pick(Some(4))} ${parse("abc")} ${chars("banana")} ${near(2, 3)} ${both(4)}")
      |}""".stripMargin

  testProgram("functions that keep their promises", kept)("7 14.0 9", "Array(1, 2, 3) 3 true 0.5 false", "2 5 Ok(3) 3 36 3")

  test("later steps of the compiler add nothing that a function has promised not to do") {
    val loaded = Loader.load("test.jez", kept, NativePackages.all)
    for mode <- BuildMode.values do
      val typed = loaded.files.flatMap(Typer.checkAll).fold(problem => fail(problem.toString), identity)
      assert(typed.promising.length > 10)
      val lowered = Lowering.lower(typed, mode, loaded.sources).fold(fail(_), identity)
      val finished = Step.all().foldLeft(lowered)((program, step) => step.change(program))
      val promises = Promises(finished)
      val names = finished.functions.map(_.name).toSet
      for one <- typed.promising; promise <- one.promises; name <- names if name == one.name || name.endsWith(s".${one.name}") do
        assertEquals(promises.broken(promise, name), Nil, s"$name in $mode")
  }

  private def testBroken(name: String, source: String)(expected: String*)(using munit.Location): Unit = testMistakes(name, source + "\nfn main(): Unit = ()")(expected*)

  testBroken("an object in a function that another one calls",
    """class Item(vl id: Int)
      |fn deep(x: Int): Item = Item(x)
      |fn middle(x: Int): Int = deep(x).id
      |@noAllocation fn one(x: Int): Int = middle(x)""".stripMargin
  )("test.jez:2:25: this creates 'Item' on the heap, but 'one' has '@noAllocation'. It gets here through 'middle' and 'deep'")

  testBroken("collections and texts",
    """@noAllocation fn two(xs: Array[Int]): Vector[Int] = xs.toVector.sorted
      |@noAllocation fn three(name: String): String = "hello $name"
      |@noAllocation fn four(ys: MtVector[Int]): Unit = ys.add(3)""".stripMargin
  )(
    "test.jez:1:53: this makes a new Array, but 'two' has '@noAllocation'",
    "test.jez:2:48: this makes a new String, but 'three' has '@noAllocation'",
    "test.jez:3:50: this adds to an Array, which can need more memory, but 'four' has '@noAllocation'"
  )

  testBroken("only one of two small arrays",
    """@noAllocation fn one(x: Int): Vector[Int] = { vl a = Vector(x, 2); vl b = Vector(x, a[0]); b }
      |@noAllocation fn two(x: Int): Int = { mt n = 0; for (s : Vector("a", "b")) n += s.size; n + x }""".stripMargin
  )(
    "test.jez:1:75: this makes a new Array, but 'one' has '@noAllocation'",
    "test.jez:2:49: this adds to an Array, which can need more memory, but 'two' has '@noAllocation'"
  )

  testBroken("waiting",
    """import jez.time.*
      |class Item(vl id: Int)
      |@noWaiting fn five(s: Shared[Item]): Int = s.use(x => x.id)
      |@noWaiting fn six(): Unit = print("x")
      |@noWaiting fn seven(): Unit = sleep(1s)
      |@noWaiting fn eight(x: Int): Int = Future(x + 1).await()""".stripMargin
  )(
    "test.jez:3:44: this waits for the lock of a Shared, but 'five' has '@noWaiting'",
    "test.jez:4:29: this calls code in C, which can wait, for example for a file or the network, but 'six' has '@noWaiting'",
    "test.jez:5:31: this can wait for other work, but 'seven' has '@noWaiting'",
    "test.jez:6:36: this can wait for other work, but 'eight' has '@noWaiting'"
  )

  testMistakes("what a trait and a function value can stand for",
    """trait Shape { fn area: Int }
      |class Square(vl a: Int) extends Shape { fn area: Int = Vector(a, a).map(x => x + 1).toArray.size }
      |@noAllocation fn size(s: Shape): Int = s.area
      |@noAllocation fn apply(f: Int => Int): Int = f(2)
      |fn main(): Unit = {
      |  print(size(Square(2)))
      |  print(apply(x => Vector(x, x).sorted[0]))
      |}""".stripMargin
  )(
    "test.jez:3:40: this calls a function value or the method of a trait. One of those that it can stand for adds to an Array, which can need more memory (test.jez:2:56), but 'size' has '@noAllocation'",
    "test.jez:4:46: this calls a function value or the method of a trait. One of those that it can stand for makes a new Array (test.jez:7:20), but 'apply' has '@noAllocation'"
  )

  testMistakes("a generic function with several types", "@noAllocation fn one[T](x: T): Vector[T] = Vector(x)\nfn main(): Unit = { print(one(2)); print(one(\"a\")) }")(
    "test.jez:1:44: this makes a new Array, but 'one' has '@noAllocation'"
  )

  testMistakes("a function in another one", "fn main(): Unit = {\n  @noAllocation fn one(x: Int): Vector[Int] = Vector(x)\n  print(one(2))\n}")(
    "test.jez:2:47: this makes a new Array, but 'one' has '@noAllocation'"
  )

  testBroken("annotations that can't stand there",
    """trait Shape { @noAllocation fn area: Int }
      |@noWaiting(3) fn f(): Unit = ()
      |@noAllocation class Item(vl id: Int)""".stripMargin
  )(
    "test.jez:1:15: 'area' has no code here, so it can't have '@noAllocation'. It can stand before the methods that have some",
    "test.jez:2:1: '@noWaiting' takes no arguments",
    "test.jez:3:1: '@noAllocation' can't stand before a class, only before a function"
  )

  test("tests and 'jez check' look at promises too") {
    val source = "@test @noAllocation fn one(): Unit = { vl xs = Vector(1).map(x => x + 1); check(xs.size == 1) }"
    val loaded = Loader.load("test.jez", source, NativePackages.all)
    val executable = java.nio.file.Files.createTempFile("jez-test", "")
    try assert(Compiler().compileTests(loaded, executable).left.exists(_.contains("'one' has '@noAllocation'")))
    finally java.nio.file.Files.deleteIfExists(executable): Unit
  }
