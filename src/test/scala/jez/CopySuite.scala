package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** Paths in `copy`, such as `user.copy(address.city = "Warsaw")`. */
class CopySuite extends ProgramChecks:

  private val types =
    """record Place(x: Int, y: Double)
      |record Address(city: String, zip: String, at: Place)
      |record User(name: String, address: Address, age: Int, work: Address+)
      |record Box[T](value: T, n: Int)
      |fn say[T](x: T): T = {
      |  print("eval $x")
      |  x
      |}
      |fn ann: User = User("Ann", Address("Gdynia", "81", Place(1, 2)), 30, None)
      |""".stripMargin

  testProgram(
    "a path changes a field of a field",
    s"""${types}fn main(): Unit = {
       |  mt user = ann
       |  print(user.copy(address.city = "Warsaw").address)
       |  print(user.copy("Bob", address.at = Place(0, 0)))
       |  user = user.copy(address.at.x = user.address.at.x + 1)
       |  print(user.address.at)
       |  print(ann.address.at)
       |  print(Box(Place(1, 1), 2).copy(value.x = 9))
       |  print(List(user, user).map(_.copy(address.at.x = 7)).map(_.address.at.x))
       |  print(Dataset(user).map(one => one.copy(address.city = "x")).filter(address.city == "x").size)
       |}""".stripMargin
  )(
    "Address(Warsaw, 81, Place(1, 2.0))",
    "User(Bob, Address(Gdynia, 81, Place(0, 0.0)), 30, None)",
    "Place(2, 2.0)",
    "Place(1, 2.0)",
    "Box(Place(9, 1.0), 2)",
    "List(7, 7)",
    "1"
  )

  testProgram(
    "everything is evaluated once, in the order in which it is written",
    s"""${types}fn main(): Unit = {
       |  print(say(ann).copy(address.at.y = say(5.5), age = say(31), address.zip = say("00")))
       |}""".stripMargin
  )(
    "eval User(Ann, Address(Gdynia, 81, Place(1, 2.0)), 30, None)",
    "eval 5.5",
    "eval 31",
    "eval 00",
    "User(Ann, Address(Gdynia, 00, Place(1, 5.5)), 31, None)"
  )

  test("error: paths that lead nowhere") {
    val source = s"""${types}fn main(): Unit = {
                    |  vl user = ann
                    |  user.copy(address.street = "x")
                    |  user.copy(home.city = "x")
                    |  user.copy(age.x = 1)
                    |  user.copy(work.city = "x")
                    |  user.copy(address.city = "x", address.city = "y")
                    |  user.copy(address.city = "x", address = ann.address)
                    |  user.copy(address.city = 1)
                    |  user.copy(address.city = "x", 1)
                    |  say(x.y = 1)
                    |}""".stripMargin
    val executable = Files.createTempFile("jez-test", "")
    val errors =
      try Compiler().compile("test.jez", source, BuildMode.Development, executable, Packages.none).left.getOrElse("")
      finally Files.deleteIfExists(executable): Unit
    assertEquals(
      errors.split("\n\n").toList.map(_.linesIterator.nextOption().getOrElse("")),
      List(
        "test.jez:12:13: Address has no field 'street'",
        "test.jez:13:13: 'copy' has no parameter 'home'",
        "test.jez:14:13: 'copy' can't change 'x' in 'age', because Int is not a record",
        "test.jez:15:13: 'copy' can't change 'city' in 'work', because Address+ is not a record",
        "test.jez:16:33: the parameter 'address.city' is given twice",
        "test.jez:17:33: 'address.city' and 'address' can't both be given, because one is a part of the other",
        "test.jez:18:28: expected String, found Int",
        "test.jez:19:33: an argument without a name can't follow one with a name",
        "test.jez:20:7: 'say' has no parameter 'x.y'"
      )
    )
  }
