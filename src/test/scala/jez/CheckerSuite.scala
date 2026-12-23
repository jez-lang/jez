package jez

import jez.core.*
import jez.core.BinaryOp.*
import jez.core.Expr.*

class CheckerSuite extends munit.FunSuite:

  private def start(body: Expr) = Function("start", Nil, Type.Int64, body)
  private val identity = Function("identity", List(Param("x", Type.Int64)), Type.Int64, Local("x"))

  private def testProblems(name: String, functions: Function*)(expected: String*)(using munit.Location): Unit =
    test(name)(assertEquals(Checker.check(Program(functions.toList, "start")), expected.toList))

  testProblems("valid program", identity, start(Call("identity", List(IntConst(1)))))()

  testProblems("missing entry", identity)("entry function 'start' is not defined")

  testProblems("entry with the wrong type", Function("start", Nil, Type.Bool, BoolConst(true)))(
    "entry function 'start' must take no parameters and return Int64 or Unit"
  )

  testProblems("duplicate function", identity, identity, start(IntConst(0)))(
    "function 'identity' is defined more than once"
  )

  testProblems(
    "duplicate parameter",
    Function("f", List(Param("x", Type.Int64), Param("x", Type.Int64)), Type.Int64, Local("x")),
    start(IntConst(0))
  )("in function 'f': parameter 'x' is defined more than once")

  testProblems("wrong result type", start(BoolConst(true)))(
    "in function 'start': body has type Bool, expected Int64"
  )

  testProblems("wrong operand type", start(Binary(WrappingAdd, BoolConst(true), IntConst(1))))(
    "in function 'start': left operand of WrappingAdd can't have type Bool"
  )

  testProblems("condition is not a Bool", start(If(IntConst(1), IntConst(1), IntConst(2))))(
    "in function 'start': condition has type Int64, expected Bool"
  )

  testProblems("branches differ", start(If(BoolConst(true), IntConst(1), BoolConst(true))))(
    "in function 'start': branches have different types, Int64 and Bool"
  )

  testProblems("undefined function", start(Call("nope", Nil)))(
    "in function 'start': function 'nope' is not defined"
  )

  testProblems("wrong argument count", identity, start(Call("identity", Nil)))(
    "in function 'start': call to 'identity' has 0 arguments, expected 1"
  )

  testProblems("wrong argument type", identity, start(Call("identity", List(BoolConst(true)))))(
    "in function 'start': argument 'x' of 'identity' has type Bool, expected Int64"
  )

  testProblems("a binding is not visible outside its body", start(Binary(WrappingAdd, Let("x", IntConst(1), Local("x")), Local("x"))))(
    "in function 'start': local 'x' is not defined"
  )

  testProblems("operands of different types", start(Binary(WrappingAdd, IntConst(1), Int32Const(1))))(
    "in function 'start': right operand of WrappingAdd has type Int32, expected Int64"
  )

  testProblems("assigning to a fixed local", start(Let("x", IntConst(1), Then(Assign("x", IntConst(2)), Local("x")))))(
    "in function 'start': local 'x' can't be assigned to"
  )

  testProblems("assigning the wrong type", start(LetMutable("x", IntConst(1), Then(Assign("x", BoolConst(true)), Local("x")))))(
    "in function 'start': new value of 'x' has type Bool, expected Int64"
  )

  testProblems("converting a Bool", start(Convert(BoolConst(true), Type.Int64)))(
    "in function 'start': Bool can't be converted to Int64"
  )

  private val pair = Layout("Pair", List(List(Type.Int64, Type.Bool)), boxed = false)

  private def testDataProblems(name: String, body: Expr)(expected: String*)(using munit.Location): Unit =
    test(name)(assertEquals(Checker.check(Program(List(start(body)), "start", List(pair))), expected.toList))

  testDataProblems("valid data", Let("p", Make("Pair", 0, List(IntConst(1), BoolConst(true))), Field(Local("p"), 0, 0)))()

  testDataProblems("wrong field type", Let("p", Make("Pair", 0, List(BoolConst(true), BoolConst(true))), IntConst(0)))(
    "in function 'start': field 0 of 'Pair' has type Bool, expected Int64"
  )

  testDataProblems("missing field", Let("p", Make("Pair", 0, List(IntConst(1), BoolConst(true))), Field(Local("p"), 0, 2)))(
    "in function 'start': case 0 of 'Pair' has no field 2"
  )

  testDataProblems("reading a field of a new value", Field(Make("Pair", 0, List(IntConst(1), BoolConst(true))), 0, 0))(
    "in function 'start': a field can only be read from a local, a global or another field"
  )
