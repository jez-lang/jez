package jez

import java.nio.file.Files

import jez.syntax.Units

/** Numbers with a unit, such as `200m`. */
class UnitsSuite extends ProgramChecks:

  testProgram(
    "calculating, converting and printing",
    """import jez.time.*
      |import jez.units.*
      |
      |vl gravity = 9.81m/s2
      |
      |fn time(way: Length, speed: Speed): Duration = way / speed
      |fn half[U](x: Quantity[U]): Quantity[U] = x / 2
      |fn wall(width: Quantity[m, Decimal]): Quantity[m2, Decimal] = width * 2.5m
      |
      |fn main(): Unit = {
      |  vl speed = 200m / 10s
      |  print(speed)
      |  print(speed.to(km/h))
      |  print(speed.in(km/h))
      |  print(60km/h * 90min)
      |  print(5kg * gravity)
      |  print(1km + 200m)
      |  print("${6m / 2m} ${2 * 3m} ${3m / 2} ${10m * 0.5} ${-3m} ${(-3m).abs}")
      |  print(time(100km, 50km/h))
      |  print("${half(10m)} ${half(speed)}")
      |  print("${1km > 999m} ${1000m == 1km} ${3 kilometers} ${2l} ${10 liters}")
      |  print(List(3m, 1m, 2m).sorted)
      |  print("${List(3m, 1m).max} ${List(3m, 1m, 50cm).sum}")
      |  vl exact: Quantity[m, Decimal] = 0.1m
      |  print("${exact + 0.2m} ${0.1m + 0.2m} ${0.2m + exact} ${exact * 3} ${3 * exact} ${wall(1.2m)} ${exact / 4s}")
      |  print("${exact.to(cm)} ${exact.toDouble} ${exact == 0.1m} ${0.1m == exact}")
      |  vl steps: Quantity[m, Int] = 10m
      |  print("${steps / 4} ${steps * steps} ${steps * 3} ${steps + 1km} ${steps.toDouble / 4s} ${steps.to(km)}")
      |  print("${1 / 10s} ${2kB / 1MB/s} ${100W * 1h} ${(100W * 1h).to(kWh)} ${90deg} ${1kbit}")
      |  print("${(100km / 80km/h).in(min)} ${1h.to(min)} ${10s * 10s}")
      |  print("${1bar} ${12V / 4ohm} ${5m.value} ${1mol / 1l} ${3J / 2kg}")
      |  mt way = 1m
      |  way += 2m
      |  way *= 3
      |  print(way)
      |  print(1m between 50cm and 2m)
      |  vl map = Map(1m -> "a")
      |  print(map[1m])
      |  print(speed.toString)
      |}""".stripMargin
  )(
    "20.0 m/s",
    "72.0 km/h",
    "72.0",
    "90000.0 m",
    "49.050000000000004 N",
    "1200.0 m",
    "3.0 6.0 m 1.5 m 5.0 m -3.0 m 3.0 m",
    "PT2H",
    "5.0 m 10.0 m/s",
    "true true 3000.0 m 0.002 m3 0.01 m3",
    "List(1.0 m, 2.0 m, 3.0 m)",
    "3.0 m 4.5 m",
    "0.3 m 0.30000000000000004 m 0.3 m 0.3 m 0.3 m 3.00 m2 0.025 m/s",
    "10.0 cm 0.1 m true true",
    "2 m 100 m2 30 m 1010 m 2.5 m/s 0.01 km",
    "0.1 Hz PT0.002S 360000.0 J 0.1 kWh 1.5707963267948966 125.0 B",
    "75.0 60.0 min 100.0 s2",
    "100000.0 Pa 3.0 A 5.0 1000.0 mol/m3 1.5 m2/s2",
    "9.0 m",
    "true",
    "a",
    "20.0 m/s"
  )

  testMistakes(
    "units that don't fit",
    """import jez.time.*
      |import jez.units.*
      |fn main(): Unit = {
      |  vl x = 2m
      |  vl d: Quantity[m, Decimal] = 2m
      |  vl i: Quantity[m, Int] = 2m
      |  print(200m + 10s)
      |  print(200m + 3)
      |  print(3 + 200m)
      |  print(10s + 200m)
      |  print(d + 1.5m2 / x)
      |  print(d + x)
      |  print(i / 10s)
      |  print(i * 1.5)
      |  vl a8: Quantity[m, Int] = 5mm
      |  vl a9: Quantity[m/s, Decimal] = 10km/h
      |  vl a10: Speed = 10m
      |  vl a11: Speed = 5
      |  vl a12: Quantity[foo] = 5m
      |  vl a13: Quantity[s] = 5m
      |  vl a14: Quantity[m, String] = 5m
      |  print(x.to(kg))
      |  print(x.to(foo))
      |  print(x % 2m)
      |  print("a" + x)
      |  print(x + "a")
      |  print(x * "a")
      |  print(List(1m, 2s))
      |  print(if (x > 1m) x else 1kg)
      |  print(5l + 5F)
      |}""".stripMargin
  )(
    "test.jez:7:9: '+' needs the same kind of unit on both sides, but has Length and Duration",
    "test.jez:8:9: '+' needs the same kind of unit on both sides, but has Length and Int",
    "test.jez:9:9: '+' needs the same kind of unit on both sides, but has Int and Length",
    "test.jez:10:15: expected Duration, found Length",
    "test.jez:11:9: '+' needs the same type of number on both sides, but has Quantity[m, Decimal] and Length. Convert one of them, for example with '.toDouble'",
    "test.jez:12:9: '+' needs the same type of number on both sides, but has Quantity[m, Decimal] and Length. Convert one of them, for example with '.toDouble'",
    "test.jez:13:9: '/' needs the same type of number on both sides, but has Quantity[m, Int] and Duration. Convert one of them, for example with '.toDouble'",
    "test.jez:14:9: '*' needs the same type of number on both sides, but has Quantity[m, Int] and Double. Convert one of them, for example with '.toDouble'",
    "test.jez:15:29: this is 0.005 m, which is not a whole number",
    "test.jez:16:35: 10km/h has no end in m/s, so it can't be a Decimal",
    "test.jez:17:19: expected Speed, found Length",
    "test.jez:18:19: expected Speed, found Int",
    "test.jez:19:20: there is no unit 'foo'",
    "test.jez:20:11: a length of time is a Duration of 'jez.time'",
    "test.jez:21:11: a Quantity has a Double, an Int or a Decimal, not String",
    "test.jez:22:9: 'kg' doesn't measure what a Length does",
    "test.jez:23:9: 'to' needs a unit, as in 'speed.to(km/h)'",
    "test.jez:24:9: '%' doesn't work on Length",
    "test.jez:25:9: '+' joins a String only with another String, but has String and Length. Write the value inside the string, as in \"Total: $n\"",
    "test.jez:26:9: '+' needs the same kind of unit on both sides, but has Length and String",
    "test.jez:27:9: '*' doesn't work on String",
    "test.jez:28:9: the elements of this collection have different types, Length and Duration",
    "test.jez:29:9: the branches of this 'if' have different types, Length and Mass",
    "test.jez:30:9: '+' needs the same kind of unit on both sides, but has Volume and Capacitance"
  )

  testProgram("units of the program, functions for unknown units and roots", """import jez.math.*
      |import jez.time.*
      |import jez.units.*
      |
      |// The mile of roads.
      |unit mile = 1609.344m
      |unit miles = 1 mile
      |unit mph = 1mile/h
      |unit fortnight = 336h
      |unit dozen = 12
      |unit acre = 4046.8564224m2
      |unit furlong = 1 mile / 8
      |type Way = Quantity[mile]
      |
      |fn product[U, V](a: Quantity[U], b: Quantity[V]): Quantity[U*V] = a * b
      |fn ratio[U, V](a: Quantity[U], b: Quantity[V]): Quantity[U/V] = a / b
      |fn squared[U](x: Quantity[U]): Quantity[U2] = x * x
      |fn norm[U](a: Quantity[U], b: Quantity[U]): Quantity[U] = sqrt(a * a + b * b)
      |fn back[U, V](a: Quantity[U*V], b: Quantity[V]): Quantity[U] = a / b
      |fn side[U](a: Quantity[U2]): Quantity[U] = sqrt(a)
      |
      |fn main(): Unit = {
      |  vl unit = 3
      |  vl way: Way = 5 miles
      |  print("$way ${way.to(mile)} ${way.in(miles)} $unit")
      |  print("${60mph} ${60mph.to(km/h)} ${100km/h.to(mile/h)} ${3mile2.to(km2)}")
      |  print("${1 fortnight} ${5 dozen} ${1 acre} ${8 furlong}")
      |  print("${sqrt(9m2)} ${cbrt(8l)} ${sqrt(16.0)} ${sqrt(4m2/s2)} ${sqrt(100s2 * 1m / 1m)}")
      |  print("${product(2m, 3m)} ${product(2m/s, 3Hz)} ${ratio(6m, 2m)} ${ratio(6m, 2m/s)} ${squared(3m)}")
      |  print("${norm(3m, 4m)} ${back(12m2, 3m)} ${side(9m2)} ${ratio(squared(3m), 2m)}")
      |  vl exact: Quantity[m, Decimal] = 2 miles
      |  print("$exact ${exact.to(mile)} ${1 mile - 1km} ${2 miles == 2 * 1 mile}")
      |}""".stripMargin)(
    "8046.72 m 5.0 mile 5.0 3",
    "26.8224 m/s 96.56063999999999 km/h 62.1371192237334 mile/h 7.769964331008 km2",
    "PT336H 60.0 4046.8564224 m2 1609.344 m",
    "3.0 m 0.2 m 4.0 2.0 m/s PT10S",
    "6.0 m2 6.0 m/s2 3.0 PT3S 9.0 m2",
    "5.0 m 4.0 m 3.0 m 4.5 m",
    "3218.688 m 2.000 mile 609.344 m true"
  )

  testMistakes("units of the program that are wrong", """import jez.math.*
      |import jez.units.*
      |
      |unit a = 2b
      |unit b = 3a
      |unit m = 3cm
      |unit foo2 = 3m
      |unit neg = -1m
      |unit str = "x"
      |unit day2 = 2 days
      |unit dup = 1m
      |unit dup = 2m
      |
      |fn main(): Unit = {
      |  print(5 parsecs)
      |  print(sqrt(3m))
      |  print(dup)
      |  print(10m/count)
      |  print(1m + 1 dup * 1m)
      |  vl w: Quantity[s2, Int] = 4s2
      |  print(sqrt(w))
      |}
      |fn f[U, V](a: Quantity[U], b: Quantity[V]): Quantity[U] = a * b
      |fn g[U](a: Quantity[U]): Quantity[U] = sqrt(a)""".stripMargin)(
    "test.jez:4:10: 'a' depends on itself",
    "test.jez:5:10: 'b' depends on itself",
    "test.jez:6:1: there is already a unit 'm'",
    "test.jez:7:1: the name of a unit can't end with a digit, because that is a power, as in 'm2'",
    "test.jez:8:12: the size of a unit has to be greater than 0",
    "test.jez:9:12: the size of a unit is a written number with another unit, as in 'unit mile = 1609.344m'",
    "test.jez:10:1: the name of a unit can't end with a digit, because that is a power, as in 'm2'",
    "test.jez:12:1: 'dup' is defined twice",
    "test.jez:15:9: there is no unit 'parsecs'",
    "test.jez:16:9: there is no unit whose square is m",
    "test.jez:17:9: 'dup' is a unit, so it needs a number, as in '1 dup'",
    "test.jez:18:9: there is no unit 'count'. With spaces around the symbol, 'count' is a value",
    "test.jez:19:9: '+' needs the same kind of unit on both sides, but has Length and Area",
    "test.jez:21:9: 'sqrt' needs a quantity with a Double, not Quantity[s2, Int]. Convert it with '.toDouble'",
    "test.jez:23:59: expected Quantity[U], found Quantity[U*V]",
    "test.jez:24:40: there is no unit whose square is U"
  )

  testProgram("quantities in files", """import jez.io.*
      |import jez.json.*
      |import jez.time.*
      |import jez.units.*
      |
      |unit mile = 1609.344m
      |
      |record Trip(
      |  name: String,
      |  way: Length,
      |  @unit("km/h") speed: Speed,
      |  @unit("ms") took: Duration,
      |  @unit("mile") far: Length+,
      |  top: Speed+,
      |  steps: Quantity[m, Int],
      |  @unit("km") whole: Quantity[m, Int],
      |  @unit("cm") exact: Quantity[m, Decimal],
      |  price: Quantity[m, Decimal]
      |)
      |enum Move { case Go(@unit("km/h") speed: Speed); case Stop }
      |
      |fn show[T](x: Result[T, Error]): Unit = x match { case Ok(v) => print(v); case Err(e) => print("error: ${e.message}") }
      |
      |fn main(): Result[Unit, Error] = {
      |  vl a = Trip("a", 5km, 72km/h, 1.5s, Some(2mile), None, 10m, 2500m, 1.25m, 0.1m)
      |  vl b = Trip("b", 0.1m + 0.2m, 1m/s, 90min, None, Some(3m/s), 7m, 1m, 1km, 2m)
      |  print(a.toJson())
      |  print(b.toJson())
      |  print(Json.read[Trip](a.toJson())? == a)
      |  print(Json.read[Trip](b.toJson())? == b)
      |  print(Move.Go(36km/h).toJson())
      |  show(Json.read[Move]("{\"type\":\"Go\",\"speed\":18}"))
      |  for (t : List("72 km/h", "72km/h", "1e3 cm/ms", "-5 m/s", "0.5 km/s", "1 mile/h", "5 kg", "20", "x", "", "3 m*Hz", "2 J/N/s"))
      |    show(Json.read[Speed]("\"$t\""))
      |  show(Json.read[Speed]("20"))
      |  for (t : List("5 mm", "3 km", "3000000 km", "1.0 m", "2 m")) show(Json.read[Quantity[m, Int]]("\"$t\""))
      |  for (t : List("5 mm", "0.1 km", "1e30 km", "1.10 m")) show(Json.read[Quantity[m, Decimal]]("\"$t\""))
      |  show(Json.read[Map[Length, Int]]("{\"1 km\": 2}"))
      |  print(Map(1m -> 2).toJson())
      |  print((1 / 5m).toJson())
      |  show(Json.read[Trip]("{\"name\":\"b\",\"way\":\"1 m\",\"speed\":3,\"took\":1e300,\"steps\":\"1 m\",\"whole\":0.0005,\"exact\":3,\"price\":\"1 m\"}"))
      |  vl data = List(a, b).toDataset
      |  data.writeCsv("t.csv")?
      |  for (line : File("t.csv").read()?.split("\n")) print(line)
      |  print(Dataset.readCsv[Trip]("t.csv")?.toList == List(a, b))
      |  data.writeJsonl("t.jsonl")?
      |  print(Dataset.readJsonl[Trip]("t.jsonl")?.toList == List(a, b))
      |  Ok(())
      |}""".stripMargin)(
    """{"name":"a","way":"5000.0 m","speed":72.0,"took":1500.0,"far":2.0,"steps":"10 m","whole":2.5,"exact":125.00,"price":"0.1 m"}""",
    """{"name":"b","way":"0.30000000000000004 m","speed":3.6,"took":5400000.0,"top":"3.0 m/s","steps":"7 m","whole":0.001,"exact":100000,"price":"2 m"}""",
    """true""",
    """true""",
    """{"type":"Go","speed":36.0}""",
    """Go(5.0 m/s)""",
    """20.0 m/s""",
    """20.0 m/s""",
    """10000.0 m/s""",
    """-5.0 m/s""",
    """500.0 m/s""",
    """error: this is not a Speed: 1 mile/h (line 1, column 1)""",
    """error: this is not a Speed: 5 kg (line 1, column 1)""",
    """error: this is not a Speed: 20 (line 1, column 1)""",
    """error: this is not a Speed: x (line 1, column 1)""",
    """error: this is not a Speed:  (line 1, column 1)""",
    """3.0 m/s""",
    """2.0 m/s""",
    """error: expected a text, found 20 (line 1, column 1)""",
    """error: this is not a Quantity[m, Int]: 5 mm (line 1, column 1)""",
    """3000 m""",
    """error: this is not a Quantity[m, Int]: 3000000 km (line 1, column 1)""",
    """1 m""",
    """2 m""",
    """0.005 m""",
    """100.0 m""",
    """1000000000000000000000000000000000 m""",
    """1.10 m""",
    """Map(1000.0 m -> 2)""",
    """{"1.0 m":2}""",
    "\"0.2 1/m\"",
    """error: took: this number doesn't fit in a Duration (line 1, column 42)""",
    """name,way,speed,took,far,top,steps,whole,exact,price""",
    """a,5000.0 m,72.0,1500.0,2.0,,10 m,2.5,125.00,0.1 m""",
    """b,0.30000000000000004 m,3.6,5400000.0,,3.0 m/s,7 m,0.001,100000,2 m""",
    "",
    """true""",
    """true"""
  )

  testProgram("quantities in YAML, HOCON and schemas", """import jez.hocon.*
      |import jez.time.*
      |import jez.units.*
      |import jez.yaml.*
      |import jez.json.*
      |
      |record Config(limit: Speed, @unit("s") wait: Duration, @unit("km") way: Length = 5km, all: List[Length] = List(1m))
      |
      |fn main(): Result[Unit, Error] = {
      |  print(Hocon.read[Config]("limit = 50 km/h\nwait = 1.5"))
      |  print(Yaml.read[Config]("limit: 50 km/h\nwait: 2\nway: 0.5\nall: [2 m, 30 cm]\n"))
      |  vl c = Config(5m/s, 1s)
      |  print(c.toYaml())
      |  print(Json.schemaOf[Config])
      |  Ok(())
      |}""".stripMargin)(
    "Ok(Config(13.88888888888889 m/s, PT1.5S, 5000.0 m, List(1.0 m)))",
    "Ok(Config(13.88888888888889 m/s, PT2S, 500.0 m, List(2.0 m, 0.3 m)))",
    "limit: 5.0 m/s", "wait: 1.0", "way: 5.0", "all:", "  - 1.0 m", "",
    """{"$schema":"https://json-schema.org/draft/2020-12/schema","type":"object","properties":{"limit":{"type":"string"},"wait":{"type":"number"},"way":{"type":"number"},"all":{"type":"array","items":{"type":"string"}}},"required":["limit","wait"]}"""
  )

  testMistakes("'@unit' in wrong places", """import jez.time.*
      |import jez.units.*
      |record A(
      |  @unit("km/h") a: Length,
      |  @unit("foo") b: Length,
      |  @unit("m") c: Int,
      |  @unit("day") d: Duration,
      |  @unit e: Length,
      |  @unit("m") f: List[Length],
      |  @unit("km") g: Length = 5m
      |)
      |fn main(): Unit = ()""".stripMargin)(
    "test.jez:4:3: 'km/h' doesn't measure what a Length does",
    "test.jez:5:3: there is no unit 'foo'",
    "test.jez:6:3: '@unit' is for a quantity or a Duration, and 'c' is an Int",
    "test.jez:7:3: 'day' has no fixed length, so it can't be the unit of a field",
    "test.jez:8:3: '@unit' needs one text, as in '@unit(\"km/h\")'",
    "test.jez:9:3: '@unit' is for a quantity or a Duration, and 'f' is a List[Length]"
  )

  testMistakes("quantities in a database", "import jez.sql.*\nimport jez.units.*\nrecord A(id: Int, way: Length)\nfn f(db: Database): Unit = { vl x = db.from[A] }\nfn main(): Unit = ()")(
    "test.jez:4:37: the field 'way' of A can't be a Length, because databases have no units. Use a number, as in 'x.in(m)'"
  )

  testMistakes("endings that are no units", "fn main(): Unit = print(\"${5D} ${1x} ${1d/s} ${10s/x}\")")(
    "test.jez:1:28: there is no unit 'D'. A Double has a point, as in 2.0",
    "test.jez:1:34: there is no unit 'x'",
    "test.jez:1:40: 'd' has no fixed length, so it can't be a part of a unit",
    "test.jez:1:48: there is no unit 'x'. With spaces around the symbol, 'x' is a value"
  )

  testMistakes("units without the import", "fn main(): Unit = print(\"${5l} ${200m}\")")(
    "test.jez:1:28: units such as 'l' need 'import jez.units.*'. A Long has a large 'L'",
    "test.jez:1:34: units such as 'm' need 'import jez.units.*'"
  )

  testProgram(
    "quantities in records, classes, enums and collections",
    """import jez.time.*
      |import jez.units.*
      |enum Way { case Known(length: Length); case Unknown }
      |record Trip(length: Length, took: Duration) { fn speed: Speed = length / took }
      |class Car(mt way: Length = 0m) { fn drive(more: Length): Unit = way += more }
      |fn main(): Unit = {
      |  vl trips = List(Trip(10km, 1h), Trip(500m, 10s))
      |  print(trips.map(_.speed.to(km/h)))
      |  vl car = Car()
      |  car.drive(5km)
      |  print(car.way)
      |  print(Way.Known(3m) match { case Known(l) => l * 2; case _ => 0m })
      |  print(trips.toDataset.filter(_.length > 1km).map(_.length).toList)
      |  vl f: Length => Area = x => x * x
      |  print(f(3m))
      |  print(Set(1m, 100cm, 2m).size)
      |  mt e: Quantity[m, Decimal]+ = None
      |  e = Some(0.1m)
      |  print(e)
      |}""".stripMargin
  )(
    "List(10.0 km/h, 180.0 km/h)", "5000.0 m", "6.0 m", "List(10000.0 m)", "9.0 m2", "2", "Some(0.1 m)"
  )

  testProgram(
    "names that are also units",
    """fn count[K](keys: K*): Int = keys.size
      |fn main(): Unit = {
      |  vl m = 6
      |  vl s = 2
      |  print(m / s)
      |  print(count(1, 2))
      |}""".stripMargin
  )("3", "2")

  testProgram(
    "numbers in files at the limits of their types",
    """import jez.json.*
      |import jez.units.*
      |record Whole(@unit("km") a: Quantity[m, Int])
      |record Exact(@unit("km") a: Quantity[m, Decimal])
      |record Near(@unit("km") a: Length)
      |fn shown[T](r: Result[T, Error]): String = r match { case Ok(x) => "$x"; case Err(e) => "Err" }
      |fn main(): Unit = {
      |  for (n : List("0.001", "1.1", "-0.3", "2147483.647", "2147483.648", "1000000.0004", "-1000000.0004", "1000000.0005", "1.0000001")) print("$n ${shown(Json.read[Whole]("{\"a\":$n}"))}")
      |  for (n : List("99999999999999999999999999999999999", "-99999999999999999999999999999999999", "999999999999999999999999999999999999")) print(shown(Json.read[Exact]("{\"a\":$n}")))
      |  for (whole : List[Quantity[m, Decimal]](10000000000000000000000000m, -10000000000000000000000000m, 1mm)) print(Json.read[Exact](Exact(whole).toJson()).map(_.a == whole))
      |  for (n : List("1e305", "1e306", "-1e306")) print(shown(Json.read[Near]("{\"a\":$n}")))
      |  for (t : List("1e308 km", "-1e308 km", "1e308 mm", "1e308 m")) print(shown(Json.read[Length]("\"$t\"")))
      |  print(shown(Json.read[Speed]("\"1e306 km/h\"")))
      |  for (t : List("1 km/h", "72 km/h", "99999999999999999999999999999999999999 km/h")) print(shown(Json.read[Quantity[m/s, Decimal]]("\"$t\"")))
      |}""".stripMargin
  )(
    "0.001 Whole(1 m)", "1.1 Whole(1100 m)", "-0.3 Whole(-300 m)", "2147483.647 Whole(2147483647 m)", "2147483.648 Err",
    "1000000.0004 Err", "-1000000.0004 Err", "1000000.0005 Err", "1.0000001 Err",
    "Exact(99999999999999999999999999999999999000 m)", "Exact(-99999999999999999999999999999999999000 m)", "Err", "Ok(true)", "Ok(true)", "Ok(true)",
    "Near(1.0E308 m)", "Err", "Err", "Err", "Err", "1.0E305 m", "1.0E308 m", "2.777777777777778E305 m/s",
    "0.27777777777777777777777777777777777778 m/s", "20 m/s", "27777777777777777777777777777777777778 m/s"
  )

  test("the names of quantities stand for the same units in the library and the compiler") {
    val library = Files.readString(java.nio.file.Path.of("src/main/resources/jez/units.jez"))
    val names = """type (\w+) = Quantity\[(.+)\]""".r.findAllMatchIn(library).map(found => found.group(1) -> found.group(2)).toList
    assertEquals(names, Units.quantities)
  }

  test("units are written as they are read") {
    for (_, unit) <- Units.quantities do assertEquals(Units.read(Units.show(Units.read(unit).get.powers)).map(_.powers), Units.read(unit).map(_.powers), unit)
    assertEquals(Units.show(Units.read("kg*m2/s3/K").get.powers), "kg*m2/s3/K")
    assertEquals(Units.read("km/h").map(found => found.numerator / found.denominator * 36), Some(BigDecimal(10)))
    assertEquals(Units.read("cm3").map(_.numerator), Some(BigDecimal("0.000001")))
    for wrong <- List("x", "m1", "meters2", "day", "m//s") do assertEquals(Units.read(wrong), None, wrong)
  }
