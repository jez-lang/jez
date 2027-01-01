#!/usr/bin/env python3
"""Measures a small web API in jez, Rust, Go, Java and Node. Needs sbt, clang, cargo, go, javac, jlink, java and node.

run.py          requests per second, latency, processor time and memory; about 6 minutes
run.py --quick  each scenario once and shorter, to see that all works; the numbers are rough

The servers are server.jez, rust/src/main.rs, server.go, Server.java and server.js, and load.c makes the requests: each
connection sends the next one when the answer to the last one is there. All servers have to
give the same answers before anything is measured. Each scenario runs on one server after
the other, and the order turns around each time. A number is the median of the turns. With
--raw FILE, all samples go to a file.
"""

import argparse
import atexit
import http.client
import importlib.util
import json
import os
import shutil
import signal
import socket
import statistics
import subprocess
import sys
import tempfile
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))

# The runner of the programs without a network has the description of the computer and the compiler.
_spec = importlib.util.spec_from_file_location("programs", os.path.join(HERE, "..", "run.py"))
programs = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(programs)

SCENARIOS = {
    "one": "GET /users/{id}",
    "list": "GET /users?limit=20",
    "post": "POST /users",
    "health": "GET /health",
    "mix": "80% one, 10% list, 10% post",
}
CONNECTIONS = [1, 64, 512]
THREADS = 4  # of the load generator
PAUSE = 3  # seconds without load before the memory is read for the last time

NEW_USER = '{"name":"New user","email":"new@example.com","age":30,"active":true}'
# What every server has to answer the same.
CHECKS = [
    ("GET", "/users/1", None),
    ("GET", "/users/7", None),
    ("GET", "/users/10000", None),
    ("GET", "/users/999999", None),
    ("GET", "/users/abc", None),
    ("GET", "/users?limit=20", None),
    ("GET", "/users", None),
    ("GET", "/health", None),
    ("GET", "/nothing", None),
    ("POST", "/users", NEW_USER),
    ("GET", "/users/10001", None),
]

running = []


def stop_all():
    for process in running:
        if process.poll() is None:
            process.terminate()
    for process in running:
        try:
            process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()
    running.clear()


def start(command):
    process = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, env=programs.CLEAN)
    running.append(process)
    return process


def stop(process):
    process.terminate()
    try:
        process.wait(timeout=5)
    except subprocess.TimeoutExpired:
        process.kill()
        process.wait()
    running.remove(process)


def free_port():
    with socket.socket() as found:
        found.bind(("127.0.0.1", 0))
        return found.getsockname()[1]


def ask(port, method, target, body=None):
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    try:
        connection.request(method, target, body, {"Content-Type": "application/json"} if body else {})
        answer = connection.getresponse()
        return answer.status, answer.getheader("Content-Type"), answer.read()
    finally:
        connection.close()


class Server:
    def __init__(self, name, command):
        self.name, self.command = name, command
        self.port = free_port()
        self.process = None

    def open(self):
        """Starts the server, and returns the milliseconds until its first answer."""
        before = time.perf_counter()
        self.process = start([*self.command, str(self.port)])
        while True:
            try:
                ask(self.port, "GET", "/health")
                return (time.perf_counter() - before) * 1000
            except (OSError, http.client.HTTPException):
                if self.process.poll() is not None:
                    sys.exit(f"{self.name}: the server has ended with {self.process.returncode}")
                if time.perf_counter() - before > 30:
                    sys.exit(f"{self.name}: no answer after 30 seconds")
                time.sleep(0.001)

    def close(self):
        stop(self.process)

    def memory(self):
        """Resident memory in MB."""
        return int(programs.output("ps", "-o", "rss=", "-p", str(self.process.pid))) / 1024

    def processor(self):
        """Seconds of processor time since the start, of all threads."""
        if sys.platform.startswith("linux"):
            with open(f"/proc/{self.process.pid}/stat") as file:
                fields = file.read().rsplit(")", 1)[1].split()
            return (int(fields[11]) + int(fields[12])) / os.sysconf("SC_CLK_TCK")
        text = programs.output("ps", "-o", "time=", "-p", str(self.process.pid)).strip()
        seconds = 0.0
        for part in text.split(":"):
            seconds = seconds * 60 + float(part)
        return seconds


class Peak:
    """Reads the memory of a server again and again, and keeps the largest."""

    def __init__(self, server):
        self.server, self.most, self.done = server, 0, threading.Event()
        self.thread = threading.Thread(target=self.watch)
        self.thread.start()

    def watch(self):
        while not self.done.is_set():
            self.most = max(self.most, self.server.memory())
            self.done.wait(0.1)

    def end(self):
        self.done.set()
        self.thread.join()
        return self.most


