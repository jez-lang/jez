# jez

A programming language. Work in progress.

## Status

The compiler, written in Scala 3, turns a small part of jez into native executables: numbers, `Boolean`, functions, blocks, `vl` and `mt`, `if`, `while`, and `print` and `printch`, which also take written strings with values inside. The parser reads the whole decided syntax, and everything that can't run yet is reported as "can't be compiled yet".

A source file goes through these steps, joined together in `src/main/scala/jez/Compiler.scala`:

- `jez/syntax`: the lexer and the parser, which build the syntax tree
- `jez/typed`: looks up names and checks types
- `jez/lower`: turns jez's rules, such as those for overflow, into machine operations
- `jez/core`: the internal program tree and a check that it is well formed
- `jez/llvm`: LLVM text output and the call to `clang`

`src/main/resources/jez/runtime.c` is linked into every program. It prints numbers and stops the program on an error.

## Build

You need JDK 17 or newer, [sbt](https://www.scala-sbt.org/) and `clang` on your `PATH`.

```
sbt test
```

The tests parse the language document's examples, and compile programs to native executables and run them.

## Use

```
fn fib(n: Int): Int = if (n < 2) n else fib(n - 1) + fib(n - 2)

fn main(): Unit = print("fib(30) is ${fib(30)}")
```

With this in `fib.jez`:

```
sbt "run run fib.jez"               # compile and run
sbt "run build --release fib.jez"   # write the executable `fib`
sbt "run tree fib.jez"              # print the syntax tree
```

Without `--release`, a whole number that gets too big stops the program. With it, the number wraps around.
