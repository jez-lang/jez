---
title: Datasets
description: Tables of records, stored by column and worked on step by step.
---

A `Dataset` is a table whose rows are usually records. It works like a `Dataset` in Apache Spark, on one computer. It stores each field of the records in an array of its own, so a step reads only the columns it needs.

```jez
record Person(name: String, age: Int)

fn main(): Unit = {
  vl people = Dataset(Person("Maciej", 21), Person("Andrzej", 22), Person("Andrzej", 23))
  vl limit = 22
  print(people.filter(age > 21))
  print(people.filter(age between 20 and limit).map(name))
}
```

```text title="Output"
Dataset(Person(Andrzej, 22), Person(Andrzej, 23))
Dataset(Maciej, Andrzej)
```

`people.toDataset` makes a `Dataset` from any other collection.

## Columns

Inside the operations of a `Dataset`, the name of a field means the column. If a variable outside has the same name, the column wins.

A lambda works too, and is the way to use the whole row: `people.filter(p => p.age > 21)` or `people.filter(_.age > 21)`.

`where` does the same as `filter`. [`between`](/jez/language/basics/#between) tests a number against two bounds.

## Steps run when they are needed

`filter`, `map`, `groupBy`, `agg`, `join` and `sorted` only describe what to do. The work starts when something needs the rows, such as `size`, `print`, `for` or `toVector`. Using the same `Dataset` twice does the work twice. `collect()` does it once and gives a `Dataset` that keeps its rows:

```jez
vl squares = Dataset(1, 2, 3).map { x =>
  print("working on $x")
  x * x
}
print("nothing has run yet")
vl kept = squares.collect()
print(kept.size)
print(kept)
```

```text title="Output"
nothing has run yet
working on 1
working on 2
working on 3
3
Dataset(1, 4, 9)
```

## All cores

Work on a `Dataset` that takes longer than about 0.1 milliseconds uses all processor cores, without being asked to. The rows and their order stay the same, down to the last digit of a sum of decimal numbers. Short work runs on one core as usual, because calling the others would take longer.

A step that others could notice stays on one core, so that everything happens in order. So does the rest of its chain, up to the next `groupBy` or `collect()`. These are steps that

- print, wait, or use files, the time or random numbers
- use or make something changeable, such as an `Array` or an object of a class with an `mt`

```jez
record Sale(shop: String, price: Double)

fn main(): Unit = {
  vl sales = (0 until 100000).map(i => Sale("shop ${i % 3}", (i % 10).toDouble)).toDataset
  print(sales.filter(price > 2).groupBy(shop).agg(shop, sum(price)))
}
```

```text title="Output"
Dataset((shop 0, 140004.0), (shop 1, 139997.0), (shop 2, 139999.0))
```

Some work always uses one core: `take` and `headOption`, which often need only the first rows, `toMap` after `groupBy`, the calculation of windows, and reading a CSV file. If several rows have a mistake that stops the program, the message can be about any of them.

## Groups

`groupBy` takes one or more columns. `toMap` then gives each group as a `Vector`, and `agg` makes one row from each group.

```jez
record Person(name: String, age: Int)

fn main(): Unit = {
  vl people = Dataset(Person("Maciej", 21), Person("Andrzej", 22), Person("Andrzej", 23))
  print(people.groupBy(name).toMap["Andrzej"])

  vl oldest = people.groupBy(name).agg(name, max(age) as oldest, count())
  print(oldest.filter(oldest > 22))
  print(oldest.toMap["Maciej"])
}
```

```text title="Output"
Vector(Person(Andrzej, 22), Person(Andrzej, 23))
Dataset((Andrzej, 23, 2))
(Maciej, 21, 1)
```

The functions in `agg` are `count()`, `sum`, `min`, `max`, `avg`, `countDistinct`, `first` and `last`. Several results make a tuple, and `as` gives a result a name for the next steps. It works in `map` too. Groups come in no promised order.

## Sorting

`sorted` takes one or more columns, and `desc` turns the order of one around. Equal rows keep their order.

```jez
record Person(name: String, age: Int)

fn main(): Unit = {
  vl people = Dataset(Person("Maciej", 21), Person("Andrzej", 22), Person("Andrzej", 23))
  print(people.sorted(name, desc(age)).map(age))
}
```

```text title="Output"
Dataset(23, 22, 21)
```

## Joins

`join` gives pairs of the rows that belong together. `leftJoin` also keeps the rows on the left that have no partner, so the right side of the pair is an optional.

```jez
record Person(id: Int, name: String)
record Order(personId: Int, price: Double)

fn main(): Unit = {
  vl people = Dataset(Person(1, "Ann"), Person(2, "Bob"))
  vl orders = Dataset(Order(1, 2.5), Order(1, 4.0))
  print(people.join(orders, _.id == _.personId))
  print(people.join(orders, _.id == _.personId).filter(price > 3).map((name, price)))
  print(people.leftJoin(orders, _.id == _.personId).filter(_[1].isEmpty).size)
}
```

```text title="Output"
Dataset((Person(1, Ann), Order(1, 2.5)), (Person(1, Ann), Order(1, 4.0)))
Dataset((Ann, 4.0))
1
```

After a `join`, the fields of both records are columns. If both have a field of the same name, use a lambda to say which one you mean.

## Windows

A window lets a row look at others, such as those of its group. Use it in `map`, with `over`:

```jez
record Score(team: String, player: String, points: Int)

fn main(): Unit = {
  vl scores = Dataset(Score("red", "Ann", 5), Score("blue", "Bob", 1), Score("red", "Eve", 7))
  vl best = Window.partitionBy(team).orderBy(desc(points))
  print(scores.map((player, rowNumber().over(best) as place)).filter(place == 1))
  print(scores.map((player, sum(points).over(best))))
}
```

```text title="Output"
Dataset((Bob, 1), (Eve, 1))
Dataset((Ann, 12), (Bob, 1), (Eve, 7))
```

`rowNumber()`, `rank()`, `lag(points)`, `lead(points)` and the functions of `agg` work with a window. `lag` and `lead` give the value from the row before or after, as an optional. As in Spark, `sum` and the others count only up to the current row and its equals if the window has an `orderBy`, and the whole group otherwise.

## CSV files

`readCsv` reads a file into a `Dataset` of records. It can fail, so it gives a [`Result`](/jez/language/errors/).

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
| `header` | `true` | The first line has the names of the columns. They are matched with the names of the fields, in any order. [Annotations](/jez/language/records-and-enums/#names-in-files) can give a field another name. With `false`, the columns are in the order of the fields. |
| `nullValue` | `""` | The text that stands for a missing value |
| `ignoreInvalidRows` | `false` | Leave out rows that don't fit the record, instead of giving an `Err` |

A missing value is `None` in an optional field such as `String+`. A `String` field keeps the text as it is, and any other field makes the row invalid. Text in quotes is never a missing value. Empty lines and columns without a field are skipped.

## Other methods

`size`, `isEmpty`, `nonEmpty`, `head`, `headOption`, `take`, `foreach`, `toList`, `toVector`, `toArray` and `toSet` work as for other [collections](/jez/library/collections/). For the rest, use `toVector` first.
