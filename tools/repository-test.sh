#!/bin/sh
# Installs and updates jez from a repository, in a container of Debian, Ubuntu or Fedora:
#
#   repository-test.sh /site http://localhost:8000/current
#
# /site/current is a link that this changes from `old` to `new`, and then to `forged`, which has a wrong signature.
set -eu
site=$1 pages=$2
fail() { echo "failed: $1" >&2; exit 1; }
use() { ln -sfn "$1" "$site/current"; }
use old

if command -v apt-get > /dev/null; then
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -q
  apt-get install -qy curl ca-certificates > /dev/null
  # As in docs/src/content/docs/start/first-program.md
  curl -fsSL "$pages/jez.asc" -o /etc/apt/keyrings/jez.asc
  echo "deb [signed-by=/etc/apt/keyrings/jez.asc] $pages/deb ./" > /etc/apt/sources.list.d/jez.list
  installed() { dpkg-query -W -f '${Version}' jez; }
  # Unlike apt, apt-get only warns about a repository that it can't use.
  refresh() { apt-get update -q -o APT::Update::Error-Mode=any; }
  refresh
  apt-get install -qy jez > /dev/null
  known() { apt-cache policy jez; }
  upgrade() { refresh && apt-get install -qy --only-upgrade jez > /dev/null; }
else
  curl -fsSL "$pages/rpm/jez.repo" -o /etc/yum.repos.d/jez.repo
  installed() { rpm -q --qf '%{VERSION}' jez; }
  # By default, dnf can go on without a repository that it can't use.
  refresh() { dnf -y --refresh --repo jez --setopt=jez.skip_if_unavailable=0 makecache; }
  known() { dnf list --showduplicates jez; }
  dnf install -qy jez
  upgrade() { dnf upgrade -qy --refresh jez; }
fi

[ "$(installed)" = 0.0.1 ] || fail "expected 0.0.1, found $(installed)"
use new
upgrade
[ "$(installed)" != 0.0.1 ] || { known | sed 's/^/failed: /' >&2; fail "the update didn't arrive"; }
[ "$(jez version)" = "jez $(installed)" ] || fail "jez says '$(jez version)', but $(installed) is installed"
use forged
if refresh > /tmp/refresh.log 2>&1; then fail "a repository with a wrong signature was accepted"; fi
grep -qi signature /tmp/refresh.log || { cat /tmp/refresh.log >&2; fail "it was refused for another reason"; }
echo "$(installed) works here"
