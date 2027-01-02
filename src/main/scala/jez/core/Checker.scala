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
      ++ duplicates(program.globals.map(_.name)).map(n => s"global '$n' is defined more than once")
      ++ program.globals.flatMap(checkGlobal(_, byName))
      ++ program.functions.flatMap(f => checkFunction(f, byName, program).map(p => s"in function '${f.name}': $p"))

  private def checkEntry(entry: String, functions: Map[String, Function]): List[String] =
    functions.get(entry) match
      case None => List(s"entry function '$entry' is not defined")
      case Some(f) if f.params.nonEmpty || f.result != Type.Int64 && f.result != Type.Unit =>
        List(s"entry function '$entry' must take no parameters and return Int64 or Unit")
      case Some(_) => Nil

  private def checkGlobal(global: Global, functions: Map[String, Function]): Option[String] =
    val isRight = functions.get(global.start).exists(f => f.params.isEmpty && f.result == global.tpe)
    Option.when(!isRight)(s"global '${global.name}' needs a function without parameters that returns ${global.tpe}")

  private def checkFunction(function: Function, functions: Map[String, Function], program: Program): List[String] =
    val problems = List.newBuilder[String]
    val externals = program.externals.map(e => e.name -> e).toMap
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

    def checkPlace(place: Expr): Unit = place match
      case _: Expr.Local | _: Expr.Global | _: Expr.Field | _: Expr.TextConst => ()
      case _ => problems += "a field can only be read from a local, a global or another field"

    def layoutAt(place: Expr, locals: Map[String, Local]): Option[Layout] =
      checkPlace(place)
      typeOf(place, locals).flatMap {
        case Type.Data(name) =>
          val layout = program.layout(name)
          if layout.isEmpty then problems += s"layout '$name' is not defined"
          layout
        case other =>
          problems += s"$other has no fields"
          None
      }

    /** Checks that the place holds an array, and returns the type of its elements. */
    def elementAt(place: Expr, locals: Map[String, Local]): Option[Type] =
      checkPlace(place)
      typeOf(place, locals).flatMap {
        case Type.Array(element) => Some(element)
        case other =>
          problems += s"$other has no elements"
          None
      }

    /** Checks that the place holds a weak reference, and returns the type of what it refers to. */
    def weakAt(place: Expr, locals: Map[String, Local]): Option[Type] =
      checkPlace(place)
      typeOf(place, locals).flatMap {
        case Type.Weak(name) => Some(Type.Data(name))
        case other =>
          problems += s"$other is not a weak reference"
          None
      }

    def boxedField(place: Expr, caseIndex: Int, index: Int, locals: Map[String, Local]): Option[Type] =
      layoutAt(place, locals).flatMap { layout =>
        if !layout.boxed then problems += s"'${layout.name}' is not on the heap"
        val tpe = layout.cases.lift(caseIndex).flatMap(_.lift(index))
        if tpe.isEmpty then problems += s"case $caseIndex of '${layout.name}' has no field $index"
        tpe
      }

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

      case Expr.Global(name, tpe) =>
        if !program.globals.exists(g => g.name == name && g.tpe == tpe) then problems += s"there is no global '$name' of type $tpe"
        Some(tpe)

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

      case Expr.At(_, value) => typeOf(value, locals)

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

      case Expr.Convert(value, to, _) =>
        for from <- typeOf(value, locals) if !from.isNumber || !to.isNumber do
          problems += s"$from can't be converted to $to"
        Some(to)

      case Expr.Make(name, caseIndex, fields) =>
        program.layout(name).flatMap(_.cases.lift(caseIndex)) match
          case None => problems += s"layout '$name' has no case $caseIndex"
          case Some(types) =>
            if fields.length != types.length then
              problems += s"case $caseIndex of '$name' has ${types.length} fields, but is given ${fields.length}"
            for ((field, tpe), index) <- fields.zip(types).zipWithIndex do
              expect(field, tpe, locals, s"field $index of '$name'")
        Some(Type.Data(name))

      case Expr.Field(place, caseIndex, index) =>
        layoutAt(place, locals).flatMap { layout =>
          val tpe = layout.cases.lift(caseIndex).flatMap(_.lift(index))
          if tpe.isEmpty then problems += s"case $caseIndex of '${layout.name}' has no field $index"
          tpe
        }

      case Expr.Load(place, caseIndex, index) => boxedField(place, caseIndex, index, locals)
      case Expr.Store(place, caseIndex, index, value) =>
        boxedField(place, caseIndex, index, locals) match
          case Some(tpe) => expect(value, tpe, locals, s"new value of field $index")
          case None      => typeOf(value, locals): Unit
        Some(Type.Unit)

      case Expr.NewArray(element, capacity, isFull) =>
        if !program.arrays.contains(element) then problems += s"the program doesn't list arrays of $element"
        if isFull && program.isCounted(element) then problems += s"a full array can't have elements of type $element"
        expect(capacity, Type.Int32, locals, "capacity")
        Some(Type.Array(element))

      case Expr.SmallArray(element, _) =>
        if program.isCounted(element) then problems += s"a small array can't have elements of type $element"
        Some(Type.Array(element))

      case Expr.Append(name, value) =>
        locals.get(name) match
          case Some(Local(Type.Array(element), true)) => expect(value, element, locals, s"new element of '$name'")
          case _ => problems += s"'$name' is not a mutable local with an array"
        Some(Type.Unit)

      case Expr.AppendTo(place, caseIndex, index, value) =>
        boxedField(place, caseIndex, index, locals) match
          case Some(Type.Array(element)) => expect(value, element, locals, s"new element of field $index")
          case _                         => problems += s"field $index is not an array"
        Some(Type.Unit)

      case Expr.Take(place, index) =>
        expect(index, Type.Int32, locals, "index")
        elementAt(place, locals)

      case Expr.Put(place, index, value) =>
        expect(index, Type.Int32, locals, "index")
        for element <- elementAt(place, locals) do expect(value, element, locals, "new element")
        Some(Type.Unit)

      case Expr.Vacate(place, index) =>
        expect(index, Type.Int32, locals, "index")
        elementAt(place, locals): Unit
        Some(Type.Unit)

      case Expr.Resize(place, length) =>
        expect(length, Type.Int32, locals, "length")
        elementAt(place, locals): Unit
        Some(Type.Unit)

      case Expr.IsOnly(place) =>
        checkPlace(place)
        typeOf(place, locals).foreach {
          case Type.Array(_)                                         => ()
          case Type.Data(name) if program.layout(name).exists(_.boxed) => ()
          case other => problems += s"$other is not on the heap"
        }
        Some(Type.Bool)

      case Expr.AddressOf(place) =>
        for layout <- layoutAt(place, locals) if !layout.boxed do problems += s"'${layout.name}' is not on the heap"
        Some(Type.Int64)

      case Expr.MatchingBytes(place, index, byte) =>
        expect(index, Type.Int32, locals, "index")
        expect(byte, Type.Int32, locals, "byte")
        for element <- elementAt(place, locals) if element != Type.Int64 do problems += s"the bytes of $element can't be compared"
        Some(Type.Int64)

      case Expr.FirstMatch(value) =>
        expect(value, Type.Int64, locals, "operand")
        Some(Type.Int32)

      case Expr.TrailingZeros(value) =>
        expect(value, Type.Int32, locals, "operand")
        Some(Type.Int32)

      case Expr.Bits(value) =>
        expect(value, Type.Float64, locals, "operand")
        Some(Type.Int64)

      case Expr.Element(place, index) =>
        expect(index, Type.Int32, locals, "index")
        elementAt(place, locals)

      case Expr.SetElement(place, index, value) =>
        expect(index, Type.Int32, locals, "index")
        for element <- elementAt(place, locals) do expect(value, element, locals, "new element")
        Some(Type.Unit)

      case Expr.Length(place) =>
        checkPlace(place)
        typeOf(place, locals).foreach {
          case Type.Array(_) | Type.Text => ()
          case other                     => problems += s"$other has no length"
        }
        Some(Type.Int32)

      case Expr.ByteLength(place) =>
        checkPlace(place)
        expect(place, Type.Text, locals, "text")
        Some(Type.Int32)

      case Expr.ByteAt(place, index) =>
        checkPlace(place)
        expect(place, Type.Text, locals, "text")
        expect(index, Type.Int32, locals, "index")
        Some(Type.Int32)

      case Expr.TextConst(_) => Some(Type.Text)

      case Expr.BytesConst(_) => Some(Type.Array(Type.Int8))

      case Expr.WeakTo(place) =>
        layoutAt(place, locals).map { layout =>
          if !layout.boxed || !layout.isObserved then problems += s"'${layout.name}' can't have weak references"
          Type.Weak(layout.name)
        }
      case Expr.WeakToNothing(layout) => Some(Type.Weak(layout))
      case Expr.Exists(place) =>
        layoutAt(place, locals): Unit
        Some(Type.Bool)
      case Expr.Strong(place) => weakAt(place, locals)

      case Expr.Same(left, right) =>
        for (first, second) <- layoutAt(left, locals).zip(layoutAt(right, locals)) do
          if first != second then problems += s"'${first.name}' and '${second.name}' can't be the same data"
          if !first.boxed then problems += s"'${first.name}' is not on the heap"
        Some(Type.Bool)

      case Expr.CaseOf(place) =>
        layoutAt(place, locals): Unit
        Some(Type.Int32)

      case Expr.Return(value, tpe) =>
        expect(value, function.result, locals, "returned value")
        Some(tpe)

      case Expr.Keep(value) => typeOf(value, locals)
      case Expr.Drop(value) =>
        typeOf(value, locals): Unit
        Some(Type.Unit)

      case Expr.Open(data, caseIndex, names, body, _) =>
        layoutAt(Expr.Local(data), locals).flatMap { layout =>
          val fields = names.flatMap { (name, index) =>
            val tpe = layout.cases.lift(caseIndex).flatMap(_.lift(index))
            if tpe.isEmpty then problems += s"case $caseIndex of '${layout.name}' has no field $index"
            tpe.map(name -> Local(_, mutable = false))
          }
          typeOf(body, locals - data ++ fields)
        }

      case Expr.MakeIn(_, layout, caseIndex, fields, _, _) => typeOf(Expr.Make(layout, caseIndex, fields), locals)
      case Expr.FreeRoom(_, _)                             => Some(Type.Unit)

      case Expr.Write(value, _) =>
        for tpe <- typeOf(value, locals) do
          tpe match
            case Type.Unit | Type.Data(_) | Type.Array(_) | Type.Text | Type.Weak(_) => problems += s"$tpe can't be written"
            case _ => ()
        Some(Type.Unit)

      case Expr.Share(place) =>
        checkPlace(place)
        typeOf(place, locals): Unit
        Some(Type.Unit)

      case Expr.WriteIdentity(place) =>
        for layout <- layoutAt(place, locals) if !layout.boxed do problems += s"'${layout.name}' is not on the heap"
        Some(Type.Unit)

      case Expr.WriteText(_) | Expr.Stop(_) => Some(Type.Unit)

      case Expr.StopAtIndex(_, index, size) =>
        expect(index, Type.Int32, locals, "index")
        expect(size, Type.Int32, locals, "size")
        Some(Type.Unit)

      case Expr.Call(name, args) if externals.contains(name) =>
        val callee = externals(name)
        if args.length != callee.params.length then
          problems += s"call to '$name' has ${args.length} arguments, expected ${callee.params.length}"
        for ((arg, tpe), index) <- args.zip(callee.params).zipWithIndex do expect(arg, tpe, locals, s"argument $index of '$name'")
        Some(callee.result)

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
