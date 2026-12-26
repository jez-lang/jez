package jez.lsp

import java.nio.file.Path

import jez.syntax.{Names, Span}

/** Gives a definition another name wherever it is used. */
final class Renaming(workspace: Workspace, file: Path, analysis: Analysis, one: Reference, newName: String):

  /** Returns the places with the new name, or why that isn't possible. */
  def edits: Either[String, List[(Span, String)]] =
    if !Names.isName(newName) then Left(s"'$newName' can't be a name")
    else if analysis.errors.nonEmpty then Left("a name can only change in a program without errors")
    else
      Renaming.check(analysis, one).toLeft {
        analysis.referencesTo(one.key.get).filter(_.isSame).map(_.place).toList
      }.flatMap(places => if places.isEmpty then Left("there is nothing to rename") else verified(places))

  /** Checks the program with the new name, which can already mean something else. */
  private def verified(places: List[Span]): Either[String, List[(Span, String)]] =
    val texts = places.groupBy(place => analysis.sourceAt(place.start)).map { (source, some) =>
      val text = some.sortBy(-_.start).foldLeft(source.text)((text, place) => text.patch(place.start - source.start, newName, place.end - place.start))
      Path.of(source.name).toAbsolutePath.normalize -> text
    }
    val after = workspace.withTexts(texts)(workspace.check(file))
    /** Where something is after the change. */
    def moved(place: Int): (String, Int) =
      val source = analysis.sourceAt(place)
      (source.name, place - source.start + places.filter(other => other.start < place && analysis.sourceAt(other.start) == source).map(other => newName.length - (other.end - other.start)).sum)
    def placeAfter(place: Int): (String, Int) =
      val source = after.sourceAt(place)
      (source.name, place - source.start)
    def uses(analysis: Analysis, shown: Int => (String, Int)) =
      analysis.references.map(r => shown(r.place.start) -> r.key.map(key => if key.isLibrary then ("", key.start) else shown(key.start))).toMap
    val problem = after.errors.headOption.map(error => s"'$newName' doesn't work here: ${error.message}")
      .orElse(Option.when(uses(analysis, moved) != uses(after, placeAfter))(s"'$newName' already stands for something else here"))
    problem.toLeft(places.map(_ -> newName))

object Renaming:
  /** Why a definition has to keep its name. */
  def check(analysis: Analysis, one: Reference): Option[String] = one.key match
    case None => Some("this has no name that can change")
    case Some(key) =>
      val family = analysis.family(key)
      if key.isLibrary then Some("this is a part of the library")
      else if family.exists(_.isLibrary) then Some("this replaces a method of the library, so it has to keep its name")
      else if family.exists(key => !analysis.isEditable(key)) then Some("this belongs to a package that the project only uses")
      else if one.what.isInstanceOf[jez.typed.Signature] && analysis.sourceAt(one.place.start).text.startsWith("main", key.start - analysis.sourceAt(key.start).start) && !one.what.asInstanceOf[jez.typed.Signature].self.isDefined then Some("a program starts with 'main'")
      else None
