# `under`, `using` with annotations, and tables without a known schema

All three are built, for version 0.5.0. This is the plan from before. What was decided or came out differently:

- `using` has `@open` and `@close`, and the block gets the instance.
- `under` stands between the value and the function: `text under Json.parse { json => json.tea = 2 }`. Methods go by their name alone, as in `names under reversed { … }`. A block that only assigns to its parameter gives what the parameter holds in the end. Functions without `@inverse` stand in parentheses: `x under (f, g) { … }`.
- `Row` is in the package `jez.tables`. `select`, `sortBy`, `column` and `show` take names in texts. `groupBy` and `agg` take functions, with `r["age"].or(0)` for sums.
- `to[Visit]` names all that is wrong in the first wrong row, not in all columns of the file.
- A table without rows has no `columns`.
- Not built: chunks, rows of a database, and reading a `Row` from Parquet, Arrow or DuckDB. Avro goes through `Json`: `Dataset.readAvro[Json](path)?.toRows`.

The order is by size: `using`, `under`, then `Dataset[Row]`. They don't depend on each other. Each question has a number, and what happens without another answer.

## 1. `using(instance) { … }`

**Today:** `using(door, d => d.close()) { d => … }` closes after the work, also if the work is cancelled. The closing function has to be passed each time, and nothing runs before the work. If closing gives a `Result`, a program can't write it this way at all since 0.4.0, because nothing looks at that `Result`.

**New:**

```jez
class Door(vl name: String) {
  @init fn unlock(): Result[Unit, DoorError] = …
  @finalize fn lock(): Result[Unit, DoorError] = …
}

using(Door("front")) { door => door.walkThrough() }?
using(Postgres.open(address)?) { db => db.all[User]("select …") }?
```

- `@init` runs before the work and `@finalize` after it, also if the work is cancelled. `@init` is optional, `@finalize` is needed, otherwise there is nothing to do for `using`.
- Both take no arguments, or only some with defaults, and give `Unit` or `Result[Unit, E]`. A type has at most one of each. Types that extend it have them too.
- If either gives a `Result`, so does `using`. If `@init` fails, neither the work nor `@finalize` runs. If both the work and `@finalize` fail, the error of the work counts.
- The form with a closing function stays, for types that mark nothing and for things that are no objects.
- The compiler has to know the type. In a function for any `T`, only the old form works.
- The library marks its own: `Connection`, `Listener`, `Database`, `AsyncLog`, Redis, Kafka and DuckDB. They are open once they exist, so they only need `@finalize`.

**Questions**

1. **Names:** `@init` and `@finalize`, or `@open` and `@close`? *Without an answer: `@open` and `@close`.* The object exists already, so "init" sounds like its constructor, and in Java `finalize` is what the garbage collector calls at some time, or never.
2. **What does the block get?** Always the instance, or what `@init` gives back, so that `using(db)` could give a transaction? *Without an answer: the instance.*

## 2. `under(value, function) { … }`

**Today:** nothing like it.

**New:** goes through a function, works on what it gives, and comes back with its inverse:

```jez
@inverse(toCelsius)
fn toFahrenheit(c: Double): Double = c * 1.8 + 32
fn toCelsius(f: Double): Double = (f - 32) / 1.8

under(20.0, toFahrenheit) { f => f + 10 }   // 20 °C and 10 °F more, in °C
under(68.0, toCelsius) { c => c + 5 }       // the other direction, without another mark
under(0.001, log) { x => x + 1 }
under(names, _.reversed) { all => all.drop(1) }   // without the last one
```

`under(x, f) { y => g(y) }` is `inverse(g(f(x)))`. In the form `under(function) { value => … }` nothing says which value goes in, so it is the first argument here, as for `using`.

**An annotation, not a keyword.** The compiler has to know one fact about a function, and that is what `@test` and `@service` are for. A keyword would need new syntax, take a name away from all programs, and could say no more. `@inverse(other)` stands on one of the two, and holds for both.

