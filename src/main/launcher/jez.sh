#!/bin/sh
# Starts the jez compiler. 'sbt install' fills in the folder.
library='@library@'

java=java
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then java="$JAVA_HOME/bin/java"; fi
if ! command -v "$java" > /dev/null; then
  echo "jez needs Java 17 or newer" >&2
  exit 1
fi

# The language server runs for hours, so for it Java makes faster code. The compiler is done before that would help.
if [ "$1" = lsp ]; then level=4; else level=1; fi

# Java keeps what it has loaded in 'jez.jsa', so that the next start is faster. Older ones can't do that.
exec "$java" -XX:+IgnoreUnrecognizedVMOptions -XX:+AutoCreateSharedArchive "-XX:SharedArchiveFile=$library/jez.jsa" \
  -Xlog:disable -XX:TieredStopAtLevel=$level -XX:+UseSerialGC -cp "$library/*" jez.Main "$@"
