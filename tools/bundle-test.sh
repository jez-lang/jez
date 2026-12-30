#!/bin/sh
# Tries a package of tools/bundle.sh, or a folder where one is installed, as somebody without Java does. On Windows,
# there is no clang either: tools/bundle-test.sh <package or folder> <version>
set -eu
package=$1 version=$2
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
case $package in
  *.zip) /c/Windows/System32/tar.exe -xf "$(cygpath -w "$package")" -C "$(cygpath -w "$work")"; home=$work/jez-$version ;;
  *.tar.gz) tar -xzf "$package" -C "$work"; home=$work/jez-$version ;;
  *) home=$package ;;
esac

unset JAVA_HOME
export JEZ_CACHE="$work/a cache"
case $(uname -s) in
  MINGW* | MSYS*) PATH=/usr/bin:/c/Windows/System32; JEZ_CACHE=$(cygpath -w "$JEZ_CACHE") ;;
  *) PATH=/usr/bin:/bin; ;;
esac
export PATH
if [ -d "$home/clang" ] && command -v clang; then echo "failed: there is another clang" >&2; exit 1; fi
jez() { "$home/bin/jez" "$@"; }
expect() {
  found=$(printf '%s' "$1" | tr -d '\r')
  if [ "$found" != "$2" ]; then echo "failed: expected '$2', found '$found'" >&2; exit 1; fi
}

expect "$(jez version)" "jez $version"
mkdir "$work/a folder"
cd "$work/a folder"
printf 'import jez.time.*\nfn main(): Unit = {\n  vl work = Future { 1 + 1 }\n  print("Hello, ${work.await()} ${90min}")\n}\n' > hello.jez
expect "$(jez run hello.jez)" "Hello, 2 PT1H30M"
expect "$(jez run --release hello.jez)" "Hello, 2 PT1H30M"
printf 'fn main(): Unit = print(1 +)\n' > wrong.jez
if jez build wrong.jez > /dev/null 2>&1; then echo "failed: a wrong program had no error" >&2; exit 1; fi
jez new shop
(cd shop && jez check && jez run)
# A package with much C code of its own
if [ -n "${JEZ_SOURCES:-}" ]; then
  cp -R "$JEZ_SOURCES/packages/sqlite" sqlite
  (cd sqlite && jez test)
fi
echo "jez $version works here"
