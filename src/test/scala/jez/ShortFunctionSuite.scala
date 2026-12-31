package jez

/** Runs programs with the shorter ways to write functions. */
class ShortFunctionSuite extends ProgramChecks:

  testProgram(
    "fields without a parameter, and functions without a result",
    """record Address(city: String, zip: Int)
      |record Person(name: String, age: Int, address: Address, friends: Vector[Person] = Vector[Person]())
      |class Account(vl id: Int, mt balance: Int, secret: Int) { fn total: Int = balance + secret }
      |
      |fn each[T](xs: Vector[T], f: T => Bool): Int = xs.count(f)
      |fn later[T](f: T => Bool, xs: Vector[T]): Int = xs.count(f)
      |fn hello(who: String) { print("Hello, $who") }
      |fn nothing() {}
      |fn scores(people: Vector[Person]): Vector[Int] = {
      |  vl age = (p: Person) => p.age * 100
      |  people.map(age)
      |}
      |fn show { print("shown") }
      |
      |trait Speaker {
      |  fn speak(): Unit
      |  fn twice() {
      |    speak()
      |    speak()
      |  }
      |}
      |class Dog(vl name: String) extends Speaker { fn speak() { print("$name barks") } }
      |
      |fn main() {
      |  vl ann = Person("Ann", 30, Address("Oslo", 1))
      |  vl bob = Person("Bob", 12, Address("Bergen", 2), Vector(ann))
      |  vl people = Vector(ann, bob)
      |  vl limit = 18
      |  print(people.map(name.toUpperCase))
      |  print(people.map(name))
      |  print(people.filter(age > limit && name.nonEmpty).map("$name is $age"))
      |  print(people.map((name, address.city)))
      |  print(people.sorted(age).map(name))
      |  print(people.map(if (age > limit) name else "a child"))
      |  print(people.exists(address.zip == 2))
      |  print(people.groupBy(age > 18).size)
      |  print(each(people, age > 18) + later(age > 18, people))
      |  print(Some(ann).map(name))
      |  print(people.flatMap(friends).map(name))
      |  print(people.filter(friends.exists(f => f.age > 20)).map(name))
      |  people.foreach { print(name) }
      |  people.foreach(print(age))
      |  print(people.map { vl twice = age * 2; twice + 1 })
      |  vl accounts = Vector(Account(1, 10, 5), Account(2, 20, 5))
      |  print(accounts.map(balance).sum)
      |  accounts.foreach { balance += id }
      |  print(accounts.map(balance))
      |  print(people.parallel.map(age * 2))
      |  print(people.map(name match { case "Ann" => 1
      |    case _ => 2 }))
      |  print(people.map(friends.map(_.name)))
      |  print(scores(people))
      |  hello("you")
      |  nothing()
      |  show
      |  Dog("Rex").twice()
      |  fn inner() { print("inner") }
      |  inner()
      |}
      |""".stripMargin
  )("Vector(ANN, BOB)", "Vector(Ann, Bob)", "Vector(Ann is 30)", "Vector((Ann, Oslo), (Bob, Bergen))", "Vector(Bob, Ann)", "Vector(Ann, a child)", "true", "2", "2", "Some(Ann)", "Vector(Ann)", "Vector(Bob)", "Ann", "Bob", "30", "12", "Vector(61, 25)", "30", "Vector(11, 22)", "Vector(60, 24)", "Vector(1, 2)", "Vector(Vector(), Vector(Ann))", "Vector(3000, 1200)", "Hello, you", "shown", "Rex barks", "Rex barks", "inner")
