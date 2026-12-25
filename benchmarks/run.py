#!/usr/bin/env python3
"""Compares jez with Java. Usage: run.py [NAME...]

Needs sbt, javac and java. Without names, all programs run. Each program runs 40 rounds of the same work, and the two versions must print
the same results. For Java, only the second half of the rounds counts, so that
the JVM is warmed up. For jez, all of them do, together with starting the program.
"""

import os
import shutil
import statistics
import subprocess
import sys
import tempfile
import time

PROGRAMS = {
    "trees": "Trees",
    "chain": "Chains",
    "pipelines": "Pipelines",
    "balanced": "Balanced",
    "planets": "Planets",
    "steps": "Steps",
    "shapes": "Shapes",
    "functions": "Functions",
    "sieve": "Sieve",
    "matrix": "Matrix",
    "words": "Words",
    "numbers": "Numbers",
    "tables": "Tables",
    "sorting": "Sorting",
    "queues": "Queues",
    "results": "Results",
    "datasets": "Datasets",
    "sorted": "Sorted",
    "counters": "Counters",
    "multimaps": "Multimaps",
    "bimaps": "Bimaps",
    "deques": "Deques",
    "orderedmaps": "Orderedmaps",
    "keyedqueues": "Keyedqueues",
    "lrucaches": "Lrucaches",
    "disjointsets": "Disjointsets",
    "rangesets": "Rangesets",
    "rangemaps": "Rangemaps",
    "intervals": "Intervals",
    "bitsets": "Bitsets",
    "prefixes": "Prefixes",
    "graphs": "Graphs",
}
ROUNDS = 40
REPEATS = 3
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)


def measure(command, java):
    """Returns the time of a round, the processor time of the whole run, and the output."""
    before = os.times()
    start = time.perf_counter()
    result = subprocess.run(command, capture_output=True, text=True, check=True)
    wall = (time.perf_counter() - start) * 1000 / ROUNDS
    after = os.times()
    cpu = after.children_user - before.children_user + after.children_system - before.children_system
    if java:
        wall = float(result.stderr.strip().splitlines()[-1])
    return wall, cpu, result.stdout


def main():
    names = sys.argv[1:] or list(PROGRAMS)
    with tempfile.TemporaryDirectory() as folder:
        sources = [os.path.join(HERE, f"{PROGRAMS[name]}.java") for name in names]
        subprocess.run(["javac", "-d", folder, os.path.join(HERE, "Rounds.java"), *sources], check=True)
        for name in names:
            # jez writes the executable to the current folder, which has to be sbt's.
            source = os.path.join(HERE, f"{name}.jez")
            subprocess.run(["sbt", f"run build --release {source}"], cwd=ROOT, check=True, stdout=subprocess.DEVNULL)
            shutil.move(os.path.join(ROOT, name), folder)
        print(f"{'':10}{'jez':>10}{'Java':>10}{'':>10}{'processor time, whole run':>34}")
        for name in names:
            ours = [measure([os.path.join(folder, name)], False) for _ in range(REPEATS)]
            theirs = [measure(["java", "-cp", folder, PROGRAMS[name]], True) for _ in range(REPEATS)]
            if ours[0][2] != theirs[0][2]:
                sys.exit(f"{name}: jez and Java print different results")
            a, b = (statistics.median(run[0] for run in runs) for runs in (ours, theirs))
            c, d = (statistics.median(run[1] for run in runs) for runs in (ours, theirs))
            note = f"{b / a:.2f}x as fast"
            print(f"{name:10}{a:>7.1f} ms{b:>7.1f} ms   {note:16}{c:>11.2f} s jez {d:>8.2f} s Java")


if __name__ == "__main__":
    main()
