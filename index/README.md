# Packages for jez

Each file in `packages` gives a package a short name. `jez add money` looks for `packages/money.conf`:

```hocon
git = "https://github.com/ann/money"
description = "Amounts of money and currencies"
```

| Key | Meaning |
| --- | --- |
| `git` | The address of the repository |
| `description` | One sentence for people. It can be left out. |

## Add a package

1. The repository needs a `project.jp` in its top folder, whose `name` is that of the file here.
2. It needs a tag for each version, such as `v1.0.0`.
3. Open a pull request that adds the file.

`jez index .` checks all entries, and `jez index . money` only one. The same check runs for each pull request.

A name belongs to whoever adds it first. Entries aren't removed while other packages use them.