def load(generator, server, scenario, connections, warmup, seconds):
    command = [generator, "-p", str(server.port), "-s", scenario, "-c", str(connections),
               "-w", str(warmup), "-d", str(seconds), "-t", str(THREADS)]
    process = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, text=True)
    running.append(process)
    peak = Peak(server)
    try:
        if process.stdout.readline() != "start\n":
            sys.exit(f"{server.name}, {scenario}: the load generator has failed")
        before = server.processor()
        process.stdout.readline()
        used = server.processor() - before
        result = json.loads(process.stdout.readline())
        process.wait(timeout=30)
    finally:
        most = peak.end()
    running.remove(process)
    if server.process.poll() is not None:
        sys.exit(f"{server.name}, {scenario}: the server has ended with {server.process.returncode}")
    result["server processor"] = used / max(result["requests"], 1) * 1e6
    result["memory"] = most
    return result


def check(servers):
    answers = {}
    for server in servers:
        server.open()
        answers[server.name] = [ask(server.port, *one) for one in CHECKS]
        server.close()
    first = next(iter(answers))
    for name, found in answers.items():
        for one, expected, got in zip(CHECKS, answers[first], found):
            if expected != got:
                sys.exit(f"{one[0]} {one[1]}: {first} answers {expected}, but {name} answers {got}")


def libraries(path):
    """The file and all libraries that it needs and that don't come with the system."""
    found, left = set(), [os.path.realpath(path)]
    while left:
        one = left.pop()
        if one in found:
            continue
        found.add(one)
        if sys.platform == "darwin":
            lines = programs.output("otool", "-L", one).splitlines()[1:]
            names = [line.split(" (")[0].strip() for line in lines]
        else:
            lines = programs.output("ldd", one).splitlines()
            names = [line.split("=>")[1].split("(")[0].strip() for line in lines if "=> /" in line]
        for name in names:
            for start_of, folders in [("@rpath/", ["../lib", "."]), ("@loader_path/", ["."])]:
                if name.startswith(start_of):
                    tries = [os.path.join(os.path.dirname(one), f, name[len(start_of):]) for f in folders]
                    name = next((t for t in tries if os.path.exists(t)), name)
            if not name.startswith(("/usr/lib/", "/System/", "/lib/", "/lib64/", "@")) and os.path.exists(name):
                left.append(os.path.realpath(name))
    return found


def size(paths):
    return sum(os.path.getsize(path) for path in paths) / 1e6


def tree(folder):
    return [os.path.join(at, name) for at, _, names in os.walk(folder) for name in names
            if not os.path.islink(os.path.join(at, name))]


def prepare(folder, jez, java_options):
    """Builds all, and returns the servers, what each has to be shipped with, and the load generator."""
    generator = os.path.join(folder, "load")
    subprocess.run(["clang", "-O2", "-pthread", "-o", generator, os.path.join(HERE, "load.c")], check=True)
    source = os.path.join(HERE, "server.jez")
    shutil.copy(source, folder)
    if jez:
        environment = {**programs.CLEAN, "JEZ_SERVER": "off"}
        subprocess.run([os.path.abspath(jez), "build", "--release", "server.jez"], cwd=folder, env=environment, check=True)
        program = os.path.join(folder, "server")
    else:
        installed = os.path.join(folder, "compiler")
        program = programs.Compiler(installed).build(os.path.join(folder, "server.jez"), folder, "--release")
    cargo = os.path.join(folder, "cargo")
    subprocess.run(["cargo", "build", "--release", "--locked", "--quiet", "--target-dir", cargo], cwd=os.path.join(HERE, "rust"), check=True)
    rust = os.path.join(cargo, "release", "server")
    go = os.path.join(folder, "server-go")
    subprocess.run(["go", "build", "-o", go, "server.go"], cwd=HERE, check=True)
    classes = os.path.join(folder, "classes")
    subprocess.run(["javac", "-d", classes, os.path.join(HERE, "Server.java")], check=True)
    runtime = os.path.join(folder, "runtime")
    subprocess.run(["jlink", "--add-modules", "java.base,jdk.httpserver", "--strip-debug", "--no-header-files",
                    "--no-man-pages", "--output", runtime], check=True)
    node = shutil.which("node")
    script = os.path.join(HERE, "server.js")
    servers = [
        Server("jez", [program]),
        Server("Rust", [rust]),
        Server("Go", [go]),
        # Without 'nodelay', answers wait 40 ms for the other side. With only 200 idle
        # connections, as the default is, the server would close some of 512.
        Server("Java", ["java", "-Dsun.net.httpserver.nodelay=true", "-Dsun.net.httpserver.maxIdleConnections=10000",
                        *java_options, "-cp", classes, "Server"]),
        Server("Node", [node, script]),
    ]
    shipped = {
        "jez": size(libraries(program)),
        "Rust": size(libraries(rust)),
        "Go": size(libraries(go)),
        "Java": size(tree(runtime) + tree(classes)),
        "Node": size([*libraries(node), script]),
    }
    return servers, shipped, generator


