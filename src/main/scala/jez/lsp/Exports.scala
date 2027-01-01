package jez.lsp

import jez.syntax.{Definition, Parser}
import jez.typed.{Library, Notes}

/** What files define for others, for lists of names to choose from. */
private[jez] object Exports:
  /** Letters that no program has. They stand where someone writes. */
  val marker = "\ua66e\ua66e"

  lazy val library: Map[List[String], List[Notes.Candidate]] =
    Library.packageTexts.map((path, texts) => path -> texts.flatMap(definitions))

  def definitions(text: String): List[Notes.Candidate] =
    import Notes.{Candidate, Kind}
    val tree = Parser.recover(text).tree
    val names = tree.definitions.filter((name, isPrivate) => !isPrivate && !name.startsWith("_")).keySet
    val own = tree.statements.flatMap {
      case Definition.Function(_, name, _, _, _, _, _) if names(name) => List(Candidate(name, Kind.Function, ""))
      case Definition.Value(_, _, target, _, _)                       => target.names.filter(names).map(Candidate(_, Kind.Value, ""))
      case Definition.Unit(_, name, _) if names(name)                 => List(Candidate(name, Kind.Value, ""))
      case _                                                          => Nil
    }
    val types = (names -- own.map(_.name)).toList.map(Candidate(_, Kind.Type, ""))
    val methods = tree.extensionMethods.collect { case (name, false) if !name.startsWith("_") && name.head.isLetter => Candidate(name, Kind.Method, "") }
    own ++ types ++ methods
