#!/bin/sh
# Adds packages to the folder that apt and dnf download jez from, and signs it:
#
#   tools/repository.sh site jez_0.8.0_all.deb jez-0.8.0-1.noarch.rpm
#
# It keeps the three newest versions. It needs Debian or Ubuntu with `apt-utils`, `createrepo-c` and `rpm`,
# and one secret key in the keyring of `gpg`. `JEZ_PAGES` is the address of the folder, if it isn't the usual one.
set -eu
site=$1 deb=$2 rpm=$3
pages=${JEZ_PAGES:-https://jez-lang.github.io/packages}

key=$(gpg --batch --list-secret-keys --with-colons | awk -F: '$1 == "sec" { wanted = 1 } $1 == "fpr" && wanted { print $10; wanted = 0 }')
case $key in
  "") echo "gpg has no secret key to sign with" >&2; exit 1 ;;
  *[!0-9A-F]*) echo "gpg has more than one secret key" >&2; exit 1 ;;
esac
sign() { gpg --batch --yes --local-user "$key" --digest-algo SHA512 "$@"; }
# Removes all but the three newest of these files
prune() { printf '%s\n' "$@" | sort -V | head -n -3 | while read -r old; do rm "$old"; done; }

mkdir -p "$site/deb" "$site/rpm"
cp "$deb" "$site/deb/"
cp "$rpm" "$site/rpm/"
cd "$site"
rpmsign --define "_gpg_name $key" --define "_gpg_digest_algo sha512" --addsign "rpm/$(basename "$rpm")"
prune deb/*.deb
prune rpm/*.rpm
gpg --batch --armor --export "$key" > jez.asc

(
  cd deb
  rm -f Packages* Release* InRelease
  apt-ftparchive packages . > ../Packages.new
  mv ../Packages.new Packages
  gzip -9nk Packages
  # Not into the folder at once, or the file would name itself.
  apt-ftparchive -o APT::FTPArchive::Release::Origin=jez -o APT::FTPArchive::Release::Label=jez \
    -o APT::FTPArchive::Release::Suite=stable release . > ../Release.new
  mv ../Release.new Release
  sign --clearsign --output InRelease Release
  sign --armor --detach-sign --output Release.gpg Release
)

rm -rf rpm/repodata
createrepo_c --quiet rpm
sign --armor --detach-sign --output rpm/repodata/repomd.xml.asc rpm/repodata/repomd.xml
cat > rpm/jez.repo << END
[jez]
name=jez
baseurl=$pages/rpm
enabled=1
gpgcheck=1
repo_gpgcheck=1
gpgkey=$pages/jez.asc
END

touch .nojekyll # GitHub Pages takes the files as they are
cat > index.html << END
<!doctype html>
<title>Packages of jez</title>
<p>apt and dnf download <a href="https://jez-lang.github.io/jez/start/first-program/">jez</a> from here.
END
