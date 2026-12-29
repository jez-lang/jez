# Comparing with several values at once

```jez
if (age > any(limits)) …           // greater than at least one
if (age < all(limits)) …           // less than every one
if (age == none(limits)) …         // equal to none of them
if (age > atLeast(4, limits)) …    // greater than 4 or more of them
if (0 < all(limits) < 100) …       // every one is between them
```

Built with `atLeast`, `atMost` and `exactly`. In queries for a database, `== any(xs)` and `== none(xs)` work with a collection, and all others with values that are written one by one.

## The rule

The comparison is made with each element in place of `any(…)`, and the word says how many have to be true.

| Written | Means | No elements |
| --- | --- | --- |
| `a > any(xs)` | `xs.exists(x => a > x)` | false |
| `a > all(xs)` | `xs.forall(x => a > x)` | true |
| `a > none(xs)` | `!xs.exists(x => a > x)` | true |
| `a > atLeast(n, xs)` | `xs.count(x => a > x) >= n` | `0 >= n` |
| `a > atMost(n, xs)`, `a > exactly(n, xs)` | the same with `<=` and `==` | |

- They work on both sides of `==`, `!=`, `<`, `<=`, `>` and `>=`. Only one operand can have such a word, because `any(xs) < all(ys)` would depend on the order.
- In a chain, all comparisons are for the same element: `0 < any(xs) < 9` is `xs.exists(x => 0 < x < 9)`, not two different elements.
- Operands are evaluated once, from left to right. It stops at the first element that decides.
- Several values need no collection: `age == any(18, 21, 65)`.
- `!= any(…)` and `!= none(…)` are errors. The first is nearly always true, and people who write it mean `== none(…)`. The second means `== all(…)`.

## Alone

`any(xs)` has no value and no type. Anywhere but in a comparison it is an error: "'any' only works in a comparison, such as 'x > any(xs)'". A value for it would need a type that could be stored, passed on and compared later, which costs speed and gives worse messages, and nothing needs it.

The words aren't keywords. A program's own function called `all` wins, as with `max` today.

## `many`

`age > many(xs) > 3` can work, but it has two problems:

- It looks like the chain `a < b < c`, and means something else.
- `==` binds more loosely than `>`. `age == many(xs) > 3` is `age == (many(xs) > 3)`, so it would count the elements greater than 3.

`atLeast(4, xs)` always gives a Bool, so neither happens. `xs.count(_ < age)` gives the number itself.

## Stages

1. The compiler: declare the words in `library.jez`, find them in `Bodies.infix` and `Bodies.chain`, and turn them into the loops of `exists`, `forall` and `count`. Up to 8 written values become `||` and `&&` without a collection, as for `in`. Errors for the cases above. Tests in `TyperSuite` and a new `QuantifierSuite`, also for generic types, Decimal, ranges and empty collections.
2. Queries for databases and rows of a Dataset: a clear error first, or `= any(…)` where the translation is simple.
3. A failed test says which element was the reason. Completion and hover in the editors.
4. Docs in `language/basics.md` next to chains and `between`, the changelog, and a measurement against `exists`.
