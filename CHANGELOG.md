# Changes

[tools/RELEASE.md](tools/RELEASE.md) tells how to publish a version. The editors have [their](editors/vscode/CHANGELOG.md) [own](editors/zed/CHANGELOG.md) [lists](editors/intellij/CHANGELOG.md).

## 0.5.0

- Comparisons with several values: `age > any(limits)`, and the same with `all`, `none`, `atLeast(2, …)`, `atMost(2, …)` and `exactly(2, …)`

## 0.4.0

Programs from before may need changes for the first three:

- A `Result` that nothing looks at is an error. Put `?` behind it to pass the error on, or `vl _ =` in front of it to ignore it. This only concerns the files of your own project, not its packages.
- `debug`, `info`, `warn` and `error` of a `Logger` give `Unit`. The first line that can't be written is reported on the error output. `log` still gives the `Result`.
- `Metrics.increment` gives `Unit`, and a wrong name or a negative amount stops the program. `tryIncrement` gives a `Result`.
- If the compiler itself fails, its status is 1 and no longer 0.

## 0.3.0

- The first version to download. [Your first program](https://jez-lang.github.io/jez/start/first-program/) tells how to install it.
- `jez version`
