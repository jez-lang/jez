package jez

/** Values in the body of a record, shared fields of enums, `==` in a trait and weak references to one. */
class TypeBodySuite extends ProgramChecks:

  testProgram(
    "values in records, shared fields, == in traits, weak references to traits",
    """record Rect(w: Double, h: Double) {
      |  vl area = w * h
      |  private vl (short, long) = if (w < h) (w, h) else (h, w)
      |  vl ratio: Double = long / short
      |  fn isBig: Bool = area > 10
      |}
      |
      |trait Named { fn label: String }
      |
      |record Tag[T](value: T, times: Int = 2) extends Named {
      |  vl label = (1 to times).map(_ => "$value").join
      |}
      |
      |record Tree(name: String, children: List[Tree]) {
      |  vl size: Int = 1 + children.map(_.size).sum
      |}
      |
      |enum Planet(mass: Double, radius: Double = 1.0) extends Named {
      |  case Earth extends Planet(5.97, 6.37)
      |  case Mars extends Planet(radius = 3.39, mass = 0.642)
      |  case Dust extends Planet(0)
      |  case Custom(name: String, m: Double) extends Planet(m * 2, radius = mass + 1)
      |
      |  fn density: Double = mass / radius
      |  fn label: String = "planet $mass"
      |}
      |
      |trait Shape {
      |  fn area: Double
      |  fn ==(other: Shape): Bool = area == other.area
      |}
      |record Square(side: Double) extends Shape { vl area = side * side }
      |class Circle(vl r: Double) extends Shape { fn area: Double = 3 * r * r }
      |
      |trait Same {
      |  fn id: Int
      |  fn ==(other: Same): Bool
      |}
      |record One(id: Int, text: String) extends Same { fn ==(other: Same): Bool = id == other.id }
      |
      |trait Widget { fn name: String }
      |class Window(vl name: String) extends Widget
      |class Button[T](vl name: String, vl value: T) extends Widget { weak mt parent: Widget+ = None }
      |class Label(vl name: String, owner: Widget+) extends Widget { weak vl parent: Widget+ = owner }
      |
      |fn made(): Button[Int] = {
      |  vl window = Window("w")
      |  vl button = Button("b", 1)
      |  button.parent = Some(window)
      |  print(button.parent.map(_.name))
      |  button
      |}
      |
      |fn main(): Unit = {
      |  vl r = Rect(2, 4)
      |  print(r)
      |  print("${r.area} ${r.ratio} ${r.isBig}")
      |  print(r.copy(w = 10).area)
      |  print(r == Rect(2, 4))
      |  print(Set(r, Rect(2, 4)).size)
      |  vl named: List[Named] = List(Tag("a"), Tag(3, 3), Planet.Earth)
      |  print(named.map(_.label))
      |  print(Tree("a", List(Tree("b", Nil), Tree("c", List(Tree("d", Nil))))).size)
      |  vl rows = (1 to 5).map(i => Rect(i.toDouble, 2)).toDataset
      |  print(rows.filter(_.area > 5).map(_.area))
      |  print(Vector(Rect(1, 2), Rect(3, 4)).map(_.area))
      |  print("${Planet.Earth.mass} ${Planet.Mars.radius} ${Planet.Dust.radius} ${Planet.Custom("x", 2).mass}")
      |  print(Planet.Custom("x", 2).radius)
      |  print(Planet.Earth)
      |  vl a: Shape = Square(2)
      |  vl b: Shape = Square(-2)
      |  print(a == b)
      |  print(Square(3) == Square(-3))
      |  print(Circle(2) == Circle(2))
      |  vl c: Shape = Circle(1)
      |  print(c == a)
      |  print(List(a) == List(b))
      |  print(One(1, "a") == One(1, "b"))
      |  vl s: Same = One(1, "c")
      |  print(s != One(2, "c"))
      |  vl button = made()
      |  print(button.parent.isEmpty)
      |  vl w = Window("x")
      |  print(Label("l", Some(w)).parent.map(_.name))
      |  vl l = Label("l", Some(Label("m", None)))
      |  print(l.parent.isEmpty)
      |}""".stripMargin
  )(
    "Rect(2.0, 4.0)",
    "8.0 2.0 false",
    "40.0",
    "true",
    "1",
    "List(aa, 333, planet 5.97)",
    "4",
    "Dataset(6.0, 8.0, 10.0)",
    "Vector(2.0, 12.0)",
    "5.97 3.39 1.0 4.0",
    "5.0",
    "Earth",
    "true",
    "true",
    "true",
    "false",
    "true",
    "true",
    "true",
    "Some(w)",
    "true",
    "Some(x)",
    "true"
  )

  testMistakes(
    "wrong values in records and == of traits",
    """record P(x: Int) { vl x = 1; vl y = this.x; weak vl z = 1; vl v = w; vl w = 2; private vl q = 3 }
      |trait S { fn n: Int; fn ==(o: S): Bool = n == o.n }
      |record A(n: Int) extends S { fn ==(o: A): Bool = true }
      |record B(n: Int) extends S { override fn ==(o: S): Bool = true }
      |record C(n: Int) { fn ==(o: S): Bool = true }
      |class W { weak mt s: S+ = None }
      |fn main(): Unit = {
      |  print(P(1).q)
      |  print(P(1).copy(y = 2))
      |  print(Set(B(1)))
      |  P(1).y = 2
      |}""".stripMargin
  )(
    "test.jez:1:20: 'x' is defined twice",
    "test.jez:1:37: 'this' can't be used before every field has a value",
    "test.jez:1:45: only a field of a class can be 'weak'",
    "test.jez:1:67: 'w' is used before it is defined",
    "test.jez:3:30: '==' replaces the one of 'S', so it needs 'override'",
    "test.jez:3:30: '==' doesn't fit 'S', which has 'fn ==(o: S): Bool'",
    "test.jez:5:20: '==' must take one C and return Bool",
    "test.jez:8:9: 'q' is private",
    "test.jez:9:19: 'copy' has no parameter 'y'",
    "test.jez:10:9: B can't be the key of a map or an element of a set, because B has its own '=='"
  )

  testMistakes(
    "a record behind a weak field",
    """trait S { fn n: Int }
      |record B(n: Int) extends S
      |class W { weak mt s: S+ = None }
      |fn main(): Unit = {
      |  vl w = W()
      |  w.s = Some(B(1))
      |}""".stripMargin
  )(
    "test.jez:3:11: a 'weak' field needs an object of a class, but B, which extends S, isn't one"
  )
