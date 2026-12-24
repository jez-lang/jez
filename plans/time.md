# Plan: jez.time

Dates, times and time zones, as complete and robust as `java.time`, with what newer libraries (Rust's Jiff, JavaScript's Temporal) do better.

## Decisions

Decided on 2026-12-23:

- **Names:** `Instant`, `Date`, `Time`, `DateTime`, `Zone` and `Zoned`. The `Time.now()` of the first documentation became `Instant.now()`.
- **Lengths:** `Duration` is exact, and `Period` counts months and days. The compiler rejects what doesn't fit, such as `instant + 1.months`.
- **Zone rules** come from the system. A copy in the program is used if the system has none, or not this zone.
- **Formats:** ISO 8601 (with RFC 9557 for zones) without a pattern, else patterns like those of `java.time`. A wrong written pattern is an error of the compiler.
- **Clock changes:** `in` moves a time that doesn't exist forward, and takes the earlier of two. `inExactly` gives a `Result`.
- **Wrong numbers:** `Date(2026, 2, 30)` stops the program, and `Date.of` gives a `Result`.
- **Languages:** English, and a program can pass its own `Names`.

Chosen while building:

- Everything counts nanoseconds. Years go from -9999 to 9999, as in Jiff.
- A `Period` doesn't tell 12 months from a year, or 7 days from a week, so `12.months == 1.years`.
- Leap seconds don't exist, as in every library above. A second 60 in a text counts as 59.
- `Stopwatch` measures with a clock that never jumps, which `Instant.now()` can do.

## Maintenance

`tools/zones.py` makes the copy of the zone rules again, after each release of the IANA database.
