#!/bin/sh
# Tries an image of jez: tools/docker/test.sh <image> <version>
set -eu
image=$1 version=$2
work=$(mktemp -d)
step="the start"
# GitHub also shows such a line outside of the log.
trap 'status=$?; rm -rf "$work"; [ $status = 0 ] || echo "::error::the image failed at: $step"' EXIT
cp "$(dirname "$0")/hello.jez" "$work"
chmod -R a+rwX "$work"

expect() {
  if [ "$1" != "$2" ]; then step="$step, with '$1' instead of '$2'"; exit 1; fi
}
in_image() { docker run --rm -v "$work:/work" --workdir /work "$@"; }

step="jez version"
expect "$(in_image "$image" jez version)" "jez $version"
step="the usual command"
in_image "$image" > /dev/null
step="jez run"
expect "$(in_image "$image" jez run hello.jez)" "Hello, 2 PT1H30M"
# Somebody without rights over the container, as with --user in a folder of their own
step="jez build without rights"
in_image --user "$(id -u):$(id -g)" "$image" jez build --release hello.jez
# A program runs in an image without jez and clang.
step="the program without jez"
expect "$(in_image debian:trixie-slim ./hello)" "Hello, 2 PT1H30M"
step="a new project"
in_image --user "$(id -u):$(id -g)" "$image" sh -c "jez new shop && cd shop && jez check && jez run"
echo "jez $version works in $image"
