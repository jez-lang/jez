# Time series in `Dataset`

Rows with a time, such as prices, measurements and log lines. Everything is a step of `Dataset`, not a type of its own. `lag`, `lead` and sums up to the current row exist already, and so does `floor` of `Instant`, `DateTime` and `Time`.

## Stages

| Stage | What | How it looks |
| --- | --- | --- |
| 1 | Groups by interval. `groupBy` takes calculated columns with a name, which `agg` and later steps know. | `readings.groupBy(sensor, at.floor(15.minutes) as start).agg(sensor, start, avg(value))` |
| 2 | The closest earlier row of another dataset | `trades.joinLatest(quotes, (t, q) => t.symbol == q.symbol && t.at >= q.at)` |
| 3 | Gaps: a row for each interval, also for those without any | `perHour.fillGaps(start, 1.hours, sensor)` |
| 4 | The last value that is there, for filling gaps | `lastKnown(value).over(Window.partitionBy(sensor).orderBy(start))` |
| 5 | Moving windows by time | `avg(value).over(Window.partitionBy(sensor).orderBy(at).within(1.hours))` |

## Rules

**`groupBy(… as name)`**
- The name is a column in `agg`, `sorted` and what follows. A name that is a field already is an error.
- Without `as`, a calculated key works as today.

**`joinLatest(other, condition)`**
- Gives `(T, U+)`, once for each row on the left, in their order, like a `leftJoin` with at most one partner.
- The condition has any number of `==` and exactly one of `>=`, `>`, `<=` and `<` between a value of each side. `>=` and `>` find the closest earlier row on the right. `<=` and `<` find the closest later one.
- Other conditions, such as a test of only one side, are an error that says what is allowed.
- If several rows on the right have the same time, the last one of them counts.
- Neither side has to be sorted. The right side is grouped by its keys and sorted once, and each row on the left does a binary search.
- It works for a `ChunkedDataset` on the left, as `join` does.
- How old a partner can be is a `map` or `filter` afterwards. There is no parameter for it at first.

**`fillGaps(time, step, keys*)`**
- The time is a column with an `Instant`, a `DateTime` or a `Date`, and the step a `Duration` (for a `Date`, whole days).
- Gives `(time, keys…, T+)`: for each group of keys, one row for each step from its first to its last time. The last part is the row that is there, or `None`. Columns keep their names.
- The times have to be those of `floor(step)`. Another one stops the program with a message that tells to use `groupBy` with `floor` first. Two rows for the same step both stay.
- Groups come in the order of their first row, and the times in a group go up.
- A step that isn't positive stops the program. So does a result with more than 2,147,483,647 rows.

**`lastKnown(x)`** is only for windows with `orderBy`. `x` is an optional, and the result has the same type: the value of this row, or of the closest one before it that has one.

**`within(length)`** is only for windows with one `orderBy` column that holds a time, going up. The window of a row has the rows of its partition whose time is later than `its time - length`, up to the row and its equals. `sum`, `avg`, `count`, `min`, `max`, `first`, `last` and `countDistinct` work with it. It must not take time in proportion to rows × window for long windows.

## Done when

- Tests compare each step with a simple reference written in Scala for random rows, with one and with several threads, and for empty input, equal times, one group and many.
- The errors above have tests.
- `docs/src/content/docs/library/time-series.md` has a page with samples that the tests run, the sidebar and `start/status.md` name it, and `CHANGELOG.md` has a line under **Next**.
- 1,000,000 rows take less than a second in a release build for each step.
