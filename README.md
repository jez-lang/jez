# jez

A programming language. Work in progress.

## Status

The repository holds the back half of the compiler, written in Scala 3. It takes a program as a tree built in Scala, turns it into LLVM's text format, and runs `clang` to produce a native executable. The syntax and the standard library are not designed yet, so there is no parser.

- `src/main/scala/jez/core`: the program tree and its checker
- `src/main/scala/jez/llvm`: LLVM text output and the call to `clang`
- `src/main/scala/jez/Compiler.scala`: the steps joined together

## Build

You need JDK 17 or newer, [sbt](https://www.scala-sbt.org/) and `clang` on your `PATH`.

```
sbt test
```

The tests compile small trees to native executables and run them.
