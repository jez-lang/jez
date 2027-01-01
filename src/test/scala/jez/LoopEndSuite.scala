package jez

/** `while` in the parentheses of a `for`, which ends it, and `else`, which runs if there was no round. */
class LoopEndSuite extends ProgramChecks:

  testProgram(
    "a 'while' ends a loop, and 'else' runs if there was no round",
    """fn find(n: Int): Int+ = if (n > 0) Some(n) else None
      |fn numbers(): Lazy[Int] = Lazy.iterate(1, x => x + 1).map(x => { print("made $x"); x })
      |
      |fn main(): Unit = {
      |  for (x : Vector(1, 2, 5, 1) while x < 3) print(x) else print("none")
      |  for (x : Vector(9, 1) while x < 3) print(x) else print("none")
      |  for (x : Vector[Int]()) { print(x) } else { print("empty") }
      |  // The conditions go from left to right.
      |  for (x : 1 to 10 if x % 2 == 0 while x < 7 if x != 4) print(x)
      |  for (x : 1 to 10 if x > 20) print(x)
      |  else print("nothing fits")
      |  // It ends the loop over the values in front of it.
      |  for (x : 1 to 3, y : 1 to 3 while y < x) print("$x $y") else print("no pairs")
      |  for (x : 1 to 1, y : 1 to 3 while y < x) print("$x $y") else print("no pairs")
      |  print(for (x : Vector("a", "bb", "ccc", "d") while x.size < 3) yield x.size)
      |  print(Set(x * 2 for x : 1 to 9 while x < 4))
      |  mt total = 0
      |  for (x : 1 to 1000000000 while total < 10) total += x
      |  print(total)
      |  for (c : "ab cd" while c != ' ') printil(c)
      |  print()
      |  for ((k, v) : Map(1 -> "a", 2 -> "b") while k < 2) print("$k$v")
      |  for (x : find(0)) print(x) else print("no value")
      |  for (x : find(4) if x > 2) print(x) else print("no value")
      |  print(Vector(1, 2, 3).map(n => { mt sum = 0; for (x : 1 to 9 while x <= n) sum += x; sum }))
      |  for (x : numbers() while x < 3) print(x)
      |}
      |""".stripMargin
  )(
    "1",
    "2",
    "none",
    "empty",
    "2",
    "6",
    "nothing fits",
    "2 1",
    "3 1",
    "3 2",
    "no pairs",
    "Vector(1, 2)",
    "Set(2, 4, 6)",
    "10",
    "ab",
    "1a",
    "no value",
    "4",
    "Vector(1, 3, 6)",
    "made 1",
    "1",
    "made 2",
    "2",
    "made 3"
  )

  testProgram(
    "an 'else' after an 'if' with a loop belongs to the 'if', and a 'while' behind the parentheses is a loop of its own",
    """fn main(): Unit = {
      |  mt total = 9
      |  if (total > 100) for (x : 1 to 3) print(x) else print("small")
      |  if (total > 1) for (x : 1 to 0) print(x) else print("small")
      |  if (total > 1) { for (x : 1 to 0) print(x) else print("no round") } else print("small")
      |  for (x : Vector(3, 4)) while (total > x) total -= 5
      |  print(total)
      |}
      |""".stripMargin
  )(
    "small",
    "no round",
    "-1"
  )

  testProgram(
    "channels and elements with memory of their own",
    """fn main(): Unit = {
      |  vl channel = Channel[String](5)
      |  for (x : 1 to 4) channel.send("message $x")
      |  channel.close()
      |  for (text : channel while !text.endsWith("2")) print(text) else print("none")
      |  print(channel.receive())
      |  for (words : Vector(Vector("a", "b"), Vector("c")) while words.size > 1, word : words) print(word)
      |}
      |""".stripMargin
  )(
    "message 1",
    "Some(message 3)",
    "a",
    "b"
  )

  testMistakes(
    "mistakes",
    """fn ok(): Result[Int, String] = Ok(1)
      |fn main(): Unit = {
      |  for (x : Some(1) while x > 0) print(x)
      |  print(for (x : ok() while x > 0) yield x)
      |  for (x : 1 to 3 while x) print(x)
      |  for (x : 1 to 3) print(x) else x
      |}
      |""".stripMargin
  )(
    "test.jez:3:20: a loop over Int+ can't have a 'while', because it has at most one round. Use 'if'",
    "test.jez:4:23: a loop over Result[Int, String] can't have a 'while', because it has at most one round",
    "test.jez:5:25: expected Bool, found Int",
    "test.jez:6:34: 'x' is not defined"
  )

  testMistakes("no 'else' after 'yield'", "fn main(): Unit = {\n  vl a = for (x : 1 to 3) yield x else 4\n}\n")(
    "test.jez:2:35: a loop with 'yield' has no 'else', because it gives an empty collection then"
  )
