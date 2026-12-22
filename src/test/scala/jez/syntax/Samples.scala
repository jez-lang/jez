package jez.syntax

/** The code in the language document, word for word where it is complete.
  * Shortened examples (`...`) have the missing part filled in.
  */
object Samples:

  val program: String = """
import jez.io.File

record Point(x: Double, y: Double) {
  fn +(other: Point): Point = Point(x + other.x, y + other.y)

  object {
    fn origin(): Point = Point(0, 0)
  }
}

enum Shape {
  case Circle(center: Point, r: Double)
  case Rect(corner: Point, w: Double, h: Double)
}

fn area(s: Shape): Double = s match {
  case Shape.Circle(_, r)  => 3.14159 * r * r
  case Shape.Rect(_, w, h) => w * h
}

fn totalArea(shapes: List[Shape]): Double = shapes match {
  case head :: tail => area(head) + totalArea(tail)
  case Nil          => 0
}

fn loadTitle(): Result[String, Error] = {
  vl text = File("title.txt").read()?
  Ok("Report: $text")
}

fn main(): Unit = {
  vl shapes = List(
    Shape.Circle(Point.origin(), 2),
    Shape.Rect(Point(1, 1), 3, 4)
  )

  loadTitle() match {
    case Ok(title) => print(title)
    case Err(_)    => print("Report")
  }
  print("Total area: ${totalArea(shapes)}")
}
"""

  val definitions: List[String] = List(
    "fn twice(x: Int): Int = x * 2",
    "fn main(): Unit = {}",
    "fn main(args: Array[String]): Unit = {}",
    "class Range(start: Int) { infix fn to(end: Int): Range = Range(end) }",
    "record Vec(x: Int) { fn +(other: Vec): Vec = Vec(x + other.x) }",
    "record Point(x: Double, y: Double)",
    "class Counter(start: Int)",
    "enum Shape { case Circle(r: Double) }",
    "object Config { vl port = 80 }",
    "class Counter(start: Int) { object { vl first = 1 } }",
    "fn max[T: Ordered](a: T, b: T): T = if (a > b) a else b",
    "extension (s: String) { fn shout(): String = s + \"!\" }",
    "extension (p: Point) extends Ordered[Point] { fn compare(other: Point): Int = 0 }",
    "extension (p: Point) extends Ordered[Point] {}",
    "class Counter(vl start: Int)",
    "class Robot extends Greeter, Movable",
    "trait Greeter {\n  fn name(): String\n  fn greet(): String = \"Hi ${name()}\"\n}",
    "class Robot extends Greeter {\n  override fn greet(): String = \"Beep\"\n}",
    "type UserId = Int",
    "record Version(n: Int) { fn <(other: Version): Boolean = n < other.n }",
    "record Box[out T](value: T)",
    "trait Printer[in T] { fn show(value: T): String }",
    "fn parsePort(text: String): Result[Int, ParseError] = Ok(80)",
    "import shop.orders.Order",
    "import jez.math.*",
    "class Node { weak mt parent: Node+ = None }",
    "fn total[T: Shape](xs: List[T]): Double = 0"
  )

  val statements: List[String] = List(
    "vl x = 1",
    "mt y = 2",
    "vl xs = Array(1, 2)\nxs[0] = 5",
    "if (a > b) x else if (a == b) y else z",
    "xs.map(x => x * 2)",
    "xs.map(_ * 2)",
    "xs.map { x => x * 2 }",
    "connect(\"example.com\", port = 8080)",
    "p.copy(x = 3)",
    "Counter(0)",
    "items[0]",
    "vl pair = (1, \"one\")\npair[0]\nvl (id, name) = pair",
    "vl d: Double = 5\ncount.toDouble",
    "x match {\n  case x if x > 0 => x\n  case _ => 0\n}",
    "count += 1",
    "0 until n + 1",
    "()",
    "vl port = parsePort(text)?",
    "vl u: User+ = Some(user)",
    "vl a = user.address?",
    "for (i : 0 to 5) { print(i) }",
    "for (x : items) { print(x) }",
    "for (x : xs, y : ys if x < y) yield x * y",
    "while (queue.nonEmpty) { print(1) }",
    "0 :: xs",
    "xs + ys",
    "xs.append(x)",
    "ages[\"Ann\"]",
    "ages.get(\"Ann\")",
    "xs.map(f).filter(g)",
    "xs.lazy",
    "print(\"Hi $name, total ${a + b}\")",
    "input(\"Name? \")",
    "File(\"notes.txt\").read()?",
    "File(\"notes.txt\").write(text)?",
    "vl a = Future { slowSum(xs) }\nprint(a.await())\n\nvl counts = Shared(MtMap[String, Int]())\ncounts.use { m => m[\"jez\"] = 1 }",
    "sleep(5.seconds)",
    "Time.now() - start",
    "Random.int(1 to 6)",
    "Random(42)",
    "sqrt(x)\nmax(a, b)",
    "Circle.unit()"
  )