def versions(servers, turn):
    return servers if turn % 2 == 0 else servers[::-1]


def measure(servers, generator, turns, warmup, seconds, starts):
    found = {server.name: {"start": [], "rest": [], "runs": {}} for server in servers}
    for turn in range(starts):
        for server in versions(servers, turn):
            found[server.name]["start"].append(server.open())
            time.sleep(0.5)
            found[server.name]["rest"].append(server.memory())
            server.close()
    for server in servers:
        server.port = free_port()
        server.open()
        # So that none of them is measured cold.
        load(generator, server, "mix", 64, 0, 3 * seconds)
    for scenario in SCENARIOS:
        for connections in CONNECTIONS:
            key = f"{scenario} {connections}"
            print(".", end="", flush=True, file=sys.stderr)
            for turn in range(turns):
                for server in versions(servers, turn):
                    result = load(generator, server, scenario, connections, warmup, seconds)
                    found[server.name]["runs"].setdefault(key, []).append(result)
    print(file=sys.stderr)
    time.sleep(PAUSE)
    for server in servers:
        found[server.name]["after"] = server.memory()
        server.close()
    return found


def report(servers, shipped, found):
    def middle(runs, name):
        return statistics.median(run[name] for run in runs)

    names = [server.name for server in servers]
    errors = busy = 0
    for scenario, description in SCENARIOS.items():
        print(f"\n{description}")
        print(f"{'':8}{'connections':>12}{'requests/s':>12}{'p50':>9}{'p99':>9}{'p99.9':>9}{'processor':>11}{'load busy':>11}")
        for connections in CONNECTIONS:
            for name in names:
                runs = found[name]["runs"][f"{scenario} {connections}"]
                wrong = sum(run["errors"] + (run["requests"] == 0) for run in runs)
                errors += wrong
                busiest = middle(runs, "busiest")
                busy = max(busy, busiest)
                print(f"{name:8}{connections:>12}{middle(runs, 'rate'):>12.0f}{middle(runs, 'p50'):>6.0f} us{middle(runs, 'p99'):>6.0f} us"
                      f"{middle(runs, 'p999'):>6.0f} us{middle(runs, 'server processor'):>8.1f} us{busiest * 100:>10.0f}%"
                      + (f"  {wrong} errors" if wrong else ""))
    print(f"\n{'':8}{'shipped':>10}{'start':>10}{'at rest':>10}" + "".join(f"{f'peak {c}':>10}" for c in CONNECTIONS) + f"{'after':>10}")
    for name in names:
        one = found[name]
        peaks = [max(run["memory"] for key, runs in one["runs"].items() if key.endswith(f" {c}") for run in runs) for c in CONNECTIONS]
        print(f"{name:8}{shipped[name]:>7.1f} MB{statistics.median(one['start']):>7.0f} ms{statistics.median(one['rest']):>7.1f} MB"
              + "".join(f"{peak:>7.0f} MB" for peak in peaks) + f"{one['after']:>7.0f} MB")
    print(f"\nerrors: {errors}, busiest thread of the load generator: at most {busy * 100:.0f}% of a core")
    if busy > 0.9:
        print("The load generator may have been the limit where 'load busy' is near 100%.")
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--quick", action="store_true")
    parser.add_argument("--raw", metavar="FILE")
    parser.add_argument("--jez", metavar="COMPILER", help="an installed compiler, instead of the one of this repository")
    parser.add_argument("--java-option", action="append", default=[], metavar="OPTION", help="such as --java-option=-Xmx64m")
    options = parser.parse_args()
    turns, warmup, seconds, starts = (1, 0.2, 0.4, 1) if options.quick else (3, 0.3, 0.8, 5)
    atexit.register(stop_all)
    # SIGTERM ends the program as Ctrl-C does, so that the servers are stopped.
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(1))
    around = programs.surroundings()
    around["node"] = programs.output("node", "--version").strip()
    if options.java_option:
        around["java options"] = options.java_option
    print(", ".join(f"{name}: {value}" for name, value in around.items()), end="\n\n")
    if around["load"] > os.cpu_count() / 4:
        print("Warning: the computer is busy, so the numbers will be worse and vary more.\n")
    with tempfile.TemporaryDirectory() as folder:
        try:
            servers, shipped, generator = prepare(folder, options.jez, options.java_option)
            check(servers)
            samples = measure(servers, generator, turns, warmup, seconds, starts)
        finally:
            stop_all()
    errors = report(servers, shipped, samples)
    around["load after"] = round(os.getloadavg()[0], 1)
    if options.raw:
        with open(options.raw, "w") as file:
            json.dump({"surroundings": around, "shipped": shipped, "samples": samples}, file)
    if errors:
        sys.exit("some answers were wrong, or connections ended")


if __name__ == "__main__":
    main()
