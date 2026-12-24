#!/usr/bin/env python3
"""Makes src/main/resources/jez/time/zones.bin from the zone files of this computer.

Usage: tools/zones.py [FOLDER], for each new release of the IANA time zone
database (tzdata, which is in the public domain). FOLDER is a compiled
database, and /usr/share/zoneinfo without it.

The file starts with a line for each zone: its name, and where its data starts.
An empty line ends the list. The data are TZif files (RFC 9636) without the part
for 32-bit programs, and without the changes that follow from the rule at the end.
"""

import os
import re
import struct
import sys

SOURCE = sys.argv[1] if len(sys.argv) > 1 else "/usr/share/zoneinfo"
TARGET = os.path.join(os.path.dirname(__file__), "../src/main/resources/jez/time/zones.bin")
SKIPPED = {"Factory", "posixrules", "localtime"}


def days_from(year, month, day):
    year -= month <= 2
    era = year // 400
    of_era = year - era * 400
    of_year = (153 * (month + (-3 if month > 2 else 9)) + 2) // 5 + day - 1
    return era * 146097 + of_era * 365 + of_era // 4 - of_era // 100 + of_year - 719468


def seconds(text):
    sign = -1 if text.startswith("-") else 1
    parts = [int(part) for part in text.lstrip("+-").split(":")] + [0, 0]
    return sign * (parts[0] * 3600 + parts[1] * 60 + parts[2])


def rule_of(footer):
    """The offsets of a rule, and when they start. Every rule in the database that has two uses the form M10.5.0/3."""
    name = r"(<[^>]+>|[A-Za-z]+)"
    time = r"([-+]?[\d:]+)"
    match = re.fullmatch(f"{name}{time}(?:{name}{time}?,M([\\d.]+)(?:/{time})?,M([\\d.]+)(?:/{time})?)?", footer)
    if not match:
        return None
    standard = -seconds(match[2])
    if not match[3]:
        return standard, None
    summer = -seconds(match[4]) if match[4] else standard + 3600

    def start(date, clock, before):
        month, week, weekday = map(int, date.split("."))

        def at(year):
            first = days_from(year, month, 1)
            day = first + (weekday - (first + 4)) % 7 + (week - 1) * 7
            following = days_from(year + month // 12, month % 12 + 1, 1)
            while day >= following:
                day -= 7
            return day * 86400 + (seconds(clock) if clock else 7200) - before

        return at

    return standard, (summer, start(match[5], match[6], standard), start(match[7], match[8], summer))


def slim(data):
    def counts(at):
        return struct.unpack(">6l", data[at + 20 : at + 44])

    def size(numbers, width):
        utc, wall, leaps, times, types, letters = numbers
        return times * (width + 1) + types * 6 + letters + leaps * (width + 4) + wall + utc

    start = 44 + size(counts(0), 4)
    utc, wall, leaps, times, types, letters = counts(start)
    if leaps:
        raise ValueError("leap seconds")
    at = start + 44
    changes = list(struct.unpack(f">{times}q", data[at : at + times * 8]))
    at += times * 8
    kinds = list(data[at : at + times])
    at += times
    offsets = [struct.unpack(">lBB", data[at + i * 6 : at + i * 6 + 6]) for i in range(types)]
    names = data[at + types * 6 : at + types * 6 + letters]
    footer = data[start + 44 + size((utc, wall, leaps, times, types, letters), 8) :].strip(b"\n").decode()
    rule = rule_of(footer)
    # What the rule says needs no list. The last change that it doesn't say has to stay.
    if rule and rule[1]:
        summer, begins, ends = rule[1]
        while len(changes) > 1:
            year = 1970 + changes[-1] // 31556952
            known = {(begins(y), summer) for y in range(year - 1, year + 2)} | {(ends(y), rule[0]) for y in range(year - 1, year + 2)}
            pairs = [(changes[i], offsets[kinds[i]][0]) for i in (-1, -2)]
            # The rule must not have a change between the two either: Cuba kept its summer time in 2026.
            if not all(pair in known for pair in pairs) or any(changes[-2] < at < changes[-1] for at, _ in known):
                break
            changes.pop()
            kinds.pop()

    def header(times, types, letters):
        return b"TZif2" + bytes(15) + struct.pack(">6l", 0, 0, 0, times, types, letters)

    return (
        header(0, 1, 1) + bytes(7) + header(len(changes), types, letters)
        + struct.pack(f">{len(changes)}q", *changes) + bytes(kinds)
        + b"".join(struct.pack(">lBB", *offset) for offset in offsets) + names + b"\n" + footer.encode() + b"\n"
    )  # fmt: skip


zones = {}
for folder, _, files in os.walk(SOURCE, followlinks=True):
    for file in files:
        path = os.path.join(folder, file)
        name = os.path.relpath(path, SOURCE)
        with open(path, "rb") as opened:
            data = opened.read()
        if data.startswith(b"TZif") and name not in SKIPPED and not name.startswith(("posix/", "right/")):
            zones[name] = slim(data)

places, body = {}, b""
for data in zones.values():
    if data not in places:
        places[data] = len(body)
        body += data
index = "".join(f"{name} {places[zones[name]]}\n" for name in sorted(zones))
with open(TARGET, "wb") as file:
    file.write(index.encode() + b"\n" + body)
print(f"{len(zones)} zones, {len(places)} different, {os.path.getsize(TARGET)} bytes")
