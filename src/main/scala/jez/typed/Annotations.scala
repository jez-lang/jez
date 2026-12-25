package jez.typed

import jez.syntax
import jez.syntax.{Annotation, Span, TextPiece}

/** What a field or a case is called outside the program, for example in a file. `aliases` are more names to accept when
  * reading. What is skipped is neither read nor written. `digits` are how many a `Decimal` has in Avro, in all and behind
  * the point.
  */
final case class Naming(name: String, aliases: List[String] = Nil, isSkipped: Boolean = false, digits: Option[(Int, Int)] = None)

/** Reads annotations such as `@name("e-mail")`. Only jez itself defines them. */
private final class Annotations(errors: Errors):
  import Annotations.*

  /** Applies the annotations of a type to its cases and their fields. */
  def read(data: DataType, ofType: List[Annotation], cases: List[(DataCase, List[Annotation], List[syntax.Param])]): Unit =
    if ofType.nonEmpty || cases.exists((_, ofCase, params) => ofCase.nonEmpty || params.exists(_.annotations.nonEmpty)) then
      val place = if data.isEnum then Place.Enum else Place.Record
      val rule = one(ofType, place, "names").flatMap(rename)
      val renamed = rule.getOrElse(identity[String])
      for (dataCase, ofCase, params) <- cases do
        if data.isEnum then dataCase.naming = naming(dataCase.name, ofCase, Place.Case, hasDefault = false, renamed)
        for (field, param) <- dataCase.parameters.zip(params) do
          field.naming = naming(field.name, param.annotations, Place.Field, param.default.isDefined, renamed)
          for annotation <- param.annotations.find(_.name == "decimal") if !hasDecimal(field.variable.tpe) do
            errors.report(s"'@decimal' is for a Decimal, and '${field.name}' has none", annotation.span)
        val fields = dataCase.parameters.zip(params).filterNot(_._1.naming.isSkipped)
        reportTwice(fields.map((field, param) => (field.name, field.naming, param.span)), "fields")
      if data.isEnum then
        // With only a rule for all names, the problem is in the rule.
        def spanOf(ofCase: List[Annotation]) = (ofCase ++ ofType).headOption.fold(Span(0, 0))(_.span)
        reportTwice(cases.map((one, ofCase, _) => (one.name, one.naming, spanOf(ofCase))), "cases")
      for annotation <- one(ofType, place, "tag"); tag <- text(annotation) do
        if cases.forall((one, _, _) => one.params.isEmpty) then errors.report(s"'@tag' needs a case with fields, and '${data.name}' has none", annotation.span)
        data.tag = tag
      for annotation <- ofType.find(_.name == "tag"); (one, _, _) <- cases; field <- one.parameters if !field.naming.isSkipped do
        if field.naming.name == data.tag || field.naming.aliases.contains(data.tag) then
          errors.report(s"the tag '${data.tag}' is also the name of a field of '${one.name}'", annotation.span)

  private def naming(name: String, annotations: List[Annotation], place: Place, hasDefault: Boolean, renamed: String => String): Naming =
    val own = one(annotations, place, "name").flatMap(text)
    val aliases = annotations.filter(_.name == "alias").flatMap(text)
    val skip = one(annotations, place, "skip")
    for annotation <- skip do
      if annotation.args.nonEmpty then errors.report("'@skip' takes no arguments", annotation.span)
      else if !hasDefault then errors.report(s"'@skip' needs a default value for '$name', because nothing else gives it one", annotation.span)
      else for other <- annotations.find(_.name != "skip") do errors.report(s"'$name' has '@skip', so it needs no '@${other.name}'", other.span)
    Naming(own.getOrElse(renamed(name)), aliases, skip.isDefined, one(annotations, place, "decimal").flatMap(digits))

  /** The annotation with this name. Also reports what can't stand in this place. */
  private def one(annotations: List[Annotation], place: Place, name: String): Option[Annotation] =
    // Every place asks for one of these exactly once.
    if name == "name" || name == "names" then
      for annotation <- annotations do
        known.get(annotation.name) match
          case None => errors.report(s"there is no annotation '@${annotation.name}'. jez has ${known.keys.map(name => s"'@$name'").mkString(", ")}", annotation.span)
          case Some(places) if !places.contains(place) =>
            errors.report(s"'@${annotation.name}' can't stand before ${place.name}, only before ${places.map(_.name).mkString(" or ")}", annotation.span)
          case _ => ()
      for repeated <- annotations.filter(one => known.contains(one.name) && one.name != "alias").groupBy(_.name).values; second <- repeated.lift(1) do
        errors.report(s"'@${second.name}' is written twice", second.span)
    annotations.find(_.name == name).filter(_ => known(name).contains(place))

  private def text(annotation: Annotation): Option[String] = annotation.args match
    case List(syntax.Argument(None, syntax.Expr.Text(List(TextPiece.Characters(value))), false)) if value.exists(_ < ' ') =>
      errors.report(s"the text of '@${annotation.name}' can't have a line break or another control character in it", annotation.span)
      None
    case List(syntax.Argument(None, syntax.Expr.Text(List(TextPiece.Characters(value))), false)) if value.nonEmpty => Some(value)
    case _ =>
      errors.report(s"'@${annotation.name}' needs one text, as in '@${annotation.name}(\"${examples.getOrElse(annotation.name, "name")}\")'", annotation.span)
      None

  /** `@decimal(10, 2)` */
  private def digits(annotation: Annotation): Option[(Int, Int)] = annotation.args match
    case List(syntax.Argument(None, syntax.Expr.WholeNumber(all, _, _), false), syntax.Argument(None, syntax.Expr.WholeNumber(behind, _, _), false))
        if all >= 1 && all <= 38 && behind <= all => Some((all.toInt, behind.toInt))
    case _ =>
      errors.report("'@decimal' needs how many digits a number has in all, at most 38, and how many of them behind the point, as in '@decimal(10, 2)'", annotation.span)
      None

  /** Whether a type is a `Decimal`, or holds some without a record around them. */
  private def hasDecimal(tpe: Type): Boolean = tpe.known match
    case tpe if tpe.isExact               => true
    case Type.Unknown | _: Type.Param     => true
    case Type.Data(definition, args)      => definition.isLibrary && args.exists(hasDecimal)
    case _                                => false

  private def rename(annotation: Annotation): Option[String => String] = annotation.args match
    case List(syntax.Argument(None, syntax.Expr.Name(name), false)) if rules.contains(name) => Some(rules(name))
    case _ =>
      errors.report("'@names' needs 'snakeCase', 'kebabCase', 'camelCase' or 'upperCase', as in '@names(snakeCase)'", annotation.span)
      None

  private def reportTwice(named: List[(String, Naming, Span)], what: String): Unit =
    val all = for (name, naming, span) <- named.distinctBy(_._1); outside <- (naming.name :: naming.aliases) yield (outside, name, span)
    for ((outside, name, span), index) <- all.zipWithIndex; (_, first, _) <- all.take(index).find(_._1 == outside) do
      errors.report(if first == name then s"'$name' has the name '$outside' twice" else s"the $what '$first' and '$name' both have the name '$outside'", span)

