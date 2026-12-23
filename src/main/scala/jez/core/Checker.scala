package jez.core

/** Finds malformed trees before code generation, so that a compiler bug is
  * reported in terms of the tree and not as an LLVM error.
  */
object Checker:

  private final case class Local(tpe: Type, mutable: Boolean)

  /** Returns a description of each problem, or an empty list. */
  def check(program: Program): List[String] =
    val byName = program.functions.map(f => f.name -> f).toMap
    duplicates(program.functions.map(_.name)).map(n => s"function '$n' is defined more than once")
      ++ checkEntry(program.entry, byName)
      ++ program.functions.flatMap(f => checkFunction(f, byName).map(p => s"in function '${f.name}': $p"))

  private def checkEntry(entry: String, functions: Map[String, Function]): List[String] =
    functions.get(entry) match
      case None => List(s"entry function '$entry' is not defined")
      case Some(f) if f.params.nonEmpty || f.result != Type.Int64 && f.result != Type.Unit =>
        List(s"entry function '$entry' must take no parameters and return Int64 or Unit")
      case Some(_) => Nil

  private def checkFunction(function: Function, functions: Map[String, Function]): List[String] =
    val problems = List.newBuilder[String]
    problems ++= duplicates(function.params.map(_.name)).map(n => s"parameter '$n' is defined more than once")

    def expect(expr: Expr, expected: Type, locals: Map[String, Local], what: String): Unit =
      for actual <- typeOf(expr, locals) if actual != expected do
        problems += s"$what has type $actual, expected $expected"

    /** Checks that both operands have the same type, one that `accepts` allows. */
    def operands(op: String, accepts: Type => Boolean, left: Expr, right: Expr, locals: Map[String, Local]): Option[Type] =
      typeOf(left, locals) match
        case Some(tpe) if accepts(tpe) =>
          expect(right, tpe, locals, s"right operand of $op")
          Some(tpe)
        case leftType =>
          for tpe <- leftType do problems += s"left operand of $op can't have type $tpe"
          typeOf(right, locals): Unit
          None

    // None means that the problem is already reported, so callers stay quiet about it.
    def typeOf(expr: Expr, locals: Map[String, Local]): Option[Type] = expr match
      case Expr.UnitConst       => Some(Type.Unit)
      case Expr.BoolConst(_)    => Some(Type.Bool)
      case Expr.Int32Const(_)   => Some(Type.Int32)
      case Expr.IntConst(_)     => Some(Type.Int64)
      case Expr.Float32Const(_) => Some(Type.Float32)
      case Expr.Float64Const(_) => Some(Type.Float64)

      case Expr.Local(name) =>
        val local = locals.get(name)
        if local.isEmpty then problems += s"local '$name' is not defined"
        local.map(_.tpe)

      case Expr.Let(name, value, body) =>
        typeOf(value, locals).flatMap(tpe => typeOf(body, locals.updated(name, Local(tpe, mutable = false))))

      case Expr.LetMutable(name, value, body) =>
        typeOf(value, locals).flatMap(tpe => typeOf(body, locals.updated(name, Local(tpe, mutable = true))))

      case Expr.Assign(name, value) =>
        locals.get(name) match
          case None => problems += s"local '$name' is not defined"
          case Some(local) =>
            if !local.mutable then problems += s"local '$name' can't be assigned to"
            expect(value, local.tpe, locals, s"new value of '$name'")
        Some(Type.Unit)

      case Expr.Then(first, second) =>
        typeOf(first, locals): Unit
        typeOf(second, locals)

      case Expr.If(condition, thenBranch, elseBranch) =>
        expect(condition, Type.Bool, locals, "condition")
        val thenType = typeOf(thenBranch, locals)
        val elseType = typeOf(elseBranch, locals)
        for t <- thenType; e <- elseType if t != e do problems += s"branches have different types, $t and $e"
        thenType.orElse(elseType)

      case Expr.While(condition, body) =>
        expect(condition, Type.Bool, locals, "condition")
        typeOf(body, locals): Unit
        Some(Type.Unit)

      case Expr.Binary(op, left, right) =>
        val tpe = operands(op.toString, op.accepts, left, right, locals)
        if op.isComparison then Some(Type.Bool) else tpe

      case Expr.Checked(op, left, right, _) =>
        operands(op.toString, _.isWhole, left, right, locals)

      case Expr.Convert(value, to) =>
        for from <- typeOf(value, locals) if !from.isNumber || !to.isNumber do
          problems += s"$from can't be converted to $to"
        Some(to)

      case Expr.Write(value) =>
        for tpe <- typeOf(value, locals) if tpe == Type.Unit do problems += "Unit can't be written"
        Some(Type.Unit)

      case Expr.WriteText(_) | Expr.Stop(_) => Some(Type.Unit)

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

    expect(function.body, function.result, function.params.map(p => p.name -> Local(p.tpe, mutable = false)).toMap, "body")
    problems.result()

  private def duplicates(names: List[String]): List[String] =
    names.diff(names.distinct).distinct
