---
title: Tables in files
description: CSV and JSON files as Datasets, files with unknown columns, and those larger than the memory.
---

A [`Dataset`](/docs/library/datasets/) comes from a file and goes to one with a single call. All of them give a [`Result`](/docs/language/errors/), because a file can be missing or wrong.

| Files | Reading | Writing |
| --- | --- | --- |
| [CSV](#csv-files) | `Dataset.readCsv[Sale](path)` | `sales.writeCsv(path)` |
| [JSON, a value on each line](#json-files) | `Dataset.readJsonl[Sale](path)` | `sales.writeJsonl(path)` |
| [Avro](#avro-files), with a package | `Dataset.readAvro[Sale](path)` | `sales.writeAvro(path)` |
| Arrow and Parquet | with the packages for [column files](/docs/packages/column-files/) | |

## CSV files

`readCsv` reads a file into a `Dataset` of records. All cores work on a large one. It takes a path or a [`File`](/docs/library/files/). It can fail, so it gives a [`Result`](/docs/language/errors/).

```jez
record Person(name: String, age: Int, city: String+)

fn main(): Unit = Dataset.readCsv[Person]("people.csv") match {
  case Ok(people) => print(people.filter(age > 21).size)
  case Err(error) => print(error.message)
}
```

```text title="Output"
can't read 'people.csv': No such file or directory
```

| Argument | Default | Meaning |
| --- | --- | --- |
| `delimiter` | `","` | What stands between two values |
| `header` | `true` | The first line has the names of the columns. They are matched with the names of the fields, in any order. [Annotations](/docs/language/names-in-files/) can give a field another name. With `false`, the columns are in the order of the fields. |
| `nullValue` | `""` | The text that stands for a missing value |
| `ignoreInvalidRows` | `false` | Leave out rows that don't fit the record, instead of giving an `Err` |

The fields can be numbers, also [`Decimal`](/docs/library/decimal/), `Bool`, `Char`, `String`, types of [`jez.time`](/docs/library/time/) such as `Date`, [quantities](/docs/library/units/#files), enums without fields, and optional ones of these.

A missing value is `None` in an optional field such as `String+`. A `String` field keeps the text as it is, and any other field makes the row invalid. Text in quotes is never a missing value. Empty lines and columns without a field are skipped.

`writeCsv` writes a dataset, and gives a `Result` too:

```jez
import jez.io.*
import jez.time.Date

enum Kind { case Tea, Pot }
record Sale(id: Int, kind: Kind, price: Double, day: Date, note: String+)

fn main(): Result[Unit, Error] = {
  vl sales = List(
    Sale(1, Kind.Tea, 4.5, Date(2026, 12, 23), None),
    Sale(2, Kind.Pot, 30, Date(2026, 12, 24), Some("blue, large")),
    Sale(3, Kind.Tea, 5.5, Date(2026, 12, 24), None)
  ).toDataset
  sales.writeCsv("sales.csv")?
  printil(File("sales.csv").read()?)
  sales.groupBy(kind).agg(kind, sum(price) as total).writeCsv("totals.csv")?
  printil(File("totals.csv").read()?)
  print(Dataset.readCsv[Sale]("sales.csv")?.filter(day == Date(2026, 12, 24)).size)
  Ok(())
}
```

```text title="Output"
id,kind,price,day,note
1,Tea,4.5,2026-12-23,
2,Pot,30.0,2026-12-24,"blue, large"
3,Tea,5.5,2026-12-24,
kind,total
Tea,10.0
Pot,30.0
2
```

It has the arguments `delimiter`, `header` and `nullValue`, with the same defaults. The columns have the names of the fields, or those from `map` and `agg`. A column of a tuple without a name is called `column1` and so on. After a `join`, the fields of both records become columns. Values get quotes where reading needs them, so `readCsv` with the same arguments gives the same rows.

The file only gets its name once all of it is written. If something goes wrong, a file that was there before stays as it was.

## JSON files

`readJsonl` and `writeJsonl` are for files with a value in [JSON](/docs/library/json/) on each line, as many logs and exports have them. A row can be anything that `Json.read` can read, so records can have lists and other records in them:

```jez
import jez.io.*

record Visit(page: String, tags: List[String], user: String+)

fn main(): Result[Unit, Error] = {
  vl visits = Dataset(Visit("/home", List("new"), None), Visit("/shop", Nil, Some("ann")))
  visits.writeJsonl("visits.jsonl")?
  printil(File("visits.jsonl").read()?)
  visits.map((page, tags.size as count)).writeJsonl("counts.jsonl")?
  printil(File("counts.jsonl").read()?)
  print(Dataset.readJsonl[Visit]("visits.jsonl")?.filter(user.nonEmpty))
  Ok(())
}
```

```text title="Output"
{"page":"/home","tags":["new"]}
{"page":"/shop","tags":[],"user":"ann"}
{"page":"/home","count":1}
{"page":"/shop","count":0}
Dataset(Visit(/shop, List(), Some(ann)))
```

`readJsonl` has the arguments `ignoreInvalidRows`, as above, and `strict`, which makes an unknown key a mistake. Empty lines are skipped. `Dataset.readJsonl[Json]` takes rows of any form. When `writeJsonl` gets tuples, it writes objects with the names of the columns.

## Avro files

`readAvro` and `writeAvro` are for files in [Avro](/docs/library/avro/), which are compressed and have their schema with them. They need the package `avro`, and `import avro.*` in the file.

## Rows without a known type

A record for the rows gives the most speed and lets the compiler check the names. For a file whose columns you don't know, `Row` from `jez.tables` takes what is there:

```jez
import jez.io.*
import jez.tables.*

record Visit(name: String, age: Int, city: String+)

fn main(): Result[Unit, Error] = {
  File("visits.csv").write("name,age,city,zip\nAnn,30,Oslo,0150\nBo,41,,0250\nCy,17,Rome,00100\n")?
  vl table = Dataset.readCsv[Row]("visits.csv")?
  print(table.columns)
  print(table.show())
  print(table.filter(r => r["age"] >= 18).map(r => r["name"].as[String]))
  print(table.groupBy(r => r["city"].isMissing).agg(sum(r => r["age"].or(0))))
  print(table.to[Visit]?.filter(age < 18))
  Ok(())
}
```

```text title="Output"
Vector(name: String, age: Int, city: String+, zip: String)
name  age  city  zip
----  ---  ----  -----
Ann    30  Oslo  0150
Bo     41        0250
Cy     17  Rome  00100
Dataset(Some(Ann), Some(Bo))
Dataset(47, 41)
Dataset(Visit(Cy, 17, Some(Rome)))
```

`r["age"]` and `r[0]` give a `Cell`, and `r[-1]` the last one:

| Use | Meaning |
| --- | --- |
| `r["age"].as[Int]` | The value as this type, or `None` if it is missing or doesn't fit. Every type that [JSON](/docs/library/json/) can hold works, such as `Date`. |
| `r["age"].or(0)` | The value, or this one if it is missing or doesn't fit |
| `r["age"] > 18`, `r["city"] == "Oslo"` | Compares with a number, a `String` or a `Bool`. If the value is missing, only `!=` is true, and the same goes for `NaN`. Asking for the order of a text and a number stops the program. |
| `r["age"] == r["limit"]` | Compares two cells. Two missing ones are equal, as `None == None` is, and so are `1` and `1.0`. |
| `r["age"].isMissing` | Whether there is no value |
| `r.get("age")` | `None` if there is no such column, where `r["age"]` stops the program |

The steps of a `Dataset` take functions such as `r => r["age"]` here, because the names of the columns aren't known. A table has some methods of its own:

| Method | Meaning |
| --- | --- |
| `columns` | The name and type of each column, with a `+` if values are missing. A table without rows has none. |
| `show(rows = 10)` | The first rows as a text |
| `column("age")` | All values of a column |
| `select("name", "age")` | Only these columns |
| `sortBy("age", reverse = true)` | The rows in the order of a column. Missing values count as the smallest, and `NaN` as the largest number. |
| `to[Visit]` | A `Dataset` of records, or an error that says what doesn't fit in the first wrong row. Other columns don't matter. |

- `readCsv` finds out the types: `Int`, `Long`, `Double` or `Bool` if all values of a column fit, otherwise `String`. Numbers that would lose something stay texts, such as `0150`, and so do dates. With `types = false`, all columns are texts.
- `readJsonl[Row]` makes a column of each key. Lists and objects in it have the type `Json`, and so do columns with several kinds of values, or with whole numbers that a `Double` next to them can't hold. For [Avro](/docs/library/avro/), `Dataset.readAvro[Json](path)?.toRows` does the same.
- `writeCsv` and `writeJsonl` work too.
- `inChunks` doesn't, because the types depend on the whole file.

## Files that don't fit in memory

With `inChunks = true`, `readCsv`, `readJsonl` and `readAvro` give a `ChunkedDataset`. It reads about 16 MB at a time, and forgets the rows once all steps are done with them. All cores work on each chunk.

```jez
record Sale(id: Int, shop: String, price: Double)

fn main(): Result[Unit, Error] = {
  Dataset(Sale(1, "North", 4.5), Sale(2, "South", 30), Sale(3, "North", 5.5)).writeCsv("sales.csv")?
  vl sales = Dataset.readCsv[Sale]("sales.csv", inChunks = true)?
  print(sales.groupBy(shop).agg(shop, sum(price) as total)?.sorted(desc(total)))
  print(sales.top(1, desc(price))?)
  sales.filter(price > 5).writeJsonl("large.jsonl")?
  print(sales.size?)
  Ok(())
}
```

```text title="Output"
Dataset((South, 30.0), (North, 10.0))
Dataset(Sale(2, South, 30.0))
3
```

| These work in chunks | They give |
| --- | --- |
| `filter`, `where`, `map`, `take`, and `join` or `leftJoin` with an ordinary `Dataset` on the right | A `ChunkedDataset`. Nothing is read yet. |
| `agg`, also after `groupBy`, `top` and `collect()` | A `Result` with an ordinary `Dataset` |
| `size` and `foreach` | A `Result`, with a `Long` for `size` |
| `writeCsv`, `writeJsonl` and `writeAvro` | A `Result` |

The results are the same as in memory, also their order and the last digit of a sum. Everything that gives a `Result` reads the file again, and an `Err` says in which file and line something is wrong. Only a file on a disk can be read in chunks, not a pipe.

The groups of `agg` stay in memory, and so do the different values of `countDistinct`. `approxCountDistinct` needs at most 16 KB for each group. `sorted`, windows and methods such as `toVector` need all rows, so the compiler rejects them. Use `top`, or `collect()` if the rows that are left fit in memory.

## Several files

A `*` in the path stands for any characters in the name of a file or folder. All files that fit become one dataset, in the order of their names. This works with and without `inChunks`:

```jez
record Sale(id: Int, price: Double)

fn main(): Result[Unit, Error] = {
  Dataset(Sale(1, 4.5), Sale(2, 30)).writeCsv("sales-2025.csv")?
  Dataset(Sale(3, 5.5)).writeCsv("sales-2026.csv")?
  print(Dataset.readCsv[Sale]("sales-*.csv")?.map(id))
  Ok(())
}
```

```text title="Output"
Dataset(1, 2, 3)
```
