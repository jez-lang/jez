#!/usr/bin/env python3
"""Compares the ways to calculate the functions of jez.math. Usage: run.py [NAME...]

Needs clang and an x86-64 processor with FMA. It prints nanoseconds per number, as the best
of many repeats, and how far the vector functions are from the closest result, in steps of the
last digit. It writes the numbers to results.csv. The functions for one number go through 100,000
of them, because the processor would learn which branches a small array takes.

The choices in Clang's MathCode.scala and in math.jez come from this:
- A function gets a version with FMA if that is at least 1.3 times as fast.
- 'jez.math' takes the C library's version if the exact one takes 10 ns longer.
"""

import csv
import os
import platform
import subprocess
import sys
import tempfile
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
CODE = os.path.join(HERE, "..", "..", "src", "main", "resources", "jez")
FLAGS = ["-O2", "-ffp-contract=on", "-fno-math-errno", "-w", "-I", CODE]
RANGES = {
    "sin": (-10, 10), "cos": (-10, 10), "tan": (-10, 10), "asin": (-1, 1), "acos": (-1, 1), "atan": (-10, 10),
    "exp": (-20, 20), "exp2": (-20, 20), "exp10": (-20, 20), "expm1": (-2, 2),
    "log": (1e-3, 1e3), "log2": (1e-3, 1e3), "log10": (1e-3, 1e3), "log1p": (-0.9, 10), "cbrt": (-100, 100),
    "sinh": (-5, 5), "cosh": (-5, 5), "tanh": (-5, 5), "asinh": (-10, 10), "acosh": (1, 20), "atanh": (-1, 1),
    "erf": (-3, 3), "erfc": (-3, 3), "tgamma": (0.1, 20), "lgamma": (0.1, 20),
    "sinpi": (-10, 10), "cospi": (-10, 10), "tanpi": (-10, 10), "pow": (0.1, 20), "atan2": (-10, 10), "hypot": (-10, 10),
}
WITH_TWO = {"pow", "atan2", "hypot"}
NOT_IN_C = {"sinpi", "cospi", "tanpi"}
VECTOR = ["sqrt", "exp", "log", "sin", "cos", "tanh"]

START = """
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e9 + t.tv_nsec; }
#define TIME(work) ({ double best = 1e18; for (int k = 0; k < REPEATS; k++) { double t = now(); work; t = now() - t; if (t < best) best = t; } best / N; })
"""


def scalar(name, number):
    """A program that times the C library, the plain version and the one with FMA."""
    c_name = name + ("f" if number == "float" else "")
    low, high = RANGES[name]
    params, args = (f"{number} a, {number} b", "x[i], y[i]") if name in WITH_TWO else (f"{number} a", "x[i]")
    system = "0.0" if name in NOT_IN_C else f"TIME(for (int i = 0; i < N; i++) z[i] = {c_name}({args}))"
    main = f"#define N 100000\n#define REPEATS 20\n{START}" + f"""
{number} plain({params}); {number} with_fma({params}); {number} {c_name}({params});
{number} x[N], y[N], z[N];
int main(void) {{
  for (int i = 0; i < N; i++) {{ x[i] = {low} + ({high} - ({low})) * drand48(); y[i] = -10 + 20 * drand48(); }}
  printf("%f %f %f", {system}, TIME(for (int i = 0; i < N; i++) z[i] = plain({args})), TIME(for (int i = 0; i < N; i++) z[i] = with_fma({args})));
}}"""
    source = f'#include "core-math/{name}/{c_name}.c"\n'
    return {
        "main.c": main,
        "plain.c": f"#define cr_{c_name} plain\n{source}",
        "fma.c": f'#include "fma.h"\n#define cr_{c_name} with_fma\n{source}#pragma clang attribute pop\n',
    }


def vector(name):
    """A program that times the loops of vector.c, and compares them with the exact results."""
    low, high = RANGES.get(name, (0, 1000))
    main = f'#define FUNCTION {name}\n#include "vector.c"\n#define N 4096\n#define REPEATS 300\n{START}' + f"""
#define NEW(name, size) Array *name = malloc(sizeof(Array) + N * size); name->length = N
int main(void) {{
  NEW(x, 8); NEW(y, 8); NEW(a, 4); NEW(b, 4);
  double *from = (double *)(x + 1), *to = (double *)(y + 1), worst = 0;
  long off = 0, rounds = 500;
  for (int k = 0; k < rounds; k++) {{
    for (int i = 0; i < N; i++) from[i] = {low} + ({high} - ({low})) * drand48();
    all_wide(x, y);
    for (int i = 0; i < N; i++) {{
      double exact = JOIN(cr_, FUNCTION, )(from[i]), steps = fabs(to[i] - exact) / (nextafter(fabs(exact), INFINITY) - fabs(exact));
      off += steps != 0;
      if (steps > worst) worst = steps;
    }}
  }}
  for (int i = 0; i < N; i++) ((float *)(a + 1))[i] = from[i];
  printf("%f %f %f %f %f", TIME(all(x, y)), TIME(all_wide(x, y)), TIME(all_float_wide(a, b)), worst, 100.0 * off / (rounds * N));
}}"""
    files = {"main.c": main}
    if name != "sqrt":
        for c_name in (name, name + "f"):
            files[f"{c_name}.c"] = f'#include "core-math/{name}/{c_name}.c"\n'
    return files


def build(folder, files):
    os.makedirs(folder)
    for name, text in files.items():
        with open(os.path.join(folder, name), "w") as file:
            file.write(text)
    program = os.path.join(folder, "program")
    subprocess.run(["clang", *FLAGS, *(os.path.join(folder, name) for name in files), "-lm", "-o", program], check=True)
    return program


def main():
    names = sys.argv[1:] or [*RANGES, "sqrt"]
    work = [(name, number, scalar(name, number)) for name in names if name in RANGES for number in ("double", "float")]
    work += [(name, "vector", vector(name)) for name in names if name in VECTOR]
    rows = []
    with tempfile.TemporaryDirectory() as folder:
        with ThreadPoolExecutor(os.cpu_count()) as pool:
            programs = list(pool.map(lambda job: build(os.path.join(folder, f"{job[0]}-{job[1]}"), job[2]), work))
        # One after another, so that they don't slow each other down.
        for (name, kind, _), program in zip(work, programs):
            numbers = [float(x) for x in subprocess.run([program], capture_output=True, text=True, check=True).stdout.split()]
            keys = ["narrow", "wide", "wide, float", "largest error", "% not closest"] if kind == "vector" else ["C library", "exact", "exact with FMA"]
            rows += [(name, kind, key, round(value, 2)) for key, value in zip(keys, numbers) if not (key == "C library" and value == 0)]
            print(f"{name:7}{kind:8}" + "".join(f"{key}: {value:<8.2f}" for key, value in zip(keys, numbers)), flush=True)
    if len(sys.argv) == 1:
        with open("/proc/cpuinfo") as file:
            processor = next(line.split(":")[1].strip() for line in file if line.startswith("model name"))
        compiler = subprocess.run(["clang", "--version"], capture_output=True, text=True).stdout.splitlines()[0]
        with open(os.path.join(HERE, "results.csv"), "w", newline="") as file:
            writer = csv.writer(file, lineterminator="\n")
            writer.writerow(["function", "kind", "version", "ns per number, or as named"])
            writer.writerows([("", "machine", f"{processor}; {compiler}; {' '.join(platform.libc_ver())}", ""), *rows])


main()
