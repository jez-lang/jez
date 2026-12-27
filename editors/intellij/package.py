"""Builds this folder into `jez.zip`, which IntelliJ IDEA can install. It needs Python, a JDK and IntelliJ IDEA itself."""

import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

folder = Path(__file__).resolve().parent
usual = "/Applications/IntelliJ IDEA.app/Contents"
home = Path(sys.argv[1] if len(sys.argv) > 1 else os.environ.get("IDEA_HOME", usual))
if (home / "Contents").is_dir():
    home = home / "Contents"
if not (home / "lib").is_dir():
    sys.exit(f"There is no IntelliJ IDEA in '{home}'. Name its folder: python3 package.py /path/to/idea")

java = os.environ.get("JAVA_HOME")
javac = str(Path(java) / "bin" / "javac") if java else shutil.which("javac")
if not javac:
    sys.exit("There is no javac. Install a JDK, at least as new as the Java of IntelliJ IDEA.")

with tempfile.TemporaryDirectory() as temporary:
    classes = Path(temporary) / "classes"
    libraries = os.pathsep.join(str(jar) for jar in sorted((home / "lib").glob("*.jar")))
    sources = [str(source) for source in sorted((folder / "src").rglob("*.java"))]
    subprocess.run([javac, "-proc:none", "-Xlint:deprecation,unchecked", "-d", str(classes), "-cp", libraries, *sources], check=True)
    shutil.copytree(folder / "resources", classes, dirs_exist_ok=True)
    jar = Path(temporary) / "jez.jar"
    with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as archive:
        for file in sorted(classes.rglob("*")):
            if file.is_file() and file.name != ".DS_Store":
                archive.write(file, file.relative_to(classes).as_posix())
    with zipfile.ZipFile(folder / "jez.zip", "w", zipfile.ZIP_DEFLATED) as archive:
        archive.write(jar, "jez/lib/jez.jar")

print(folder / "jez.zip")
