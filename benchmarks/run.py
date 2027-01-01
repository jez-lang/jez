#!/usr/bin/env python3
"""Measures jez. Needs sbt, clang, and for the first form javac, java, rustc and go.

run.py [NAME...]    compares programs with the same ones in Rust, Go and Java, or all without names
run.py --kernels    compares one loop: C, written by hand, a chain in one loop, one without
                    that step of the compiler, and a lazy one
run.py --builds     how long the compiler takes, and how large its programs are

Every program runs 40 rounds and says how long each took, without printing. The first
round shows a cold start. For the others, the second half counts, when the JVM is warmed
up. What is left of the whole time is for starting and ending the program. The versions
take turns, so that a computer that gets warm or busy slows down all of them, and each
run has to print the same results. With --raw FILE, all samples go to a file. Without
rustc or go, that language is left out. With --quick, each version runs once instead of
five times, to see that all works.
"""

import argparse
import json
import os
import platform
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
REPEATS = 5
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)


# What a build or a run depends on comes from here, not from the shell that starts this.
VARIABLES = ("JEZ_WITHOUT", "JEZ_THREADS", "JEZ_CACHE", "JEZ_VERIFY")
CLEAN = {name: value for name, value in os.environ.items() if name not in VARIABLES}


def output(*command, **options):
    return subprocess.run(command, capture_output=True, text=True, check=True, **options).stdout


def surroundings():
    """What a result depends on besides the programs."""
    def first(*command):
        try:
            found = subprocess.run(command, capture_output=True, text=True)
            return (found.stdout + found.stderr).strip().splitlines()[0]
        except (OSError, IndexError):
            return "?"

    processor = first("sysctl", "-n", "machdep.cpu.brand_string") if sys.platform == "darwin" else platform.processor()
    return {
        "processor": processor or platform.machine(),
        "cores": os.cpu_count(),
        "workers": os.environ.get("JEZ_WORKERS", "one for each core"),
        "left out": {name: os.environ[name] for name in VARIABLES if name in os.environ},
        "load": round(os.getloadavg()[0], 1),
        "system": platform.platform(),
        "clang": first("clang", "--version"),
        "java": first("java", "-version"),
        "rust": first("rustc", "--version"),
        "go": first("go", "version"),
        "commit": first("git", "-C", ROOT, "describe", "--always", "--dirty"),
    }


class Compiler:
    """The compiler of this repository, installed in a folder of its own."""

    def __init__(self, folder):
        output("sbt", "-batch", f"install {folder}", cwd=ROOT)
        self.command = os.path.join(folder, "bin", "jez")

    def build(self, source, folder, *options, without="", cache=None):
        environment = {**CLEAN, **({"JEZ_WITHOUT": without} if without else {}), **({"JEZ_CACHE": cache} if cache else {})}
        subprocess.run([self.command, "build", *options, source], cwd=folder, env=environment, check=True)
        return os.path.join(folder, os.path.basename(source).removesuffix(".jez"))


def number(text):
    """The languages write numbers such as 1000000.0 differently."""
    try:
        return int(text)
    except ValueError:
        return float(text)


def measure(command):
    before = os.times()
    start = time.perf_counter()
    lines = output(*command, env=CLEAN).splitlines()
    wall = (time.perf_counter() - start) * 1000
    after = os.times()
    rounds = next([int(word) / 1e6 for word in line.split()[1:]] for line in lines if line.startswith("times "))
    return {
        "rounds": rounds,
        "around": wall - sum(rounds),
        "processor": after.children_user - before.children_user + after.children_system - before.children_system,
        "results": [number(line) for line in lines if not line.startswith("times ")],
    }


def compare(versions, name, repeats=REPEATS):
    """Runs all versions in turns. Returns the samples of each."""
    found = {version: [] for version in versions}
    for turn in range(repeats):
        order = list(versions.items())
        for version, command in order if turn % 2 == 0 else reversed(order):
            found[version].append(measure(command))
    results = [run["results"] for runs in found.values() for run in runs]
    if any(one != results[0] for one in results):
        sys.exit(f"{name}: the versions or the runs print different results")
    return found