private[jez] object Annotations:
  private enum Place(val name: String):
    case Record extends Place("a record")
    case Enum extends Place("an enum")
    case Field extends Place("a field")
    case Case extends Place("a case")

  private val known = scala.collection.immutable.ListMap(
    "name" -> List(Place.Field, Place.Case),
    "names" -> List(Place.Record, Place.Enum),
    "alias" -> List(Place.Field, Place.Case),
    "skip" -> List(Place.Field),
    "tag" -> List(Place.Enum),
    "decimal" -> List(Place.Field)
  )

  private val examples = Map("name" -> "e-mail", "alias" -> "mail", "tag" -> "kind")

  private val rules: Map[String, String => String] = Map(
    "snakeCase" -> (words(_).map(_.toLowerCase).mkString("_")),
    "kebabCase" -> (words(_).map(_.toLowerCase).mkString("-")),
    "upperCase" -> (words(_).map(_.toUpperCase).mkString("_")),
    "camelCase" -> { name =>
      val parts = words(name).map(_.toLowerCase)
      (parts.take(1) ++ parts.drop(1).map(_.capitalize)).mkString
    }
  )

  /** `fullName` has two words, and so does `HTTPServer`. */
  def words(name: String): List[String] =
    name.split("_+|(?<=[\\p{Ll}\\p{N}])(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})").toList.filter(_.nonEmpty)
