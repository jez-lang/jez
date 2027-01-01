package jez.repl

import java.nio.ByteBuffer
import java.nio.ByteOrder.nativeOrder
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.{Files, Path}

import jez.lsp.{Analysis, Workspace}
import jez.syntax.{Definition, Expr, Import, Lines, Names, Parser, Pattern, Section, SourceError, Span, Statement}
import jez.typed.{Notes, Program, Typer}
import jez.{Compiler, Loaded, Loader, Packages, Platform}

/** What the entries of `jez repl` have defined so far.
  *
  * Each entry becomes a program of its own, with the definitions of the earlier ones. An expression or the value of a
  * variable becomes a hidden value `entry5__`. At the end, the program writes all hidden values into a file, from which
  * the next one takes them, so nothing runs twice. Only if the entry gets to its end, its changes count.
  *
  * The code of an entry names the hidden values that its variables had at that time. So `vl x = x + 1` is no problem.
  *
  * `out` gets what an entry defines, and `failed` what is wrong with it. `folder` is for its files. `start` runs a program.
  * With `hasColors`, the names and types of results are less bright than the values.
  */
private[jez] final class Session(compiler: Compiler, packages: Packages, folder: Path, out: String => Unit, failed: String => Unit, start: ProcessBuilder => Int = _.inheritIO().start().waitFor(), hasColors: Boolean = false):
  import Session.*

  private var state = State()

  /** The pairs of a function or trait type and what can be behind it, with the hidden values whose code brought them. */
  private var origins = Map.empty[String, List[String]]
  private var number = 0

  /** The number of the next entry. */
  def next: Int = number + 1

  def variables: List[(String, String)] = state.variables.toList.map((name, variable) => name -> variable.tpe)
  def definitions: List[String] = state.definitions.filter(_.names.nonEmpty).map(_.shown)

  def reset(): Unit =
    state = State()
    origins = Map.empty
    Files.deleteIfExists(folder.resolve("values")): Unit

  /** Runs an entry. */
  def enter(text: String): Unit =
    number += 1
    Parser.parseEntry(text) match
      case Left(error) => failed(rendered(error, text))
      case Right(statements) if statements.nonEmpty =>
        plan(statements, text) match
          case Left(error)            => failed(rendered(error, text))
          case Right((planned, added)) => attempt(planned, added)
      case _ => ()

  /** The type of an expression, which doesn't run. */
  def typeOf(text: String): Unit =
    number += 1
    val found = Parser.parseEntry(text).flatMap(plan(_, text))
    found match
      case Left(error) => failed(rendered(error, text))
      case Right((planned, added)) =>
        checked(planned, added, Nil).fold(failed, found => for one <- added.shown do out(found.types(one.id)))

  /** The names that could stand before `offset`, which is where someone writes an entry, in their order. The number says
    * how much of them is there already. `exports` are the names in each package.
    */
  def completed(text: String, offset: Int, exports: => Map[List[String], List[String]] = Map.empty): (Int, List[String]) =
    val from = text.lastIndexWhere(!isPart(_), offset - 1) + 1
    val word = text.substring(from, offset)
    val line = text.substring(text.lastIndexOf('\n', offset - 1) + 1, offset)
    def isAfter(c: Char) = from > 0 && text(from - 1) == c
    val found =
      if word.headOption.exists(_.isDigit) then Nil
      else if line.trim.startsWith("import ") then
        val path = line.trim.stripPrefix("import").trim.takeWhile(_ != '{').split("\\.", -1).toList.init.map(_.trim)
        exports.keys.filter(one => one.startsWith(path) && one.length > path.length).map(_(path.length)).toList ++ exports.getOrElse(path, Nil)
      // Everything would be too much.
      else if word.isEmpty && !isAfter('.') && !isAfter('@') then Nil
      else candidates(text.substring(0, offset) + Workspace.marker + text.substring(text.indexWhere(!isPart(_), offset) match { case -1 => text.length; case end => end }))
    (word.length, found.distinct.filter(name => name.startsWith(word) && !name.contains("__")).sorted)

  /** What fits in the place of the marker. */
  private def candidates(marked: String): List[String] =
    val isDefinition = "^\\s*(@|(private |override |infix )*(fn|type|class|record|enum|trait|object|extension|unit)\\b)".r.findFirstIn(marked).isDefined
    // Any of the names could be the one that is missing, so all of them have to be there.
    val piece = Piece(s"$marked /* ${state.variables.keys.mkString(" ")} */", "", marked, 1)
    val source = (if isDefinition then state.copy(definitions = state.definitions :+ Defined(Set.empty, "", piece)) else state.copy(hidden = state.hidden :+ state.hidden("entry__", piece, None))).source(Nil)
    val loaded = Loader.recover("repl", source.text, packages)
    val at = loaded.sources.all.head.start + source.text.indexOf(Workspace.marker)
    Analysis(loaded, Some(Notes.Marker(Workspace.marker, at))).notes.candidates.map(one => if Names.isName(one.name) || one.kind == Notes.Kind.Word then one.name else s"`${one.name}`")

  private def rendered(error: SourceError, text: String): String = error.render(s"entry $number", text)

  private def plan(statements: List[(Statement, Span)], text: String): Either[SourceError, (State, Added)] =
    var planned = state
    var added = Added()
    var problem = Option.empty[SourceError]
    val lines = Lines(text)
    def piece(span: Span): Piece =
      val (line, column) = lines.position(span.start)
      Piece(" " * (column - 1) + text.substring(span.start, span.end), s"entry $number", text, line)
    def define(names: Set[String]): Unit =
      added = added.copy(replaced = added.replaced || names.exists(name => planned.variables.contains(name) || planned.definitions.exists(_.names(name))))
      planned = planned.without(names)

    for (statement, span) <- statements do
      statement match
        case one: Import => planned = planned.copy(imports = planned.imports.filter(_.text.trim != text.substring(one.span.start, one.span.end)) :+ piece(one.span))
        case Definition.Value(modifiers, isMutable, target, tpe, value) =>
          if isMutable && !target.isInstanceOf[Pattern.Bind] then problem = problem.orElse(Some(SourceError("an 'mt' of the REPL needs a single name", span)))
          // The value can start with a parenthesis that its span doesn't have.
          val equals = text.indexOf('=', tpe.fold(target.span.end)(_.span.end))
          val from = (equals + 1 until text.length).find(at => !text(at).isWhitespace).getOrElse(equals + 1)
          val id = s"entry${number}_${added.hidden.length + 1}__"
          val code = planned.hidden(id, piece(Span(from, span.end.max(from))), tpe.map(tpe => text.substring(tpe.span.start, tpe.span.end)))
          target match
            case Pattern.Bind(name) if isMutable =>
              val cell = Hidden(s"cell$id", s"vl cell$id = Cell__($id)", None)
              define(Set(name))
              planned = planned.copy(hidden = planned.hidden ++ List(code, cell), variables = planned.variables + (name -> Variable(cell.id, isMutable = true)))
              added = added.adding(code, cell).showing(Shown(name, id))
            case Pattern.Bind(name) =>
              define(Set(name))
              planned = planned.copy(hidden = planned.hidden :+ code, variables = planned.variables + (name -> Variable(id)))
              added = added.adding(code).showing(Shown(name, id))
            case pattern =>
              define(pattern.names.toSet)
              val written = text.substring(pattern.span.start, pattern.span.end).replace('\n', ' ')
              val parts = pattern.names.map(name => name -> Hidden(s"${name}_$id", s"vl ${name}_$id = {\nvl $written = $id\n$name\n}", None))
              planned = planned.copy(hidden = planned.hidden ++ (code :: parts.map(_._2)), variables = planned.variables ++ parts.map((name, part) => name -> Variable(part.id)))
              added = added.adding((code :: parts.map(_._2))*).copy(shown = added.shown ++ parts.map((name, part) => Shown(name, part.id)))
        case definition: Definition =>
          val names = namesOf(definition)
          if names("main") then problem = problem.orElse(Some(SourceError("the REPL has no 'main'. Write what it should do without a function around it", definition.span)))
          define(names)
          val one = Defined(names, shownAs(definition), piece(span))
          planned = planned.copy(definitions = planned.definitions :+ one)
          added = added.copy(definitions = added.definitions :+ one)
        case _: Expr =>
          val id = s"entry${number}_${added.hidden.length + 1}__"
          val code = planned.hidden(id, piece(span), None)
          planned = planned.copy(hidden = planned.hidden :+ code)
          added = added.adding(code).showing(Shown("it", id, isResult = true))
    problem.toLeft((planned, added))

  /** Compiles and runs what an entry has become, and keeps it if that works. */
  private def attempt(planned: State, added: Added, notes: List[String] = Nil): Unit =
    checked(planned, added, notes) match
      case Left(message) => failed(message)
      case Right(Checked(found, loaded, program, types, notes)) =>
        if added.hidden.isEmpty then
          // There is nothing to run.
          compiler.checkEntry(loaded, program) match
            case Left(message) => failed(message)
            case Right(())     =>
              notes.foreach(out)
              state = found
              for one <- added.definitions if one.names.nonEmpty do out(s"defined ${one.shown}")
        else
          // A result without a value has no name.
          val results = added.shown.filter(one => one.isResult && types(one.id) != "Unit")
          val named = results.lastOption.fold(found)(one => found.copy(variables = found.variables + (one.name -> Variable(one.id))))
          run(named.copy(variables = named.variables.map((name, variable) => name -> added.shown.find(one => one.name == name && variable.id.endsWith(one.id)).fold(variable)(one => variable.copy(tpe = types(one.id))))), added, loaded, program, notes)

  private def run(found: State, added: Added, loaded: Loaded, program: Program, before: List[String]): Unit =
    val executable = folder.resolve(s"entry${Platform.programEnd}")
    for name <- List("next", "notes") do Files.deleteIfExists(folder.resolve(name))
    // The entry can still use a value that it replaces.
    val code = found.hidden.map(_.id).toSet -- found.saved -- added.hidden.map(_.id)
    compiler.compileEntry(loaded, program, code, found.saved, executable) match
      case Left(message) => failed(message)
      case Right(compiled) =>
        for (layout, names) <- compiled.session.fold(Map.empty)(_.cases); name <- names do
          val pair = s"$layout\t$name".replace('\n', ' ')
          if !origins.contains(pair) then origins += pair -> added.hidden.map(_.id)
        val builder = ProcessBuilder(executable.toString)
        builder.environment().put("JEZ_REPL", folder.toString)
        val status = start(builder)
        val file = folder.resolve("notes")
        val notes = if Files.exists(file) then Files.readString(file).linesIterator.map(_.split("\t", -1).toList).toList else Nil
        val lost = notes.collect { case List("lost", id) => id }.toSet
        if lost.nonEmpty then
          // The program has seen this before it did anything.
          val (left, gone) = found.losing(lost, added)
          // The entry itself can't do without them.
          if added.hidden.exists(_.uses.exists(lost)) then
            val (known, names) = state.losing(lost)
            state = known
            failed(names.map(name => s"$name is gone, because its type has changed").mkString("\n"))
          else attempt(left, added, before ++ gone.map(name => s"$name is gone, because its type has changed"))
        else if status != 0 then failed(s"the entry ended with the status $status, so nothing has changed")
        else if !Files.exists(folder.resolve("next")) then failed("the entry ended the program, so nothing has changed")
        else
          Files.move(folder.resolve("next"), folder.resolve("values"), REPLACE_EXISTING)
          val (pairs, saved) = contents(folder.resolve("values"))
          val refused = notes.collect { case List("refused", id, tpe) => id -> s"'${tpe.stripPrefix("jez.")}' ends with its entry" }.toMap
          before.foreach(out)
          val live = found.live
          // Functions and types behind a trait are only there if the code that they come from is.
          val (left, gone) = found.copy(saved = saved.filter(name => live(name) || name.contains(':')), needed = pairs.flatMap(origins.getOrElse(_, Nil))).losing(refused.keySet)
          for name <- gone; reason <- found.variables.get(name).flatMap(variable => refused.get(variable.id)) do out(s"$name isn't kept, because $reason")
          state = left

  /** Checks the types, and returns the program and the type of each hidden value of the entry. Something from before that
    * doesn't fit the entry goes away, unless the entry has replaced a definition that it needs.
    */
  private def checked(planned: State, added: Added, notes: List[String]): Either[String, Checked] =
    def check(state: State, prints: List[(Shown, String)]) =
      val source = state.source(prints, hasColors)
      val loaded = Loader.load("repl", source.text, packages, sections = source.sections)
      (source, loaded, loaded.files.flatMap(Typer.checkAll))
    val (source, loaded, result) = check(planned, Nil)
    result match
      case Left(errors) =>
        val owners = errors.map(error => error -> loaded.sources.all.head).map((error, main) => error -> Option.when(main.holds(error.span))(source.ownerAt(Lines(source.text).position(error.span.start)._1)).flatten)
        val own = owners.collect { case (error, owner) if owner.forall(added.has) => error }
        def shown(errors: List[SourceError]) = errors.map(loaded.sources.render).mkString("\n\n")
        lazy val cells = planned.variables.collect { case (name, variable) if variable.isMutable && own.exists(_.message.contains(s"'$name'")) && added.definitions.exists(_.piece.mentions(name)) => name }
        if own.nonEmpty then Left(shown(own) + cells.map(name => s"\n'$name' is an 'mt', which a definition can't use. Give it to the function as an argument").mkString)
        else
          val broken = owners.flatMap(_._2)
          // Only an entry that replaces something may take something away.
          broken.find(one => !added.replaced && added.definitions.nonEmpty || added.replaced && one.isInstanceOf[Defined]) match
            case Some(one) => Left(s"this would break ${planned.describe(one)}:\n${shown(owners.collect { case (error, Some(owner)) if owner == one => error })}")
            case None =>
              // The value is still good if its type is, and only the code has to go.
              val (codes, others) = broken.collect { case one: Hidden => one }.distinct.partition(one => !one.isOnlyValue && one.tpe.nonEmpty && planned.saved(one.id))
              val (left, gone) = planned.withoutCode(codes.map(_.id).toSet, others.map(_.id).toSet).losing(others.map(_.id).toSet, added)
              val lost = broken.collect { case one: Defined => one }.toSet
              if added.hidden.exists(_.uses.exists(id => others.exists(_.id == id))) then Left(gone.map(name => s"$name is gone, because its type is").mkString("\n"))
              else checked(left.copy(definitions = left.definitions.filterNot(lost)), added, notes ++ gone.map(name => s"$name is gone, because its type is") ++ lost.map(one => s"${one.shown} is gone, because something that it uses is"))
      case Right(program) =>
        val types = program.values.flatMap(value => value.tpe.map(tpe => value.name -> tpe.show)).toMap
        def shows(prints: List[(Shown, String)]): Option[(Loaded, Program)] =
          val (_, loaded, result) = check(planned, prints)
          result.toOption.map((loaded, _))
        val all = added.shown.filter(one => !one.isResult || types(one.id) != "Unit").map(one => one -> types(one.id))
        // A function can't be printed, and neither can anything with one in it.
        lazy val printable = all.map((one, tpe) => if shows(List(one -> tpe)).isDefined then one -> tpe else one.copy(isPrintable = false) -> tpe)
        val (withPrints, last) = shows(all).orElse(shows(printable)).getOrElse((loaded, program))
        Right(Checked(planned.copy(hidden = planned.hidden.map(one => one.copy(tpe = types.getOrElse(one.id, one.tpe)))), withPrints, last, types, notes))

  /** An entry without mistakes, with the type of each value, and what to say about the earlier ones if it runs. */
  private final case class Checked(state: State, loaded: Loaded, program: Program, types: Map[String, String], notes: List[String])

  /** What the file of values needs, and the names of the values in it. */
  private def contents(file: Path): (Set[String], Set[String]) =
    val bytes = Files.readAllBytes(file)
    val numbers = ByteBuffer.wrap(bytes).order(nativeOrder)
    val (shapes, values) = (numbers.getLong(8).toInt, numbers.getLong(16).toInt)
    var at = 40
    val names = List.fill(shapes + values) {
      val end = bytes.indexOf('\n'.toByte, at)
      val name = String(bytes, at, end - at, UTF_8)
      at = end + 1
      name
    }
    (names.take(shapes).flatMap(shape => shape.split("\t", -1) match
      case Array(layout, name, _*) => Some(s"$layout\t$name")
      case _                       => None).toSet, names.drop(shapes).map(_.takeWhile(_ != '\t')).toSet)

