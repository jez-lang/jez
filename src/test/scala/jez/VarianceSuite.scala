package jez

/** Values as more general types, which `in` and `out` allow. */
class VarianceSuite extends ProgramChecks:

  testProgram(
    "data of a special type where a general one is needed",
    """import jez.stream.Stream
      |
      |trait Shape { fn area: Double }
      |record Circle(r: Double) extends Shape { fn area: Double = 3 * r * r }
      |record Square(side: Double) extends Shape { fn area: Double = side * side }
      |
      |record Box[out T](value: T, n: Int = 1) { vl first: T = value; vl id = n * 2 }
      |enum Tree[out T] { case Leaf; case Node(left: Tree[T], value: T, right: Tree[T]) }
      |record Maker[in A, out B](make: A => B, all: List[B])
      |
      |trait Source[out T] { fn next(): T; fn many: List[T] = List(next(), next()) }
      |class Circles(start: Double) extends Source[Circle] { mt r = start; fn next(): Circle = { r += 1; Circle(r) } }
      |trait Sink[in T] { fn put(x: T): String }
      |record Printer(name: String) extends Sink[Shape] { fn put(x: Shape): String = "$name ${x.area}" }
      |
      |record Named(name: String) extends Ordered[Named] { fn compare(other: Named): Int = name.size - other.name.size }
      |
      |trait Animal extends Ordered[Animal] { fn legs: Int; fn compare(other: Animal): Int = legs - other.legs }
      |record Cat(legs: Int) extends Animal
      |
      |fn total(shapes: List[Shape]): Double = shapes.map(_.area).sum
      |fn largest(shapes: Vector[Shape]): Double = shapes.map(_.area).max
      |fn show(box: Box[Shape]): String = "${box.value.area} ${box.first.area} ${box.id}"
      |fn sum(tree: Tree[Shape]): Double = tree match {
      |  case Leaf => 0
      |  case Node(l, v, r) => sum(l) + v.area + sum(r)
      |}
      |fn perhaps(shape: Shape+): Double = shape.map(_.area).getOrElse(-1)
      |fn drain(source: Source[Shape]): Double = source.many.map(_.area).sum
      |fn into(sink: Sink[Circle]): String = sink.put(Circle(1))
      |fn values(all: Map[String, Shape]): Vector[Double] = all.map(_[1].area).toVector
      |fn first[T](xs: List[T], f: T => Double): Double = f(xs[0])
      |
      |fn main(): Unit = {
      |  vl circles = List(Circle(1), Circle(2))
      |  print(total(circles))
      |  print(largest(circles.toVector))
      |  print(show(Box(Circle(1), 7)))
      |  print(sum(Node(Leaf, Square(2), Node(Leaf, Square(3), Leaf))))
      |  vl tree: Tree[Square] = Node(Leaf, Square(2), Node(Leaf, Square(3), Leaf))
      |  print(sum(tree))
      |  vl some = Some(Circle(1))
      |  print(perhaps(some))
      |  print(drain(Circles(0)))
      |  print(into(Printer("p")))
      |  print(values(Map("a" -> Circle(1), "b" -> Circle(2))))
      |  vl pair: (Shape, List[Shape]) = (Square(1), circles)
      |  print(pair)
      |  vl maker = Maker[Shape, Circle](s => Circle(s.area), circles)
      |  vl general: Maker[Square, Shape] = maker
      |  print(general.make(Square(2)).area)
      |  print(general.all)
      |  vl result: Result[Shape, Shape] = Ok(Circle(1))
      |  print(result)
      |  vl nested: List[Box[List[Shape]]] = List(Box(circles))
      |  print(nested)
      |  vl shapes: List[Shape] = circles
      |  print(shapes == circles)
      |  vl anything: Vector[Source[Shape]] = Vector(Circles(5))
      |  print(anything[0].next())
      |  vl lazy: Lazy[Shape] = circles.lazy.filter(_.r > 1)
      |  print(lazy.toList)
      |  vl long: Vector[Shape] = (1 to 100000).map(i => Square(i.toDouble))
      |  print(long.size)
      |  vl longList: List[Shape] = (1 to 100000).map(i => Square(i.toDouble)).toList
      |  print(longList.size)
      |  vl round = Stream(Circle(1), Circle(2))
      |  vl stream: Stream[Shape] = round
      |  print(List(Cat(4), Cat(3)).sorted)
      |  print(Cat(3) < Cat(4))
      |  print(stream.map(_.area).toVector())
      |}""".stripMargin
  )(
    "15.0",
    "12.0",
    "3.0 3.0 14",
    "13.0",
    "13.0",
    "3.0",
    "15.0",
    "p 3.0",
    "Vector(3.0, 12.0)",
    "(Square(1.0), List(Circle(1.0), Circle(2.0)))",
    "48.0",
    "List(Circle(1.0), Circle(2.0))",
    "Ok(Circle(1.0))",
    "List(Box(List(Circle(1.0), Circle(2.0)), 1))",
    "true",
    "Circle(6.0)",
    "List(Circle(2.0))",
    "100000",
    "100000",
    "List(Cat(3), Cat(4))",
    "true",
    "Ok(Vector(3.0, 12.0))"
  )

  testMistakes(
    "data that can't be copied",
    """trait Shape { fn area: Double }
      |record Circle(area: Double) extends Shape
      |class Room[out T](vl thing: T)
      |record House[out T](room: Room[T])
      |fn show(room: Room[Shape]): Unit = ()
      |fn main(): Unit = {
      |  show(Room(Circle(1)))
      |  vl room = Room(Circle(1))
      |  show(room)
      |  vl house: House[Shape] = House(room)
      |  vl own = House(room)
      |  vl other: House[Shape] = own
      |  vl set = Set(Circle(1))
      |  vl shapes: Set[Shape] = set
      |  vl f = Future { Circle(1) }
      |  vl g: Future[Shape] = f
      |}""".stripMargin
  )(
    "test.jez:9:8: Room[Circle] can't be used as Room[Shape], because that takes a copy, and an object of Room can't be copied",
    "test.jez:10:34: Room[Circle] can't be used as Room[Shape], because that takes a copy, and an object of Room can't be copied",
    "test.jez:12:28: House[Circle] can't be used as House[Shape], because that takes a copy, and an object of Room can't be copied",
    "test.jez:14:27: expected Set[Shape], found Set[Circle]",
    "test.jez:16:25: Future[Circle] can't be used as Future[Shape], because that takes a copy, and an object of Future can't be copied"
  )
