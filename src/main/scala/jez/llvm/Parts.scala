package jez.llvm

import java.nio.charset.StandardCharsets.UTF_8
import java.util.stream.IntStream
import java.util.zip.CRC32

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

/** Cuts the LLVM text of a large program into parts that clang compiles on their own. So it does that at the
  * same time, and after a change only for the parts that differ.
  *
  * The name of a function decides about its part, so that others stay where they are. What the parts use from each
  * other is hidden outside of the program. Each one also gets copies of the small functions that it calls, so that
  * LLVM can put them in the place of the calls. The code for these copies comes from their own part.
  */
private[llvm] object Parts:
  /** The most lines of a function that others get a copy of. */
  private val smallFunction = 40

  /** How many calls away from the functions of a part these can be. */
  private val furthest = 4

  private final class Function(val name: String, val lines: List[String]):
    val head: String = lines.head
    val used: List[String] = symbolsIn(lines)
    val types: List[String] = typesIn(lines)
    val isInternal: Boolean = head.startsWith("define internal ")
    /** LLVM always puts it in the place of a call, so there is no code for it. */
    val isAlwaysInline: Boolean = isInternal && head.contains(" alwaysinline")
    val isSmall: Boolean = isInternal && lines.length <= smallFunction && !head.contains(" noinline")

    def withLinkage(linkage: String): String =
      (head.replaceFirst("define internal ", s"define $linkage ") :: lines.tail).mkString("\n")
    def written: String = if isInternal then withLinkage("hidden") else lines.mkString("\n")
    def declared: String =
      head.replaceFirst(if isInternal then "define internal " else "define ", if isInternal then "declare hidden " else "declare ").stripSuffix(" {")

  /** Something that a line defines, such as a constant or a type. */
  private final case class Line(text: String):
    val used: List[String] = symbolsIn(List(text.drop(1)))
    val types: List[String] = typesIn(List(text.drop(1)))

  /** The number of parts for a text of this length. */
  def countFor(length: Int): Int = (Integer.highestOneBit(length / 100000) max 4) min 32

  /** The result of `use` for each part. Several threads do this at the same time. */
  def split[A](text: String, count: Int)(use: String => A): List[A] =
    val functions = mutable.LinkedHashMap.empty[String, Function]
    val globals = mutable.LinkedHashMap.empty[String, Line]
    val types = mutable.LinkedHashMap.empty[String, Line]
    val declared = mutable.LinkedHashMap.empty[String, Line]
    val others = List.newBuilder[String]
    val lines = text.linesIterator
    while lines.hasNext do
      val line = lines.next()
      if line.startsWith("define ") then
        val body = List.newBuilder[String]
        var last = line
        body += line
        while last != "}" do
          last = lines.next()
          body += last
        val function = Function(symbolsIn(List(line)).head, body.result())
        functions(function.name) = function
      else if line.startsWith("@") then globals(nameAt(line, 0)) = Line(line)
      else if line.startsWith("%") then types(nameAt(line, 0)) = Line(line)
      else if line.startsWith("declare ") then declared(symbolsIn(List(line)).head) = Line(line)
      else if line.nonEmpty then others += line

    val common = others.result().mkString("", "\n", "\n")
    val byPart = functions.values.filterNot(_.isAlwaysInline).toList.groupBy(function => partOf(function.name, count))
    IntStream.range(0, count).parallel().mapToObj { index =>
      use(part(byPart.getOrElse(index, Nil), hasGlobals = index == 0, functions, globals, types, declared) + common)
    }.toList.asScala.toList

  private def partOf(name: String, count: Int): Int =
    val sum = CRC32()
    sum.update(name.getBytes(UTF_8))
    (sum.getValue % count).toInt

  private def part(own: List[Function], hasGlobals: Boolean, functions: collection.Map[String, Function], globals: collection.Map[String, Line], types: collection.Map[String, Line], declared: collection.Map[String, Line]): String =
    val out = StringBuilder()
    val copies = mutable.LinkedHashMap.empty[String, Function]
    val elsewhere = mutable.LinkedHashMap.empty[String, Function]
    val constants = mutable.LinkedHashSet.empty[String]
    val external = mutable.LinkedHashSet.empty[String]
    val ownNames = own.map(_.name).toSet
    val waiting = mutable.Queue.from(own.map(_ -> 0))

    def use(name: String, distance: Int): Unit =
      if functions.contains(name) then
        val function = functions(name)
        if !ownNames(name) && !copies.contains(name) then
          if function.isAlwaysInline || function.isSmall && distance < furthest then
            copies(name) = function
            waiting += function -> (distance + 1)
          else elsewhere(name) = function
      else if globals.contains(name) then
        if constants.add(name) && isCopied(name, globals(name)) then globals(name).used.foreach(use(_, furthest))
      else external += name: Unit

    if hasGlobals then
      for (name, line) <- globals if !isCopied(name, line) do
        constants += name
        line.used.foreach(use(_, furthest))
    while waiting.nonEmpty do
      val (function, distance) = waiting.dequeue()
      function.used.foreach(use(_, distance))

    val written = own ++ copies.values
    val others = elsewhere.values.filterNot(function => copies.contains(function.name)).toList
    val lines = constants.toList.map(name => shown(name, globals(name), hasGlobals))

    // Only the types that it uses, so that a new one doesn't change every part.
    val usedTypes = mutable.LinkedHashSet.empty[String]
    def useType(name: String): Unit = if types.contains(name) && usedTypes.add(name) then types(name).types.foreach(useType)
    for name <- written.flatMap(_.types) ++ others.flatMap(function => typesIn(List(function.head))) ++ typesIn(lines) do useType(name)

    for name <- usedTypes do out ++= types(name).text += '\n'
    for line <- lines do out ++= line += '\n'
    for name <- external do out ++= declared(name).text += '\n'
    for function <- others do out ++= function.declared += '\n'
    for function <- own do out ++= function.written += '\n'
    for function <- copies.values do out ++= function.withLinkage(if function.isAlwaysInline then "internal" else "available_externally hidden") += '\n'
    renumbered(out.toString)

  /** Whether each part has one of its own: constants, and the texts that nothing ever changes or frees. */
  private def isCopied(name: String, line: Line): Boolean =
    name.startsWith("@object") || line.text.startsWith(s"$name = private ") || line.text.startsWith(s"$name = internal constant ")

  private def shown(name: String, line: Line, isDefined: Boolean): String =
    val (before, after) = (s"$name = internal ", s"$name = external hidden ")
    if isCopied(name, line) || !line.text.startsWith(before) then line.text
    else if isDefined then s"$name = hidden ${line.text.stripPrefix(before)}"
    else
      val rest = line.text.stripPrefix(before)
      val start = rest.indexOf("global ") + "global ".length
      s"$after${rest.take(start)}${firstType(rest.drop(start))}"

  /** The type before the value of a global. */
  private def firstType(text: String): String =
    var depth = 0
    text.takeWhile { c =>
      if "{[(<".contains(c) then depth += 1
      else if "}])>".contains(c) then depth -= 1
      depth > 0 || c != ' '
    }

  /** Texts have the numbers of the whole program, which change with each new one. */
  private def renumbered(text: String): String =
    val numbers = mutable.Map.empty[String, Int]
    val result = java.lang.StringBuilder(text.length)
    var done = 0
    var at = text.indexOf('@')
    while at >= 0 do
      val kind = if text.startsWith("text", at + 1) then "text" else if text.startsWith("object", at + 1) then "object" else ""
      val start = at + 1 + kind.length
      var end = start
      while end < text.length && text(end).isDigit do end += 1
      if kind.nonEmpty && end > start && (end == text.length || !text(end).isLetter && text(end) != '_') then
        result.append(text, done, start).append(numbers.getOrElseUpdate(text.substring(at, end), numbers.size)): Unit
        done = end
      at = text.indexOf('@', end)
    result.append(text, done, text.length).toString

  private def symbolsIn(lines: List[String]): List[String] = namesIn(lines, '@', _ => true)

  /** The names of types. All others with this sign are registers and blocks. */
  private def typesIn(lines: List[String]): List[String] = namesIn(lines, '%', next => next == '"' || next == 'j')

  /** All names that start with this sign. In texts and quoted names, the emitter writes it as a number. */
  private def namesIn(lines: List[String], sign: Char, isWanted: Char => Boolean): List[String] =
    val found = mutable.LinkedHashSet.empty[String]
    for line <- lines do
      var at = line.indexOf(sign)
      while at >= 0 do
        if at + 1 < line.length && isWanted(line(at + 1)) then
          val name = nameAt(line, at)
          found += name
          at = line.indexOf(sign, at + name.length)
        else at = line.indexOf(sign, at + 1)
    found.toList

  private def nameAt(line: String, start: Int): String =
    if line.startsWith("\"", start + 1) then line.substring(start, line.indexOf('"', start + 2) + 1)
    else
      var end = start + 1
      while end < line.length && isOfName(line(end)) do end += 1
      line.substring(start, end)

  private def isOfName(c: Char): Boolean = c.isLetterOrDigit || c == '.' || c == '_' || c == '$' || c == '-'
