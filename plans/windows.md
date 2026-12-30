# Windows

jez as a native program on Windows, which makes native programs. WSL isn't part of this: it is Linux, and needs nothing from us.

The parser, the types and the optimizer hardly depend on the system. The work is in the C runtime, where 8 files with about 5,900 of 18,000 lines use functions of macOS and Linux, and in how the generated code calls C.

## Decisions

| Question | Proposal |
| --- | --- |
| Which tools compile? | `clang` with MinGW-w64, target `x86_64-w64-windows-gnu`. It has `pthread`, `dirent` and most other functions that the runtime uses. The `clang` of Visual Studio has none of them, and the runtime would need two versions of much more code. |
| Where does `clang` come from? | [llvm-mingw](https://github.com/mstorsjo/llvm-mingw): one folder with the compiler, the linker and the libraries. The packages for Windows have the parts of it that jez uses. Without them, the compiler looks for it on the `PATH`, and says how to get it if it is missing. |
| Which processors? | x86-64 first. ARM once everything else works, because its rules for calls and its `jez_switch` are separate work. |
| Which versions? | Windows 10 from version 1803, and Windows 11 |
| Paths | `/` and `\` both work in what a program gets. jez prints and gives back `/`, so that programs and tests are the same everywhere. |
| Texts | UTF-8 in jez, UTF-16 in calls to Windows. The end of a line stays `\n`: files are always opened as binary. |
| Where to test | `windows-latest` in GitHub Actions. `.github/workflows/windows.yml` runs for each pull request, for `main` and for the branch `windows`. With llvm-mingw for macOS and `-Dos.name=Windows`, the compiler on a Mac also makes programs for Windows. |

Stages 1 to 7 are done: the compiler, the language and its library with threads, the network, https and other processes, and the packages. `windows.c` has what the runtime needs from the system, and `process/windows.c` starts programs.

## Stages

| Stage | What | Done when |
| --- | --- | --- |
| 8 | Editors, Scoop, the documentation, and the job in CI for each pull request | Somebody without knowledge of jez installs it and runs a program with only the documentation |

ARM comes after stage 8.

## What each part needs

- **ARM.** Its rules for calls and its `jez_switch` are separate work.
- **https.** OpenSSL 3 is usually missing, so jez takes the one of Git for Windows too. SChannel would need no installation, but is a second implementation of `tls.c`. Decide this with what users say.
- **Many connections.** All sockets of a worker are watched through one handle of the driver. [wepoll](https://github.com/piscisaureus/wepoll) uses one for 32 sockets each. Measure whether that is faster with thousands of them.
- **The console.** What somebody types comes from `ReadConsoleW`. No test covers that, so it needs a look by hand.
- **An open file.** `MoveFileExW` can't replace a file that another program has open, which works on Linux. `FILE_RENAME_FLAG_POSIX_SEMANTICS` could do it.
- **`kafka`.** It compiles, and says when librdkafka is missing. Nothing has tested it on Windows with the library and a broker.
- **jez itself in `winget`.** The installer is what it needs. Somebody with a GitHub account opens a pull request at [winget-pkgs](https://github.com/microsoft/winget-pkgs), also for each new version.
- **A signature.** Without one, Windows warns about the installer. A certificate belongs to a person or a company, and costs money each year.
