#!/bin/sh
# Makes the packages for Debian, Ubuntu and Fedora from the archive of a release:
#
#   tools/linux.sh target/jez-0.6.0.tar.gz target
#
# It needs `dpkg-deb` and `rpmbuild`. Both packages are for all processors, because jez only consists of jars and C code.
set -eu
archive=$1
mkdir -p "$2"
results=$(cd "$2" && pwd)
version=$(basename "$archive" .tar.gz)
version=${version#jez-}
case $version in *[!0-9.]* | '') echo "'$archive' isn't an archive such as jez-0.6.0.tar.gz" >&2; exit 1 ;; esac

summary="Compiler and tools of the jez programming language"
page=https://jez-lang.github.io/jez/
contact="jez <jez@users.noreply.github.com>"

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# The files are the same in both. The launcher finds its folder through the link.
files=$work/files
mkdir -p "$files/usr/share/jez" "$files/usr/bin" "$files/usr/share/doc/jez"
tar -xzf "$archive" -C "$files/usr/share/jez" --strip-components 1
ln -s ../share/jez/bin/jez "$files/usr/bin/jez"
cat > "$files/usr/share/doc/jez/copyright" << END
jez comes from https://github.com/jez-lang/jez

Copyright 2026 Milosz Szymczak and the contributors to jez. It has the Mozilla Public License 2.0, with an exception
for programs that are written in jez, and contains the library of Scala, which has the Apache License 2.0. The texts
are in /usr/share/jez: LICENSE, RUNTIME-EXCEPTION.md, THIRD-PARTY.md, LICENSE-scala and NOTICE-scala.
END
find "$files" -type d -exec chmod 755 {} +
find "$files" -type f -exec chmod 644 {} +
chmod 755 "$files/usr/share/jez/bin/jez"

# Debian and Ubuntu. The usual Java and clang of an older system can be too old, so others count too. jez finds `clang-15` by itself.
cp -R "$files" "$work/deb"
mkdir "$work/deb/DEBIAN"
cat > "$work/deb/DEBIAN/control" << END
Package: jez
Version: $version
Architecture: all
Maintainer: $contact
Installed-Size: $(du -sk "$files" | cut -f 1)
Depends: default-jre-headless (>= 2:1.17) | openjdk-21-jre-headless | java17-runtime-headless, clang (>= 1:15) | clang-19 | clang-15
Recommends: git, openssl
Section: devel
Priority: optional
Homepage: $page
Description: $summary
 jez has a syntax close to Scala's, and makes native programs that need no
 garbage collector. This package has the compiler, the formatter and the
 language server for editors.
END
chmod 755 "$work/deb/DEBIAN"
chmod 644 "$work/deb/DEBIAN/control"
dpkg-deb --root-owner-group --build "$work/deb" "$results/jez_${version}_all.deb"

# Fedora and its relatives
cat > "$work/jez.spec" << END
Name: jez
Version: $version
Release: 1
Summary: $summary
License: MPL-2.0 AND Apache-2.0 AND MIT
URL: $page
BuildArch: noarch
Requires: java-headless >= 1:17
Requires: clang >= 15
Recommends: git-core
Recommends: openssl-libs
AutoReqProv: no

%description
jez has a syntax close to Scala's, and makes native programs that need no
garbage collector. This package has the compiler, the formatter and the
language server for editors.

%install
mkdir -p "%{buildroot}"
cp -a "$files/." "%{buildroot}/"

%files
/usr/bin/jez
/usr/share/jez
/usr/share/doc/jez
END
# The files stay as they are: nothing in them is for one processor.
rpmbuild -bb --quiet --define "_topdir $work/rpm" --define "__os_install_post %{nil}" --define "_build_id_links none" \
  --define "_rpmdir $results" --define "_rpmfilename jez-$version-1.noarch.rpm" "$work/jez.spec"

ls -l "$results/jez_${version}_all.deb" "$results/jez-$version-1.noarch.rpm"