- The compiler checks that the types fit: `A => B` and `B => A`. Whether they really undo each other, only the author knows. `under(x, f) { y => y }` in a test shows it.
- The block has to give the type that it gets.
- `@inverse(itself)` is for functions such as `reversed`.
- Methods work too: `_.toPolar` with a method of the other type.
- If any of the parts gives a `Result`, so does `under`. That covers pairs where one direction can fail, such as `toBase64` and `fromBase64`.
- The compiler has to see which function it is. For a function in a parameter or a lambda with more in it, the inverse is an argument of its own: `under(x, f, g) { … }`.
- In the library: `exp`/`log`, `exp2`/`log2`, `exp10`/`log10`, `expm1`/`log1p`, `toRadians`/`toDegrees`, `reversed`, Base64 and hex. Not `sin`/`asin` or squares, because the way back gives another number for many values.
- With `Double`, the way there and back can change the last digits.

**Questions**

3. **Where does the value come from?** `under(x, f) { … }`, or `under(f) { … }`, which gives a function to use as in `prices.map(under(log) { x => x + 1 })`? *Without an answer: the first. The second can come later without changing it.*
4. **Only real inverses, or parts too?** In languages like Uiua, "under" also works on a part of a value and puts it back: change the third element, or a field deep in a record, and get the whole. That needs no inverse, but a way to put a part back, and is a feature of its own. *Without an answer: only inverses.*

## 3. `Dataset[Row]`

**Today:** a schema is needed for CSV and Avro. Only JSON lines can go without: `Dataset.readJsonl[Json](path)` has rows of any form, and `row.age.as[Int]()` reads a field. Each row is a value of its own there, so it lacks the speed of columns.

**New:** a row type whose columns are only known while the program runs. A `Dataset` is the table already and its parameter is the type of a row, so the name is `Row` and not `Table`:

```jez
vl table = Dataset.readCsv[Row]("visits.csv")?
print(table.columns)                          // Vector(name: String, age: Int+, city: String+)

vl adults = table.filter(r => r["age"].as[Int].exists(_ >= 18))
vl first = table.map(r => r[0].as[String])
vl visits = table.to[Visit]?                  // checks all columns once, and is typed from here on
```

- `table.columns` has the name and type of each column, and whether values can be missing.
- `r["age"]` and `r[0]` give a `Cell`. `as[Int]` gives an optional: `None` if the value is missing or no `Int`. A `Cell` can also be compared with a value directly, as in `r["city"] == "Oslo"`.
- `table.to[Visit]` is the way to full speed and to all checks of the compiler. It gives an error that names all columns that are missing or don't fit. More columns don't matter.
- Each column keeps an array of its type. The compiler can't choose the code for it in advance, so a step costs an extra check of the type.
- CSV files have no types, so they are found out: `Int`, `Long`, `Double`, `Bool`, otherwise `String`. The whole column has to fit. Numbers such as `007` stay texts, so that no zeros get lost, and dates too.
- Avro and Parquet have their schema in the file. For JSON lines, all fields that appear become columns.

**Stages:** first `Row`, `columns`, access by name and index, CSV and `to`. Then `select`, `sortBy`, `groupBy` and `agg` with names in texts, and writing. Then JSON lines, Avro, Parquet and Arrow. Last, rows of a database, and chunks for large files.

**Questions**

5. **A column that isn't there:** should `r["agee"]` stop the program, as `map["x"]` and an index do, or give `None`? *Without an answer: it stops with the names that exist, and `r.get("agee")` gives an optional.* With `None`, a typing mistake would look like missing data.
6. **What is it for mostly?** Looking at unknown files, or programs that handle any table, such as an importer? *Without an answer: the first, so the first stage has CSV, a good `print` of a table and `to`.*
7. **CSV types:** find them out, or leave all columns as texts until `as` asks? *Without an answer: find them out, with `types = false` to switch it off.*
