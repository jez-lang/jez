"""Compiles the runtime on its own, and shows all mistakes that clang finds. For work on jez for Windows."""
import pathlib
import re
import subprocess
import sys

here = pathlib.Path(__file__).resolve().parent.parent
folder = here / "src/main/resources/jez"
scala = (here / "src/main/scala/jez/llvm/Clang.scala").read_text(encoding="utf-8")
names = ["windows.c"] + [name for name in re.findall(r'"([\w/.-]+\.c)"', scala.split("val ofSystem", 1)[1].split(".map(read)", 1)[0]) if name != "windows.c"]
names.remove("process/unix.c")
target = pathlib.Path(sys.argv[1])
target.mkdir(parents=True, exist_ok=True)

# Each file keeps its name in the messages.
text = ""
for name in ["native/jez.h", "native/jez-json.h", "native/jez-sql.h", "native/jez-c.h"] + names:
    code = re.sub(r'#include "jez[a-z-]*\.h"', "", (folder / name).read_text(encoding="utf-8"))
    text += f'#line 1 "{name}"\n{code}\n'
(target / "runtime.c").write_text(text, encoding="utf-8", newline="\n")
status = 0
for options in [[], ["-DJEZ_CHECK_MEMORY"], ["-DJEZ_THREADS"]]:
    status |= subprocess.call(["clang", "-O2", "-Wall", "-Wextra", "-ferror-limit=0", "-c", "runtime.c", "-o", "runtime.o"] + options, cwd=target)
(target / "source").mkdir(exist_ok=True)
(target / "source/zones.bin").write_bytes((folder / "time/zones.bin").read_bytes())
(target / "zones.c").write_bytes((folder / "time/zones.c").read_bytes())
status |= subprocess.call(["clang", "-O2", "-Wall", "-Wextra", "-c", "zones.c"], cwd=target)
(target / "console.c").write_bytes((folder / "repl/console.c").read_bytes())
status |= subprocess.call(["clang", "-O2", "-Wall", "-Wextra", "-static", "console.c", "-o", "console.exe"], cwd=target)
sys.exit(status)
