"""Shows what went wrong in a log as notes of GitHub Actions, which can be read without signing in."""
import re
import sys

sys.stdout.reconfigure(encoding="utf-8")
lines = [re.sub(r"\x1b\[[0-9;]*[A-Za-z]", "", line.rstrip()) for line in open(sys.argv[1], encoding="utf-8", errors="replace")]
wrong = re.compile(r"error[: ]|==> X|\bwarning:|undefined symbol|failed|\[error\]", re.I)
kept, until = [], -1
for i, line in enumerate(lines):
    if "==> X" in line:
        until = i + 14
    elif wrong.search(line):
        until = max(until, i + 1)
    if i <= until and line and line not in kept:
        kept.append(line[:300])
if not kept:
    kept = lines[-40:]
# Ten notes for each step, with a few thousand letters each.
text = "\n".join(kept)
for start in range(0, min(len(text), 36000), 4000):
    part = text[start:start + 4000].replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print(f"::error title=Problems {start // 4000 + 1}::{part}")
