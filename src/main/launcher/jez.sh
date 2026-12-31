#!/bin/sh
# Starts the jez compiler. 'sbt install' fills in the folder. In a downloaded release, it is the one next to this file's.
library='@library@'
if [ -n "$library" ]; then
  archive=$library
else
  self=$0
  while [ -L "$self" ]; do
    target=$(readlink "$self")
    case $target in /*) self=$target ;; *) self=$(dirname "$self")/$target ;; esac
  done
  library=$(cd "$(dirname "$self")/../lib" && pwd) || exit 1
  # The folder of a release can be read-only or belong to a package manager.
  if [ "$(uname)" = Darwin ]; then usual=$HOME/Library/Caches; else usual=${XDG_CACHE_HOME:-$HOME/.cache}; fi
  archive=${JEZ_CACHE:-$usual/jez}
  mkdir -p "$archive" 2> /dev/null
fi

# Some packages of jez have a small Java inside.
java=java
if [ -x "$library/../java/bin/java" ]; then java="$library/../java/bin/java"
elif [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then java="$JAVA_HOME/bin/java"; fi
if ! command -v "$java" > /dev/null; then
  echo "jez needs Java 17 or newer" >&2
  exit 1
fi

# The language server runs for hours, so for it Java makes faster code. The compiler is done before that would help.
if [ "$1" = lsp ]; then level=4; else level=1; fi

# Java keeps what it has loaded in 'jez.jsa', so that the next start is faster. Older ones can't do that.
exec "$java" -XX:+IgnoreUnrecognizedVMOptions -XX:+AutoCreateSharedArchive "-XX:SharedArchiveFile=$archive/jez.jsa" "-Djez.archive=$archive/jez.jsa" \
  -Xlog:disable -XX:TieredStopAtLevel=$level -XX:+UseSerialGC -cp "$library/*" jez.Main "$@"
