package jez.syntax

import scala.collection.mutable

import jez.syntax.TokenKind.{Identifier, Keyword, Symbol}

/** Reads jez source into a tree. It covers only the syntax in the language
  * document, and rejects everything else.
  */
object Parser:

  /** Returns the tree, or the first error. `start` is the offset of the file among all files of the program. */
  def parse(source: String, start: Int = 0): Either[SourceError, SourceFile] =
    try Right(Parser(Lexer.tokens(source, start), start).sourceFile())
    catch case failure: SyntaxFailure => Left(failure.error)

  /** The statements in an entry of `jez repl`, which can also have expressions outside of functions. The places are those
    * of the whole statements, with parentheses around them.
    */
  def parseEntry(source: String): Either[SourceError, List[(Statement, Span)]] =
    try Right(Parser(Lexer.tokens(source, 0), 0).entry())
    catch case failure: SyntaxFailure => Left(failure.error)

  /** Returns a tree also if there are errors. Then it goes by how lines are
    * indented, and an expression that is missing becomes a name without letters.
    */
  def recover(source: String, start: Int = 0): Recovered = parse(source, start) match
    case Right(tree) => Recovered(tree, Nil, Nil, isIncomplete = false)
    case Left(_) =>
      val recovery = Recovery(source, start)
      val tree = Parser(Lexer.tokens(source, start, recovery), start, Some(recovery)).sourceFile()
      Recovered(tree, recovery.errors.toList.sortBy(_.span.start), recovery.broken.toList, recovery.isIncomplete)

  /** A broken declaration can be absent even from the recovered tree. Count its
    * annotations with the same comment and string rules as the parser.
    */
  private[jez] def annotationCount(source: String, name: String): Int =
    val tokens = Lexer.tokens(source, 0, Recovery(source, 0))
    tokens.indices.drop(1).count(i => tokens(i - 1).kind == Symbol("@") && tokens(i).kind == Identifier(name))

  private val assignments = Set("=", "+=", "-=", "*=", "/=", "%=")
  private val definableOperators = Set("+", "-", "*", "/", "%", "==", "<", ">", "<=", ">=")
  private val prefixOperators = Set("-", "!", "~")
  private val infixOperators = Set(
    "+", "-", "*", "/", "%", "==", "!=", "<", ">", "<=", ">=", "&&", "||", "&", "|", "^", "<<", ">>", ">>>", "::", "->"
  )

  /** Scala's rule: the first character decides, and names bind most loosely. */
  private def precedence(operator: String): Int = operator.head match
    case '|'             => 1
    case '^'             => 2
    case '&'             => 3
    case '=' | '!'       => 4
    case '<' | '>'       => 5
    case ':'             => 6
    case '+' | '-'       => 7
    case '*' | '/' | '%' => 8
    case _ => if operator == between || operator == in then precedence("<") else 0

  private val between = "between"
  private val in = "in"
  private val rangeWords = Set("to", "until", "by")
  private val comparing = Set("==", "!=", "<", ">", "<=", ">=")

  private val scalaWords = Map("val" -> "vl", "var" -> "mt", "def" -> "fn")

  /** Where a definition stands, which decides what is allowed in it. */
  private enum Place(val name: String):
    case File extends Place("a file")
    case InObject extends Place("an object")
    case InClass extends Place("a class")
    case InRecord extends Place("a record")
    case InTrait extends Place("a trait")
    case InEnum extends Place("an enum")
    case InExtension extends Place("an extension")
    case InFunction extends Place("a function")

    def isType: Boolean = this match
      case InClass | InRecord | InTrait | InEnum => true
      case File | InObject | InExtension | InFunction => false

/** A line break matters only where the text before it could already be complete.
  * Everywhere else the parser asks for the next token without looking at line
  * breaks, which is what lets a line ending in `+` continue.
  */
