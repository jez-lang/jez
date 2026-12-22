package jez.core

/** Finds malformed trees before code generation, so that a compiler bug is
  * reported in terms of the tree and not as an LLVM error.
  */
object Checker:

  /** Returns a description of each problem, or an empty list. */
  def check(program: Program): List[String] =
    val byName = program.functions.map(f => f.name -> f).toMap
    duplicates(program.functions.map(_.name)).map(n => s"function '$n' is defined more than once")
      ++ checkEntry(program.entry, byName)
      ++ program.functions.flatMap(f => checkFunction(f, byName).map(p => s"in function '${f.name}': $p"))

  private def checkEntry(entry: String, functions: Map[String, Function]): List[String] =
    functions.get(entry) match
      case None => List(s"entry function '$entry' is not defined")
      case Some(f) if f.params.nonEmpty || f.result != Type.Int64 =>
        List(s"entry function '$entry' must take no parameters and return Int64")
      case Some(_) => Nil

  private def checkFunction(function: Function, functions: Map[String, Function]): List[String] =
    val problems = List.newBuilder[String]
    problems ++= duplicates(function.params.map(_.name)).map(n => s"parameter '$n' is defined more than once")

    def expect(expr: Expr, expected: Type, locals: Map[String, Type], what: String): Unit =
      for actual <- typeOf(expr, locals) if actual != expected do
        problems += s"$what has type $actual, expected $expected"

    // None means that the problem is already reported, so callers stay quiet about it.
    def typeOf(expr: Expr, locals: Map[String, Type]): Option[Type] = expr match
      case Expr.IntConst(_)  => Some(Type.Int64)
      case Expr.BoolConst(_) => Some(Type.Bool)

      case Expr.Local(name) =>
        val tpe = locals.get(name)
        if tpe.isEmpty then problems += s"local '$name' is not defined"
        tpe

      case Expr.Let(name, value, body) =>
        typeOf(value, locals).flatMap(tpe => typeOf(body, locals.updated(name, tpe)))

      case Expr.If(condition, thenBranch, elseBranch) =>
        expect(condition, Type.Bool, locals, "condition")
        val thenType = typeOf(thenBranch, locals)
        val elseType = typeOf(elseBranch, locals)
        for t <- thenType; e <- elseType if t != e do problems += s"branches have different types, $t and $e"
        thenType.orElse(elseType)

      case Expr.Binary(op, left, right) =>
        expect(left, Type.Int64, locals, s"left operand of $op")
        expect(right, Type.Int64, locals, s"right operand of $op")
        Some(op.result)

      case Expr.Call(name, args) =>
        functions.get(name) match
          case None =>
            problems += s"function '$name' is not defined"
            None
          case Some(callee) =>
            if args.length != callee.params.length then
              problems += s"call to '$name' has ${args.length} arguments, expected ${callee.params.length}"
            for (arg, param) <- args.zip(callee.params) do
              expect(arg, param.tpe, locals, s"argument '${param.name}' of '$name'")
            Some(callee.result)

    expect(function.body, function.result, function.params.map(p => p.name -> p.tpe).toMap, "body")
    problems.result()

  private def duplicates(names: List[String]): List[String] =
    names.diff(names.distinct).distinct
