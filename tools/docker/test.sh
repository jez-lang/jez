#!/bin/sh
# Tries an image of jez: tools/docker/test.sh <image> <version>
set -eu
image=$1 version=$2
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cp "$(dirname "$0")/hello.jez" "$work"
chmod -R a+rwX "$work"

expect() {
  if [ "$1" != "$2" ]; then echo "expected '$2', found '$1'" >&2; exit 1; fi
}
in_image() { docker run --rm -v "$work:/work" "$@"; }

expect "$(in_image "$image" jez version)" "jez $version"
in_image "$image" > /dev/null
expect "$(in_image "$image" jez run hello.jez)" "Hello, 2 PT1H30M"
# Somebody without rights over the container, as with --user in a folder of their own
in_image --user "$(id -u):$(id -g)" "$image" jez build --release hello.jez
# A program runs in an image without jez and clang.
expect "$(in_image debian:trixie-slim ./hello)" "Hello, 2 PT1H30M"
in_image --user "$(id -u):$(id -g)" "$image" sh -c "jez new shop && cd shop && jez check && jez test && jez run"
echo "jez $version works in $image"
