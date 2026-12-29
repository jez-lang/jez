package jez.syntax

/** What a unit such as `km/h` measures, and how much of the basic unit it is.
  * That is `numerator / denominator`, since a third has no end as a decimal number.
  * `powers` are those of [[Units.basic]].
  */
final case class Scale(numerator: BigDecimal, denominator: BigDecimal, powers: List[Int]):
  def *(other: Scale): Scale = Scale(numerator * other.numerator, denominator * other.denominator, powers.zip(other.powers).map(_ + _))
  def /(other: Scale): Scale = Scale(numerator * other.denominator, denominator * other.numerator, powers.zip(other.powers).map(_ - _))

/** The units that can stand behind a number. */
object Units:

  /** The basic unit of each thing that can be measured. */
  val basic: List[String] = List("kg", "m", "s", "A", "K", "mol", "cd", "B")

  val nothing: List[Int] = basic.map(_ => 0)
  val time: List[Int] = powersOf("s" -> 1)

  private def powersOf(powers: (String, Int)*): List[Int] = basic.map(name => powers.toMap.getOrElse(name, 0))

  private val pi = BigDecimal("3.141592653589793238462643383279503")
  // There are two characters that look like this, the sign for micro and the Greek letter.
  private val micro = List("u", "\u00b5", "\u03bc").map(_ -> BigDecimal("1e-6"))
  private val small = List("n" -> BigDecimal("1e-9"), "m" -> BigDecimal("1e-3")) ++ micro
  private val large = List("k" -> BigDecimal(1000), "M" -> BigDecimal(1000000), "G" -> BigDecimal(1000000000))
  private val none = List("" -> BigDecimal(1))

  /** Names for some products of basic units. They are what a quantity prints. */
  private val derived: List[(String, List[Int])] = List(
    "N" -> powersOf("kg" -> 1, "m" -> 1, "s" -> -2),
    "J" -> powersOf("kg" -> 1, "m" -> 2, "s" -> -2),
    "W" -> powersOf("kg" -> 1, "m" -> 2, "s" -> -3),
    "Pa" -> powersOf("kg" -> 1, "m" -> -1, "s" -> -2),
    "Hz" -> powersOf("s" -> -1),
    "C" -> powersOf("A" -> 1, "s" -> 1),
    "V" -> powersOf("kg" -> 1, "m" -> 2, "s" -> -3, "A" -> -1),
    "ohm" -> powersOf("kg" -> 1, "m" -> 2, "s" -> -3, "A" -> -2),
    "F" -> powersOf("kg" -> -1, "m" -> -2, "s" -> 4, "A" -> 2)
  )

  /** Units of an exact length of time, with the seconds that they have. */
  val exact: Map[String, BigDecimal] =
    val seconds = List("nanosecond" -> BigDecimal("1e-9"), "microsecond" -> BigDecimal("1e-6"), "millisecond" -> BigDecimal("1e-3"), "second" -> BigDecimal(1), "minute" -> BigDecimal(60), "hour" -> BigDecimal(3600))
    (plural(seconds) ++ List("s" -> BigDecimal(1), "min" -> BigDecimal(60), "h" -> BigDecimal(3600)) ++ small.map((prefix, size) => s"${prefix}s" -> size)).toMap

  /** Units of the calendar, with their months and days. */
  val calendar: Map[String, (Int, Int)] =
    (plural(List("day" -> (0, 1), "week" -> (0, 7), "month" -> (1, 0), "year" -> (12, 0))) :+ "d" -> (0, 1)).toMap

  private def plural[T](names: List[(String, T)]): List[(String, T)] = names.flatMap((name, size) => List(name -> size, s"${name}s" -> size))

  /** Units with whole names, which can have a space in front of them. */
  private val named: List[(String, Scale)] =
    def of(name: String, size: String, basic: String) = name -> one(BigDecimal(size), powersOf(basic -> 1))
    plural(List(
      of("meter", "1", "m"), of("kilometer", "1000", "m"), of("centimeter", "0.01", "m"), of("millimeter", "0.001", "m"),
      of("gram", "0.001", "kg"), of("kilogram", "1", "kg"),
      "liter" -> one(BigDecimal("0.001"), powersOf("m" -> 3)),
      of("byte", "1", "B"),
      "degree" -> degree,
      "radian" -> one(BigDecimal(1), nothing)
    ))

  private def degree = Scale(pi, BigDecimal(180), nothing)
  private def one(size: BigDecimal, powers: List[Int]) = Scale(size, BigDecimal(1), powers)

  private val single: Map[String, Scale] =
    def all(name: String, powers: List[Int], prefixes: List[(String, BigDecimal)], size: BigDecimal = 1) =
      prefixes.map((prefix, factor) => s"$prefix$name" -> one(size * factor, powers))
    def of(name: String) = derived.toMap.apply(name)
    val centi = List("c" -> BigDecimal("0.01"), "d" -> BigDecimal("0.1"))
    val kilo = large.take(1)
    val binary = List("Ki", "Mi", "Gi", "Ti").zipWithIndex.map((name, index) => name -> BigDecimal(BigInt(1) << (10 * (index + 1))))
    List(
      exact.toList.map((name, size) => name -> one(size, time)),
      named,
      all("m", powersOf("m" -> 1), none ++ small ++ centi ++ kilo),
      all("g", powersOf("kg" -> 1), none ++ small ++ kilo, BigDecimal("0.001")),
      all("t", powersOf("kg" -> 1), none, 1000),
      all("A", powersOf("A" -> 1), none ++ small ++ kilo),
      all("K", powersOf("K" -> 1), none ++ small),
      all("mol", powersOf("mol" -> 1), none ++ small),
      all("cd", powersOf("cd" -> 1), none),
      all("Hz", of("Hz"), none ++ large),
      all("N", of("N"), none ++ small ++ large),
      all("J", of("J"), none ++ small ++ large),
      all("W", of("W"), none ++ small ++ large),
      all("Wh", of("J"), none ++ large, 3600),
      all("Pa", of("Pa"), none ++ large :+ "h" -> BigDecimal(100)),
      all("bar", of("Pa"), none :+ "m" -> BigDecimal("0.001"), 100000),
      all("C", of("C"), none ++ small),
      all("V", of("V"), none ++ small ++ large),
      all("ohm", of("ohm"), none ++ large),
      all("\u03a9", of("ohm"), none ++ large),
      all("F", of("F"), none ++ small :+ "p" -> BigDecimal("1e-12")),
      all("l", powersOf("m" -> 3), none ++ centi :+ "m" -> BigDecimal("0.001"), BigDecimal("0.001")),
      all("B", powersOf("B" -> 1), none ++ large ++ binary :+ "T" -> BigDecimal("1e12")),
      all("bit", powersOf("B" -> 1), none ++ large ++ binary, BigDecimal("0.125")),
      List("rad" -> one(BigDecimal(1), nothing), "deg" -> degree)
    ).flatten.toMap

  private val words: Set[String] = named.map(_._1).toSet ++ (exact.keySet ++ calendar.keySet).filter(name => name == "day" || name.length > 3)

  /** Reads one unit without `/` and `*`, such as `km` or `s2`. */
  def factor(name: String): Option[Scale] = withPower(name)(single.get)

  /** Looks for a name without the power behind it if `find` doesn't know the whole of it. */
  def withPower(name: String)(find: String => Option[Scale]): Option[Scale] =
    find(name).orElse {
      val power = name.lastOption.filter(digit => digit >= '2' && digit <= '9')
      for digit <- power; found <- find(name.init) if !words(name.init) yield List.fill(digit - '0')(found).reduce(_ * _)
    }

  /** The parts of a unit such as `kg*m/s2`, each with the symbol in front of it. */
  def parts(unit: String): List[(Char, String)] =
    val starts = 0 +: unit.indices.filter(index => unit(index) == '/' || unit(index) == '*').map(_ + 1)
    starts.map(start => (if start == 0 then '*' else unit(start - 1)) -> unit.drop(start).takeWhile(char => char != '/' && char != '*')).toList

  /** Reads a unit such as `km/h`. */
  def read(unit: String, factor: String => Option[Scale] = factor): Option[Scale] =
    parts(unit).foldLeft(Option(Scale(1, 1, nothing))) { case (result, (symbol, name)) =>
      for before <- result; next <- factor(name) yield if symbol == '/' then before / next else before * next
    }

  /** The size of a unit as two whole numbers without a common factor. */
  def fraction(scale: Scale): (BigInt, BigInt) =
    val digits = List(scale.numerator, scale.denominator).map(_.bigDecimal.stripTrailingZeros.scale).max.max(0)
    val shift = BigDecimal(BigInt(10).pow(digits))
    val (times, by) = ((scale.numerator * shift).toBigInt, (scale.denominator * shift).toBigInt)
    val shared = times.gcd(by)
    (times / shared, by / shared)

  /** A line for each unit that a text can have, as `units.jez` reads it. Angles have no exact size. */
  lazy val table: String =
    val all = ("1" -> Scale(1, 1, nothing)) :: single.toList.filterNot((_, scale) => scale.powers == nothing).sortBy(_._1)
    all.map { (name, scale) =>
      val (times, by) = fraction(scale)
      s"$name $times $by ${scale.powers.mkString(",")}"
    }.mkString("\n")

  /** Whether something without `/` and `*` is a unit. */
  def isUnit(name: String): Boolean = calendar.contains(name) || factor(name).isDefined

  /** Whether a space can stand between a number and this unit, as in `1 day`. */
  def isWord(name: String): Boolean = words(name)

  /** The basic unit with these powers, as it is written behind a number. */
  def show(powers: List[Int], others: List[(String, Int)] = Nil): String =
    derived.collectFirst { case (name, found) if found == powers && others.isEmpty => name }.getOrElse {
      val all = others ++ basic.zip(powers)
      def written(chosen: List[(String, Int)]) = chosen.map((name, power) => if power.abs == 1 then name else s"$name${power.abs}")
      val above = written(all.filter(_._2 > 0))
      (if above.isEmpty then "1" else above.mkString("*")) + written(all.filter(_._2 < 0)).map(name => s"/$name").mkString
    }

  /** The names in `jez.units` for what is measured often. */
  val quantities: List[(String, String)] = List(
    "Length" -> "m", "Area" -> "m2", "Volume" -> "m3", "Mass" -> "kg", "Density" -> "kg/m3",
    "Speed" -> "m/s", "Acceleration" -> "m/s2", "Force" -> "N", "Energy" -> "J", "Power" -> "W", "Pressure" -> "Pa",
    "Frequency" -> "Hz", "Temperature" -> "K", "Amount" -> "mol", "Luminosity" -> "cd",
    "Current" -> "A", "Charge" -> "C", "Voltage" -> "V", "Resistance" -> "ohm", "Capacitance" -> "F",
    "DataSize" -> "B", "DataRate" -> "B/s"
  )

  /** The name for what these powers measure, if there is one. */
  def nameOf(powers: List[Int]): Option[String] = quantityNames.get(powers)

  private lazy val quantityNames: Map[List[Int], String] = quantities.map((name, unit) => read(unit).get.powers -> name).toMap
