# Language gaps

Decided on 2026-12-26. The first of four parts: this one, [projects](projects.md), [SQL](sql.md), [the editor](editor.md).

## Decisions

| Question | Decision |
| --- | --- |
| `List[Circle]` as `List[Shape]` | Works by itself, with a copy that takes time in proportion to the size. The docs say so. |
| Objects with a name | Only `vl` and `fn`. They can extend traits. State that changes goes into a `Shared`. |
| `for … yield` over `T+` and `Result` | One kind for each loop. A mix is an error that names `toResult`. |
| Also lifted | Taking lambda parameters apart, names in backticks, enums with shared fields, cases with type parameters, `ULong`, `Half` |
| Stays out | `break`, `continue`, early `return`, `mt` outside functions |

## Stages

Each stage has tests, docs and a commit of its own.

| Stage | What | Notes |
| --- | --- | --- |
| 1, done | Small gaps | `vl (a, b) = …` outside functions and in classes, types inside functions, ranges of `Long` as values, defaults in methods that a trait already has, marked values in functions |
| 2, done | Objects and imports | `object Config { … }`, values in companions, `import shop.Color.Red`, `import shop.orders` and then `orders.Order` |
| 3, done | Types | `vl` in a record body, enums with shared fields, `==` in a trait, `weak` fields with a trait |
| 4, done | Traits for more types | Adding a trait to `String`, `Int`, `List[T]` and others, and only for some types: `extension [T: Ordered](b: Box[T]) extends Ordered[Box[T]]` |
| 5, done | `in` and `out` | `Box[Circle]` as `Box[Shape]`, also for the types of the library |
| 6, done | Loops, lambdas and patterns | `for … yield` over `T+` and `Result`, `((a, b), c) => …`, backticks, `case List(a, rest*)` |
| 7, done | Numbers | `ULong` with its own arithmetic. `Half` only stores, like `Byte`, and calculates as `Float`, with functions in `jez.math.vector` |

## Rules worked out from the decisions

- **A type in a function** is like one outside of it that nobody else can name. It can't use the function's values or type parameters. The compiler moves it out in `Lifting.scala`.
- **Defaults** of a trait's method stay in the trait, and count for every type that replaces the method. Two different defaults for one method would depend on the type of the variable.
- **`LongRange`** is the type of `1L to n` when it has a name. `size` stops the program if there are more than an `Int` can count.
- **Types in objects, classes and companions** have names such as `Config.Item`. They see the other types there without the prefix, but not the values.
- **A trait's method without parameters** can be filled by a value of an object, as by a field.
- **A package as a whole** doesn't bring in methods of extensions, because these have no place for the name in front.
- **A `vl` in a record body** is worked out when the record is made, also by `copy`. It isn't part of `==`, `print`, `copy` or files, because it follows from the fields.
- **Shared fields of an enum** become methods with a `match`, so they take no memory. `extends` gives their values, also by name.
- **Cases with type parameters of their own** are left out. A program is compiled once for each type, but what is behind such a case would only be known at run time. A trait with a record for each case does the same.
- **`==` in a trait** counts for everything that extends it. A type can replace it with `override`, but it still takes any value of the trait.
- **A `weak` field with a trait** is an error if anything but a class extends the trait in the program.
- **Values of an object** follow the rule for values outside functions: worked out before `main`, and only if the program uses them.
- **A trait for a type of the library** has to be added in the file that defines the trait, so two files can't disagree. Neither can two packages. Files that call its methods on such a type need the trait's name.
- **Classes with `out`** can't be copied, because an object has an identity. `Room[Circle]` as `Room[Shape]` stays an error that says so.
- **A copy for `out`** happens once where the value changes its type, never at each access.
- **A trait with other arguments**, such as a `Source[Circle]` as a `Source[Shape]`, only changes what goes in and comes out of its methods.
- **A loop over optionals or results** also works without `yield` for optionals. For results it doesn't, because it would lose the error. A loop over results has no `if`.
- **`toResult`** is new for optionals, because the error for a mix of kinds names it.
- **Patterns of collections** are for `List`, `Vector`, `MtVector` and `Array`. The rest of a list is a list, that of an array an array, and otherwise a vector. jez doesn't count sizes, so apart from lists such a `match` needs a case for everything else.
- **Backticks** in a pattern are only a name, not a comparison as in Scala. A `.` isn't allowed in them.
- **Values of a type parameter from a map or a string**: nothing says whether another map comes out, so this stays an error that names `toVector`.
- **`Half`** has 16 bits after IEEE 754, with 5 for the exponent. It prints with the fewest digits that give the same `Half`. Too large numbers become `Infinity`, as for `Float`.
- **Whole arrays of `Half`** have `toHalves`, `toFloats`, `sumHalves` and `dotHalves`. The sums are `Float`, because they soon get larger than a `Half`.
- **`ULong`** has no `-x`, no ranges, and no `gcd` or `lcm`. With an `Int` or `Long` it needs a conversion.
- **Avro** has no numbers above the largest `Long`, so a `ULong` is an error there that suggests `Decimal`.