private[jez] object Session:
  /** Whether a text stops in the middle of something, so that another line can complete it. */
  def isIncomplete(text: String): Boolean = Parser.parseEntry(text) match
    case Left(SourceError(message, span)) => span.start >= text.stripTrailing.length || message.contains("never closed") && span.end - span.start > 1
    case Right(_)                         => false

  /** A part of an entry. The first line keeps its column. */
  private final case class Piece(text: String, name: String, whole: String, line: Int):
    def mentions(name: String): Boolean = words(name)
    private lazy val words = wordsIn(text)

  /** Whether a character can be in a name. */
  private def isPart(c: Char): Boolean = c == '_' || c.isLetterOrDigit

  private def wordsIn(text: String): Set[String] = "[\\p{L}_][\\p{L}\\p{Nd}_]*".r.findAllIn(text).toSet

  /** What can be the reason for an error. */
  private sealed trait Owner

  /** A definition, or several that can only be there together. */
  private final case class Defined(names: Set[String], shown: String, piece: Piece) extends Owner

  /** A value outside of functions, which the user doesn't see. `before` comes before the piece, and `after` behind it. */
  private final case class Hidden(id: String, before: String, piece: Option[Piece], after: String = "", tpe: String = "") extends Owner:
    def isOnlyValue: Boolean = before.endsWith("()")

    /** The other ones that the code reads. */
    lazy val uses: Set[String] = wordsIn(before).filter(name => name != id && name.endsWith("__"))

  private final case class Variable(id: String, isMutable: Boolean = false, tpe: String = "")

  /** Something to print: a variable, or the result of an expression. */
  private final case class Shown(name: String, id: String, isResult: Boolean = false, isPrintable: Boolean = true)

  /** What an entry brings. `replaced` says whether there was something with one of its names before. */
  private final case class Added(hidden: List[Hidden] = Nil, definitions: List[Defined] = Nil, shown: List[Shown] = Nil, replaced: Boolean = false):
    def adding(more: Hidden*): Added = copy(hidden = hidden ++ more)
    def showing(one: Shown): Added = copy(shown = shown :+ one)
    def has(owner: Owner): Boolean = owner match
      case one: Hidden  => hidden.exists(_.id == one.id)
      case one: Defined => definitions.contains(one)

  private final case class Assembled(text: String, sections: List[Section], owners: List[(Int, Option[Owner])]):
    def ownerAt(line: Int): Option[Owner] = owners.findLast(_._1 <= line).flatMap(_._2)

  /** `saved` are the values in the file, and `needed` the hidden ones whose code has to stay because of these values. */
  private final case class State(
      imports: List[Piece] = Nil,
      definitions: List[Defined] = Nil,
      hidden: List[Hidden] = Nil,
      variables: Map[String, Variable] = Map.empty,
      saved: Set[String] = Set.empty,
      needed: Set[String] = Set.empty
  ):
    /** The hidden values that a variable stands for. */
    def live: Set[String] = variables.values.map(_.id).toSet

    /** Without these names, because something else gets them. */
    def without(names: Set[String]): State =
      val (replaced, others) = definitions.partition(_.names.exists(names))
      // The values of an object that is replaced are other ones.
      val objects = replaced.flatMap(_.names).map(name => s"#$name:")
      copy(definitions = others, variables = variables -- names, saved = saved.filterNot(value => objects.exists(value.contains)))

    /** Without these hidden values, and the names of the variables that are gone with them. */
    def losing(ids: Set[String], added: Added = Added()): (State, List[String]) =
      val gone = variables.filter((_, variable) => ids(variable.id)).keys.toList.sorted
      // Others can still need the code.
      (copy(variables = variables -- gone, saved = saved -- ids).cleaned(added.hidden.map(_.id).toSet), gone)

    def describe(owner: Owner): String = owner match
      case one: Defined => s"'${one.shown}', so change it in the same entry"
      case one: Hidden  => variables.collectFirst { case (name, variable) if variable.id == one.id => s"'$name'" }.getOrElse("the code of an earlier entry")

    /** With only the values of some hidden ones, and without any of the others. */
    def withoutCode(ids: Set[String], others: Set[String]): State =
      copy(needed = needed -- ids -- others, hidden = hidden.filter(one => !others(one.id)).map(one => if ids(one.id) then Hidden(one.id, s"vl ${one.id}: ${one.tpe} = gone__[${one.tpe}]()", None, tpe = one.tpe) else one))

    /** Without the code that neither the variables nor these need. */
    private def cleaned(others: Set[String]): State =
      val byId = hidden.map(one => one.id -> one).toMap
      val found = scala.collection.mutable.Set.empty[String]
      def visit(id: String): Unit = if found.add(id) then byId.get(id).foreach(_.uses.foreach(visit))
      (live ++ needed ++ others).foreach(visit)
      copy(hidden = hidden.filter(one => found(one.id)))

    /** Puts the code of an entry into a hidden value. Its variables become those of a block. */
    def hidden(id: String, piece: Piece, tpe: Option[String]): Hidden =
      val used = variables.toList.filter((name, _) => piece.mentions(name)).sortBy(_._1)
      val (cells, others) = used.partition(_._2.isMutable)
      val start = s"vl $id${tpe.fold("")(tpe => s": ${tpe.replace('\n', ' ')}")} = {"
      val names = others.map((name, variable) => s"vl $name = ${variable.id}") ++ cells.map((name, variable) => s"mt $name = ${variable.id}.value")
      if cells.isEmpty then Hidden(id, (start :: names).mkString("\n"), Some(piece), "}")
      else Hidden(id, (start :: (names :+ "vl result__ = {")).mkString("\n"), Some(piece), ("}" :: cells.map((name, variable) => s"${variable.id}.value = $name") ++ List("result__", "}")).mkString("\n"))

    def source(prints: List[(Shown, String)], hasColors: Boolean = false): Assembled =
      val text = StringBuilder()
      var line = 1
      val sections = List.newBuilder[Section]
      val owners = List.newBuilder[(Int, Option[Owner])]
      def write(part: String): Unit = if part.nonEmpty then
        text ++= part += '\n'
        line += part.count(_ == '\n') + 1
      def writePiece(piece: Piece, owner: Option[Owner]): Unit =
        owners += line -> owner
        sections += Section(line, piece.name, piece.whole, piece.line)
        write(piece.text)
        sections += Section.none(line)
      imports.foreach(writePiece(_, None))
      definitions.foreach(one => writePiece(one.piece, Some(one)))
      for one <- hidden do
        owners += line -> Some(one)
        write(one.before)
        one.piece.foreach(writePiece(_, Some(one)))
        write(one.after)
      // Only definitions need the names themselves.
      for (name, variable) <- variables if !variable.isMutable && definitions.exists(_.piece.mentions(name)) do
        owners += line -> hidden.find(_.id == variable.id)
        write(s"vl $name = ${variable.id}")
      owners += line -> None
      write("class Cell__[T](mt value: T)")
      // Gives a hidden value its type. Nothing calls it, because the value comes from the file.
      write("fn gone__[T](): T = gone__[T]()")
      write(s"fn shown__(text: String): String = if (text.size > $mostShown) text.take($mostShown) + \"…\" else text")
      write("fn main(): Unit = {")
      for (one, tpe) <- prints do
        def quiet(text: String) = if hasColors then Colors.colored(text, Colors.Style.Quiet) else text
        write(if one.isPrintable then s"print(\"${quiet(s"${one.name}: $tpe =")} $${shown__(\"$$${one.id}\")}\")" else s"print(\"${quiet(s"${one.name}: $tpe")}\")")
      write("}")
      Assembled(text.result(), sections.result(), owners.result())

  /** How much of a value the REPL prints. */
  private val mostShown = 2000

  private def namesOf(definition: Definition): Set[String] = definition match
    case _: Definition.Extension => Set.empty
    case other                     => jez.syntax.SourceFile(List(other))(using other.span).definitions.keySet ++ (other match
      case Definition.Function(_, name, _, _, _, _, _) => Set(name)
      case _                                          => Set.empty)

  private def shownAs(definition: Definition): String = definition match
    case _: Definition.Extension => "an extension"
    case other                     => namesOf(other).mkString(", ")
