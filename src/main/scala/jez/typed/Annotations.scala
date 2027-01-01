package jez.typed

import jez.core.Promise
import jez.syntax
import jez.syntax.{Annotation, Span, TextPiece}

/** What a field or a case is called outside the program, for example in a file. `aliases` are more names to accept when
  * reading. What is skipped is neither read nor written. `digits` are how many a `Decimal` has in Avro, in all and behind
  * the point. `isGiven` tells whether an annotation says the name. With a `unit`, files only have the number in it. With
  * `isText`, a `Decimal` is a text in files.
  */
final case class Naming(name: String, aliases: List[String] = Nil, isSkipped: Boolean = false, digits: Option[(Int, Int)] = None, isGiven: Boolean = false, unit: Option[syntax.Scale] = None, isText: Boolean = false):
  /** The same for CSV files, where everything is a text already. */
  def inTable: Naming = copy(isText = false)

/** Reads annotations such as `@name("e-mail")`. Only jez itself defines them. */
private final class Annotations(errors: Errors, notes: Option[Notes], typer: Typer):
  import Annotations.*

  /** Applies the annotations of a type to its cases and their fields. */
  def read(data: DataType, ofType: List[Annotation], cases: List[(DataCase, List[Annotation], List[syntax.Param])]): Unit =
    if data.isClass then
      checkPlaces(ofType, Place.Class)
      checkService(data, ofType)
      data.path = ofType.find(_.name == "path").flatMap(path)
    else if data.isObject then
      checkPlaces(ofType, Place.Object)
      checkService(data, ofType)
    else if ofType.nonEmpty || cases.exists((_, ofCase, params) => ofCase.nonEmpty || params.exists(_.annotations.nonEmpty)) then
      val place = if data.isEnum then Place.Enum else Place.Record
      data.table = one(ofType, place, "table").flatMap(text)
      val rule = one(ofType, place, "names").flatMap(rename)
      val renamed = rule.getOrElse(identity[String])
      for (dataCase, ofCase, params) <- cases do
        if data.isEnum then dataCase.naming = naming(dataCase.name, ofCase, Place.Case, hasDefault = false, renamed)
        for (field, param) <- dataCase.parameters.zip(params) do
          field.naming = naming(field.name, param.annotations, Place.Field, param.default.isDefined, renamed)
          for annotation <- one(param.annotations, Place.Field, "unit"); scale <- unit(annotation, field.name, field.variable.tpe) do
            field.naming = field.naming.copy(unit = Some(scale))
          for annotation <- one(param.annotations, Place.Field, "text") if isText(annotation, field.name, field.variable.tpe) do
            field.naming = field.naming.copy(isText = true)
            for other <- param.annotations.find(_.name == "decimal") do errors.report(s"'${field.name}' is a text in files, so it needs no '@decimal'", other.span)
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

  private def checkService(data: DataType, ofType: List[Annotation]): Unit =
    for annotation <- ofType.find(_.name == "service") do
      if annotation.args.nonEmpty then errors.report("'@service' takes no arguments", annotation.span)
      else if data.typeParams.nonEmpty then errors.report(s"'${data.name}' has type parameters, so it can't be a service. Nothing says what they stand for", annotation.span)

  /** Applies the annotations of a function and its parameters. */
  def readFunction(signature: Signature, source: syntax.Definition.Function): Unit =
    if source.annotations.nonEmpty then
      checkPlaces(source.annotations, Place.Function)
      source.annotations.filter(one => methods.contains(one.name)) match
        case first :: second :: _ if second.name != first.name => errors.report(s"a function can't have both '@${first.name}' and '@${second.name}'", second.span)
        case first :: _ if !signature.place.isInstanceOf[jez.typed.Place.Method] => errors.report(Routes.needsController, first.span)
        case first :: _ => signature.route = path(first).map(Route(methods(first.name), _, first.span))
        case Nil        => ()
      for annotation <- source.annotations.find(_.name == "test") do
        if signature.place != jez.typed.Place.File then errors.report("only a function outside of types can be a test", annotation.span)
        else signature.testText = if annotation.args.isEmpty then Some("") else text(annotation).orElse(Some(""))
      for annotation <- source.annotations.find(_.name == "simulated") do
        if annotation.args.nonEmpty then errors.report("'@simulated' takes no arguments", annotation.span)
        else if signature.testText.isEmpty then errors.report("'@simulated' is for tests, so it needs '@test' too", annotation.span)
        else signature.isSimulated = true
      for promise <- Promise.values; annotation <- source.annotations.find(_.name == promise.annotation) do
        if annotation.args.nonEmpty then errors.report(s"'@${annotation.name}' takes no arguments", annotation.span)
        else if !signature.isFinished then errors.report(s"'${signature.name}' has no code here, so it can't have '@${annotation.name}'. It can stand before the methods that have some", annotation.span)
        else signature.promises :+= promise
      for annotation <- source.annotations.find(_.name == "service") do
        def wrong(problem: String) = errors.report(problem, annotation.span)
        val name = signature.name
        if annotation.args.nonEmpty then wrong("'@service' takes no arguments")
        else if signature.place != jez.typed.Place.File then wrong("only a function outside of types can be a service")
        else if signature.testText.isDefined then wrong("a function can't have both '@test' and '@service'")
        else if signature.typeParams.nonEmpty then wrong(s"'$name' has type parameters, so it can't be a service. Nothing says what they stand for")
        else if signature.parameters.exists(_.kind == syntax.ParamKind.OnDemand) then wrong(s"'$name' has a parameter with '=>', so it can't be a service")
        else signature.result.known match
          case Type.Unit                    => wrong(s"'$name' gives nothing back, so it can't be a service")
          case Type.Data(DataType.Result, _) => wrong(s"'$name' gives a Result, but creating a service can't fail. Call it in 'main', and pass what it gives to 'inject'")
          case Type.Data(DataType.Option, _) => wrong(s"'$name' gives an optional, but a service is always there. Call it in 'main', and pass what it gives to 'inject'")
          case _                            => signature.isService = true
      for annotation <- source.annotations if annotation.name == "open" || annotation.name == "close" do
        def wrong(problem: String) = errors.report(problem, annotation.span)
        val name = s"'@${annotation.name}'"
        val givesUnit = signature.result.known match
          case Type.Unit | Type.Unknown                      => true
          case Type.Data(DataType.Result, List(value, _))    => value.known == Type.Unit
          case _                                             => false
        if annotation.args.nonEmpty then wrong(s"$name takes no arguments")
        else if !signature.place.isInstanceOf[jez.typed.Place.Method] then wrong(s"$name needs a method, which 'using' calls on its value")
        else if signature.isPrivate then wrong(s"'using' can't call '${signature.name}', because it is private")
        else if signature.params.isEmpty then wrong(s"'${signature.name}' needs parentheses, because it does something")
        else if signature.parameters.exists(!_.hasDefault) then wrong(s"'using' can't give arguments to '${signature.name}', so its parameters need defaults")
        else if !givesUnit then wrong(s"'${signature.name}' has to give Unit or a Result with Unit, because nothing gets what it gives")
        else if annotation.name == "open" then signature.opens = true
        else signature.closes = true
    val params = signature.parameters.zip(source.params.getOrElse(Nil)).filter(_._2.annotations.nonEmpty)
    // Only the library can say how to count references. See `isLent` in the internal tree.
    val (lent, others) = params.partition((_, param) => signature.isLibrary && param.annotations.map(_.name) == List("_lent"))
    for (parameter, _) <- lent do parameter.variable.isLent = true
    for (parameter, param) <- others do
      checkPlaces(param.annotations, Place.Parameter)
      def named(name: String) = param.annotations.find(_.name == name).flatMap(text)
      for name <- named("name") do parameter.naming = Naming(name)
      parameter.origin = named("header").map(RequestPart.Header(_)).orElse(named("cookie").map(RequestPart.Cookie(_)))
      for other <- param.annotations.lift(1) if known.contains(other.name) && other.name != param.annotations.head.name do
        errors.report(s"a parameter can't have both '@${param.annotations.head.name}' and '@${other.name}'", other.span)

  /** The path of an annotation. Without one, a method answers at the path of its class. */
  private def path(annotation: Annotation): Option[String] =
    if annotation.args.isEmpty && annotation.name != "path" then Some("")
    else text(annotation).filter { path =>
      val problem = Routes.problemIn(path)
      for message <- problem do errors.report(message, annotation.span)
      problem.isEmpty
    }

  private def naming(name: String, annotations: List[Annotation], place: Place, hasDefault: Boolean, renamed: String => String): Naming =
    val own = one(annotations, place, "name").flatMap(text)
    val aliases = annotations.filter(_.name == "alias").flatMap(text)
    val skip = one(annotations, place, "skip")
    for annotation <- skip do
      if annotation.args.nonEmpty then errors.report("'@skip' takes no arguments", annotation.span)
      else if !hasDefault then errors.report(s"'@skip' needs a default value for '$name', because nothing else gives it one", annotation.span)
      else for other <- annotations.find(_.name != "skip") do errors.report(s"'$name' has '@skip', so it needs no '@${other.name}'", other.span)
    Naming(own.getOrElse(renamed(name)), aliases, skip.isDefined, one(annotations, place, "decimal").flatMap(digits), isGiven = own.isDefined || renamed(name) != name)

  /** The annotation with this name. Also reports what can't stand in this place. */
  private def one(annotations: List[Annotation], place: Place, name: String): Option[Annotation] =
    // Every place asks for one of these exactly once.
    if name == "name" || name == "names" then checkPlaces(annotations, place)
    annotations.find(_.name == name).filter(_ => known(name).contains(place))

  private def checkPlaces(annotations: List[Annotation], place: Place): Unit =
    for notes <- notes; annotation <- annotations if notes.isMarked(annotation.name) do notes.offer(candidates(Some(place)))
    for annotation <- annotations do
      known.get(annotation.name) match
        case None => errors.report(s"there is no annotation '@${annotation.name}'. jez has ${known.keys.map(name => s"'@$name'").mkString(", ")}", annotation.span)
        case Some(places) if !places.contains(place) =>
          val names = places.map(_.name)
          val shown = if names.length == 1 then names.head else s"${names.init.mkString(", ")} or ${names.last}"
          errors.report(s"'@${annotation.name}' can't stand before ${place.name}, only before $shown", annotation.span)
        case _ => ()
    for repeated <- annotations.filter(one => known.contains(one.name) && one.name != "alias").groupBy(_.name).values; second <- repeated.lift(1) do
      errors.report(s"'@${second.name}' is written twice", second.span)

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

  /** `@unit("km/h")` */
  private def unit(annotation: Annotation, field: String, tpe: Type): Option[syntax.Scale] =
    def wrong(message: String) =
      errors.report(message, annotation.span)
      None
    text(annotation).flatMap { unit =>
      typer.noteUnits(unit, annotation.args.head.value.span.end - 1)
      val parts = syntax.Units.parts(unit).map(_._2)
      if tpe.known == Type.Unknown then None
      else FieldInFile.powersOf(tpe) match
        case None => wrong(s"'@unit' is for a quantity or a Duration, and '$field' is ${JsonCode.article(tpe)}")
        case Some(powers) => syntax.Units.read(unit, typer.factor) match
          case None if parts.exists(typer.isOwnUnit) => None // Its definition has an error.
          case None =>
            val name = parts.find(typer.factor(_).isEmpty).get
            wrong(if syntax.Units.calendar.contains(name) then s"'$name' has no fixed length, so it can't be the unit of a field" else s"there is no unit '$name'")
          case Some(scale) if scale.powers != powers => wrong(s"'$unit' doesn't measure what ${JsonCode.article(tpe)} does")
          case found                                 => found
    }

  /** Whether `@text` fits here. */
  private def isText(annotation: Annotation, field: String, tpe: Type): Boolean =
    def fits(tpe: Type): Boolean = tpe.known match
      case Type.Data(DataType.Option, List(inner)) if !JsonCode.isOption(inner) => fits(inner)
      case other                                                              => other.isExact || other == Type.Unknown
    if annotation.args.nonEmpty then errors.report("'@text' takes no arguments", annotation.span)
    else if !fits(tpe) then errors.report(s"'@text' is for a Decimal, and '$field' is ${JsonCode.article(tpe)}", annotation.span)
    annotation.args.isEmpty && fits(tpe)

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
  private[typed] enum Place(val name: String):
    case Record extends Place("a record")
    case Enum extends Place("an enum")
    case Field extends Place("a field")
    case Case extends Place("a case")
    case Class extends Place("a class")
    case Object extends Place("an object")
    case Function extends Place("a function")
    case Parameter extends Place("a parameter")

  /** What the annotations of routes stand for in HTTP. */
  private val methods = Map("get" -> "GET", "post" -> "POST", "put" -> "PUT", "patch" -> "PATCH", "delete" -> "DELETE")

  private val known = scala.collection.immutable.ListMap(
    "name" -> List(Place.Field, Place.Case, Place.Parameter),
    "names" -> List(Place.Record, Place.Enum),
    "alias" -> List(Place.Field, Place.Case),
    "skip" -> List(Place.Field),
    "tag" -> List(Place.Enum),
    "table" -> List(Place.Record),
    "decimal" -> List(Place.Field),
    "unit" -> List(Place.Field),
    "text" -> List(Place.Field),
    "path" -> List(Place.Class),
    "get" -> List(Place.Function),
    "post" -> List(Place.Function),
    "put" -> List(Place.Function),
    "patch" -> List(Place.Function),
    "delete" -> List(Place.Function),
    "header" -> List(Place.Parameter),
    "cookie" -> List(Place.Parameter),
    "test" -> List(Place.Function),
    "simulated" -> List(Place.Function),
    "service" -> List(Place.Class, Place.Object, Place.Function),
    "open" -> List(Place.Function),
    "close" -> List(Place.Function),
    "inverse" -> List(Place.Function),
    "noAllocation" -> List(Place.Function),
    "noWaiting" -> List(Place.Function)
  )

  /** What each annotation does, for an editor. */
  private[jez] val meanings = Map(
    "name" -> "The name in files, tables and requests, instead of the one in the program",
    "names" -> "A rule for the names in files of all fields and cases that have no `@name`: `snakeCase`, `kebabCase`, `camelCase` or `upperCase`",
    "alias" -> "One more name to accept when reading. There can be several.",
    "skip" -> "Leaves the field out when reading and writing. It needs a default value.",
    "tag" -> "The key that tells the cases of an enum apart in files, instead of `type`",
    "table" -> "The table of the record in a database",
    "decimal" -> "How many digits a `Decimal` has in Avro, in all and behind the point",
    "unit" -> "The unit of a quantity or a `Duration` in files, which then only have the number",
    "text" -> "Makes a `Decimal` a text in JSON and other files, such as `\"0.10\"`",
    "path" -> "What the paths of all routes of a controller start with",
    "get" -> "Answers `GET` requests for this path",
    "post" -> "Answers `POST` requests for this path",
    "put" -> "Answers `PUT` requests for this path",
    "patch" -> "Answers `PATCH` requests for this path",
    "delete" -> "Answers `DELETE` requests for this path",
    "header" -> "The parameter gets this header of the request",
    "cookie" -> "The parameter gets this cookie of the request",
    "test" -> "A test, which `jez test` runs",
    "simulated" -> "Runs the test with many orders of its tasks, and with a clock that jumps when all of them wait",
    "service" -> "`inject` creates it and passes it to the parameters that it fits",
    "open" -> "`using` calls the method before its block",
    "close" -> "`using` calls the method after its block, also if the work is cancelled",
    "inverse" -> "The function that undoes this one, for `under`. It holds in both directions.",
    "noAllocation" -> "The compiler checks that the function never asks for memory, also in what it calls",
    "noWaiting" -> "The compiler checks that the function never waits for a file, the network, a lock or another thread, also in what it calls"
  )

  /** The annotations for an editor, only those for a place if that is known. */
  private[jez] def candidates(place: Option[Place] = None): List[Notes.Candidate] =
    known.toList.filter((_, places) => place.forall(places.contains)).map((name, _) => Notes.Candidate(name, Notes.Kind.Word, ""))

  private val examples = Map("name" -> "e-mail", "alias" -> "mail", "tag" -> "kind", "table" -> "users", "unit" -> "km/h", "header" -> "X-Id", "cookie" -> "session", "test" -> "large orders get a discount") ++ ("path" :: methods.keys.toList).map(_ -> "/users")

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
