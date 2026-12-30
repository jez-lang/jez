#!/bin/sh
# Installs jez from a folder with packages on a clean system, compiles a program and removes jez again.
# archive.yml runs this in containers:
#
#   docker run --rm -v "$PWD/target:/packages:ro" -v "$PWD/tools:/tools:ro" debian:12 sh /tools/linux-test.sh /packages
set -eu
folder=$1

if command -v apt-get > /dev/null; then
  package=$(ls "$folder"/jez_*_all.deb)
  version=$(basename "$package" _all.deb)
  version=${version#jez_}
  apt-get update -q
  DEBIAN_FRONTEND=noninteractive apt-get install -q -y "$package"
  remove="apt-get remove -q -y jez"
else
  package=$(ls "$folder"/jez-*.noarch.rpm)
  version=$(basename "$package" -1.noarch.rpm)
  version=${version#jez-}
  dnf install -q -y "$package" shadow-utils util-linux # the last two only for this test
  remove="dnf remove -q -y jez"
fi

expect() {
  if [ "$1" != "$2" ]; then echo "expected '$2', found '$1'" >&2; exit 1; fi
}

# A person without rights over the system uses it, in a folder of their own.
useradd -m somebody
as_somebody() { su somebody -c "cd && $1"; }
expect "$(as_somebody 'jez version')" "jez $version"
as_somebody "printf 'import jez.time.*\nfn main(): Unit = {\n  vl work = Future { 1 + 1 }\n  print(\"Hello, \${work.await()} \${90min}\")\n}\n' > hello.jez"
expect "$(as_somebody 'jez run hello.jez')" "Hello, 2 PT1H30M"
expect "$(as_somebody 'jez run --release hello.jez')" "Hello, 2 PT1H30M"
as_somebody "jez new shop > /dev/null && cd shop && jez check && jez run"

$remove
if [ -e /usr/bin/jez ] || [ -e /usr/share/jez ]; then echo "something of jez is still there" >&2; exit 1; fi
echo "jez $version works here"