def steady(runs):
    """The median of the warmed up rounds, and how far those in the middle half are apart, in percent."""
    times = [one for run in runs for one in run["rounds"][len(run["rounds"]) // 2:]]
    low, middle, high = statistics.quantiles(times, n=4)
    return middle, (high - low) / middle * 100


def row(name, runs, reference):
    middle, spread = steady(runs)
    first = statistics.median(run["rounds"][0] for run in runs)
    around = statistics.median(run["around"] for run in runs)
    processor = statistics.median(run["processor"] for run in runs)
    print(f"{name:24}{middle:>9.2f} ms{spread:>6.0f}%{first:>10.2f} ms{around:>9.0f} ms{processor:>9.2f} s{reference / middle:>9.2f}x")


HEADER = f"{'':24}{'round':>12}{'spread':>7}{'first':>13}{'start':>12}{'processor':>11}{'speed':>10}"


# What the Go programs share. A program can leave some of it unused.
GO_PARTS = ["rounds.go", "queue.go", "sortedmap.go", "linkedmap.go"]


def rust(name, folder):
    program = os.path.join(folder, f"{name}-rust")
    # As Cargo builds a release.
    subprocess.run(["rustc", "--edition", "2024", "-C", "opt-level=3", "-C", "strip=debuginfo", "-o", program, f"{name}.rs"],
                   cwd=os.path.join(HERE, "rust"), check=True)
    return program


def go(name, folder):
    program = os.path.join(folder, f"{name}-go")
    subprocess.run(["go", "build", "-o", program, f"{name}.go", *GO_PARTS], cwd=os.path.join(HERE, "go"), check=True)
    return program


def against_others(compiler, folder, names, repeats):
    sources = [os.path.join(HERE, f"{PROGRAMS[name]}.java") for name in names]
    subprocess.run(["javac", "-d", folder, os.path.join(HERE, "Rounds.java"), *sources], check=True)
    natives = {language: build for language, tool, build in [("Rust", "rustc", rust), ("Go", "go", go)] if shutil.which(tool)}
    print(HEADER)
    samples = {}
    for name in names:
        versions = {"jez": [compiler.build(os.path.join(HERE, f"{name}.jez"), folder, "--release")]}
        versions |= {language: [build(name, folder)] for language, build in natives.items()}
        samples[name] = compare({**versions, "Java": ["java", "-cp", folder, PROGRAMS[name]]}, name, repeats)
        java = steady(samples[name]["Java"])[0]
        for version, runs in samples[name].items():
            row(f"{name}, {version}", runs, java)
        sys.stdout.flush()
    overview(samples)
    return samples


def overview(samples):
    """The rounds in milliseconds as a table in Markdown, and how many times as long as jez the others take."""
    languages = list(next(iter(samples.values())))
    print("\n| | " + " | ".join(languages) + " |\n|---|" + "---:|" * len(languages))
    times = {name: [steady(runs)[0] for runs in found.values()] for name, found in samples.items()}
    for name, found in times.items():
        print(f"| {name} | " + " | ".join(f"{one:.2f}" for one in found) + " |")
    means = [statistics.geometric_mean(found[i] / found[0] for found in times.values()) for i in range(len(languages))]
    print("| **geometric mean, jez = 1** | " + " | ".join(f"{mean:.2f}" for mean in means) + " |")


def kernels(compiler, folder):
    subprocess.run(["clang", "-O2", "-o", os.path.join(folder, "c"), os.path.join(HERE, "steps.c")], check=True)
    versions = {"C": [os.path.join(folder, "c")]}
    for version, name, without in [("by hand", "hand", ""), ("chain", "eager", ""), ("chain without fusion", "eager", "fusion"), ("lazy chain", "lazy", "")]:
        inside = os.path.join(folder, version.replace(" ", "-"))
        os.mkdir(inside)
        versions[version] = [compiler.build(os.path.join(HERE, f"steps_{name}.jez"), inside, "--release", without=without)]
    samples = compare(versions, "kernels")
    print(HEADER)
    for version, runs in samples.items():
        row(version, runs, steady(samples["C"])[0])
    return samples


def builds(compiler, folder):
    """A cold build also compiles the runtime, which the compiler then keeps for the others."""
    print(f"{'':24}{'development':>14}{'release':>12}{'size':>12}")
    samples = {}
    for name in ["numbers", "trees", "graphs", "datasets"]:
        source = os.path.join(HERE, f"{name}.jez")
        for kind in ["cold", "warm"] if name == "numbers" else ["warm"]:
            with tempfile.TemporaryDirectory() as kept:
                times = {(): [], ("--release",): []}
                if kind == "warm":
                    for options in times:
                        compiler.build(source, folder, *options, cache=kept)
                for turn in range(REPEATS):
                    for options in list(times) if turn % 2 == 0 else reversed(list(times)):
                        with tempfile.TemporaryDirectory() as empty:
                            start = time.perf_counter()
                            program = compiler.build(source, folder, *options, cache=kept if kind == "warm" else empty)
                            times[options].append((time.perf_counter() - start) * 1000)
                        if options:
                            size = os.path.getsize(program)
            samples[f"{name}, {kind}"] = {"development": times[()], "release": times[("--release",)], "bytes": size}
            print(f"{name + ', ' + kind:24}{statistics.median(times[()]):>11.0f} ms{statistics.median(times[('--release',)]):>9.0f} ms{size / 1024:>9.0f} KB")
    return samples


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("names", nargs="*", choices=[*PROGRAMS, []], metavar="NAME")
    parser.add_argument("--kernels", action="store_true")
    parser.add_argument("--builds", action="store_true")
    parser.add_argument("--quick", action="store_true")
    parser.add_argument("--raw", metavar="FILE")
    options = parser.parse_args()
    around = surroundings()
    print(", ".join(f"{name}: {value}" for name, value in around.items()), end="\n\n")
    with tempfile.TemporaryDirectory() as folder, tempfile.TemporaryDirectory() as installed:
        compiler = Compiler(installed)
        if options.kernels:
            samples = kernels(compiler, folder)
        elif options.builds:
            samples = builds(compiler, folder)
        else:
            samples = against_others(compiler, folder, options.names or list(PROGRAMS), 1 if options.quick else REPEATS)
    if options.raw:
        with open(options.raw, "w") as file:
            json.dump({"surroundings": around, "samples": samples}, file)


if __name__ == "__main__":
    main()
