---
title: What works today
description: Which parts of jez the compiler handles, and which are decided but not built yet.
---

For most of the syntax that isn't built yet, the compiler says that it "can't be compiled yet". Parts of the standard library that are missing are reported as not defined.

| Part | Works today | Decided, doesn't run yet |
| --- | --- | --- |
| [Basics](/language/basics/) | Numbers, `Boolean`, `vl`, `mt`, blocks, `if`, tuples | `Byte` and `Short`, values outside functions |
| [Functions](/language/functions/) | Defaults, named arguments, lambdas, partly applied functions | Functions inside functions, `xs: Int*`, `body: => T`, `main` with arguments or a `Result` |
| [Records and enums](/language/records-and-enums/) | `copy`, `==`, methods, companions, `match` | `vl` in a record body |
| [Classes and traits](/language/classes-and-traits/) | Fields, methods, `override`, `super` | Extensions, standalone objects, `==` in a trait |
| [Generics](/language/generics/) | Type parameters, requirements, `Ordered`, `in` and `out` | Using a `Box[Circle]` as a `Box[Shape]`, type aliases |
| [Loops](/language/loops/) | `for`, `while`, ranges, `yield` | |
| [Errors and missing values](/language/errors/) | `User+`, `Result`, `?`, their methods, `Error` | |
| [Files and packages](/language/files-and-packages/) | Programs in one file | Imports and packages |
| [Memory](/language/memory/) | Reference counting, `weak` fields with a class | `weak` fields with a trait |
| [Arrays](/library/arrays/) | All of it | |
| [Strings and characters](/library/strings/) | Joining, comparing, slices, methods | `input` |
| [Collections](/library/collections/) | `List`, `Vector`, `Map`, `Set`, their `Mt` versions, methods, slices | `xs.lazy`, merging the steps of a chain |
| [Datasets](/library/datasets/) | Filters, groups, joins, sorting, windows, CSV files | Work on several processor cores |
| [Files](/library/files/) | | All of it |
| [Concurrency](/library/concurrency/) | | All of it |
| [Time, random numbers and math](/library/time-random-math/) | | All of it |

JSON and HTTP are meant to come later, as separate libraries.
