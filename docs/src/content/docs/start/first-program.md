---
title: Your first program
description: Install the compiler, then compile and run a jez program.
---

To try jez first, use the [playground](/docs/playground/), which needs nothing but a browser.

## What you need

- macOS, Linux with glibc, or Windows 10 or 11 for a [preview](#windows)
- On macOS and Linux, `clang` 15 or newer. On macOS, `xcode-select --install` installs it. On Linux, it comes from the package manager, and jez also finds one with its number in the name, such as `clang-15`, if `clang` is older.

The installers below bring all the rest.

## Install it

### Homebrew, on macOS and Linux

```sh
brew install jez-lang/tap/jez
jez version
```

This also installs Java and OpenSSL, which programs with https need. On macOS, `clang` comes from the Command Line Tools: `xcode-select --install`. `brew upgrade jez` updates jez, and `brew uninstall jez` removes it.

### Debian and Ubuntu

For Debian 12, Ubuntu 22.04 and newer. The first two lines tell `apt` where jez is, and which key its packages are signed with:

```sh
sudo curl -fsSL https://jez-lang.github.io/packages/jez.asc -o /etc/apt/keyrings/jez.asc
echo "deb [signed-by=/etc/apt/keyrings/jez.asc] https://jez-lang.github.io/packages/deb ./" | sudo tee /etc/apt/sources.list.d/jez.list
sudo apt update && sudo apt install jez
```

This also installs Java and `clang`. New versions come with the updates of the system, and `sudo apt remove jez` removes jez.

### Fedora

```sh
sudo curl -fsSL https://jez-lang.github.io/packages/rpm/jez.repo -o /etc/yum.repos.d/jez.repo
sudo dnf install jez
```

This also installs Java and `clang`. `dnf` asks once whether to trust the key of the packages. New versions come with the updates of the system, and `sudo dnf remove jez` removes jez.

Each of the [releases](https://github.com/jez-lang/jez/releases) also has both packages as files.

### Nix

```sh
nix run github:jez-lang/jez -- run fib.jez
nix profile install github:jez-lang/jez
```

The first line runs a program without installing anything, and the second one installs the `jez` command. Both need [flakes](https://wiki.nixos.org/wiki/Flakes), and bring Java, `clang` and OpenSSL.

### All other systems with macOS or Linux

```sh
curl -fsSL https://github.com/jez-lang/jez/releases/latest/download/install.sh | sh
```

This installs jez with a small Java of its own into `~/.local/share/jez`, and needs no administrator. The command is `~/.local/bin/jez`. The same line updates jez later. To remove it, delete both.

The script downloads `jez-….tar.gz` for your system from the [releases](https://github.com/jez-lang/jez/releases), such as `jez-0.9.0-linux-x64.tar.gz`. You can also unpack that one yourself, and put its folder `bin` on your `PATH`. The archive without a system in its name works everywhere, but needs Java 17 or newer.

The first program takes some seconds longer to compile, because jez keeps the compiled C code that programs share. It is in `~/Library/Caches/jez` on macOS and in `~/.cache/jez` on Linux. The variable `JEZ_CACHE` chooses another folder. You can delete it at any time.

### Windows

jez for Windows is a preview. It needs Windows 10 (from version 1803 on) or 11 with an x86-64 processor, and nothing else: Java and `clang` are inside.

Download `jez-…-windows-x64-setup.exe` from the [releases](https://github.com/jez-lang/jez/releases) and start it. It needs no administrator. Then `jez version` works in a new terminal. A newer installer updates jez, and the settings of Windows remove it. Windows can warn about the installer, because it isn't signed. **More info** and **Run anyway** start it.

[Scoop](https://scoop.sh) installs the same, in PowerShell:

```powershell
scoop install https://github.com/jez-lang/jez/releases/latest/download/jez.json
```

`scoop update jez` updates it, and `scoop uninstall jez` removes it.

If you use the archive for all systems instead, it needs Java and [llvm-mingw](https://github.com/mstorsjo/llvm-mingw) on your `PATH`. The `clang` of Visual Studio doesn't work with jez.

`jez build` makes an `.exe` that runs on its own. Paths can have `/` or `\`, and jez prints `/`. The compiled C code is in `%LOCALAPPDATA%\jez`. The language and its library are the same as on other systems, with some differences:

- https needs OpenSSL 3, which Windows doesn't have. jez takes `libssl-3-x64.dll` and `libcrypto-3-x64.dll` from the folder of the program, from the `PATH`, or from [Git for Windows](https://gitforwindows.org). It trusts the certificates that Windows trusts.
- Programs that `jez.process` starts are those of Windows. There is no `sh`, `ls` or `cat` unless something has installed them.
- Packages with libraries of others, such as `duckdb` and `compression`, need the DLLs of these next to the program or in a folder of the `PATH`. `kafka` isn't tested on Windows yet.

### Docker

The image `ghcr.io/jez-lang/jez` has jez with `clang`, Git and OpenSSL, for x86-64 and ARM. This runs a program from the current folder:

```sh
docker run --rm -v "$PWD:/work" ghcr.io/jez-lang/jez jez run fib.jez
```

`latest` is the newest version, and `ghcr.io/jez-lang/jez:0.9.0` always the same one. A finished program needs neither jez nor `clang`, so it can go into a small image:

```dockerfile title="Dockerfile"
FROM ghcr.io/jez-lang/jez AS build
COPY . /work
RUN jez build --release server.jez

FROM debian:trixie-slim
COPY --from=build /work/server /usr/local/bin/server
CMD ["server"]
```

If the program uses https, the second image also needs `openssl` and `ca-certificates`.

### From the source code

To build the compiler yourself, you also need a JDK instead of only Java, and [sbt](https://www.scala-sbt.org/):

```sh
git clone https://github.com/jez-lang/jez
cd jez
sbt install
```

This puts the `jez` command into `~/.local/bin`. If your shell doesn't find it, add that folder to your `PATH`, or choose another one: `sbt "install /some/folder"` puts the command into `/some/folder/bin`.

To update jez, run `git pull` and `sbt install` again. To remove it, delete `~/.local/bin/jez`, `~/.local/lib/jez` and the folder with the cache.

## Write and run it

Save this as `fib.jez`:

```jez title="fib.jez"
fn fib(n: Int): Int = if (n < 2) n else fib(n - 1) + fib(n - 2)

fn main(): Unit = print("fib(30) is ${fib(30)}")
```

```text title="Output"
fib(30) is 832040
```

A program starts at `main`. Run it with:

```sh
jez run fib.jez
```

## When something is wrong

The compiler shows the place of an error:

```jez
fn main(): Unit = {
  vl count = 1
  count = 2
}
```

```text title="Compiler error"
test.jez:3:3: 'count' can't be changed. Only an 'mt' can
  count = 2
  ^
```

## What comes next

- [A tour of jez](/docs/start/tour/) shows most of the language in ten minutes.
- [Coming from Scala](/docs/start/from-scala/) lists what is different.
- [Projects](/docs/start/projects/) are for everything larger than a file.
- An [editor](/docs/start/editors/) shows errors while you type.
- [Commands](/docs/reference/commands/) has everything that `jez` can do, such as starting a debugger.
