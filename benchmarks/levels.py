#!/usr/bin/env python3
"""Compares ways to compile the jez programs in this folder: levels of optimization, processors, and versions of clang.

    benchmarks/levels.py                          all programs, with the ways below
    benchmarks/levels.py words trees              only these
    benchmarks/levels.py --clang clang-23 words   also with this clang, which has to be on the PATH

It needs `jez` on the PATH. The programs take turns, so that a computer that gets slower for a while does so for all ways.
The result is a table for a README, with how long each way takes compared to the usual one.
"""
import argparse
import math
import os
import pathlib
import platform
import shutil
import statistics
import subprocess
import tempfile

folder = pathlib.Path(__file__).resolve().parent
isX86 = platform.machine().lower() in ("x86_64", "amd64")

# clang reads CCC_OVERRIDE_OPTIONS: `O3` replaces the level, and `+` adds an option.
ways = {"usual": "", "-O3": "O3", "-O1": "O1"}
if isX86:
    ways |= {"v2": "+-march=x86-64-v2", "v3": "+-march=x86-64-v3", "v3 -O3": "O3 +-march=x86-64-v3", "native": "+-march=native"}
else:
    ways |= {"native": "+-mcpu=native"}


def programs():
    return sorted(file.stem for file in folder.glob("*.jez") if "import measure.rounds" in file.read_text(encoding="utf-8"))


def build(name, options, clang, target):
    """Compiles a program in a folder of its own, where `clang` can be another one than usual."""
    shutil.copytree(folder / "measure", target / "measure")
    shutil.copy(folder / f"{name}.jez", target)
    environment = {**os.environ, "JEZ_SERVER": "off"}
    if options:
        environment["CCC_OVERRIDE_OPTIONS"] = f"# {options}"  # without a sign at the start, clang writes what it changes
    if clang:
        found = shutil.which(clang) or exit(f"there is no {clang} on the PATH")
        (target / "bin").mkdir()
        (target / "bin" / "clang").symlink_to(found)
        environment["PATH"] = f"{target / 'bin'}{os.pathsep}{environment['PATH']}"
    subprocess.run(["jez", "build", "--release", f"{name}.jez"], cwd=target, env=environment, check=True, stdout=subprocess.DEVNULL)
    return target / name


def run(program):
    """What the program prints, and its usual time for a round in milliseconds, without the first ones."""
    lines = subprocess.run([program], check=True, capture_output=True, text=True).stdout.splitlines()
    # Some programs print more after it.
    times = lines.pop(next(index for index, line in enumerate(lines) if line.startswith("times ")))
    return lines, statistics.median([int(time) / 1e6 for time in times.split()[1:]][10:])


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("programs", nargs="*")
    parser.add_argument("--clang", action="append", default=[], help="another clang to compare")
    parser.add_argument("--turns", type=int, default=5)
    chosen = parser.parse_args()
    compared = {name: (options, None) for name, options in ways.items()} | {clang: ("", clang) for clang in chosen.clang}
    others = [name for name in compared if name != "usual"]
    print("| Program | usual | " + " | ".join(others) + " |\n|---|" + "---:|" * len(compared), flush=True)
    ratios = {name: [] for name in others}
    for program in chosen.programs or programs():
        with tempfile.TemporaryDirectory() as temporary:
            built = {}
            for index, (name, (options, clang)) in enumerate(compared.items()):
                target = pathlib.Path(temporary) / str(index)
                target.mkdir()
                built[name] = build(program, options, clang, target)
            times = {name: [] for name in built}
            results = None
            for _ in range(chosen.turns):
                for name, executable in built.items():
                    lines, time = run(executable)
                    if results is not None and lines != results:
                        exit(f"{program} has another result with {name}")
                    results = lines
                    times[name].append(time)
        usual = min(times["usual"])
        if usual < 0.01:  # The compiler has found the result itself, and the rest is the clock.
            print(f"| {program} | {usual:.2f} ms |" + " |" * len(others), flush=True)
            continue
        for name in others:
            ratios[name].append(min(times[name]) / usual)
        print(f"| {program} | {usual:.2f} ms | " + " | ".join(f"{ratios[name][-1]:.2f}" for name in others) + " |", flush=True)
    print("| **on average** | | " + " | ".join(f"**{math.exp(statistics.fmean(map(math.log, ratios[name]))):.2f}**" for name in others) + " |")


main()
