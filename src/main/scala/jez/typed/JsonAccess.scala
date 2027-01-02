package jez.typed

import jez.syntax
import jez.syntax.Span

/** Reading and changing what is inside a `Json`, as in `json.user.name`. */
private final class JsonAccess(bodies: Bodies):
  import Bodies.*
  import bodies.*

  val steps = JsonSteps(named, typer.isLibrary)

  /** What stands in the brackets after a `Json`. */
  def jsonStep(receiver: Expr, index: syntax.Expr, span: Span, scope: Scope): Expr = index match
    case slice: syntax.Expr.Slice =>
      val positions = Variable("positions", Type.Data(DataType.Vector, List(Type.Int)), mutable = false)
      val chosen = places.slice(Expr.Read(positions), slice, span, scope)
      if isUnknown(chosen) then Expr.Invalid else steps.part(receiver, Expr.Lambda(List(positions), chosen))
    case _ =>
      val value = infer(index, None, scope)
      value.tpe.known match
        case Type.Unknown => Expr.Invalid
        case Type.String  => steps.key(receiver, value)
        case Type.Int     => steps.item(receiver, value)
        case other        => invalid(s"the index of a Json is a String or an Int, not ${other.show}", index.span)

  /** A path such as `_.user.tags[0]`. */
  def jsonPath(expr: syntax.Expr, scope: Scope): Expr =
    val start = Variable("json", types.get("Json").fold(steps.json)(_.self), mutable = false)
    val body = expr match
      case syntax.Expr.ShortLambda(1, body) => Some(infer(body, None, scope.copy(placeholders = List(start))))
      case syntax.Expr.Lambda(List(param), body) =>
        Some(infer(body, None, scope.copy(names = scope.names ++ param.name.map(_ -> Entry.Defined(start)))))
      case _ => None
    if body.exists(isUnknown) then Expr.Invalid
    else body.flatMap(steps.path(_, start)).getOrElse(invalid("a path has only keys, '[...]', 'each' and 'where', as in '_.user.tags[0]'", expr.span))

  /** The variable or field with a `Json` that an assignment changes, for a target such as `json.user.age`. */
  def jsonRoot(target: syntax.Expr, scope: Scope): Option[syntax.Expr] =
    def isPlain(expr: syntax.Expr): Boolean = expr match
      case syntax.Expr.Name(name)        => !meanings.isTypeName(name, scope)
      case syntax.Expr.This()            => true
      case syntax.Expr.Select(target, _) => isPlain(target)
      case _                             => false
    def outer(expr: syntax.Expr): Option[syntax.Expr] = expr match
      case syntax.Expr.Select(inner, _)            => Some(inner)
      case syntax.Expr.Brackets(inner, Some(_), _) => Some(inner)
      case _                                       => None
    if typer.isLibrary || !JsonSteps.isImported(types) then None
    // The shortest one, because all that comes after it are keys.
    else Iterator.unfold(outer(target))(_.map(inner => inner -> outer(inner))).toList.reverse.find(inner => isPlain(inner) && JsonCode.isOwn(infer(inner, None, scope).tpe, "Json"))

  /** `json.user.age = 5` is short for `json = json.set(_.user.age, 5)`. */
  def assignJson(assign: syntax.Expr.Assign, root: syntax.Expr, scope: Scope): Expr =
    given Span = assign.target.span
    val start = syntax.Expr.Name(hidden)
    def from(expr: syntax.Expr): syntax.Expr = expr match
      case found if found eq root                          => start
      case syntax.Expr.Select(target, name)                => syntax.Expr.Select(from(target), name)(using expr.span)
      case syntax.Expr.Brackets(target, index, typeArgs) => syntax.Expr.Brackets(from(target), index, typeArgs)(using expr.span)
      case other                                           => other
    val path = syntax.Expr.Lambda(List(syntax.LambdaParam(Some(hidden), None)), from(assign.target))
    val value = places.newValue(assign, assign.target)
    val args = List(path, value).map(value => syntax.Argument(None, value, spread = false)(using value.span))
    places.assign(syntax.Expr.Assign(root, None, syntax.Expr.Call(syntax.Expr.Select(root, "set"), args)(using assign.span))(using assign.span), scope)

  /** `Json("id" -> 1, "tags" -> List("a", "b"))`. The values can have different types. */
  def jsonObject(call: syntax.Expr.Call, scope: Scope): Expr =
    val pairs = call.args.map {
      case syntax.Argument(None, syntax.Expr.Infix(key, "->", value), false) =>
        val name = check(key, Type.String, scope)
        val typed = infer(value, None, scope)
        for problem <- JsonCode.message(steps.written, typed.tpe) do errors.report(problem, value.span)
        Option.when(!isUnknown(name) && !isUnknown(typed))(name -> typed)
      case arg =>
        errors.report("'Json' takes pairs, as in 'Json(\"id\" -> 1)'. Other values have 'toJsonValue'", arg.span)
        None
    }
    if pairs.exists(_.isEmpty) then Expr.Invalid else steps.objectOf(pairs.flatten)
