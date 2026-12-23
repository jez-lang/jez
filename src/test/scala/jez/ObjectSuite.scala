package jez

import jez.lower.BuildMode

/** Runs programs with classes and traits. */
class ObjectSuite extends ProgramChecks:

  testProgram(
    "objects of a class are shared and can change",
    """class Counter(vl start: Int, step: Int = 1) {
      |  mt count = start
      |  private mt calls = 0
      |  fn next(): Int = {
      |    calls += 1
      |    count += step
      |    count
      |  }
      |  fn used: Int = calls
      |  fn same(other: Counter): Boolean = other.calls == this.calls
      |  object { fn from(n: Int): Counter = Counter(n, 10) }
      |}
      |class Empty
      |fn bump(c: Counter): Unit = { c.next(); c.count = c.count + 100 }
      |fn main(): Unit = {
      |  vl a = Counter(5)
      |  vl b = a
      |  a.next(); b.next()
      |  print("${a.count} ${b.count} ${a.start} ${a.used}")
      |  bump(a)
      |  b.count += 1
      |  b.count *= 2
      |  print(a.count)
      |  vl c = Counter.from(1)
      |  c.next()
      |  print("${c.count} ${a.same(c)}")
      |  print("${a == b} ${a == c} ${a != c} ${Counter(1) == Counter(1)}")
      |  print("${Empty() == Empty()} $a ${Empty()}")
      |}
      |""".stripMargin
  )("7 7 5 2", "218", "11 false", "true false true false", "false Counter Empty")

  testProgram(
    "a class body runs when an object is created",
    """class Room(w: Double, h: Double, mt name: Int) {
      |  print("start $name")
      |  name += 1
      |  vl area = w * h
      |  vl double: Double = area * 2
      |  vl scale = (x: Double) => x * area
      |  mt log = 0
      |  if (area > 5) log = 1
      |  vl last = log
      |  print("made")
      |  note(7)
      |  fn note(n: Int): Unit = { log += n; print("log $log") }
      |  show(this)
      |  fn width: Double = w
      |}
      |fn show(r: Room): Unit = print("${r.area} ${r.double} ${r.log} ${r.name} ${r.scale(2)} ${r.last}")
      |fn main(): Unit = {
      |  vl r = Room(2, 3, 41)
      |  r.name = 9
      |  show(r)
      |  print(r.width)
      |}
      |""".stripMargin
  )("start 41", "made", "log 8", "6.0 12.0 8 42 12.0 1", "6.0 12.0 8 9 12.0 1", "2.0")

  testProgram(
    "objects that hold data, generics, operators and functions",
    """enum Chain[T] { case Link(head: T, tail: Chain[T]); case End }
      |class Stack[T](empty: T) {
      |  private mt items: Chain[T] = End
      |  mt size = 0
      |  fn push(x: T): Stack[T] = { items = Link(x, items); size += 1; this }
      |  fn pop(): T = items match {
      |    case Link(head, tail) => { items = tail; size -= 1; head }
      |    case End              => empty
      |  }
      |  fn each(f: T => Unit): Unit = { mt rest = items; while (rest != End) rest = rest match { case Link(h, t) => { f(h); t }; case End => End } }
      |}
      |class Pair(mt a: Int, mt b: Int) {
      |  fn [](i: Int): Int = if (i == 0) a else b
      |  fn []=(i: Int, value: Int): Unit = if (i == 0) a = value else b = value
      |  fn ==(other: Pair): Boolean = a == other.a && b == other.b
      |}
      |class Node(vl id: Int, mt next: Chain[Node] = End)
      |fn index(): Int = { print("index"); 1 }
      |fn main(): Unit = {
      |  vl s = Stack(0)
      |  s.push(1).push(2).push(3)
      |  print("${s.pop()} ${s.size}")
      |  mt sum = 0
      |  s.each(x => sum = sum * 10 + x)
      |  print(sum)
      |  print("${s.pop()} ${s.pop()} ${s.pop()}")
      |  vl p = Pair(1, 2)
      |  p[0] = 5
      |  p[index()] += 7
      |  print("${p[0]} ${p[1]} ${p == Pair(5, 9)} ${p != Pair(5, 9)}")
      |  vl n = Node(1)
      |  n.next = Link(Node(2), End)
      |  n.next = Link(Node(3), n.next)
      |  n.next match { case Link(first, _) => { n.next = End; print(first.id) }; case End => print("none") }
      |  vl stacks = Stack(s)
      |  stacks.push(Stack(4))
      |  print(stacks.pop().pop())
      |}
      |""".stripMargin
  )("3 2", "21", "2 1 0", "index", "5 9 true false", "3", "4")

  private val shapes =
    """trait Named { fn id: Int }
      |trait Shape extends Named {
      |  fn area(): Double
      |  fn scaled(by: Double = 2): Double = area() * by
      |  fn describe(): Unit = print("$id: ${scaled()} ${this.big}")
      |  fn big: Boolean = area() > 10
      |  private fn secret(): Int = 7 + id
      |  fn reveal(other: Shape): Int = secret() + other.secret()
      |}
      |record Circle(r: Double, id: Int = 1) extends Shape { fn area(): Double = 3 * r * r }
      |class Square(mt side: Double) extends Shape {
      |  fn area(): Double = side * side
      |  fn id: Int = 2
      |  override fn big: Boolean = side > 1
      |}
      |enum Fixed extends Shape {
      |  case Small, Large
      |  fn area(): Double = this match { case Small => 1; case Large => 100 }
      |  fn id: Int = 3
      |}
      |record Group(a: Shape, b: Shape) extends Shape {
      |  fn area(): Double = a.area() + b.area()
      |  fn id: Int = a.id * 10 + b.id
      |}
      |""".stripMargin

  testProgram(
    "traits",
    shapes +
      """fn total(a: Shape, b: Shape): Double = a.area() + b.area()
        |fn id(n: Named): Int = n.id
        |fn main(): Unit = {
        |  Circle(1).describe()
        |  vl square = Square(2)
        |  square.describe()
        |  vl s: Shape = square
        |  square.side = 3
        |  s.describe()
        |  print(total(Circle(2), Fixed.Large))
        |  vl g = Group(Group(s, Fixed.Small), Circle(1))
        |  g.describe()
        |  print("${id(g)} ${id(s)} ${s.scaled(0.5)} ${s.reveal(g)}")
        |  print(g)
        |  mt any: Shape = Circle(1)
        |  print(any == Circle(1))
        |  any = square
        |  print("${any == s} ${any == Square(3)} ${s == square} ${any == Circle(1)}")
        |  vl pick: Shape = if (g.big) g else square
        |  print(pick.area())
        |}
        |""".stripMargin
  )(
    "1: 6.0 false", "2: 8.0 true", "2: 18.0 true", "112.0", "231: 26.0 true", "231 2 4.5 247", "Group(Group(Square, Small), Circle(1.0, 1))",
    "true", "true false true false", "13.0"
  )

  testProgram(
    "match finds the type behind a trait",
    shapes +
      """trait Loud { fn shout(): Unit }
        |class Horn(vl id: Int) extends Named, Loud { fn shout(): Unit = print("horn $id") }
        |fn name(n: Named): Unit = n match {
        |  case Circle(r, _) if r > 5 => print("big circle")
        |  case c: Circle             => print("circle ${c.r}")
        |  case Fixed.Small           => print("small")
        |  case Group(Circle(_, a), Circle(_, b)) => print("circles $a $b")
        |  case l: Loud               => l.shout()
        |  case s: Shape              => print("shape ${s.area()}")
        |  case _                     => print("other")
        |}
        |class Plain extends Named { fn id: Int = 0 }
        |fn main(): Unit = {
        |  name(Circle(6)); name(Circle(2)); name(Fixed.Small); name(Fixed.Large)
        |  name(Group(Circle(1), Circle(1, 4))); name(Group(Circle(1), Fixed.Small))
        |  name(Horn(8)); name(Square(2)); name(Plain())
        |}
        |""".stripMargin
  )("big circle", "circle 2.0", "small", "shape 100.0", "circles 1 4", "shape 4.0", "horn 8", "shape 4.0", "other")

  testProgram(
    "generic traits and requirements",
    """trait Same[in T] { fn same(other: T): Boolean; fn differs(other: T): Boolean = !same(other) }
      |record Id(n: Int) extends Same[Id] { fn same(other: Id): Boolean = n == other.n }
      |trait Source[out T] {
      |  fn next(): T
      |  fn map[U](f: T => U): Source[U] = Mapped(this, f)
      |  fn skip(n: Int): T = if (n == 0) next() else { next(); skip(n - 1) }
      |}
      |class Mapped[T, U](from: Source[T], f: T => U) extends Source[U] { fn next(): U = f(from.next()) }
      |class Numbers extends Source[Int] { private mt n = 0; fn next(): Int = { n += 1; n } }
      |class Holder[T: Same](vl value: T) { fn has(x: T): Boolean = value.same(x) }
      |fn count[T: Same](a: T, b: T, c: T): Int = (if (a.same(b)) 1 else 0) + (if (a differs2 c) 0 else 1)
      |fn skipTwo[S: Source[Int]](s: S): Int = s.skip(2)
      |fn main(): Unit = {
      |  print(count(Id(1), Id(1), Id(2)))
      |  print(Holder(Id(3)).has(Id(3)))
      |  vl halves = Numbers().map(_.toDouble / 2)
      |  halves.next()
      |  print(halves.next())
      |  print(halves.map(x => x > 2).skip(3))
      |  print(skipTwo(Numbers()))
      |  vl s: Source[Int] = Numbers()
      |  print(skipTwo(s))
      |}
      |""".stripMargin.replace("a differs2 c", "a.differs(c)")
  )("1", "true", "1.0", "true", "3", "3")

  testProgram(
    "functions and traits fit together",
    shapes +
      """trait Visitor { fn visit(s: Shape): Unit }
        |class Areas extends Visitor { mt sum = 0.0; fn visit(s: Shape): Unit = sum += s.area() }
        |fn each(a: Shape, b: Shape, f: Shape => Unit): Unit = { f(a); f(b) }
        |fn onCircle(f: Circle => Shape): Double = f(Circle(2)).area()
        |fn main(): Unit = {
        |  vl areas = Areas()
        |  each(Circle(1), Square(2), areas.visit)
        |  each(Circle(1), Square(2), s => areas.visit(s))
        |  print(areas.sum)
        |  vl general: Shape => Circle = s => Circle(s.area())
        |  print(onCircle(general))
        |  print(onCircle(c => c.copy(r = 1)))
        |}
        |""".stripMargin
  )("14.0", "432.0", "3.0")

  testProgram(
    "data stays alive while objects change around it",
    """enum Opt[T] { case Some(value: T); case None }
      |enum Chain[T] { case Link(head: T, tail: Chain[T]); case End }
      |trait Thing { fn poke(o: Owner): Int; fn n: Int }
      |class Leaf(vl n: Int) extends Thing { fn poke(o: Owner): Int = { o.thing = Leaf(n + 1); o.list = End; n } }
      |record Rec(n: Int, inner: Chain[Int]) extends Thing { fn poke(o: Owner): Int = { o.thing = Leaf(0); inner match { case Link(a, Link(b, _)) => { o.list = End; a * 100 + b + n }; case _ => n } } }
      |class Owner(mt thing: Thing, mt list: Chain[Thing]) {
      |  fn go(): Int = thing.poke(this) + thing.n
      |  fn walk(f: Thing => Int): Int = list match { case Link(h, t) => { list = t; vl r = f(h); r * 10 + walk(f) + h.n }; case End => 0 }
      |  fn swap(x: Thing): Thing = { vl old = thing; thing = x; old }
      |  fn selfUse(t: Thing): Int = { thing = Leaf(77); list = Link(t, list); t.n }
      |}
      |fn upd(mtless: Owner, t: Thing): Int = { mtless.thing = Leaf(5); t.n }
      |fn chain(n: Int): Chain[Int] = if (n == 0) End else Link(n, chain(n - 1))
      |class Tree(mt left: Opt[Tree], mt right: Opt[Tree], mt key: Int) {
      |  fn add(k: Int): Unit = if (k < key) left match { case Some(t) => t.add(k); case None => left = Some(Tree(None, None, k)) }
      |    else right match { case Some(t) => t.add(k); case None => right = Some(Tree(None, None, k)) }
      |  fn each(f: Int => Unit): Unit = { left match { case Some(t) => t.each(f); case None => () }; f(key); right match { case Some(t) => t.each(f); case None => () } }
      |  fn cut(): Opt[Tree] = { vl l = left; left = None; l match { case Some(t) => { t.key += 1; l }; case None => right } }
      |}
      |fn cond(b: Boolean, f: () => Thing, g: () => Thing): Thing = if (b) f() else g()
      |fn rec(o: Owner, n: Int): Int = if (n == 0) o.thing.n else { o.thing = Rec(n, chain(2)); rec(o, n - 1) }
      |fn main(): Unit = {
      |  vl o = Owner(Leaf(1), End)
      |  print(o.go())
      |  o.thing = Rec(3, chain(5)); o.list = Link(o.thing, Link(Leaf(4), End))
      |  print(o.go())
      |  o.list = Link(Rec(1, chain(3)), Link(Leaf(2), Link(Rec(3, End), End)))
      |  print(o.walk(t => t.poke(o)))
      |  print(o.walk(t => { o.list = Link(Leaf(9), End); o.thing = t; if (t.n == 9) o.list = End; t.n }))
      |  print(o.swap(Rec(8, chain(2))).n + o.swap(o.thing).n)
      |  print(o.selfUse(o.thing) + upd(o, o.thing))
      |  print("${o.thing.n} ${o.list}")
      |  o.list = End
      |  vl t = Tree(None, None, 50)
      |  mt i = 0
      |  while (i < 30) { t.add(i * 37 % 101); i += 1 }
      |  mt acc = 0
      |  t.each(k => acc = (acc * 3 + k) % 10007)
      |  print(acc)
      |  t.cut() match { case Some(x) => x.each(k => acc += k); case None => print("none") }
      |  t.cut()
      |  print(acc)
      |  mt s: Thing = Leaf(1)
      |  vl set = (x: Thing) => { vl was = s; s = x; was }
      |  print(set(set(Rec(5, chain(3)))).n)
      |  s = cond(true, () => s, () => set(s))
      |  print(cond(false, () => s, () => set(Leaf(12))).n + s.n)
      |  print(rec(Owner(s, End), 100000))
      |  mt f: Int => Int = x => x
      |  i = 0
      |  while (i < 5) { vl g = f; vl k = i; f = x => g(x) + k * x; i += 1 }
      |  print(f(2))
      |  mt own = Owner(Leaf(3), End)
      |  own = Owner(own.swap(Leaf(4)), Link(own.thing, own.list))
      |  own.thing = own.list match { case Link(h, _) => h; case End => own.thing }
      |  own = { own.thing = Leaf(own.thing.n + 1); own }
      |  print("${own.thing.n} ${own.list}")
      |}
      |""".stripMargin
  )("3", "507", "3031", "0", "8", "85", "5 Link(Rec(8, Link(2, Link(1, End))), End)", "1130", "1478", "5", "13", "1", "22", "5 Link(Leaf, End)")

  testProgram(
    "less common forms",
    """enum Opt[T] { case Some(value: T); case None }
      |trait Show[in T] { fn show(x: T): Int; infix fn plus(o: Int): Int = o + 1; fn <(o: Int): Boolean = o > 3; fn [](i: Int): Int = i }
      |class Ints(k: Int) extends Show[Int] { fn show(x: Int): Int = x * k }
      |record Two[A, B](a: Show[A], b: Show[B], x: A, y: B) extends Show[Int] { fn show(z: Int): Int = a.show(x) + b.show(y) + z }
      |trait Unused[T] { fn make(): T }
      |class Gen[T](v: T, f: T => T) extends Unused[T] { mt cur = v; fn make(): T = { vl r = cur; cur = f(cur); r } }
      |class U(vl nothing: Unit, private vl deep: Opt[Opt[Int]] = Some(None)) { fn d: Opt[Opt[Int]] = deep; override2(); fn override2(): Unit = () }
      |trait Vis { fn go[T](x: T, f: T => Int): Int }
      |class V1 extends Vis { fn go[S](x: S, f: S => Int): Int = f(x) }
      |class V2(n: Int) extends Vis { fn go[T](x: T, f: T => Int): Int = f(x) * n }
      |fn use(v: Vis): Int = v.go(3, x => x + 1) + v.go(true, b => if (b) 1 else 0)
      |trait Base { fn a: Int = 1 }
      |trait Left extends Base { override fn a: Int = 2 }
      |trait Right extends Base
      |class Diamond extends Left, Right
      |trait Deep { fn d(n: Int): Int }
      |class DeepImpl extends Deep { fn d(n: Int): Int = if (n == 0) 0 else go(this, n - 1) }
      |fn go(d: Deep, n: Int): Int = d.d(n)
      |fn opt[T](o: Opt[T], f: T => Opt[T]): Opt[T] = o match { case Some(x) => f(x); case None => None }
      |fn main(): Unit = {
      |  vl two = Two(Ints(2), Ints(3), 4, 5)
      |  print(two.show(1))
      |  print((two plus 4) + two[9])
      |  print(two < 5)
      |  vl g = Gen(1, _ * 2)
      |  g.make(); g.make()
      |  vl m: Unused[Int] = g
      |  print(m.make())
      |  vl u = U(())
      |  print("${u.d}")
      |  print(use(V1()) + use(V2(10)))
      |  print(Diamond().a)
      |  vl b: Base = Diamond()
      |  print(b.a)
      |  print(go(DeepImpl(), 1000000))
      |  print(opt(Opt.Some(3), x => if (x > 2) None else Some(x)))
      |  print(opt(opt(Opt.Some(3), x => Some(x + 1)), Opt.Some[Int](_)))
      |  vl make = g.make
      |  print(make() + make())
      |  vl swapped = (a: Int, b: Boolean) => Two(Ints(1), Ints(1), a, 0)
      |  print(swapped(1, true).x)
      |  mt n = 0
      |  while ({ n += 1; vl t = () => n; t() < 5 }) ()
      |  print(n)
      |  (() => print("called"))()
      |  vl ff: Opt[() => Unit] = None
      |  print(ff match { case Some(_) => 1; case None => 2 })
      |}
      |""".stripMargin
  )("24", "14", "true", "4", "Some(None)", "55", "2", "2", "0", "None", "Some(4)", "24", "1", "5", "called", "2")

  test("comparing or printing functions in generic code is reported") {
    def error(body: String): Either[String, Unit] =
      val folder = java.nio.file.Files.createTempDirectory("jez-test")
      val source = s"fn same[T](a: T, b: T): Boolean = a == b\nfn show[T](a: T): Unit = print(a)\nfn f(x: Int): Int = x\nfn main(): Unit = { $body }"
      try Compiler().compile("test.jez", source, BuildMode.Release, folder.resolve("program"))
      finally java.nio.file.Files.delete(folder)
    assertEquals(error("print(same(f, f))"), Left("test.jez: 'same[Int => Int]' compares functions, which is not possible"))
    assertEquals(error("show(f)"), Left("test.jez: 'show[Int => Int]' prints a function, which is not possible"))
  }
