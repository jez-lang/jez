#!/bin/sh
# Installs jez for one person on macOS or Linux, or updates it:
#
#   curl -fsSL https://github.com/jez-lang/jez/releases/latest/download/install.sh | sh
#
# It needs no administrator, and no Java. It writes only the folder ~/.local/share/jez and the link ~/.local/bin/jez.
# JEZ_VERSION chooses a version, and JEZ_FROM another place for the files.
set -eu

fail() { echo "$1" >&2; exit 1; }

# All of it is in a function, so that a download that breaks off runs nothing.
install() {
  releases=https://github.com/jez-lang/jez/releases
  case $(uname -s) in
    Darwin) system=macos ;;
    Linux) system=linux ;;
    *) fail "this is for macOS and Linux. $releases has an installer for Windows" ;;
  esac
  case $(uname -m) in
    arm64 | aarch64) processor=arm64 ;;
    x86_64 | amd64) processor=x64 ;;
    *) fail "there is no jez for the processor $(uname -m)" ;;
  esac
  if [ "$system" = linux ] && ls /lib/ld-musl-* > /dev/null 2>&1; then fail "jez needs a Linux with glibc, and this one has musl"; fi
  for tool in curl tar; do command -v "$tool" > /dev/null || fail "this needs $tool"; done

  version=${JEZ_VERSION:-}
  if [ -z "$version" ]; then
    # The newest release has its version at the end of its address.
    address=$(curl -fsSL -o /dev/null -w '%{url_effective}' "$releases/latest")
    version=${address##*/v}
  fi
  from=${JEZ_FROM:-$releases/download/v$version}
  file=jez-$version-$system-$processor.tar.gz
  place=$HOME/.local/share/jez
  link=$HOME/.local/bin/jez
  if [ -e "$place" ] && [ ! -x "$place/bin/jez" ]; then fail "$place is there already, but it isn't a jez"; fi
  if [ -e "$link" ] && [ "$(readlink "$link" || true)" != "$place/bin/jez" ]; then fail "$link is there already, from another installation. Remove it first"; fi

  mkdir -p "$HOME/.local/share" "$HOME/.local/bin"
  work=$(mktemp -d "$HOME/.local/share/jez-new-XXXXXX")
  trap 'rm -rf "$work"' EXIT
  echo "downloading jez $version"
  curl -fsSL "$from/$file" -o "$work/$file"
  curl -fsSL "$from/SHA256SUMS" -o "$work/SHA256SUMS"
  expected=$(awk -v file="$file" '$2 == file { print $1 }' "$work/SHA256SUMS")
  if command -v sha256sum > /dev/null; then found=$(sha256sum "$work/$file"); else found=$(shasum -a 256 "$work/$file"); fi
  [ -n "$expected" ] && [ "${found%% *}" = "$expected" ] || fail "the file has another checksum than the release says"
  tar -xzf "$work/$file" -C "$work"
  rm -rf "$place"
  mv "$work/jez-$version" "$place"
  ln -sf "$place/bin/jez" "$link"
  echo "installed $("$link" version) in $place"

  if [ "$system" = macos ]; then
    # Without the tools, /usr/bin/clang is there too, but only asks for them.
    xcode-select -p > /dev/null 2>&1 || echo "jez also needs clang. This installs it: xcode-select --install"
  elif ! ls /usr/bin/clang* > /dev/null 2>&1 && ! command -v clang > /dev/null; then
    echo "jez also needs clang 15 or newer. The package manager of your system has it, for example: sudo apt install clang"
  fi
  case :$PATH: in *":$HOME/.local/bin:"*) ;; *) echo "$HOME/.local/bin isn't on your PATH yet. Add this to the file that your shell reads at its start: export PATH=\"\$HOME/.local/bin:\$PATH\"" ;; esac
}

install
