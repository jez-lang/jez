package jez.syntax

/** Finds the names in an expression that nothing inside of it defines. */
object FieldNames:

  /** The names that come from outside of `code`, with the first place of each. */
  def free(code: Expr): Map[String, Span] =
    val found = scala.collection.mutable.Map.empty[String, Span]
    visit(code, Set.empty)((name, span) => if !found.contains(name) then found(name) = span)
    found.toMap

  /** `known` are the names that the code around defines. */
  private def visit(part: Any, known: Set[String])(use: (String, Span) => Unit): Unit =
    def on(inner: Any, more: Iterable[String] = Nil) = visit(inner, known ++ more)(use)
    /** Each source can use the names of those before it. Returns the names of all. */
    def sources(all: List[ForSource]): Set[String] =
      all.foldLeft(Set.empty[String]) { (names, one) =>
        on(one.values, names)
        val more = names ++ one.target.names
        on(one.filters, more)
        more
      }
    part match
      case one @ Expr.Name(name)            => if !known(name) then use(name, one.span)
      case Expr.Lambda(params, body)        => on(body, params.flatMap(_.name))
      case MatchCase(pattern, condition, body) =>
        on(condition, pattern.names)
        on(body, pattern.names)
      case Expr.For(all, _, body, orElse) =>
        on(body, sources(all))
        on(orElse)
      case Expr.Comprehension(body, all)    => on(body, sources(all))
      // What a block defines hides the names from outside everywhere in it.
      case Expr.Block(statements) =>
        on(statements, statements.flatMap {
          case Definition.Value(_, _, target, _, _)        => target.names
          case Definition.Function(_, name, _, _, _, _, _) => List(name)
          case _                                           => Nil
        })
      case Definition.Value(_, _, _, _, value) => on(value)
      case Definition.Function(_, _, _, params, _, body, _) =>
        on(params.toList.flatten.flatMap(_.default))
        on(body, params.toList.flatten.map(_.name))
      case _: (Type | Pattern | Definition) => ()
      case parts: Iterable[?]               => parts.foreach(on(_))
      case parts: Option[?]                 => parts.foreach(on(_))
      case one: Product                     => one.productIterator.foreach(on(_))
      case _                                => ()
