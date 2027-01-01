# Installing jez with package managers

One archive works on all systems, because it only has jars and C code: `jez-….tar.gz` needs Java 17 and `clang`. The packages of package managers put the same files into place and name these two. Those for one system each have a small Java inside, and the ones for Windows also `clang`.

## Order

| Stage | For | What | Who has to do something |
| --- | --- | --- | --- |
| 1 | macOS, and Linux with Homebrew | `brew install jez-lang/tap/jez`. **Built.** Each release updates the formula. | Nobody |
| 2 | Debian, Ubuntu, Fedora | `jez_….deb` and `jez-….rpm` as files of each release, for `apt install ./jez.deb`. Both are for all processors. CI installs them in a container and runs a program. **Built.** | Nobody |
| 3 | All | `curl … \| sh` for people without a package manager. It unpacks a release into `~/.local`, checks `SHA256SUMS`, and names what is missing. **Built:** `tools/install.sh`. | Nobody |
| 4 | CI of others | `uses: jez-lang/setup-jez@v1` for GitHub Actions, in a repository of its own, and the image `ghcr.io/jez-lang/jez` for Docker. **Built:** `tools/docker` and `docker.yml`. | You: a repository, and making the image public |
| 5 | Without Java | An archive for each system with a small Java inside, made with `jlink`. Then only `clang` is missing, and on Windows nothing. **Built:** `tools/bundle.sh`, with an installer for Windows. Homebrew and the `.deb` could use it too. | Nobody |
| 6 | Arch, Nix | A `PKGBUILD` in the AUR. For Nix, `flake.nix` in this repository makes `nix run github:jez-lang/jez` work. **Built.** After each release, `tools/flake.py` updates it. | You: an account at the AUR |
| 7 | `apt update` and `dnf update` | A repository of our own on GitHub Pages, so that updates arrive by themselves. **Built:** `tools/repository.sh` and `packages.yml`. | You: a repository and two keys, as [RELEASE.md](../tools/RELEASE.md#apt-and-dnf) tells |

**Later or not:** Homebrew's own list, Debian and Fedora only take programs that are known enough or that somebody looks after there. SDKMAN needs an agreement with them. Snap and Flatpak keep programs apart from the system, which doesn't suit a compiler that starts `clang`.

## Rules

- Each package is made by `release.yml` from the archive of the release, never by hand.
- Each one is installed in CI on a clean system before the release appears, and compiles a program.
- `clang` is a dependency everywhere but on macOS, where the Command Line Tools have it.
