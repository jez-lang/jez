"""Makes flake.nix install the newest release of jez, or the one that is named:

  python3 tools/flake.py
  python3 tools/flake.py 0.9.0
"""

import re
import sys
import urllib.request
from pathlib import Path

flake = Path(__file__).resolve().parent.parent / "flake.nix"
releases = "https://github.com/jez-lang/jez/releases"
place = f"{releases}/download/v{sys.argv[1]}" if len(sys.argv) > 1 else f"{releases}/latest/download"

with urllib.request.urlopen(f"{place}/SHA256SUMS") as sums:
    found = re.search(r"(?m)^([0-9a-f]{64}) [ *]jez-(\d+\.\d+\.\d+)\.tar\.gz$", sums.read().decode())
if not found:
    sys.exit("SHA256SUMS doesn't name the archive for all systems")
sha256, version = found.groups()
text = flake.read_text(encoding="utf-8")
text = re.sub(r'(version = ")[^"]+', lambda old: old[1] + version, text, count=1)
text = re.sub(r'(sha256 = ")[^"]+', lambda old: old[1] + sha256, text, count=1)
flake.write_text(text, encoding="utf-8")
print(version)
