---
title: Errors and missing values
description: Result, optional types and the ? operator.
---

:::caution[Planned]
This page describes decided parts of jez that don't run yet.
:::

There are no exceptions in jez, and there is no `null`. Bugs such as an index that doesn't exist stop the program.

## Results

A function that can fail returns a `Result`: `Ok` with the value, or `Err` with the error. Error types extend the trait `Error`.

```jez title="Doesn't run yet"
import jez.io.File

fn loadTitle(): Result[String, Error] = {
  vl text = File("title.txt").read()?
  Ok("Report: $text")
}

fn main(): Unit = loadTitle() match {
  case Ok(title) => print(title)
  case Err(_)    => print("Report")
}
```

`?` takes the value out of an `Ok`. For an `Err`, the function returns that error right away. If a function returns `Result[..., Error]`, `?` accepts any type of error in it.

## Missing values

`String+` is a type for a `String` that may be missing. It is what Scala writes as `Option[String]`. It is either `Some` with a value or `None`.

```jez title="Doesn't run yet"
record User(name: String, email: String+)

fn main(): Unit = {
  vl user = User("Ann", Some("ann@example.com"))
  user.email match {
    case Some(email) => print(email)
    case None        => print("no email")
  }
}
```

`?` works here too. It takes the value out of a `Some`, and returns `None` early if there is none:

```jez title="Doesn't run yet"
record Address(city: String)
record User(name: String, address: Address+)

fn cityOf(user: User): String+ = {
  vl address = user.address?
  Some(address.city)
}

fn main(): Unit = print(cityOf(User("Ann", None)))
```
