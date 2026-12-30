# Publishing a version

The compiler and the extensions of the editors have the same version. A tag makes a [release](https://github.com/jez-lang/jez/releases) with the files to download, and sends them to the stores that are set up.

```bash
python3 tools/version.py 0.7.0   # writes the version into all files
```

Then write what is new into the four files `CHANGELOG.md` that it names, commit, and wait until CI is green on `main`:

```bash
git tag v0.7.0 && git push origin v0.7.0
```

A published version can't change. If something is wrong with it, publish another one.

The release has the archive for all systems, and packages for Debian, Ubuntu and Fedora that `tools/linux.sh` makes from it. `tools/bundle.sh` makes the packages with Java inside, one for each system, and the installer for Windows, which `tools/jez.iss` describes. `jez.json` is for Scoop, and `install.sh` for macOS and Linux. `.github/workflows/archive.yml` installs them on clean systems first. If one of them fails, there is no release.

## The stores

`.github/workflows/release.yml` only uses the stores that the variable `STORES` names, in **Settings | Secrets and variables | Actions | Variables** of the repository. With all of them it is `vscode openvsx jetbrains homebrew`. Each needs this once:

| Store | What to do before adding it to `STORES` |
| --- | --- |
| `vscode` | Create the publisher `jez-lang` at the [Visual Studio Marketplace](https://marketplace.visualstudio.com/manage). Under **Trusted Publishing**, add a policy with the owner `jez-lang`, the repository `jez`, the workflow `release.yml` and no environment. |
| `openvsx`, for VSCodium, Cursor and others | Sign in at [Open VSX](https://open-vsx.org), sign its agreement in the profile, and create a token. Run `npx ovsx create-namespace jez-lang -p <token>`, and save the token as the secret `OVSX_TOKEN`. The owner of a [claimed](https://github.com/eclipse/openvsx/wiki/Namespace-Access) namespace can add a trusted publisher instead, and needs no secret. |
| `jetbrains` | Create a vendor at the [JetBrains Marketplace](https://plugins.jetbrains.com), and upload `jez-intellij-….zip` of a release by hand. JetBrains looks at it, which takes some days. Then create a token under **My Tokens**, and save it as the secret `JETBRAINS_TOKEN`. |
| `homebrew` | Create the repository `jez-lang/homebrew-tap` with a file in it. Make a key with `ssh-keygen -t ed25519 -N "" -f tap-key`. Add `tap-key.pub` there under **Settings \| Deploy keys** with write access, and save the text of `tap-key` as the secret `HOMEBREW_KEY` here. Then delete both files. Then `brew install jez-lang/tap/jez` works. |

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
version = "0.7.0"
```

For a new version, check out its tag in `extensions/jez`, and change `version`. Zed only takes extensions with certain licenses, and the MPL isn't one of them, so `editors/zed` has the Apache License 2.0.