private final class Parser(private var tokens: Vector[Token], start: Int, recovery: Option[Recovery] = None):
  import Parser.*

  private var index = 0

  /** True between parentheses or square brackets, where a line can't be complete. */
  private var ignoreLines = false

  /** True in a bound of `between`, unless brackets or a block inside it have begun. */
  private var isInBound = false

  /** Whether an `else` after this belongs to an `if` around it, and not to a loop. */
  private var isInThen = false

  /** How many `_` the current expression has that no `ShortLambda` holds yet. */
  private var placeholders = 0

  // Tokens

  private def current: Token = tokens(index)
  private def kind: TokenKind = current.kind
  private def peek(ahead: Int): TokenKind = tokens((index + ahead).min(tokens.length - 1)).kind
  private def previousEnd: Int = if index == 0 then start else tokens(index - 1).span.end

  private def advance(): Unit = if index < tokens.length - 1 then index += 1

  /** False when a line break may have ended the statement before the current token. */
  private def sameLine: Boolean = ignoreLines || !current.startsLine

  private def isSymbol(text: String): Boolean = kind == Symbol(text)
  private def isKeyword(text: String): Boolean = kind == Keyword(text)

  /** Whether the current token continues the line with this symbol. */
  private def continues(text: String): Boolean = sameLine && isSymbol(text)

  private def accept(expected: TokenKind): Boolean =
    val found = kind == expected
    if found then advance()
    found

  private def expect(text: String, where: String): Unit =
    if !accept(Symbol(text)) then
      if text == ")" || text == "]" || text == "}" then orMissing(s"'$text' $where")(()) else unexpected(s"'$text' $where")

  /** False while the parser tries something out. */
  private var canRecover = recovery.isDefined

  /** Stops, or goes on with `missing` for what isn't there. */
  private def orMissing[T](expected: String)(missing: => T): T =
    if !canRecover then unexpected(expected)
    else
      note(SourceError(s"expected $expected, found ${kind.describe}", current.span))
      missing

  private def note(error: SourceError): Unit = for recovery <- recovery do
    if recovery.lastError != error.span.start then recovery.errors += error
    recovery.lastError = error.span.start

  /** Reads one statement of several, with the end of its line. After an error, it goes to the next one. */
  private def orSkip(place: Place)(read: => Unit): Unit = recovery.filter(_ => canRecover) match
    case None => read
    case Some(recovery) =>
      val (from, before, saved) = (index, recovery.errors.length, placeholders)
      try
        read
        if index == from then skip(from, recovery)
      catch
        case failure: SyntaxFailure =>
          note(failure.error)
          placeholders = saved
          if place != Place.InFunction then recovery.isIncomplete = true
          skip(from, recovery)
      if place == Place.File && recovery.errors.length > before then recovery.broken += Span(tokens(from).span.start, previousEnd)

  /** Goes to the next line that isn't indented more than the one of the token `from`. */
  private def skip(from: Int, recovery: Recovery): Unit =
    val column = recovery.column(tokens(from).span.start)
    var depth = 0
    var isDone = false
    if index == from then advance()
    while !isDone && kind != TokenKind.End do
      val here = recovery.column(current.span.start)
      val isClosing = isSymbol("}") || isSymbol(")") || isSymbol("]")
      if current.startsLine then
        depth = 0
        if here < column || here == column && !isClosing then isDone = true
      else if isSymbol("{") then depth += 1
      else if isSymbol("}") then
        if depth == 0 then isDone = true
        depth -= 1
      if !isDone then advance()

  /** Whether a line is indented less than the first one of a block, so that the closing brace is missing. */
  private def isOutside(first: Token): Boolean =
    canRecover && first.startsLine && current.startsLine && !isSymbol("}") && recovery.exists(one => one.column(current.span.start) < one.column(first.span.start))

  private def unexpected(expected: String): Nothing =
    fail(s"expected $expected, found ${kind.describe}", current.span)

  private def name(what: String): String = kind match
    case Identifier(name) =>
      advance()
      name
    case Keyword(text) => fail(s"expected $what, but '$text' is a reserved word", current.span)
    case _             => unexpected(what)

  /** Builds a node reaching from `start` to the last token read. Its children
    * must be parsed before the call.
    */
  private def node[T](start: Int)(build: Span ?=> T): T =
    build(using Span(start, previousEnd.max(start)))

  private def here: Int = current.span.start

  private def withLines[T](ignored: Boolean)(body: => T): T =
    val saved = (ignoreLines, isInBound, isInThen)
    ignoreLines = ignored
    isInBound = false
    isInThen = false
    try body
    finally
      ignoreLines = saved._1
      isInBound = saved._2
      isInThen = saved._3

  /** Runs `body` and returns to the current state if it fails. */
  private def attempt[T](body: => T): Either[SyntaxFailure, T] =
    val saved = (tokens, index, placeholders)
    val couldRecover = canRecover
    canRecover = false
    try Right(body)
    catch
      case failure: SyntaxFailure =>
        tokens = saved._1
        index = saved._2
        placeholders = saved._3
        Left(failure)
    finally canRecover = couldRecover

  /** Reads items separated by commas up to `close`, whose opening bracket is already read. */
  private def commaSeparated[T](close: String)(item: => T): List[T] = withLines(ignored = true) {
    val items = List.newBuilder[T]
    if !isSymbol(close) then
      items += item
      while accept(Symbol(",")) do
        if !isSymbol(close) then items += item
        else if !current.startsLine then
          fail(s"a comma after the last item needs a line break before the '$close'", tokens(index - 1).span)
    expect(close, "or ','")
    items.result()
  }

  // Files and bodies

  def sourceFile(): SourceFile =
    val statements = definitions(Place.File)
    node(start)(SourceFile(statements))

  def entry(): List[(Statement, Span)] =
    val result = List.newBuilder[(Statement, Span)]
    skipSemicolons()
    while kind != TokenKind.End do
      val from = current.span.start
      val statement = kind match
        case Symbol("@") | Keyword("vl" | "mt" | "fn" | "type" | "record" | "class" | "trait" | "enum" | "object" | "extension" | "import" | "private" | "override" | "infix" | "weak") =>
          member(Place.File, readAnnotations())
        case Identifier("unit") if startsUnit => member(Place.File)
        case _                                => blockStatement()
      result += statement -> Span(from, previousEnd)
      if isSymbol("}") then unexpected("the end of the line")
      endStatement()
    result.result()

  /** Reads definitions up to the closing brace, or to the end of a file. */
  private def definitions(place: Place): List[Statement] =
    val result = List.newBuilder[Statement]
    var companions = 0
    skipSemicolons()
    val first = current
    def isStray = place == Place.File && canRecover && isSymbol("}")
    while (!isSymbol("}") || isStray) && kind != TokenKind.End && (place == Place.File || !isOutside(first)) do orSkip(place) {
      val start = current.span
      val annotations = readAnnotations()
      if place == Place.InEnum && isKeyword("case") then result ++= enumCases(annotations)
      else
        val definition = member(place, annotations)
        if definition.isInstanceOf[Definition.Companion] then
          companions += 1
          if companions > 1 then fail("a type can have only one companion 'object'", start)
        result += definition
      endStatement()
    }
    if place == Place.File && kind != TokenKind.End then unexpected("a definition")
    result.result()

  private def endStatement(): Unit =
    if isSymbol(";") then skipSemicolons()
    else if !isSymbol("}") && kind != TokenKind.End && !current.startsLine then
      unexpected("the end of the line")

  private def skipSemicolons(): Unit =
    while accept(Symbol(";")) do ()

  private def body(place: Place): List[Statement] =
    expect("{", s"to open the body of ${place.name}")
    withLines(ignored = false) {
      val result = definitions(place)
      expect("}", s"to close the body of ${place.name}")
      result
    }

  private def optionalBody(place: Place): List[Statement] =
    if continues("{") then body(place) else Nil

  /** Reads the annotations in front of something, such as `@name("e-mail")`. */
  private def readAnnotations(): List[Annotation] =
    val result = List.newBuilder[Annotation]
    while isSymbol("@") do
      val start = here
      advance()
      val annotationName = name("the name of an annotation")
      val args = if sameLine && accept(Symbol("(")) then commaSeparated(")")(argument()) else Nil
      result += node(start)(Annotation(annotationName, args))
    result.result()

  private def rejectAnnotations(annotations: List[Annotation], what: String): Unit =
    for first <- annotations.headOption do
      fail(s"an annotation can't stand before $what, only before a record, an enum, a class, an object, a function, a parameter, a field or a case", first.span)

  private def member(place: Place, annotations: List[Annotation] = Nil): Statement =
    if kind == TokenKind.End || isSymbol("}") then
      for last <- annotations.lastOption do fail("an annotation needs a record, an enum, a class, an object, a function, a field or a case after it", last.span)
    val start = annotations.headOption.fold(here)(_.span.start)
    val modifiers = readModifiers(place)
    val keyword = current.span
    if !List("record", "enum", "class", "object", "fn").exists(isKeyword) || peek(1) == Symbol("{") then rejectAnnotations(annotations, kind.describe)
    def allowed(places: Place*)(what: String): Unit =
      if !places.contains(place) then undecided(s"$what in ${place.name}", keyword)

    kind match
      case Keyword("vl" | "mt") =>
        if place == Place.InTrait then fail("a trait can't have stored fields", keyword)
        if place == Place.InRecord && isKeyword("mt") then fail("a record can't be changed, so it can't have a 'mt'", keyword)
        allowed(Place.File, Place.InObject, Place.InClass, Place.InRecord)("a value")
        value(start, modifiers)
      case Keyword("fn") => function(start, modifiers, place, annotations)
      case Keyword("object") if peek(1) == Symbol("{") =>
        if !place.isType then fail("an 'object' needs a name here, because it is not inside a type", keyword)
        if modifiers.nonEmpty then undecided("a companion 'object' with a modifier", Span(start, keyword.end))
        advance()
        val members = body(Place.InObject)
        node(start)(Definition.Companion(members))
      case Keyword("case") if place == Place.InEnum =>
        undecided("a 'case' with a modifier", Span(start, keyword.end))
      case Keyword("import") if modifiers.isEmpty =>
        allowed(Place.File, Place.InObject, Place.InClass)("an import")
        importStatement()
      case Keyword(text @ ("type" | "record" | "class" | "trait" | "enum" | "object" | "extension")) =>
        allowed(Place.File, Place.InObject, Place.InClass, Place.InFunction)(s"'$text'")
        if text == "extension" && modifiers.nonEmpty then
          undecided("an extension with a modifier", Span(start, keyword.end))
        advance()
        text match
          case "type"      => alias(start, modifiers)
          case "record"    => record(start, modifiers, annotations)
          case "class"     => classDefinition(start, modifiers, annotations)
          case "trait"     => traitDefinition(start, modifiers)
          case "enum"      => enumDefinition(start, modifiers, annotations)
          case "object"    => objectDefinition(start, modifiers, annotations)
          case "extension" => extensionDefinition(start)
      case Identifier("unit") if place == Place.File && annotations.isEmpty && startsUnit =>
        advance()
        val unitName = name("a name for the unit")
        advance()
        val size = expr()
        node(start)(Definition.Unit(modifiers, unitName, size))
      case Keyword("case") if peek(1) == Keyword("class") =>
        fail("jez has no 'case class'. Use 'record'", keyword)
      case _ if place == Place.InClass && modifiers.isEmpty =>
        rejectScalaWord()
        closedExpr()
      case _ =>
        rejectScalaWord()
        unexpected(s"a definition in ${place.name}")

  /** Whether `unit mile = ...` starts here. Everywhere else, `unit` is a name like others. */
  private def startsUnit: Boolean = peek(1).isInstanceOf[Identifier] && peek(2) == Symbol("=") && !tokens(index + 1).startsLine

  /** Catches Scala's `val x`, `var x` and `def x` with a message that names jez's word. */
  private def rejectScalaWord(): Unit = kind match
    case Identifier(word) if scalaWords.contains(word) =>
      peek(1) match
        case Identifier(_) => fail(s"jez has no '$word'. Use '${scalaWords(word)}'", current.span)
        case _             => ()
    case _ => ()

  private def readModifiers(place: Place): Set[Modifier] =
    var result = Set.empty[Modifier]
    var last = current.span
    while
      val next = kind match
        case Keyword("private")  => Some(Modifier.Private)
        case Keyword("override") => Some(Modifier.Override)
        case Keyword("infix")    => Some(Modifier.Infix)
        case Keyword("weak")     => Some(Modifier.Weak)
        case _                   => None
      next.foreach { modifier =>
        if result(modifier) then fail(s"${kind.describe} is written twice", current.span)
        last = current.span
        result += modifier
        advance()
      }
      next.isDefined
    do ()
    if (result(Modifier.Infix) || result(Modifier.Override)) && (!isKeyword("fn") || place == Place.File || place == Place.InFunction) then
      fail("only methods can be marked 'infix' or 'override'", last)
    if result(Modifier.Weak) && !isKeyword("vl") && !isKeyword("mt") then
      fail("only a 'vl' or 'mt' can be marked 'weak'", last)
    result

  private def importStatement(): Import =
    val start = here
    advance()
    // A package next to the file can be imported as a whole.
    val (path, selectors) =
      if peek(1) == Symbol(".") then importPath(List(name("a package name"))) else (Nil, List(importSelector()))
    if continues(",") then undecided("several imports on one line", current.span)
    node(start)(Import(path, selectors))

  /** `reversed` holds the names read so far, last one first. */
  private def importPath(reversed: List[String]): (List[String], List[ImportSelector]) =
    if !accept(Symbol(".")) then unexpected("'.' in the import")
    val selectorStart = here
    if accept(Symbol("*")) then (reversed.reverse, List(node(selectorStart)(ImportSelector.All())))
    else if accept(Symbol("{")) then
      val selectors = commaSeparated("}")(importSelector())
      if selectors.isEmpty then fail("an import needs at least one name", Span(selectorStart, previousEnd))
      (reversed.reverse, selectors)
    else if peek(1) == Symbol(".") then importPath(name("a name to import") :: reversed)
    else (reversed.reverse, List(importSelector()))

  private def importSelector(): ImportSelector =
    val start = here
    if accept(Symbol("*")) then node(start)(ImportSelector.All())
    else
      val imported = name("a name to import")
      if sameLine && accept(Identifier("as")) then
        if accept(Symbol("_")) then node(start)(ImportSelector.Hidden(imported))
        else
          val alias = name("the new name")
          node(start)(ImportSelector.Renamed(imported, alias))
      else node(start)(ImportSelector.Named(imported))

  // Definitions

  private def value(start: Int, modifiers: Set[Modifier]): Definition =
    val mutable = isKeyword("mt")
    advance()
    val target = targetPattern()
    val tpe = if accept(Symbol(":")) then Some(typeExpr()) else None
    val hasValue = accept(Symbol("="))
    val initial =
      if hasValue then closedExpr()
      else orMissing("'=' and a value")(Expr.Name("")(using Span(previousEnd, previousEnd)))
    node(start)(Definition.Value(modifiers, mutable, target, tpe, initial))

  /** The pattern after `vl`, `mt` or `for (`. A type or a `:` may follow, so it
    * can't be a typed pattern. A name on its own is always a new name.
    */
  private def targetPattern(): Pattern =
    consPattern(typed = false) match
      case reference @ Pattern.Reference(List(single)) => Pattern.Bind(single)(using reference.span)
      case other                                       => other

  private def wildcard(): Pattern =
    val start = here
    advance()
    node(start)(Pattern.Wildcard())

  private def function(start: Int, modifiers: Set[Modifier], place: Place, annotations: List[Annotation]): Definition =
    advance()
    val nameSpan = current.span
    val (functionName, isOperator) = functionNameOrOperator()
    val types = typeParams()
    val params =
      if sameLine && accept(Symbol("(")) then Some(functionParams("a function parameter"))
      else None
    if isSymbol("(") then undecided("a second list of parameters", current.span)
    if isOperator then
      if place == Place.File || place == Place.InFunction then fail("an operator must be defined inside a type or an extension", nameSpan)
      val count = params.fold(0)(_.length)
      functionName match
        case "-" if params.isDefined && count <= 1 => ()
        case "-"   => fail("'-' must have one parameter, or '()' to define '-x'", nameSpan)
        case "[]=" => if count != 2 then fail("'[]=' must have two parameters, the index and the new value", nameSpan)
        case _     => if count != 1 then fail(s"'$functionName' must have one parameter", nameSpan)
    if modifiers(Modifier.Infix) && !params.exists(_.length == 1) then
      fail("an 'infix' method must have one parameter", nameSpan)
    // `fn f() { ... }` is short for `fn f(): Unit = { ... }`.
    val isShort = sameLine && isSymbol("{")
    if !isShort then
      if !continues(":") then
        fail(s"'$functionName' needs a result type, such as ': Unit'", Span(previousEnd - 1, previousEnd))
      advance()
    val result = if isShort then Type.Named(List("Unit"), Nil)(using Span(previousEnd, previousEnd)) else typeExpr()
    val functionBody =
      if isShort || sameLine && accept(Symbol("=")) then Some(closedExpr())
      else if continues("{") then fail("a function body needs '=' before it", current.span)
      else if place == Place.InTrait then None
      else fail(s"'$functionName' needs '=' and a body. Only traits can leave it out", nameSpan)
    node(start)(Definition.Function(modifiers, functionName, types, params, result, functionBody, annotations))

  private def functionNameOrOperator(): (String, Boolean) = kind match
    case Symbol("[") if peek(1) == Symbol("]") =>
      advance()
      advance()
      if accept(Symbol("=")) then ("[]=", true) else ("[]", true)
    case Symbol("!=") => fail("'!=' can't be defined, because it follows from '=='", current.span)
    case Symbol(operator) if definableOperators(operator) =>
      advance()
      (operator, true)
    case Symbol(operator) if infixOperators(operator) || prefixOperators(operator) || assignments(operator) =>
      fail(s"'$operator' can't be defined", current.span)
    case _ => (name("a function name"), false)

  /** Reads parameters after their `(`. Only the last one can take any number of arguments. */
  private def functionParams(what: String): List[Param] =
    val params = commaSeparated(")")(param(what))
    params.dropRight(1).find(_.kind == ParamKind.Repeated).foreach { early =>
      fail("only the last parameter can take any number of arguments", early.span)
    }
    params

  private def param(what: String): Param =
    val start = here
    val annotations = readAnnotations()
    if Set("a class parameter", "an extended value", "a shared field")(what) then rejectAnnotations(annotations, what)
    val field = paramField(what)
    val paramName = name("a parameter name")
    expect(":", s"and the type of '$paramName'")
    val arrow = current.span
    val onDemand = accept(Symbol("=>"))
    if onDemand && (field.isDefined || Set("a record field", "an enum field", "a shared field")(what)) then
      fail("a field can't be evaluated only when used", arrow)
    val tpe = typeExpr()
    val star = current.span
    val repeated = accept(Symbol("*"))
    if onDemand && repeated then fail("a parameter can't have both '=>' and '*'", star)
    if repeated && isSymbol("=") then fail("a parameter with '*' can't have a default", current.span)
    val default = if accept(Symbol("=")) then Some(closedExpr()) else None
    val paramKind =
      if onDemand then ParamKind.OnDemand
      else if repeated then ParamKind.Repeated
      else ParamKind.Single
    node(start)(Param(paramName, tpe, default, paramKind, field, annotations))

  private def paramField(what: String): Option[Field] =
    val first = current
    val isPrivate = isKeyword("private")
    if isPrivate then
      if what != "a class parameter" then undecided(s"'private' on $what", first.span)
      advance()
    kind match
      case Keyword(word @ ("vl" | "mt")) =>
        if what == "a record field" then
          fail(s"record fields can always be read and never changed, so they don't take '$word'", current.span)
        if what != "a class parameter" then fail(s"$what can't be marked '$word'", current.span)
        advance()
        Some(Field(word == "mt", isPrivate))
      case Keyword(word @ ("weak" | "override")) => undecided(s"'$word' on $what", current.span)
      case _ =>
        if isPrivate then fail("'private' needs a 'vl' or 'mt' after it. Unmarked parameters are private already", first.span)
        None

  private def typeParams(): List[TypeParam] =
    val start = here
    if !continues("[") then Nil
    else
      advance()
      val result = commaSeparated("]")(typeParam())
      if result.isEmpty then fail("expected a type parameter between the brackets", Span(start, previousEnd))
      result

  private def typeParam(): TypeParam =
    val start = here
    // `in` and `out` are ordinary names everywhere else.
    val variance = (kind, peek(1)) match
      case (Identifier("in"), Identifier(_))  => Variance.In
      case (Identifier("out"), Identifier(_)) => Variance.Out
      case _                                  => Variance.Exact
    if variance != Variance.Exact then advance()
    val paramName = name("a type parameter")
    val requirement = if accept(Symbol(":")) then Some(namedType()) else None
    node(start)(TypeParam(paramName, variance, requirement))

  private def parents(): List[Type] =
    if sameLine && accept(Keyword("extends")) then
      val result = List.newBuilder[Type]
      while
        result += namedType()
        if continues("(") then fail("only traits can be extended, and they take no arguments", current.span)
        sameLine && accept(Symbol(","))
      do ()
      result.result()
    else Nil

  private def alias(start: Int, modifiers: Set[Modifier]): Definition =
    val aliasName = name("a name for the type")
    val types = typeParams()
    expect("=", "and a type")
    val tpe = typeExpr()
    node(start)(Definition.Alias(modifiers, aliasName, types, tpe))

  private def record(start: Int, modifiers: Set[Modifier], annotations: List[Annotation]): Definition =
    val recordName = name("a name for the record")
    val types = typeParams()
    expect("(", "and the fields of the record")
    val params = functionParams("a record field")
    val traits = parents()
    val members = optionalBody(Place.InRecord)
    node(start)(Definition.Record(modifiers, recordName, types, params, traits, members, annotations))

  private def classDefinition(start: Int, modifiers: Set[Modifier], annotations: List[Annotation]): Definition =
    val className = name("a name for the class")
    val types = typeParams()
    val params =
      if sameLine && accept(Symbol("(")) then functionParams("a class parameter")
      else Nil
    val traits = parents()
    val members = optionalBody(Place.InClass)
    node(start)(Definition.Class(modifiers, className, types, params, traits, members, annotations))

  private def traitDefinition(start: Int, modifiers: Set[Modifier]): Definition =
    val traitName = name("a name for the trait")
    val types = typeParams()
    val traits = parents()
    val members = optionalBody(Place.InTrait)
    node(start)(Definition.Trait(modifiers, traitName, types, traits, members))

  private def enumDefinition(start: Int, modifiers: Set[Modifier], annotations: List[Annotation]): Definition =
    val nameSpan = current.span
    val enumName = name("a name for the enum")
    val types = typeParams()
    val shared = if continues("(") then { advance(); functionParams("a shared field") } else Nil
    val traits = parents()
    val outer = sharedValues
    sharedValues = Map.empty
    val members = body(Place.InEnum)
    val written = sharedValues
    sharedValues = outer
    val cases = members.collect { case one: Definition.EnumCase => one }
    if cases.isEmpty then fail(s"'$enumName' needs at least one 'case'", nameSpan)
    for one <- cases; (name, _, span) <- written.get(one) if name != enumName || shared.isEmpty do
      fail(if name == enumName then s"'$enumName' has no fields for its cases. Write them after its name, as in 'enum $enumName(size: Int)'" else s"a case can only extend its own enum, '$enumName'", span)
    val fields = sharedFields(enumName, shared, cases, written)
    node(start)(Definition.Enum(modifiers, enumName, types, traits, members ++ fields, annotations))

  /** What the cases of an enum write after `extends`: the name, the arguments and where. */
  private var sharedValues = Map.empty[Definition.EnumCase, (String, List[Argument], Span)]

  /** Each shared field of an enum becomes a method that has a value for every case. */
  private def sharedFields(
      enumName: String,
      shared: List[Param],
      cases: List[Definition.EnumCase],
      written: Map[Definition.EnumCase, (String, List[Argument], Span)]
  ): List[Definition.Function] =
    val values = cases.map { one =>
      val args = written.get(one).fold(Nil)(_._2)
      for arg <- args if arg.spread do fail("a shared field takes one value", arg.span)
      val (named, others) = args.partition(_.name.isDefined)
      for arg <- others.drop(shared.length) do fail(s"'$enumName' has ${shared.length} shared ${if shared.length == 1 then "field" else "fields"}", arg.span)
      for arg <- named if !shared.drop(others.length).exists(p => arg.name.contains(p.name)) do
        fail(if shared.exists(p => arg.name.contains(p.name)) then s"'${arg.name.get}' has two values" else s"'$enumName' has no shared field '${arg.name.get}'", arg.span)
      for twice <- named.diff(named.distinctBy(_.name)) do fail(s"'${twice.name.get}' has two values", twice.span)
      val byName = shared.zip(others).map((param, arg) => param.name -> arg.value).toMap ++ named.map(arg => arg.name.get -> arg.value)
      for param <- shared if !byName.contains(param.name) && param.default.isEmpty do
        fail(s"'${one.name}' needs a value for '${param.name}', as in 'case ${one.name} extends $enumName(${shared.map(_.name).mkString(", ")})'", one.span)
      // The values are the bodies of methods, where the name of a field is the field itself.
      for param <- shared; value <- byName.get(param.name) if !one.params.exists(_.exists(_.name == param.name)) && mentions(value, param.name) do
        fail(s"'${param.name}' needs itself here", value.span)
      one -> byName
    }
    shared.map { param =>
      val span = param.span
      val choices = values.map { (one, byName) =>
        val pattern = one.params match
          case None         => Pattern.Reference(List(one.name))(using one.span)
          case Some(params) => Pattern.Constructor(List(one.name), params.map(p => Pattern.Bind(p.name)(using p.span)))(using one.span)
        MatchCase(pattern, None, byName.getOrElse(param.name, param.default.get))(using one.span)
      }
      Definition.Function(Set.empty, param.name, Nil, None, param.tpe, Some(Expr.Match(Expr.This()(using span), choices)(using span)))(using span)
    }

  private def mentions(part: Any, name: String): Boolean = part match
    case Expr.Name(found)   => found == name
    case parts: Iterable[?] => parts.exists(mentions(_, name))
    case part: Product      => part.productIterator.exists(mentions(_, name))
    case _                  => false

  /** Reads `case Circle(r: Double)`, or `case Red, Green`, which gives a node for each name. */
  private def enumCases(annotations: List[Annotation]): List[Definition] =
    val start = annotations.headOption.fold(here)(_.span.start)
    advance()
    val cases = List.newBuilder[Definition]
    var caseStart = start
    while
      val nameStart = here
      val caseName = name("a name for the case")
      if continues("[") then fail(s"a 'case' can't have type parameters of its own. Give them to the enum, or use a trait and a record for each case", current.span)
      val params =
        if sameLine && accept(Symbol("(")) then Some(functionParams("an enum field"))
        else None
      val parent = Option.when(sameLine && isKeyword("extends")) {
        advance()
        val parentStart = here
        val parentName = name("the name of the enum")
        val args = if continues("(") then { advance(); commaSeparated(")")(argument()) } else Nil
        (parentName, args, Span(parentStart, previousEnd))
      }
      if (params.isDefined || parent.isDefined) && (continues(",") || caseStart != start) then
        fail("a 'case' with fields or 'extends' needs its own line and its own 'case'", Span(nameStart, previousEnd))
      val made = node(caseStart)(Definition.EnumCase(caseName, params, annotations))
      for found <- parent do sharedValues += made -> found
      cases += made
      val comma = current.span
      val more = sameLine && accept(Symbol(","))
      if more && annotations.nonEmpty then fail("a 'case' with an annotation needs its own line and its own 'case'", comma)
      caseStart = here
      more
    do ()
    cases.result()

  private def objectDefinition(start: Int, modifiers: Set[Modifier], annotations: List[Annotation]): Definition =
    val objectName = name("a name for the object")
    val traits = parents()
    val members = optionalBody(Place.InObject)
    node(start)(Definition.Object(modifiers, objectName, traits, members, annotations))

  private def extensionDefinition(start: Int): Definition =
    val types = typeParams()
    expect("(", "and the extended type")
    val target = withLines(ignored = true)(param("an extended value"))
    if target.default.isDefined || target.kind != ParamKind.Single then
      fail("an extended value has only a name and a type", target.span)
    expect(")", "after the extended type")
    val traits = parents()
    val members = body(Place.InExtension)
    node(start)(Definition.Extension(types, target, traits, members))

  // Types

  private def typeExpr(): Type =
    val start = here
    if isSymbol("(") then
      advance()
      val elements = commaSeparated(")")(typeExpr())
      if sameLine && accept(Symbol("=>")) then
        val result = typeExpr()
        node(start)(Type.Function(elements, result))
      else functionTypeRest(start, optionalType(start, grouped(start, elements)))
    else functionTypeRest(start, simpleType())

  private def functionTypeRest(start: Int, first: Type): Type =
    if sameLine && accept(Symbol("=>")) then
      val result = typeExpr()
      node(start)(Type.Function(List(first), result))
    else first

  private def grouped(start: Int, elements: List[Type]): Type = elements match
    case Nil          => fail("'()' is not a type. Write 'Unit'", Span(start, previousEnd))
    case List(single) => single
    case several      => node(start)(Type.Tuple(several))

  /** A type that is not a function, unless it is in parentheses. */
  private def simpleType(): Type =
    val start = here
    val base =
      if accept(Symbol("(")) then
        val elements = commaSeparated(")")(typeExpr())
        grouped(start, elements)
      else namedType()
    optionalType(start, base)

  private def optionalType(start: Int, base: Type): Type =
    var result = base
    splitTypeEnd()
    while sameLine && accept(Symbol("+")) do
      result = node(start)(Type.Optional(result))
      splitTypeEnd()
    result

  /** Inside a type, `+=` is a `+` that belongs to the type and then a `=`. */
  private def splitTypeEnd(): Unit =
    if continues("+=") then
      val Token(_, span, startsLine) = current
      val plus = Token(Symbol("+"), Span(span.start, span.start + 1), startsLine)
      val next = tokens(index + 1)
      val isArrow = next.kind == Symbol(">") && next.span.start == span.end
      val rest =
        if isArrow then Token(Symbol("=>"), Span(span.start + 1, next.span.end), false)
        else Token(Symbol("="), Span(span.start + 1, span.end), false)
      tokens = tokens.patch(index, List(plus, rest), if isArrow then 2 else 1)

  private def namedType(): Type =
    val start = here
    val path = List.newBuilder[String]
    path += name("a type")
    while sameLine && accept(Symbol(".")) do path += name("a type")
    val args =
      if sameLine && accept(Symbol("[")) then
        val result = commaSeparated("]")(typeExpr())
        if result.isEmpty then fail("expected a type between the brackets", Span(start, previousEnd))
        result
      else Nil
    // A unit, as in `Quantity[km/h]`. It is one name, which only a `Quantity` knows.
    var unit = path.result()
    if args.isEmpty && unit.length == 1 then
      // A `*` can also mean several values, as in `keys: K*`.
      def goesOn = isSymbol("/") || isSymbol("*") && peek(1).isInstanceOf[Identifier] && !tokens(index + 1).startsLine
      while sameLine && goesOn do
        val Symbol(symbol) = kind: @unchecked
        advance()
        unit = List(s"${unit.head}$symbol${name("a unit")}")
    node(start)(Type.Named(unit, args))

  // Expressions

  /** An expression where a lone `_` has nothing around it to become a function of. */
  private def closedExpr(): Expr =
    expr() match
      case lone: Expr.Placeholder => lonePlaceholder(lone.span)
      case other                  => other

  private def lonePlaceholder(span: Span): Nothing =
    fail("'_' has no expression around it here. Write a function such as 'x => x'", span)

  /** As in Scala, a `_` makes a function of the closest expression around it,
    * and an expression that is only `_` leaves that to the next one out:
    * `f(_ + 1)` is `f(x => x + 1)`, but `f(_)` is `x => f(x)`.
    */
  private def expr(): Expr =
    val outer = placeholders
    placeholders = 0
    val result = openExpr()
    result match
      case lone: Expr.Placeholder =>
        placeholders = outer + 1
        Expr.Placeholder(outer)(using lone.span)
      case _ =>
        val count = placeholders
        placeholders = outer
        if count == 0 then result else Expr.ShortLambda(count, result)(using result.span)

  /** An operator expression in a place that can't be made a function with `_`. */
  private def condition(): Expr =
    val outer = placeholders
    placeholders = 0
    val result = infixExpr(0)
    if placeholders > 0 then lonePlaceholder(result.span)
    placeholders = outer
    result

  private def openExpr(): Expr =
    val start = here
    if startsLambda then
      val (params, definitions) = lambdaParams()
      expect("=>", "and the function body")
      val lambdaBody = closedExpr()
      val complete = if definitions.isEmpty then lambdaBody else Expr.Block(definitions :+ lambdaBody)(using lambdaBody.span)
      node(start)(Expr.Lambda(params, complete))
    else
      kind match
        case Keyword("if")     => ifExpr()
        case Keyword("while")  => whileExpr()
        case Keyword("repeat") => repeatExpr()
        case Keyword("for")    => forExpr()
        case _                 => assignmentOrMatch()

  private def assignmentOrMatch(): Expr =
    val start = here
    var result = infixExpr(0)
    while sameLine && accept(Keyword("match")) do
      expect("{", "after 'match'")
      val cases = withLines(ignored = false)(matchCases())
      result = node(start)(Expr.Match(result, cases))
    kind match
      case Symbol(symbol) if sameLine && assignments(symbol) =>
        result match
          case _: Expr.Name | _: Expr.Select | Expr.Brackets(_, Some(_), _) => ()
          case _ => fail("only a name, a field or an indexed element can be assigned to", result.span)
        advance()
        val assigned = closedExpr()
        val operator = if symbol == "=" then None else Some(symbol.dropRight(1))
        node(start)(Expr.Assign(result, operator, assigned))
      case _ => result

  /** For each `(`, the index of its `)`, or -1. They are found once for all tokens, as parentheses can be inside others. */
  private var closings: (Vector[Token], Array[Int]) = (Vector.empty, Array.empty)

  private def closingOf(opening: Int): Int =
    if closings._1 ne tokens then
      val found = Array.fill(tokens.length)(-1)
      var open = List.empty[Int]
      for (token, i) <- tokens.iterator.zipWithIndex do
        token.kind match
          case Symbol("(") => open ::= i
          case Symbol(")") if open.nonEmpty =>
            found(open.head) = i
            open = open.tail
          case _ => ()
      closings = (tokens, found)
    closings._2(opening)

  /** Whether an `x =>` or `(...) =>` starts here. */
  private def startsLambda: Boolean = kind match
    case Identifier(_) | Symbol("_") => peek(1) == Symbol("=>")
    case Symbol("(") =>
      val closing = closingOf(index)
      closing >= 0 && peek(closing + 1 - index) == Symbol("=>")
    case _ => false

  /** Returns the parameters, and the definitions that take some of them apart. */
  private def lambdaParams(): (List[LambdaParam], List[Definition.Value]) =
    if !accept(Symbol("(")) then (List(lambdaParam(typed = false)), Nil)
    else
      val definitions = List.newBuilder[Definition.Value]
      var count = 0
      val params = commaSeparated(")") {
        val isPattern = (kind, peek(1)) match
          case (Symbol("("), _)                                             => true
          case (Identifier(first), Symbol("(" | "." | "@")) => first.head.isUpper || peek(1) == Symbol("@")
          case (Identifier(_) | Symbol("_"), Symbol("::"))                  => true
          case _                                                            => false
        if !isPattern then lambdaParam(typed = true)
        else
          val target = targetPattern()
          count += 1
          val name = s"parameter $count"
          definitions += Definition.Value(Set.empty, false, target, None, Expr.Name(name)(using target.span))(using target.span)
          LambdaParam(Some(name), None)(using target.span)
      }
      (params, definitions.result())

  private def lambdaParam(typed: Boolean): LambdaParam =
    val start = here
    val paramName = if accept(Symbol("_")) then None else Some(name("a parameter name"))
    val tpe = if typed && accept(Symbol(":")) then Some(typeExpr()) else None
    node(start)(LambdaParam(paramName, tpe))

  private def inParentheses[T](after: String)(content: => T): T =
    expect("(", s"after '$after'")
    withLines(ignored = true) {
      val result = content
      expect(")", s"to close the '(' after '$after'")
      result
    }

  private def ifExpr(): Expr =
    val start = here
    advance()
    val test = inParentheses("if")(expr())
    val saved = isInThen
    isInThen = true
    val thenBranch = try expr() finally isInThen = saved
    val elseBranch = if accept(Keyword("else")) then Some(expr()) else None
    node(start)(Expr.If(test, thenBranch, elseBranch))

  private def whileExpr(): Expr =
    val start = here
    advance()
    val test = inParentheses("while")(closedExpr())
    val loopBody = closedExpr()
    node(start)(Expr.While(test, loopBody))

  private def forExpr(): Expr =
    val start = here
    advance()
    val sources = inParentheses("for")(forSources())
    val yields = sameLine && accept(Keyword("yield"))
    val loopBody = closedExpr()
    val orElse = Option.when(!isInThen && isKeyword("else")) {
      if yields then fail("a loop with 'yield' has no 'else', because it gives an empty collection then", current.span)
      advance()
      closedExpr()
    }
    node(start)(Expr.For(sources, yields, loopBody, orElse))

  private def forSources(): List[ForSource] =
    val result = List.newBuilder[ForSource]
    result += forSource()
    while accept(Symbol(",")) do result += forSource()
    result.result()

  private def repeatExpr(): Expr =
    val start = here
    advance()
    val count = inParentheses("repeat")(closedExpr())
    val loopBody = closedExpr()
    node(start)(Expr.Repeat(count, loopBody))

  private def forSource(): ForSource =
    val start = here
    val targets = List.newBuilder[Pattern]
    targets += targetPattern()
    // `i, x : xs` takes pairs apart. Another source only starts after the values of this one.
    while accept(Symbol(",")) do targets += targetPattern()
    val target = targets.result() match
      case List(single) => single
      case several      => node(start)(Pattern.Tuple(several))
    expect(":", "after the loop variable")
    val values = condition()
    if isSymbol(":") then fail("a loop variable can't have a written type, because ':' means \"in\" here", current.span)
    val filters = List.newBuilder[Filter]
    while isKeyword("if") || isKeyword("while") do
      val filterStart = here
      val ends = isKeyword("while")
      advance()
      filters += node(filterStart)(Filter(condition(), ends))
    node(start)(ForSource(target, values, filters.result()))

  /** Reads operators that bind at least as tightly as `minimum`. */
  private def infixExpr(minimum: Int): Expr =
    val start = here
    var left = prefixExpr()
    // The level of the comparison that `left` is, if it has no parentheses around it.
    var compared = 0
    var more = true
    while more do
      infixOperator match
        case Some("-") if endsBound => more = false
        case Some(`between`) if precedence(between) >= minimum =>
          advance()
          val low = bound()
          if !accept(Identifier("and")) then unexpected("'and' before the upper bound of 'between'")
          val high = bound()
          left = node(start)(Expr.Between(left, low, high))
          compared = 0
        case Some(operator) if precedence(operator) >= minimum =>
          val operatorSpan = current.span
          advance()
          if operator == "+" && isSymbol("+") && current.span.start == operatorSpan.end then
            fail("jez has no '++'. Use '+' to join and '+= 1' to count", Span(operatorSpan.start, current.span.end))
          val level = precedence(operator)
          // `::` groups to the right, as in Scala. Everything else groups to the left.
          var right = infixExpr(if operator == "::" then level else level + 1)
          // `x in 1 to 10` needs no parentheses.
          if operator == in then
            while infixOperator.exists(rangeWords) do
              val word = infixOperator.get
              advance()
              val end = infixExpr(level + 1)
              right = node(right.span.start)(Expr.Infix(right, word, end))
          val before = left
          left = node(start) {
            before match
              case Expr.Chain(operands, operators) if compared == level && comparing(operator) => Expr.Chain(operands :+ right, operators :+ operator)
              case Expr.Infix(first, other, second) if compared == level && comparing(operator) => Expr.Chain(List(first, second, right), List(other, operator))
              case _                                                                          => Expr.Infix(before, operator, right)
          }
          compared = if comparing(operator) then level else 0
        case _ => more = false
    left

  /** Reads a bound of `between`. `+` in front of it means that it is included, and `-` behind it that it isn't. */
  private def bound(): Bound =
    val start = here
    val isMarked = accept(Symbol("+"))
    val saved = isInBound
    isInBound = true
    val limit = infixExpr(precedence(between) + 1)
    isInBound = saved
    val isExcluded = isSymbol("-") && current.span.start == previousEnd
    if isExcluded then
      if isMarked then fail("a bound can't have both '+' and '-'", current.span)
      advance()
    node(start)(Bound(limit, !isExcluded))

  /** Whether the `-` here marks a bound of `between`, as in `limit- and`. It
    * directly follows the bound, and nothing that it could subtract directly follows it.
    */
  private def endsBound: Boolean =
    val next = tokens((index + 1).min(tokens.length - 1))
    def canSubtract = next.span.start == current.span.end && (next.kind match
      case Symbol(symbol) => symbol == "(" || symbol == "_" || prefixOperators(symbol)
      case TokenKind.End  => false
      case _              => true
    )
    isInBound && current.span.start == previousEnd && !canSubtract

  private def infixOperator: Option[String] =
    if !sameLine then None
    else
      kind match
        case Symbol("*") if ignoreLines && (peek(1) == Symbol(",") || peek(1) == Symbol(")")) => None
        case Symbol(operator) if infixOperators(operator) => Some(operator)
        case Identifier(method)                           => Some(method)
        case _                                            => None

  private def prefixExpr(): Expr = kind match
    case Symbol(operator) if prefixOperators(operator) =>
      val start = here
      if startsNegativeNumber && !isDecimalZero(peek(1)) then postfixExpr(start, number())
      else
        advance()
        val operand = prefixExpr()
        node(start)(Expr.Prefix(operator, operand))
    case _ => postfixExpr(here, primary())

  /** As in Scala, `-5` without a space is one number, so `-5.abs` is `(-5).abs`. */
  private def startsNegativeNumber: Boolean =
    isSymbol("-") && tokens(index + 1).span.start == current.span.end && (peek(1) match
      case _: TokenKind.WholeNumber | _: TokenKind.DecimalNumber | _: TokenKind.Measure => true
      case _                                                     => false
    )

  /** A `BigDecimal` can't hold the sign of `-0.0`, so there the `-` stays an operator. */
  private def isDecimalZero(token: TokenKind): Boolean = token match
    case TokenKind.DecimalNumber(value, _) => value.signum == 0
    case _                                 => false

  /** Whether nothing behind the current name could be an operand for it. */
  private def endsBehind: Boolean =
    val next = tokens((index + 1).min(tokens.length - 1))
    next.startsLine || (next.kind match
      case TokenKind.End   => true
      case Symbol("-")     => tokens((index + 2).min(tokens.length - 1)).span.start > next.span.end
      case Symbol(symbol)  => Set(")", ",", "}", "]", ";")(symbol) || infixOperators(symbol)
      case Identifier("and") => isInBound
      case _               => false
    )

  private def number(): Expr =
    val start = here
    val negative = accept(Symbol("-"))
    val token = kind
    advance()
    def signed(value: BigDecimal) = if negative then -value else value
    def measured(value: BigDecimal): Option[Expr] = kind match
      case Identifier(word) if sameLine && Units.isWord(word) =>
        advance()
        Some(node(start)(Expr.Measure(signed(value), word)))
      case Identifier(unit) if sameLine && Units.isUnit(unit) && endsBehind =>
        fail(s"a short unit stands directly behind its number, as in '10$unit'", current.span)
      // A unit of the program, such as `5 miles`. With something behind it, it would be a method.
      case Identifier(unit) if sameLine && unit.length > 1 && !(isInBound && unit == "and") && endsBehind =>
        advance()
        Some(node(start)(Expr.Measure(signed(value), unit)))
      case _ => None
    val withUnit = token match
      case TokenKind.Measure(value, unit)            => Some(node(start)(Expr.Measure(signed(value), unit)))
      case TokenKind.WholeNumber(value, false, false) => measured(BigDecimal(value))
      case TokenKind.DecimalNumber(value, None)       => measured(value)
      case _                                          => None
    if withUnit.isDefined then return withUnit.get
    token match
      case TokenKind.WholeNumber(value, hex, long) =>
        node(start)(Expr.WholeNumber(if negative then -value else value, hex, long))
      case TokenKind.DecimalNumber(value, precision) =>
        node(start)(Expr.DecimalNumber(if negative then -value else value, precision))
      case _ => fail("expected a number", Span(start, previousEnd))

  private def postfixExpr(start: Int, first: Expr): Expr =
    var result = first
    var more = true
    var hasBlock = false
    var afterArguments = false
    // A line starting with '.' continues the one before it.
    while more && (sameLine || isSymbol(".")) do
      val afterBlock = hasBlock
      hasBlock = false
      val endsWithArguments = afterArguments
      afterArguments = isSymbol("(")
      kind match
        case Symbol(".") =>
          advance()
          val member = kind match
            case Identifier(_) => name("a member name")
            // `Lazy.repeat` is older than the loop, and nothing else can stand here.
            case Keyword("repeat") =>
              advance()
              "repeat"
            case _             => if canRecover then orMissing("a member name")("") else name("a member name")
          result = node(start)(Expr.Select(result, member))
        case Symbol("(") =>
          advance()
          val args = commaSeparated(")")(argument())
          result = node(start)(Expr.Call(result, args))
        case Symbol("[") => result = brackets(start, result)
        case Symbol("{") =>
          if afterBlock then undecided("a second block after a call", current.span)
          val argumentStart = here
          val block = blockExpr()
          val last = node(argumentStart)(Argument(None, block, spread = false))
          result = result match
            case Expr.Call(target, args) if endsWithArguments => node(start)(Expr.Call(target, args :+ last))
            case target                                       => node(start)(Expr.Call(target, List(last)))
          hasBlock = true
        case Symbol("?") =>
          advance()
          result = node(start)(Expr.PassUp(result))
        case _ => more = false
    result

  private def argument(): Argument =
    val start = here
    def path(from: Int): List[String] = (peek(from), peek(from + 1)) match
      case (Identifier(name), Symbol("=")) => List(name)
      case (Identifier(name), Symbol(".")) => path(from + 2) match
          case Nil   => Nil
          case names => name :: names
      case _ => Nil
    val names = path(0)
    for _ <- names do
      advance()
      advance()
    val argumentName = Option.when(names.nonEmpty)(names.mkString("."))
    val argumentValue = expr()
    if sameLine && accept(Keyword("for")) then
      // Everything until the closing parenthesis belongs to it.
      val sources = List.newBuilder[ForSource]
      sources ++= forSources()
      while accept(Keyword("for")) do sources ++= forSources()
      val all = node(argumentValue.span.start)(Expr.Comprehension(argumentValue, sources.result()))
      node(start)(Argument(argumentName, all, spread = true))
    else
      val spread = accept(Symbol("*"))
      node(start)(Argument(argumentName, argumentValue, spread))

  /** Reads `[...]` both as types and as an index, and keeps what works. */
  private def brackets(start: Int, target: Expr): Expr =
    advance()
    val before = (tokens, index)
    val types = attempt(commaSeparated("]")(typeExpr())).toOption.filter(_.nonEmpty)
    val afterTypes = (tokens, index)
    tokens = before._1
    index = before._2
    val element = attempt(withLines(ignored = true) {
      val from = here
      val places = List.newBuilder[Expr]
      places += indexOrSlice()
      while accept(Symbol(",")) do places += indexOrSlice()
      val result = places.result() match
        case List(one) => one
        case several   => node(from)(Expr.Places(several))
      expect("]", "after the index")
      result
    })
    (types, element) match
      case (None, Left(failure)) => throw failure
      case (Some(_), Left(_)) =>
        tokens = afterTypes._1
        index = afterTypes._2
      case _ => ()
    node(start)(Expr.Brackets(target, element.toOption, types))

  /** Reads an index, or a slice such as `1:4`, `:3` or `::2`. */
  private def indexOrSlice(): Expr =
    val start = here
    def atEnd = isSymbol(":") || isSymbol("::") || isSymbol(",") || isSymbol("]")
    def part(): Option[Expr] = if atEnd then None else Some(expr())
    val first = part()
    first match
      // The '::' of a slice looks like the one that builds a list.
      case Some(Expr.Infix(from, "::", step)) => node(start)(Expr.Slice(Some(from), None, Some(step)))
      case _ if accept(Symbol("::")) =>
        val step = part()
        node(start)(Expr.Slice(first, None, step))
      case _ if accept(Symbol(":")) =>
        val end = part()
        val step = if accept(Symbol(":")) then part() else None
        node(start)(Expr.Slice(first, end, step))
      case Some(index) => index
      case None        => unexpected("an index")

  private def primary(): Expr =
    val start = here
    kind match
      case Identifier("super") =>
        advance()
        val from =
          if accept(Symbol("[")) then
            val traitName = name("the name of a trait")
            expect("]", "after the name of the trait")
            Some(traitName)
          else None
        if !isSymbol(".") then fail("'super' needs a method after it, such as 'super.name()'", Span(start, previousEnd))
        node(start)(Expr.Super(from))
      case Identifier(name) =>
        advance()
        node(start)(Expr.Name(name))
      case Keyword("this") =>
        advance()
        node(start)(Expr.This())
      case _: TokenKind.WholeNumber | _: TokenKind.DecimalNumber | _: TokenKind.Measure => number()
      case TokenKind.Character(codePoint) =>
        advance()
        node(start)(Expr.Character(codePoint))
      case TokenKind.Text(parts) =>
        advance()
        val pieces = parts.map(textPiece)
        node(start)(Expr.Text(pieces))
      case Keyword(word @ ("true" | "false")) =>
        advance()
        node(start)(Expr.Bool(word == "true"))
      case Symbol("_") =>
        advance()
        placeholders += 1
        node(start)(Expr.Placeholder(placeholders - 1))
      case Symbol("(") =>
        advance()
        commaSeparated(")")(expr()) match
          case Nil          => node(start)(Expr.UnitValue())
          case List(single) => single
          case several      => node(start)(Expr.Tuple(several))
      case Symbol("{") => blockExpr()
      case Keyword("if" | "for" | "while" | "repeat") =>
        fail(s"put parentheses around this ${kind.describe} to use it inside another expression", current.span)
      case _ => orMissing("an expression")(Expr.Name("")(using Span(previousEnd, previousEnd)))

  private def textPiece(part: TextPart): TextPiece = part match
    case TextPart.Characters(value) => TextPiece.Characters(value)
    case TextPart.Code(tokens)      => TextPiece.Value(Parser(tokens, start, recovery.filter(_ => canRecover)).insertedValue())

  private def insertedValue(): Expr =
    ignoreLines = true
    val result = closedExpr()
    if kind != TokenKind.End then unexpected("'}' after the inserted value")
    result

  // Blocks

  /** `{ ... }`, or one of the functions `{ x => ... }` and `{ case ... }`. */
  private def blockExpr(): Expr =
    val start = here
    advance()
    withLines(ignored = false) {
      if isKeyword("case") then
        val cases = matchCases()
        node(start)(Expr.MatchLambda(cases))
      else if startsLambda then
        val (params, definitions) = lambdaParams()
        expect("=>", "and the function body")
        val bodyStart = here
        val statements = definitions ++ blockStatements(inCase = false)
        val lambdaBody = node(bodyStart)(Expr.Block(statements))
        expect("}", "to close the block")
        node(start)(Expr.Lambda(params, lambdaBody))
      else
        val statements = blockStatements(inCase = false)
        expect("}", "to close the block")
        node(start)(Expr.Block(statements))
    }

  private def blockStatements(inCase: Boolean): List[Statement] =
    val result = List.newBuilder[Statement]
    skipSemicolons()
    val first = current
    def atEnd = isSymbol("}") || kind == TokenKind.End || inCase && isKeyword("case") || isOutside(first)
    while !atEnd do orSkip(Place.InFunction) {
      result += blockStatement()
      if !atEnd then endStatement()
    }
    result.result()

  private def blockStatement(): Statement = kind match
    case Symbol("@")          => member(Place.InFunction, readAnnotations())
    case Keyword("vl" | "mt") => value(here, Set.empty)
    case Keyword("import")    => importStatement()
    case Keyword("case")      => unexpected("a statement")
    case Keyword("fn" | "type" | "record" | "class" | "trait" | "enum" | "object" | "extension") =>
      member(Place.InFunction)
    case Keyword("private" | "override" | "infix" | "weak") =>
      fail(s"${kind.describe} can't be used inside a function", current.span)
    case _ =>
      rejectScalaWord()
      closedExpr()

  // Matching

  /** Reads the branches and the closing brace. */
  private def matchCases(): List[MatchCase] =
    val cases = List.newBuilder[MatchCase]
    if !isKeyword("case") then unexpected("'case'")
    while isKeyword("case") do cases += matchCase()
    expect("}", "after the last 'case'")
    cases.result()

  private def matchCase(): MatchCase =
    val start = here
    advance()
    val matched = pattern()
    val guard = if accept(Keyword("if")) then Some(condition()) else None
    val hasBody = accept(Symbol("=>"))
    val bodyStart = here
    val caseBody =
      if !hasBody then orMissing("'=>' after the pattern")(Expr.Name("")(using Span(previousEnd, previousEnd)))
      else blockStatements(inCase = true) match
        case List(single: Expr) => single
        case statements         => node(bodyStart)(Expr.Block(statements))
    node(start)(MatchCase(matched, guard, caseBody))

  private def pattern(): Pattern =
    val start = here
    val first = consPattern()
    if !isSymbol("|") then first
    else
      val options = List.newBuilder[Pattern]
      options += first
      while accept(Symbol("|")) do options += consPattern()
      node(start)(Pattern.Either(options.result()))

  private def consPattern(typed: Boolean = true): Pattern =
    val start = here
    val head = simplePattern(typed)
    if accept(Symbol("::")) then
      val tail = consPattern(typed)
      node(start)(Pattern.Cons(head, tail))
    else head

  private def simplePattern(typed: Boolean): Pattern =
    val start = here
    kind match
      case Symbol("_") =>
        val any = wildcard()
        if typed && accept(Symbol(":")) then
          val tpe = simpleType()
          node(start)(Pattern.Typed(None, tpe))
        else any
      case Identifier(first) =>
        advance()
        if typed && accept(Symbol(":")) then
          val tpe = simpleType()
          node(start)(Pattern.Typed(Some(first), tpe))
        else if accept(Symbol("@")) then
          val aliased = simplePattern(typed)
          node(start)(Pattern.Alias(first, aliased))
        else namePattern(start, first)
      case Symbol("(") =>
        advance()
        commaSeparated(")")(pattern()) match
          case Nil =>
            val unit = node(start)(Expr.UnitValue())
            node(start)(Pattern.Literal(unit))
          case List(single) => single
          case several      => node(start)(Pattern.Tuple(several))
      case _: TokenKind.WholeNumber | _: TokenKind.DecimalNumber | _: TokenKind.Measure | _: TokenKind.Character | Keyword("true" | "false") =>
        literalPattern(primary())
      case Symbol("-") if startsNegativeNumber => literalPattern(number())
      case TokenKind.Text(parts) =>
        if parts.exists(_.isInstanceOf[TextPart.Code]) then textPattern(parts) else literalPattern(primary())
      case _ => unexpected("a pattern")

  private def textPattern(parts: List[TextPart]): Pattern =
    val start = here
    val texts = mutable.ListBuffer("")
    val holes = mutable.ListBuffer.empty[Pattern]
    for part <- parts do
      part match
        case TextPart.Characters(value) => texts(texts.length - 1) += value
        case TextPart.Code(tokens) =>
          val hole = Parser(tokens, this.start, recovery.filter(_ => canRecover)).insertedPattern()
          if holes.nonEmpty && texts.last.isEmpty then fail("two values in a pattern need a text between them, which tells where the first one ends", hole.span)
          holes += hole
          texts += ""
    advance()
    node(start)(Pattern.Text(texts.toList, holes.toList))

  private def insertedPattern(): Pattern =
    ignoreLines = true
    val result = pattern()
    if kind != TokenKind.End then unexpected("'}' after the pattern")
    result

  private def literalPattern(value: Expr): Pattern =
    if value.isInstanceOf[Expr.Measure] then fail("a pattern can't have a unit. Compare in a condition, as in 'case x if x == 10s'", value.span)
    Pattern.Literal(value)(using value.span)

  private def namePattern(start: Int, first: String): Pattern =
    val names = List.newBuilder[String]
    names += first
    while accept(Symbol(".")) do names += name("a name in the pattern")
    val path = names.result()
    if accept(Symbol("(")) then
      val args = commaSeparated(")")(constructorArg())
      args.dropRight(1).find(_.isInstanceOf[Pattern.Rest]).foreach { early =>
        fail("only the last pattern can take the remaining elements", early.span)
      }
      node(start)(Pattern.Constructor(path, args))
    else if path.length == 1 && !first.head.isUpper then node(start)(Pattern.Bind(first))
    else node(start)(Pattern.Reference(path))

  private def constructorArg(): Pattern =
    val start = here
    pattern() match
      case Pattern.Wildcard() if accept(Symbol("*")) => node(start)(Pattern.Rest(None))
      case Pattern.Bind(rest) if accept(Symbol("*")) => node(start)(Pattern.Rest(Some(rest)))
      case other                                     => other
