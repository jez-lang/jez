package jez.core

import java.util.IdentityHashMap

import scala.collection.mutable

/** Makes a program count the references to its boxed data, by inserting `Keep`
  * and `Drop`. Until then, reading a local simply copies the value.
  *
  * Each expression hands its result over to whoever uses it, and each function
  * takes over its arguments. A local owns its value and hands it over at its
  * last use, so data is freed as early as possible, and a value that is used
  * once is never counted. `LetMutable` locals keep their value until they get
  * another one or go out of scope.
  *
  * Locals that hold references must have names that are unique in their function.
  */
object Counting:

  def insert(program: Program): Program =
    if program.layouts.exists(l => program.isCounted(Type.Data(l.name))) then
      val results = program.functions.map(f => f.name -> f.result).toMap
      program.copy(functions = program.functions.map(FunctionCounting(program, results).insert))
    else program

private final class FunctionCounting(program: Program, results: Map[String, Type]):

  /** `owned` holds the locals that the expression reads and that hand over their value at their last use. */
  private case class Facts(tpe: Type, owned: Set[String])

  private val known = IdentityHashMap[Expr, Facts]()
  private val localTypes = mutable.Map.empty[String, Type]
  private val mutableLocals = mutable.Set.empty[String]
  private var temporaries = 0

  def insert(function: Function): Function =
    for param <- function.params do localTypes(param.name) = param.tpe
    val used = facts(function.body).owned
    val unused = function.params.filter(p => program.isCounted(p.tpe) && !used(p.name)).map(_.name)
    function.copy(body = dropping(unused, count(function.body, Set.empty)))

  private def isCounted(expr: Expr): Boolean = program.isCounted(facts(expr).tpe)

  private def facts(expr: Expr): Facts =
    val found = known.get(expr)
    if found != null then found
    else
      val result = findFacts(expr)
      known.put(expr, result)
      result

  private def findFacts(expr: Expr): Facts =
    def owned(parts: Expr*): Set[String] = parts.foldLeft(Set.empty[String])((all, part) => all ++ facts(part).owned)

    expr match
      case Expr.UnitConst       => Facts(Type.Unit, Set.empty)
      case Expr.BoolConst(_)    => Facts(Type.Bool, Set.empty)
      case Expr.Int32Const(_)   => Facts(Type.Int32, Set.empty)
      case Expr.IntConst(_)     => Facts(Type.Int64, Set.empty)
      case Expr.Float32Const(_) => Facts(Type.Float32, Set.empty)
      case Expr.Float64Const(_) => Facts(Type.Float64, Set.empty)
      case Expr.Local(name) =>
        val tpe = localTypes(name)
        Facts(tpe, if program.isCounted(tpe) && !mutableLocals(name) then Set(name) else Set.empty)
      case Expr.Let(name, value, body) =>
        val before = facts(value)
        localTypes(name) = before.tpe
        val after = facts(body)
        Facts(after.tpe, before.owned ++ (after.owned - name))
      case Expr.LetMutable(name, value, body) =>
        val before = facts(value)
        localTypes(name) = before.tpe
        mutableLocals += name
        val after = facts(body)
        Facts(after.tpe, before.owned ++ after.owned)
      case Expr.Assign(_, value)            => Facts(Type.Unit, owned(value))
      case Expr.Then(first, second)         => Facts(facts(second).tpe, owned(first, second))
      case Expr.If(condition, yes, no)      => Facts(facts(yes).tpe, owned(condition, yes, no))
      case Expr.While(condition, body)      => Facts(Type.Unit, owned(condition, body))
      case Expr.Binary(op, left, right)     => Facts(if op.isComparison then Type.Bool else facts(left).tpe, owned(left, right))
      case Expr.Checked(_, left, right, _)  => Facts(facts(left).tpe, owned(left, right))
      case Expr.Convert(value, to)          => Facts(to, owned(value))
      case Expr.Call(name, args)            => Facts(results(name), owned(args*))
      case Expr.Make(name, _, fields)       => Facts(Type.Data(name), owned(fields*))
      case Expr.CaseOf(place)               => Facts(Type.Int32, owned(place))
      case Expr.Keep(value)                 => facts(value)
      case Expr.Drop(value)                 => Facts(Type.Unit, owned(value))
      case Expr.Write(value)                => Facts(Type.Unit, owned(value))
      case Expr.WriteText(_) | Expr.Stop(_) => Facts(Type.Unit, Set.empty)
      case Expr.Field(place, caseIndex, index) =>
        val tpe = facts(place).tpe match
          case Type.Data(name) => program.layout(name).get.cases(caseIndex)(index)
          case other           => throw IllegalArgumentException(s"$other has no fields")
        Facts(tpe, owned(place))

  /** `after` holds the locals that are still needed after the expression. The
    * result gives up all others that the expression reads.
    */
  private def count(expr: Expr, after: Set[String]): Expr = expr match
    case Expr.Local(name) =>
      if isCounted(expr) && (mutableLocals(name) || after(name)) then Expr.Keep(expr) else expr

    case Expr.Field(_, _, _) | Expr.CaseOf(_) =>
      val read = if isCounted(expr) then Expr.Keep(expr) else expr
      val finished = facts(expr).owned -- after
      if finished.isEmpty then read
      else withTemporary(read)(result => dropping(finished, result))

    // A field that a pattern names and nothing uses.
    case Expr.Let(name, value @ (_: Expr.Local | _: Expr.Field), body) if isCounted(value) && !facts(body).owned(name) =>
      dropping(facts(value).owned -- after -- facts(body).owned, count(body, after))

    case Expr.Let(name, value, body) =>
      val isUnused = isCounted(value) && !facts(body).owned(name)
      Expr.Let(
        name,
        count(value, after ++ (facts(body).owned - name)),
        dropping(if isUnused then Set(name) else Set.empty, count(body, after))
      )

    case Expr.LetMutable(name, value, body) =>
      val counted = count(body, after)
      Expr.LetMutable(
        name,
        count(value, after ++ facts(body).owned),
        if isCounted(value) then withTemporary(counted)(result => dropping(Set(name), result)) else counted
      )

    case Expr.Assign(name, value) =>
      val counted = count(value, after)
      if !isCounted(value) then Expr.Assign(name, counted)
      else
        withTemporary(counted) { replacement =>
          withTemporary(Expr.Local(name))(old => Expr.Then(Expr.Assign(name, replacement), Expr.Drop(old)))
        }

    case Expr.Then(first, second) =>
      val counted = count(first, after ++ facts(second).owned)
      Expr.Then(if isCounted(first) then Expr.Drop(counted) else counted, count(second, after))

    case Expr.If(condition, yes, no) =>
      val both = facts(yes).owned ++ facts(no).owned
      def branch(tree: Expr): Expr = dropping(both -- facts(tree).owned -- after, count(tree, after))
      Expr.If(count(condition, after ++ both), branch(yes), branch(no))

    case Expr.While(condition, body) =>
      // The next round needs the same locals again, so only the end of the loop gives them up.
      val all = facts(condition).owned ++ facts(body).owned
      val counted = count(body, after ++ all)
      val loop = Expr.While(count(condition, after ++ all), if isCounted(body) then Expr.Drop(counted) else counted)
      val finished = all -- after
      if finished.isEmpty then loop else Expr.Then(loop, dropping(finished, Expr.UnitConst))

    case Expr.Binary(op, left, right)           => two(left, right, after)(Expr.Binary(op, _, _))
    case Expr.Checked(op, left, right, message) => two(left, right, after)(Expr.Checked(op, _, _, message))
    case Expr.Convert(value, to)                => Expr.Convert(count(value, after), to)
    case Expr.Write(value)                      => Expr.Write(count(value, after))
    case Expr.Call(name, args)                  => Expr.Call(name, sequence(args, after))
    case Expr.Make(name, caseIndex, fields)     => Expr.Make(name, caseIndex, sequence(fields, after))
    case Expr.Keep(_) | Expr.Drop(_)            => throw IllegalArgumentException("references are already counted")
    case Expr.UnitConst | Expr.BoolConst(_) | Expr.Int32Const(_) | Expr.IntConst(_) | Expr.Float32Const(_) |
        Expr.Float64Const(_) | Expr.WriteText(_) | Expr.Stop(_) =>
      expr

  private def two(left: Expr, right: Expr, after: Set[String])(build: (Expr, Expr) => Expr): Expr =
    build(count(left, after ++ facts(right).owned), count(right, after))

  /** Counts expressions that are evaluated from first to last. */
  private def sequence(parts: List[Expr], after: Set[String]): List[Expr] =
    parts.foldRight((List.empty[Expr], after)) { case (part, (counted, needed)) =>
      (count(part, needed) :: counted, needed ++ facts(part).owned)
    }._1

  private def dropping(names: Iterable[String], result: Expr): Expr =
    names.toList.sorted.foldRight(result)((name, rest) => Expr.Then(Expr.Drop(Expr.Local(name)), rest))

  private def withTemporary(value: Expr)(body: Expr => Expr): Expr =
    temporaries += 1
    val name = s"..$temporaries" // no other name starts with two dots
    Expr.Let(name, value, body(Expr.Local(name)))
