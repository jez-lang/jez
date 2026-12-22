# jez

A programming language. Work in progress.

## Status

The repository holds two halves of the compiler, written in Scala 3, which are not connected yet:

- The front half reads a `.jez` file into a syntax tree. It does not look up names or check types.
- The back half takes a program as a simpler tree, turns it into LLVM's text format, and runs `clang` to produce a native executable.

The parser accepts only syntax that has been decided. It rejects everything else, usually with "not part of jez yet".

- `src/main/scala/jez/syntax`: the lexer, the parser and the syntax tree
- `src/main/scala/jez/core`: the back half's program tree and its checker
- `src/main/scala/jez/llvm`: LLVM text output and the call to `clang`
- `src/main/scala/jez/Compiler.scala`: the steps of the back half joined together

## Build

You need JDK 17 or newer, [sbt](https://www.scala-sbt.org/) and `clang` on your `PATH`.

```
sbt test
```

The tests parse the language document's examples, and compile small trees to native executables and run them.

To see the tree of a source file, or its first syntax error:

```
sbt "run path/to/file.jez"
```
