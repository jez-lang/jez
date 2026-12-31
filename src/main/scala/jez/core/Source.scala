package jez.core

/** What a debugger wants to know about a function that comes from the source. `variables` has the parameters and the
  * locals that somebody wrote, by their names in the tree.
  */
final case class Origin(place: Place, variables: Map[String, SourceVariable])

/** `tpe` is a key of `Program.sourceTypes`. */
final case class SourceVariable(name: String, tpe: String)

/** What a type of the source is in the tree, for a debugger. Other types in it are keys of `Program.sourceTypes`. */
enum SourceType:
  case Number(name: String, tpe: Type)
  case Text(name: String)
  case Array(name: String, element: String)

  /** Data with these cases, and the names and the types of their fields. A `Trait` has a case without a name for each type behind it. */
  case Data(name: String, layout: String, kind: SourceType.Kind, cases: List[SourceType.Case])

  /** Data with only one field, which is the same as that field. */
  case Wrapper(name: String, field: String, tpe: String)

  /** Something that only has a name. */
  case Other(name: String, tpe: Type)

  def name: String

object SourceType:
  enum Kind:
    case Record, Enum, Class, Trait
  final case class Case(name: String, fields: List[(String, String)])
