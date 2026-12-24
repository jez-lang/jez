package jez.core

/** Replaces the call of a function that only reads a part of its arguments with that part.
  *
  * Such functions come from lambdas like `_.name`. A call has to give its caller
  * a reference of its own. Without the call, the reference that is already there
  * is often enough, so nothing has to be counted. That matters most if several
  * threads read the same data, because they can only change its count in turns.
  */
object Inlining:

  def inline(program: Program): Program =
    val paths = program.functions.filter(function => isPath(function.body)).map(function => function.name -> function).toMap
    var names = 0

    def change(expr: Expr): Expr = expr.mapParts(change) match
      case call @ Expr.Call(name, args) =>
        paths.get(name).filter(_.params.zip(args).forall((param, arg) => isSimple(arg) || !program.isCounted(param.tpe))).fold(call) { function =>
          // The arguments come first, as in a call.
          val (values, before) = args.map {
            case arg if isSimple(arg) => (arg, None)
            case arg =>
              names += 1
              val local = s".part.$names"
              (Expr.Local(local), Some(local -> arg))
          }.unzip
          val known = function.params.map(_.name).zip(values).toMap
          def filled(part: Expr): Expr = part match
            case Expr.Local(param) => known(param)
            case other             => other.mapParts(filled)
          before.flatten.foldRight(filled(function.body)) { case ((local, value), body) => Expr.Let(local, value, body) }
        }
      case other => other

    if paths.isEmpty then program else program.copy(functions = program.functions.map(function => function.copy(body = change(function.body))))

  private def isPath(body: Expr): Boolean = body match
    case Expr.Element(place, index)  => isPlace(place) && isSimple(index)
    case Expr.Field(place, _, _)     => isPlace(place)
    case _                           => false

  private def isPlace(expr: Expr): Boolean = expr match
    case Expr.Local(_)           => true
    case Expr.Field(place, _, _) => isPlace(place)
    case _                       => false

  private def isSimple(expr: Expr): Boolean = expr match
    case Expr.Local(_) | Expr.Int32Const(_) | Expr.IntConst(_) | Expr.BoolConst(_) => true
    case _                                                                         => false
