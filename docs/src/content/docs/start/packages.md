---
title: Packages of others
description: Dependencies from the index, Git and folders, and the lock file.
---

A [project](/docs/start/projects/) can use the code of other projects:

```sh
jez add money
```

This adds the newest version to `project.jp`:

```text
name = shop

dependencies {
  money = "2.1"
}
```

After that, the name is the first part of an import, as in `import money.Amount`. The packages in the `src` folder of `money` follow behind it, as in `import money.tax.Rate`.

## Where they come from

| In `project.jp` | Command | Source |
| --- | --- | --- |
| `money = "2.1"` | `jez add money` | The index, which knows the addresses of packages |
| `charts { git = "https://github.com/ann/charts", version = "0.4" }` | `jez add https://github.com/ann/charts` | A Git repository |
| `tools { folder = "../tools" }` | `jez add ../tools` | A folder on this computer |

For Git, jez calls the `git` that is installed. So private repositories work with the keys that are already set up.

`jez add money@1.4` chooses a version, and `jez remove money` removes the entry.

## Versions

| Written | Meaning |
| --- | --- |
| `"2.1"` | At least 2.1.0 and below 3 |
| `"2.1.3"` | At least 2.1.3 and below 3 |
| `"0.4"` | At least 0.4.0 and below 0.5. Before 1.0, the second number counts like the first one. |
| `"=2.1.3"` | Only this one |

jez takes the newest version that fits everything in the project and in the packages that it uses. If one package needs `money` 1 and another one needs `money` 2, the program has both. Their types are different then, even if they have the same names.

A version such as `1.3.0-rc.1` is only used if `=` asks for it.

## The lock file

jez writes the versions that it has chosen to `project.lock`, together with the commit and a checksum of the files. As long as they fit `project.jp`, they stay the same, for everyone who has this file. So keep it in Git.

`jez update` gets the newest versions that fit, and `jez update money` only that of `money`.

If the files of a version aren't those that the lock file names, the build stops.

| Option | Meaning |
| --- | --- |
| `--locked` | Stops if `project.lock` would have to change. This is for tests on a server. |
| `--offline` | Only uses the copies on this computer. They are in the folder with the [compiled C code](/docs/start/first-program/). |

## What a package can use

A project can only import what its own `project.jp` names, not what its packages use themselves. What is `private` in a package can't be used outside of it.

Building never runs code of a package. A package can have [functions in C](#functions-in-c), which run in the program without the checks that keep jez safe. So jez only takes C from an address that your own `project.jp` allows:

```text title="project.jp"
dependencies {
  zip { git = "https://github.com/ann/zip", version = "1.2" }
}
allow-c = ["https://github.com/ann/zip"]
```

Only the project that is built can allow it, not one of its packages. Folders on this computer and packages of `github.com/jez-lang` need no permission.

## Functions in C

With `c = 1` in `project.jp`, the functions of a project can be written in C. In jez, such a function has `_native` instead of a body:

```text title="src/tally.jez"
fn sum(all: Vector[Double]): Double = _native
```

The C file lies next to it. The name there starts with that of the project, and has `_` for each `-`:

```c title="src/tally.c"
double tally_sum(const JezVector *all) {
  const double *at = jez_c_vector_start(all);
  double sum = 0;
  for (int64_t i = 0; i < jez_c_vector_size(all); i++) sum += at[i];
  return sum;
}
```

| In jez | In C |
| --- | --- |
| `Int`, `Long` | `int32_t`, `int64_t` |
| `Float`, `Double`, `Bool` | `float`, `double`, `bool` |
| `String` | `const JezText *`. The result is a `JezText *`. |
| `Vector` of `Byte`, `Int`, `Long`, `Float` or `Double` | `const JezVector *`. The result is a `JezNewVector *`. |
| `Handle` from `jez.native` | `const JezHandle *`. The result is a `JezNewHandle *`. |
| `Unit`, only as the result | `void` |

[`jez-c.h`](https://github.com/jez-lang/jez/blob/main/src/main/resources/jez/native/jez-c.h) has the functions for these types. It is there without an `#include`. The number after `c` is its version, so a package goes on working with later versions of jez.

A `Handle` stands for something that lives in C, such as an open file. `jez_c_new_handle(value, end)` makes one, and `end` runs once nothing in jez refers to it any more, or after `close()`.

- What a function gets is only there until it returns, and C must not change it.
- A function in C holds up the processor core that it runs on, also for other `Future`s there. So it should not wait for something, such as the network.
- Two calls of the same `Future` can run on different threads. So C must not keep anything for a thread between them.
- The functions are outside of types, have no type parameters, and are best `private`, with a function in jez around each that checks what it gets.
- Another library can be part of the package as C files, or C opens it with `dlopen`.
- A program can have only one version of a package with C.

## Native packages

Some parts of jez follow something outside of it, such as a database, so jez has packages for them, with versions of their own: `postgres`, `sqlite`, `mysql`, `duckdb`, `avro`, `arrow`, `parquet`, `compression`, `kafka`, `grpc` and `s3`. They contain C, and use functions of the library that nobody else can, because those skip checks that keep programs safe. `native = 2` in `project.jp` allows both. What the compiler offers them can change with each version of jez, so for your own packages, use [`c = 1`](#functions-in-c).

- jez only takes them from a folder on this computer and from `github.com/jez-lang`.
- A program can have only one version of each.
- They have no `main` and no `dependencies`.
- The checksum in `project.lock` covers the C files too.

## Publish a package

A package is a project in a Git repository. A tag such as `v1.2.0` makes a version:

```sh
git tag v1.2.0
git push --tags
```

The three numbers follow [Semantic Versioning](https://semver.org), so they have no zeros in front: `v1.2.0`, but not `v1.02.0`. The `v` can be left out. If both `v1.2.0` and `1.2.0` exist, the one with the `v` counts.

It needs no `main`. [`jez doc`](/docs/start/projects/#pages-about-the-code) writes pages for those who use it. To give it a short name, add a file to the [index](https://github.com/jez-lang/index), for example `packages/money.conf`:

```text
git = "https://github.com/ann/money"
description = "Amounts of money and currencies"
```

`JEZ_INDEX` can name the Git address of another index, such as one inside a company.
