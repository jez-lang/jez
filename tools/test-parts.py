#!/usr/bin/env python3
"""Spreads the test suites over several computers, so that each of them needs about the same time.

    tools/test-parts.py 2/4                 the suites of the second of four parts
    tools/test-parts.py --learn LOG...      takes new times from the logs of `sbt test`, such as those of CI
    tools/test-parts.py --check LOG         compares the parts with the output of `sbt "print Test/definedTestNames"`
    tools/test-parts.py --skipped LOG       lists the tests that a run has skipped, and fails if there are any

The times are in test-times.txt. A suite that isn't there yet counts like an average one, so it runs in any case.
Each part has `DocsSuite`, which then only takes its own share of the samples: it reads the same `2/4` in JEZ_PART.
"""
import pathlib
import re
import statistics
import sys

tools = pathlib.Path(__file__).resolve().parent
tests = tools.parent / "src/test/scala"
known = tools / "test-times.txt"
shared = "jez.DocsSuite"


def suites():
    return sorted(".".join(file.relative_to(tests).with_suffix("").parts) for file in tests.rglob("*Suite.scala"))


def times():
    return {name: int(time) for name, time in (line.split() for line in known.read_text().splitlines() if line and line[0] != "#")}


def parts(count):
    found = times()
    usual = statistics.median(found.values())
    result = [(0, number, []) for number in range(count)]
    for name in sorted(set(suites()) - {shared}, key=lambda name: (-found.get(name, usual), name)):
        time, number, names = min(result)  # the part that has the least to do so far
        names.append(name)
        result[number] = (time + found.get(name, usual), number, names)
    return [(time, names + [shared]) for time, _, names in result]


def plain(log):
    """The text of a log without its colors. Some tools write the first character of a color as two."""
    return re.sub(r"(\x1b|\^\[)\[[0-9;]*[A-Za-z]", "", pathlib.Path(log).read_text(encoding="utf-8", errors="replace"))


def check(log):
    """A suite in a file with another name would run on no computer."""
    known = set(re.findall(r"\bjez\.[\w.]+", plain(log)))
    missing, unknown = known - set(suites()), set(suites()) - known
    if not known or missing or unknown:
        sys.exit(f"sbt knows {len(known)} suites. Only sbt: {sorted(missing)}. Only the files: {sorted(unknown)}")
    print(f"{len(known)} suites")


def skipped(log):
    found = re.findall(r"==> s (.+?) skipped", plain(log))
    print("\n".join(found))
    if found:
        sys.exit(f"{len(found)} tests were skipped")


def learn(logs):
    found = {}
    for log in logs:
        text = plain(log)
        for name, time in re.findall(r"Test run (jez\.\S+) finished: .*? total ([\d.]+)s", text):
            found.setdefault(name, []).append(float(time))
    new = times() if known.exists() else {}
    new |= {name: max(1, round(statistics.fmean(all))) for name, all in found.items()}
    lines = [f"{name} {new[name]}\n" for name in suites() if name in new]
    known.write_text("# How many seconds each suite takes in CI, next to others. tools/test-parts.py writes and reads this.\n" + "".join(lines))


if len(sys.argv) > 2 and sys.argv[1] == "--learn":
    learn(sys.argv[2:])
elif len(sys.argv) == 3 and sys.argv[1] == "--check":
    check(sys.argv[2])
elif len(sys.argv) == 3 and sys.argv[1] == "--skipped":
    skipped(sys.argv[2])
elif len(sys.argv) == 2 and re.fullmatch(r"\d+/\d+", sys.argv[1]):
    number, count = map(int, sys.argv[1].split("/"))
    if not 1 <= number <= count:
        sys.exit(f"there is no part {sys.argv[1]}")
    print(" ".join(parts(count)[number - 1][1]))
else:
    sys.exit(__doc__)
