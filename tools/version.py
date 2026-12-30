"""The version of jez, which is the same for the compiler and the extensions of the editors.

  python3 tools/version.py          says which one it is, and whether all files agree
  python3 tools/version.py 0.4.0    changes it everywhere
"""

import re
import sys
from pathlib import Path

root = Path(__file__).resolve().parent.parent

# The first match in each file. What is in parentheses stays.
places = {
    "build.sbt": r'(?m)(^version := ")([^"]+)',
    "editors/vscode/package.json": r'(  "version": ")([^"]+)',
    "editors/vscode/package-lock.json": r'(  "version": ")([^"]+)',
    "editors/zed/Cargo.toml": r'(?m)(^version = ")([^"]+)',
    "editors/zed/Cargo.lock": r'(name = "jez-zed"\nversion = ")([^"]+)',
    "editors/zed/extension.toml": r'(?m)(^version = ")([^"]+)',
    "editors/intellij/resources/META-INF/plugin.xml": r"(<version>)([^<]+)",
}
changelogs = ["CHANGELOG.md", "editors/vscode/CHANGELOG.md", "editors/zed/CHANGELOG.md", "editors/intellij/CHANGELOG.md"]


def read(name):
    return (root / name).read_text(encoding="utf-8")


def write(name, text):
    (root / name).write_text(text, encoding="utf-8")


def is_described(version, name):
    return re.search(rf"(?m)^## {re.escape(version)}$", read(name)) is not None


if len(sys.argv) > 1:
    new = sys.argv[1]
    if not re.fullmatch(r"\d+\.\d+\.\d+", new):
        sys.exit(f"'{new}' isn't a version such as 0.4.0")
    for name, place in places.items():
        text, count = re.subn(place, lambda found: found[1] + new, read(name), count=1)
        if count == 0:
            sys.exit(f"{name} has no version")
        write(name, text)
    # npm writes it twice.
    lock = "editors/vscode/package-lock.json"
    write(lock, re.sub(r'("": \{\n\s+"name": "jez",\n\s+"version": ")[^"]+', lambda found: found[1] + new, read(lock), count=1))
    for name in changelogs:
        write(name, read(name).replace("\n## Next\n", f"\n## {new}\n", 1))  # what has been written since the last version
        if not is_described(new, name):
            write(name, read(name).replace("\n## ", f"\n## {new}\n\n- Nothing new here. The number follows the one of jez.\n\n## ", 1))
            print(f"write into {name} what is new")

versions = {name: re.search(place, read(name))[2] for name, place in places.items()}
version = versions["build.sbt"]
wrong = [f"{name} has {other}" for name, other in versions.items() if other != version]
wrong += [f"{name} has nothing about {version}" for name in changelogs if not is_described(version, name)]
if wrong:
    sys.exit(f"The version is {version}, but " + ", and ".join(wrong))
print(version)
