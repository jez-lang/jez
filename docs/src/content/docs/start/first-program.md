---
title: Your first program
description: Install the compiler, then compile and run a jez program.
---

## What you need

- macOS or Linux, or Windows for a [preview](#windows)
- Java 17 or newer
- `clang` 15 or newer on your `PATH`. On macOS, `xcode-select --install` installs it. On Linux, jez also finds one with its number in the name, such as `clang-15`, if `clang` is older.

## Install it

### Homebrew, on macOS and Linux

```sh
brew install jez-lang/tap/jez
jez version
```

This also installs Java and OpenSSL, which programs with https need. On macOS, `clang` comes from the Command Line Tools: `xcode-select --install`. `brew upgrade jez` updates jez, and `brew uninstall jez` removes it.

### Debian, Ubuntu and Fedora

Each of the [releases](https://github.com/jez-lang/jez/releases) has a package, which also installs Java and `clang`. Download it, and name the file with its folder, here for version 0.7.0:

```sh
sudo apt install ./jez_0.7.0_all.deb        # Debian 12, Ubuntu 22.04 and newer
sudo dnf install ./jez-0.7.0-1.noarch.rpm   # Fedora
```

To update jez, do the same with a newer release. `sudo apt remove jez` or `sudo dnf remove jez` removes it.

### All other systems with macOS or Linux

Download `jez-….tar.gz` from the [releases](https://github.com/jez-lang/jez/releases) and unpack it, for example into your home folder. Then put its folder `bin` on your `PATH`, or link to the command from a folder that is there already:

```sh
tar -xzf jez-0.7.0.tar.gz -C ~
mkdir -p ~/.local/bin
ln -sf ~/jez-0.7.0/bin/jez ~/.local/bin/jez
jez version
```

To update jez, do the same with a newer release.

The first program takes some seconds longer to compile, because jez keeps the compiled C code that programs share. It is in `~/Library/Caches/jez` on macOS and in `~/.cache/jez` on Linux. The variable `JEZ_CACHE` chooses another folder. You can delete it at any time.

### Windows

jez for Windows is a preview. It needs Windows 10 (from version 1803 on) or 11 with an x86-64 processor. [Scoop](https://scoop.sh) installs it together with Java and `clang`, in PowerShell:

```powershell
scoop bucket add java
scoop install https://github.com/jez-lang/jez/releases/latest/download/jez.json
```

Then `jez version` works in a new terminal. `scoop update jez` updates it, and `scoop uninstall jez` removes it.

Without Scoop, install Java and `clang` with `winget`, and jez by hand:

```powershell
winget install EclipseAdoptium.Temurin.21.JRE
winget install MartinStorsjo.LLVM-MinGW.UCRT
```

Then download `jez-….tar.gz` from the [releases](https://github.com/jez-lang/jez/releases), unpack it with `tar -xzf`, and put its folder `bin` on your `PATH`.

This `clang` is [llvm-mingw](https://github.com/mstorsjo/llvm-mingw), which has what it needs to make programs for Windows. Visual Studio isn't needed, and its `clang` doesn't work with jez.

`jez build` makes an `.exe` that runs on its own. Paths can have `/` or `\`, and jez prints `/`. The compiled C code is in `%LOCALAPPDATA%\jez`. The language and its library are the same as on other systems, with some differences:

- https needs OpenSSL 3, which Windows doesn't have. jez takes `libssl-3-x64.dll` and `libcrypto-3-x64.dll` from the folder of the program, from the `PATH`, or from [Git for Windows](https://gitforwindows.org). It trusts the certificates that Windows trusts.
- Programs that `jez.process` starts are those of Windows. There is no `sh`, `ls` or `cat` unless something has installed them.
- Packages with libraries of others, such as `duckdb` and `compression`, need the DLLs of these next to the program or in a folder of the `PATH`. `kafka` isn't tested on Windows yet.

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

- [A tour of jez](/jez/start/tour/) shows most of the language in one small program.
- [Coming from Scala](/jez/start/from-scala/) lists what is different.
- [Projects](/jez/start/projects/) are for everything larger than a file.
- An [editor](/jez/start/editors/) shows errors while you type.
- [Commands](/jez/reference/commands/) has everything that `jez` can do.
