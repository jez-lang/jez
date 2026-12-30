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
| Where to test | `windows-latest` in GitHub Actions. There is no Windows computer here, so each stage needs CI from the start. |

## Stages

| Stage | What | Done when |
| --- | --- | --- |
| 1 | A job in CI with `clang` from llvm-mingw, started by hand. The compiler finds its cache folder (`%LOCALAPPDATA%\jez`), `clang` and `.exe`, and deals with `\` and drive letters. A launcher `jez.cmd`. | `jez check` and `jez format` work, and the suites without programs pass: `ParserSuite`, `TyperSuite`, `FormatterSuite` |
| 2 | Generated code and the base of the runtime: numbers, texts, collections, memory, errors | `SemanticsSuite`, `NumberSuite`, `ExactNumberSuite`, `CollectionSuite` and `PassSuite` pass in both build modes |
| 3 | Files, input, time and random numbers | `FileSuite`, `CsvSuite`, `JsonSuite`, `TimeSuite`, `RandomSuite` pass. **Useful from here on, so this is a first release, marked as a preview.** |
| 4 | Threads: `jez_switch`, stacks, `Future`, `Shared`, `Channel`, `Scope`, `parallel` | `FutureSuite`, `ThreadSuite`, `ScopeSuite`, `DatasetWorkersSuite` pass, also 100 times in a row |
| 5 | Network and https | `NetSuite`, `HttpSuite`, `SocketSuite`, `TlsSuite` pass, and the speed of a small server is measured |
| 6 | Processes, and a clean end with Ctrl+C | `ProcessSuite` and `ServerSuite` pass |
| 7 | Packages: `sqlite`, `postgres`, `mysql`, `redis`, `pubsub`, `protobuf` and `avro` first, then those with libraries of others | Their suites pass. A package that doesn't work yet says so when it is added. |
| 8 | Editors, `winget` and Scoop, the documentation, and the job in CI for each pull request | Somebody without knowledge of jez installs it and runs a program with only the documentation |

Stages 5 and 6 don't depend on each other. ARM comes after stage 8.

## What each part needs

- **Calls from generated code to C (stage 2).** This is the greatest risk, because mistakes give wrong data and no error. On Windows, structs of more than 8 bytes and `__int128` go through a pointer, and `long` has 32 bits (28 lines in the runtime use it). First a test that sends each kind of value to C and back, then everything else.
- **Weak functions.** `jez_run` and the helpers for `Half` are `weak`, which works differently in the object files of Windows. They may need `#ifdef` or a file of their own.
- **Time zones in the program.** `zones.c` includes `zones.bin` with `.incbin` in a section that has another name on Windows. The zone of the computer comes from `GetDynamicTimeZoneInformation`, and needs a table from the names of Windows to those of IANA.
- **Random numbers.** `getentropy` becomes `BCryptGenRandom`.
- **Files.** The functions with UTF-16, `MoveFileExW` to replace a file, and a clear error if another program has it open, which Linux allows. `glob`, `openat` and the rights of files have no counterpart. `/dev/stdout` keeps its meaning in jez.
- **`jez_switch`.** Windows keeps more registers than Linux: also `rdi`, `rsi` and `xmm6` to `xmm15`. The limits of the stack in the thread's block (TIB) have to change with each switch, or Windows ends the program when the stack grows.
- **Stacks.** `mmap` with `MAP_NORESERVE` becomes `VirtualAlloc`, which reserves the whole stack and only commits what is used, with a guard page.
- **Waiting for the network.** `kqueue` and `epoll` say when a connection is ready, while Windows says when work is done. [wepoll](https://github.com/piscisaureus/wepoll) shows how to get the first from the second, so `futures.c` keeps its structure. A socket isn't a file there, so `read`, `write` and `close` need their own versions.
- **https.** OpenSSL 3 is usually missing. Look for its DLLs next to the program and on the `PATH`, and say how to get it. SChannel would need no installation, but is a second implementation of `tls.c`. Decide this after stage 5 with what users say.
- **Processes.** `CreateProcessW` takes one line instead of a list, so arguments need the quoting that `CommandLineToArgvW` reads. A job object ends all child processes together. There is no `SIGTERM`, so a polite end only works with Ctrl+Break.
- **Tests.** Many expect the messages of the system, such as "No such file or directory". jez should have its own texts for the common ones.

## Answers needed before stage 1

1. **Is a preview without threads and network after stage 3 worth a release?** *Without an answer: yes, because it shows early what is wrong.*
2. **May jez download llvm-mingw itself,** as some languages do, or only say how to get it? *Without an answer: only say it.*
