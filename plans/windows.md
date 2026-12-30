# Windows

jez as a native program on Windows, which makes native programs. WSL isn't part of this: it is Linux, and needs nothing from us.

The parser, the types and the optimizer hardly depend on the system. The work is in the C runtime, where 8 files with about 5,900 of 18,000 lines use functions of macOS and Linux, and in how the generated code calls C.

## Decisions

| Question | Proposal |
| --- | --- |
| Which tools compile? | `clang` with MinGW-w64, target `x86_64-w64-windows-gnu`. It has `pthread`, `dirent` and most other functions that the runtime uses. The `clang` of Visual Studio has none of them, and the runtime would need two versions of much more code. |
| Where does `clang` come from? | [llvm-mingw](https://github.com/mstorsjo/llvm-mingw): one folder with the compiler, the linker and the libraries. The compiler looks for it on the `PATH`, and says how to get it if it is missing. |
| Which processors? | x86-64 first. ARM once everything else works, because its rules for calls and its `jez_switch` are separate work. |
| Which versions? | Windows 10 from version 1803, and Windows 11 |
| Paths | `/` and `\` both work in what a program gets. jez prints and gives back `/`, so that programs and tests are the same everywhere. |
| Texts | UTF-8 in jez, UTF-16 in calls to Windows. The end of a line stays `\n`: files are always opened as binary. |
| Where to test | `windows-latest` in GitHub Actions. `.github/workflows/windows.yml` runs for the branch `windows`. With llvm-mingw for macOS and `-Dos.name=Windows`, the compiler on a Mac also makes programs for Windows. |

Stages 1 to 3 are done: the compiler, the language with its collections, files, input, time and random numbers. `windows.c` has what the runtime needs from the system, and `Compiler.missingOnWindows` refuses programs that need more. A `Dataset` works on one thread.

## Stages

| Stage | What | Done when |
| --- | --- | --- |
| 4 | Threads: `jez_switch`, stacks, `Future`, `Shared`, `Channel`, `Scope`, `parallel` | `FutureSuite`, `ThreadSuite`, `ScopeSuite`, `DatasetWorkersSuite` pass, also 100 times in a row |
| 5 | Network and https | `NetSuite`, `HttpSuite`, `SocketSuite`, `TlsSuite` pass, and the speed of a small server is measured |
| 6 | Processes, and a clean end with Ctrl+C | `ProcessSuite` and `ServerSuite` pass |
| 7 | Packages: `sqlite`, `postgres`, `mysql`, `redis`, `pubsub`, `protobuf` and `avro` first, then those with libraries of others | Their suites pass. A package that doesn't work yet says so when it is added. |
| 8 | Editors, `winget` and Scoop, the documentation, and the job in CI for each pull request | Somebody without knowledge of jez installs it and runs a program with only the documentation |

Stages 5 and 6 don't depend on each other. ARM comes after stage 8.

## What each part needs

- **`jez_switch`.** Windows keeps more registers than Linux: also `rdi`, `rsi` and `xmm6` to `xmm15`. The limits of the stack in the thread's block (TIB) have to change with each switch, or Windows ends the program when the stack grows.
- **Stacks.** `mmap` with `MAP_NORESERVE` becomes `VirtualAlloc`, which reserves the whole stack and only commits what is used, with a guard page.
- **Waiting for the network.** `kqueue` and `epoll` say when a connection is ready, while Windows says when work is done. [wepoll](https://github.com/piscisaureus/wepoll) shows how to get the first from the second, so `futures.c` keeps its structure. A socket isn't a file there, so `read`, `write` and `close` need their own versions.
- **https.** OpenSSL 3 is usually missing. Look for its DLLs next to the program and on the `PATH`, and say how to get it. SChannel would need no installation, but is a second implementation of `tls.c`. Decide this after stage 5 with what users say.
- **Processes.** `CreateProcessW` takes one line instead of a list, so arguments need the quoting that `CommandLineToArgvW` reads. A job object ends all child processes together. There is no `SIGTERM`, so a polite end only works with Ctrl+Break.
- **The console.** What somebody types comes from `ReadConsoleW`. No test covers that, so it needs a look by hand.
- **An open file.** `MoveFileExW` can't replace a file that another program has open, which works on Linux. `FILE_RENAME_FLAG_POSIX_SEMANTICS` could do it.
