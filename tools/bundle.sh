#!/bin/sh
# Makes a package of jez for one system that has all it needs inside, as far as that is possible:
#
#   JAVA_HOME=<a JDK 25> tools/bundle.sh jez-1.2.3.tar.gz <folder for the result> [<folder of llvm-mingw>]
#
# Every package has a small Java. The one for Windows also has the parts of clang and MinGW-w64 that jez uses, and
# 'jez.exe'. On macOS and Linux, clang needs the headers and libraries of the system, so it comes from there too.
# This has to run on the system that the package is for. On Windows, it needs the shell of Git.
set -eu
archive=$1
results=$(mkdir -p "$2" && cd "$2" && pwd)
name=$(basename "$archive" .tar.gz)

case $(uname -m) in arm64 | aarch64) processor=arm64 ;; x86_64) processor=x64 ;; *) echo "no package for $(uname -m)" >&2; exit 1 ;; esac
case $(uname -s) in
  Darwin) system=macos jdk=$JAVA_HOME ;;
  Linux) system=linux jdk=$JAVA_HOME ;;
  MINGW* | MSYS*) system=windows processor=x64 jdk=$(cygpath -u "$JAVA_HOME") ;;
  *) echo "no package for $(uname -s)" >&2; exit 1 ;;
esac

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
tar -xzf "$archive" -C "$work"
home=$work/$name

# The two modules that jez uses, and an archive of loaded classes, with which it starts in two thirds of the time.
# Java names classes there that aren't in these modules, which is no problem.
target=$home/java
if [ "$system" = windows ]; then target=$(cygpath -m "$target"); fi
"$jdk/bin/jlink" --add-modules java.base,jdk.unsupported --strip-debug --no-header-files --no-man-pages \
  --generate-cds-archive --compress zip-9 --output "$target" > "$work/jlink.log" 2>&1 || { cat "$work/jlink.log" >&2; exit 1; }

rm "$home/bin/jez.cmd"
# The shell of Git would take the script instead of 'jez.exe'.
if [ "$system" = windows ]; then rm "$home/bin/jez"; fi
clang='`clang` 15 or newer'
if [ "$system" = windows ]; then clang='nothing else'; fi
sed "s/needs Java 17 or newer, and .clang. 15 or newer/needs $clang/" "$home/README.md" > "$work/README.md"
printf '\nThe folder `java` is a part of [Eclipse Temurin](https://adoptium.net), whose licenses are in `java/legal`.\n' >> "$work/README.md"
if [ "$system" = windows ]; then
  printf '\nThe folder `clang` is a part of [llvm-mingw](https://github.com/mstorsjo/llvm-mingw), whose licenses are in `clang/LICENSE.TXT`.\n' >> "$work/README.md"
fi
mv "$work/README.md" "$home/README.md"

if [ "$system" != windows ]; then
  COPYFILE_DISABLE=1 tar -czf "$results/$name-$system-$processor.tar.gz" -C "$work" "$name"
  exit
fi

# jez compiles C, for this processor. So this leaves out C++, the other processors and the other tools.
from=$(cygpath -u "$3")
version=$(basename "$from"/lib/clang/*)
clang=$home/clang
mkdir -p "$clang/bin" "$clang/lib/clang/$version/lib/windows" "$clang/x86_64-w64-mingw32"
for file in clang.exe "clang-$version.exe" ld.lld.exe libLLVM-"$version".dll libclang-cpp.dll libc++.dll libunwind.dll libwinpthread-1.dll \
  mingw32-common.cfg x86_64-w64-windows-gnu.cfg; do
  cp "$from/bin/$file" "$clang/bin"
done
cp "$from/LICENSE.TXT" "$clang"
cp -R "$from/lib/clang/$version/include" "$clang/lib/clang/$version"
cp "$from/lib/clang/$version/lib/windows/libclang_rt.builtins-x86_64.a" "$clang/lib/clang/$version/lib/windows"
cp -R "$from/include" "$clang"
cp -R "$from/x86_64-w64-mingw32/lib" "$from/x86_64-w64-mingw32/share" "$clang/x86_64-w64-mingw32"
rm -rf "$clang/include/c++" "$clang"/x86_64-w64-mingw32/lib/libc++*

"$from/bin/clang.exe" -O2 -Wall -Wextra -Werror -static -s -o "$(cygpath -m "$home/bin/jez.exe")" "$(dirname "$0")/../src/main/launcher/jez.c"
mkdir "$work/bundle"
mv "$home" "$work/bundle"
(cd "$work/bundle" && 7z a -tzip -mx=9 -bso0 -bsp0 "$(cygpath -w "$results")\\$name-$system-$processor.zip" "$name")

# The installer
inno="/c/Program Files (x86)/Inno Setup 6/ISCC.exe"
if [ ! -x "$inno" ]; then choco install innosetup --yes --no-progress; fi
MSYS2_ARG_CONV_EXCL='*' "$inno" /Qp "/DVersion=${name#jez-}" "/DSource=$(cygpath -w "$work/bundle/$name")" "/DResults=$(cygpath -w "$results")" "$(cygpath -w "$(dirname "$0")/jez.iss")"
