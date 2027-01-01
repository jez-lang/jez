# Publishing a version

The compiler and the extensions of the editors have the same version. A tag makes a [release](https://github.com/jez-lang/jez/releases) with the files to download, and sends them to the stores that are set up.

```bash
python3 tools/version.py 0.9.0   # writes the version into all files
```

Then write what is new into the four files `CHANGELOG.md` that it names, commit, and wait until CI is green on `main`:

```bash
git tag v0.9.0 && git push origin v0.9.0
```

A published version can't change. If something is wrong with it, publish another one.

The release has the archive for all systems, and packages for Debian, Ubuntu and Fedora that `tools/linux.sh` makes from it. `tools/bundle.sh` makes the packages with Java inside, one for each system, and the installer for Windows, which `tools/jez.iss` describes. `jez.json` is for Scoop, and `install.sh` for macOS and Linux. `.github/workflows/archive.yml` installs them on clean systems first. If one of them fails, there is no release.

## The stores

`.github/workflows/release.yml` only uses the stores that the variable `STORES` names, in **Settings | Secrets and variables | Actions | Variables** of the repository. With all of them it is `vscode openvsx jetbrains homebrew packages docker website`. Each needs this once:

| Store | What to do before adding it to `STORES` |
| --- | --- |
| `vscode` | Create the publisher `jez-lang` at the [Visual Studio Marketplace](https://marketplace.visualstudio.com/manage). Under **Trusted Publishing**, add a policy with the owner `jez-lang`, the repository `jez`, the workflow `release.yml` and no environment. |
| `openvsx`, for VSCodium, Cursor and others | Sign in at [Open VSX](https://open-vsx.org), sign its agreement in the profile, and create a token. Run `npx ovsx create-namespace jez-lang -p <token>`, and save the token as the secret `OVSX_TOKEN`. The owner of a [claimed](https://github.com/eclipse/openvsx/wiki/Namespace-Access) namespace can add a trusted publisher instead, and needs no secret. |
| `jetbrains` | Create a vendor at the [JetBrains Marketplace](https://plugins.jetbrains.com), and upload `jez-intellij-….zip` of a release by hand. JetBrains looks at it, which takes some days. Then create a token under **My Tokens**, and save it as the secret `JETBRAINS_TOKEN`. |
| `homebrew` | Create the repository `jez-lang/homebrew-tap` with a file in it. Make a key with `ssh-keygen -t ed25519 -N "" -f tap-key`. Add `tap-key.pub` there under **Settings \| Deploy keys** with write access, and save the text of `tap-key` as the secret `HOMEBREW_KEY` here. Then delete both files. Then `brew install jez-lang/tap/jez` works. |
| `packages`, for apt and dnf | See [below](#apt-and-dnf). |
| `docker`, for the image `ghcr.io/jez-lang/jez` | Start the workflow **Docker** under **Actions** with the tag of the newest release. Then make the package public: in the organization under **Packages \| jez \| Package settings \| Change visibility**. |
| `website`, for its downloads and playground | Make a key with `ssh-keygen -t ed25519 -N "" -f website-key`. Add `website-key.pub` to `jez-lang/landing-page` under **Settings \| Deploy keys** with write access, and save the text of `website-key` as the secret `WEBSITE_KEY` here. Then delete both files. |

## apt and dnf

They download jez from GitHub Pages of the repository `jez-lang/packages`. `.github/workflows/packages.yml` puts the packages of a release there with `tools/repository.sh`, which also signs them. It needs this once:

1. Create the public repository `jez-lang/packages` with a file in it.
2. Make a key that may write there, with `ssh-keygen -t ed25519 -N "" -f packages-key`. Add `packages-key.pub` there under **Settings | Deploy keys** with write access, and save the text of `packages-key` as the secret `PACKAGES_KEY` here. Then delete both files.
3. Make the key that signs the packages:

   ```bash
   export GNUPGHOME=$(mktemp -d)
   gpg --batch --passphrase "" --quick-generate-key "jez packages <jez@users.noreply.github.com>" rsa4096 sign never
   gpg --armor --export-secret-keys > signing-key.asc
   ```

   Save the text of `signing-key.asc` as the secret `PACKAGES_SIGNING_KEY` here, and keep the file in a safe place, such as a password manager. Without it, everybody who uses the packages has to set them up again. Whoever has it can sign packages as jez.
4. Start the workflow **Packages** under **Actions** with the tag of the newest release.
5. In `jez-lang/packages`, choose the branch `gh-pages` under **Settings | Pages**, if it isn't already chosen.
6. Add `packages` to `STORES`. Then each release does the rest.

The branch `gh-pages` has the three newest versions, and only ever one commit.

## Nix

`flake.nix` installs the archive of a release, so it can only name a new one afterwards. Once the release is there, commit what this changes:

```bash
python3 tools/flake.py
```

## Zed

Zed takes extensions from pull requests to [zed-industries/extensions](https://github.com/zed-industries/extensions), also for each new version. In a fork that belongs to a person, not to an organization:

```bash
git submodule add https://github.com/jez-lang/jez.git extensions/jez
```

Add this to `extensions.toml`, run `pnpm sort-extensions`, and open the pull request:

```toml
[jez]
submodule = "extensions/jez"
path = "editors/zed"
version = "0.9.0"
```

For a new version, check out its tag in `extensions/jez`, and change `version`. Zed only takes extensions with certain licenses, and the MPL isn't one of them, so `editors/zed` has the Apache License 2.0.
