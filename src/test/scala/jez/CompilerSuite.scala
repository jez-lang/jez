package jez

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import jez.core.*
import jez.core.BinaryOp.*
import jez.core.Expr.*
import jez.llvm.{Clang, ObjectCache}

/** Compiles trees to native executables and runs them. The exit status carries
  * the result, so expected values must be between 0 and 255.
  */
class CompilerSuite extends munit.FunSuite:

  // Computers of CI can be slow, and run several suites at once.
  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")

  private val executable = FunFixture[Path](
    setup = _ => Files.createTempFile("jez-test", ""),
    teardown = path => Files.deleteIfExists(path): Unit
  )

  private def testResult(name: String, expected: Int)(functions: Function*)(using munit.Location): Unit =
    executable.test(name) { path =>
      assertEquals(Compiler().compile(Program(functions.toList, "start"), path), Right(()))
      val process = ProcessBuilder(path.toString).start()
      assertEquals(process.waitFor(), expected)
    }

  private def start(body: Expr) = Function("start", Nil, Type.Int64, body)
  private def int(name: String) = Param(name, Type.Int64)
  private def toInt(condition: Expr) = If(condition, IntConst(1), IntConst(0))

  testResult("constant", 42)(start(IntConst(42)))

  testResult("arithmetic", 17)(
    start(Binary(WrappingSub, Binary(WrappingMul, IntConst(4), IntConst(5)), Binary(WrappingAdd, IntConst(1), IntConst(2))))
  )

  testResult("addition wraps on overflow", 1)(
    start(toInt(Binary(Equal, Binary(WrappingAdd, IntConst(Long.MaxValue), IntConst(1)), IntConst(Long.MinValue))))
  )

  testResult("comparison is signed", 1)(
    start(toInt(Binary(SignedLess, IntConst(-1), IntConst(0))))
  )

  testResult("an inner binding hides the outer one only in its body", 21)(
    start(
      Let(
        "x",
        IntConst(1),
        Binary(WrappingAdd, Let("x", Binary(WrappingAdd, Local("x"), IntConst(19)), Local("x")), Local("x"))
      )
    )
  )

  testResult("nested conditions", 3)(
    start(
      If(
        If(BoolConst(true), BoolConst(false), BoolConst(true)),
        IntConst(1),
        If(BoolConst(false), IntConst(2), IntConst(3))
      )
    )
  )

  testResult("only the selected branch runs", 7)(
    Function("forever", Nil, Type.Int64, Call("forever", Nil)),
    start(If(BoolConst(false), Call("forever", Nil), IntConst(7)))
  )

  testResult("recursion", 55)(
    Function(
      "fib",
      List(int("n")),
      Type.Int64,
      If(
        Binary(SignedLess, Local("n"), IntConst(2)),
        Local("n"),
        Binary(
          WrappingAdd,
          Call("fib", List(Binary(WrappingSub, Local("n"), IntConst(1)))),
          Call("fib", List(Binary(WrappingSub, Local("n"), IntConst(2))))
        )
      )
    ),
    start(Call("fib", List(IntConst(10))))
  )

  testResult("arguments keep their order and types", 9)(
    Function(
      "choose",
      List(Param("first", Type.Bool), int("a"), int("b")),
      Type.Int64,
      If(Local("first"), Local("a"), Local("b"))
    ),
    start(Call("choose", List(BoolConst(false), IntConst(8), IntConst(9))))
  )

  testResult("function names may clash with C or use any characters", 12)(
    Function("main", Nil, Type.Int64, IntConst(3)),
    Function("żółć \"+\\", Nil, Type.Int64, IntConst(9)),
    start(Binary(WrappingAdd, Call("main", Nil), Call("żółć \"+\\", Nil)))
  )

  executable.test("a malformed tree is rejected before clang runs") { path =>
    val compiler = Compiler(Clang("clang-that-does-not-exist"))
    val result = compiler.compile(Program(List(start(Local("x"))), "start"), path)
    assertEquals(result, Left("in function 'start': local 'x' is not defined"))
  }

  executable.test("a clang that is too old") { path =>
    val folder = Files.createTempDirectory("jez-clang")
    /** A command that calls itself this version, and otherwise does the same as the real one. */
    def clang(name: String, version: String, real: String = "clang"): String =
      val file = Files.writeString(folder.resolve(name), s"#!/bin/sh\nif [ \"$$1\" = --version ]; then echo '$version'; else exec $real \"$$@\"; fi\n")
      assert(file.toFile.setExecutable(true))
      file.toString
    try
      val old = clang("old", "Debian clang version 14.0.6")
      val older = clang("older", "Ubuntu clang version 9.0.1-12")
      val right = clang("right", "Ubuntu clang version 15.0.7")
      val program = Program(List(start(IntConst(7))), "start")
      // All use the same one in the end, so only the first compiles the C files.
      val cache = ObjectCache(folder.resolve("cache"))
      def build(wanted: String, others: String*) = Compiler(Clang(wanted, Some(cache), Some(others.toList))).compile(program, path)
      assertEquals(build(old, folder.resolve("none").toString, older), Left("jez needs clang 15 or newer, but this is Debian clang version 14.0.6. Install a newer one, such as clang-15"))
      for wanted <- List(old, folder.resolve("none").toString, right) do
        assertEquals(build(wanted, older, right), Right(()), wanted)
        assertEquals(ProcessBuilder(path.toString).start().waitFor(), 7)
      // Apple has numbers of its own, so this one gets as far as compiling.
      val apple = build(clang("apple", "Apple clang version 14.0.3 (clang-1403.0.22.14.1)", real = "false"), right)
      assert(apple.left.exists(_.contains("apple failed with status 1")), apple)
    finally Using.resource(Files.walk(folder))(_.iterator.asScala.toList).reverse.foreach(Files.delete(_))
  }

  executable.test("a missing clang is reported") { path =>
    val compiler = Compiler(Clang("clang-that-does-not-exist"))
    val result = compiler.compile(Program(List(start(IntConst(0))), "start"), path)
    assert(result.left.exists(_.startsWith("could not run clang-that-does-not-exist")), result)
  }
