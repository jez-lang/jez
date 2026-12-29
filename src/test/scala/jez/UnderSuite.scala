package jez

/** `value under function { ... }`, and `@inverse`. */
class UnderSuite extends ProgramChecks:

  testProgram(
    "functions and methods, of the program and of the library",
    """import jez.json.*
      |import jez.math.*
      |
      |@inverse(toCelsius)
      |fn toFahrenheit(c: Double): Double = c * 1.8 + 32
      |fn toCelsius(f: Double): Double = (f - 32) / 1.8
      |
      |@inverse(unscale)
      |fn scale(x: Double, by: Double): Double = x * by
      |fn unscale(x: Double, by: Double): Double = x / by
      |
      |record Polar(r: Double, a: Double) {
      |  @inverse(toPolar)
      |  fn toFlat: Flat = Flat(r * cos(a), r * sin(a))
      |}
      |record Flat(x: Double, y: Double) {
      |  fn toPolar: Polar = Polar(sqrt(x * x + y * y), atan2(y, x))
      |}
      |record User(name: String, age: Int)
      |fn factor(): Double = { print("once"); 4.0 }
      |
      |fn main(): Result[Unit, JsonError] = {
      |  vl text = "{\"somethings\": 1}"
      |  print(text under Json.parse { json => json.somethings = 2 })
      |  print(text under Json.parse { json => json.somethings = 2 }?)
      |  print("{\"name\": \"Ann\", \"age\": 3}" under Json.read[User] { u => u.copy(age = 4) })
      |  print("oops" under Json.parse { json => json.a = 2 })
      |  print(20 under toFahrenheit { f => f + 9 })
      |  print(68.0 under toCelsius { c => c + 5 })
      |  print(1.0 under scale(factor()) { x => x + 2 })
      |  print(List(1, 2, 3) under reversed { _.drop(1) })
      |  print("hello" under reversed { s => s.drop(1) })
      |  print(Flat(1, 1) under toPolar { p => p.copy(r = 2) })
      |  print(100.0 under log10 { x => x + 1 })
      |  print(20.0 under (_ * 2, _ / 2) { x => x + 1 })
      |  print(User("Bo", 5) under toJson { t => t.replace("Bo", "Cy") })
      |  print(Json("a" -> 1) under toJson(pretty = true) { t => print(t); t })
      |  print(Bytes(1, 2) under toHex { t => t + "ff" })
      |  print("0102" under Bytes.fromHex { b => b })
      |  Ok(())
      |}""".stripMargin
  )("Ok({\"somethings\":2})", "{\"somethings\":2}", "Ok({\"name\":\"Ann\",\"age\":4})", "Err(JsonError(expected a number, found 'o', , 1, 1))", "25.0", "77.0", "once", "1.5", "List(1, 2)", "hell", "Flat(1.4142135623730951, 1.414213562373095)", "1000.0", "20.5", "Ok(User(Cy, 5))", "{", "  \"a\": 1", "}", "Ok({\"a\":1})", "Ok(Vector(1, 2, 255))", "Ok(0102)")

  testProgram(
    "names of the program, objects, errors and patterns",
    """record Box(n: Int) {
      |  infix fn under(other: Int): Int = n + other
      |  fn doubled: Int = n * 2
      |}
      |object Codec {
      |  @inverse(decode) fn encode(text: String): Result[Bytes, Error] = Ok(text.toBytes)
      |  fn decode(bytes: Bytes): Result[String, Error] = bytes.toText
      |}
      |fn half(n: Int): Result[Int, String] = if (n % 2 == 0) Ok(n / 2) else Err("$n is odd")
      |@inverse(half) fn double(n: Int): Int = n * 2
      |fn generic[T](all: List[T], f: List[T] => List[T]): List[T] = all under reversed { x => f(x) }
      |fn main(): Unit = {
      |  print(Box(3) under 4)
      |  print("ab" under Codec.encode { b => b + b })
      |  print(3 under double { x => x + 2 })
      |  print(3 under double { x => x + 1 })
      |  print(8 under half { x => vl y = half(x)?; y })
      |  print(7 under half { x => print("never"); x })
      |  print(generic(List(1, 2, 3), _.drop(2)))
      |  mt all = List(1, 2)
      |  all = all under reversed { case first :: rest => 9 :: first :: rest; case Nil => Nil }
      |  print(all)
      |  vl under = 5
      |  print(under)
      |}""".stripMargin
  )("7", "Ok(abab)", "Ok(4)", "Err(7 is odd)", "Ok(4)", "Err(7 is odd)", "List(1)", "List(1, 2, 9)", "5")

  testMistakes(
    "what 'under' and '@inverse' can't do",
    """fn plain(x: Int): Int = x
      |@inverse(g) fn f(x: Int): String = x.toString
      |fn g(s: String): Bool = true
      |@inverse(nope) fn h(x: Int): Int = x
      |@inverse fn k(x: Int): Int = x
      |class Text { @inverse(b) fn a: Int = 1 }
      |fn main(): Unit = {
      |  print(1 under plain { x => x })
      |  print(1 under (plain, plain) { x => "a" })
      |  print("a" under reversed { x => print(x) })
      |  print(1 under 3)
      |  print("a" under reversed { x => x }.size)
      |}""".stripMargin
  )(
    "test.jez:2:1: 'g' gives Bool, so it can't undo 'f', which starts with Int",
    "test.jez:4:1: there is no function 'nope' here, and Int has no method with this name",
    "test.jez:5:1: '@inverse' needs the name of the function that undoes this one, as in '@inverse(toCelsius)'",
    "test.jez:6:14: there is no function 'b' here, and Int has no method with this name",
    "test.jez:8:17: nothing says how to undo 'plain'. Mark it with '@inverse(...)', or pass both functions, as in 'x under (plain, back) { y => ... }'",
    "test.jez:9:39: expected Int, found String",
    "test.jez:10:35: expected String, found Unit",
    "test.jez:11:17: 'under' needs a function and a block after it, as in 'x under f { y => ... }'. Put parentheses around all of it to go on with the result",
    "test.jez:12:19: 'under' needs a function and a block after it, as in 'x under f { y => ... }'. Put parentheses around all of it to go on with the result"
  )
