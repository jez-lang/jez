package jez.typed

/** Checks the patterns of `jez.time` that a program writes as a plain text.
  * Others are checked when they are used, by `_patternProblem` in `texts.jez`,
  * which has to find the same.
  */
private[typed] object Patterns:

  /** A letter and how often it stands there. A text has the letter ' '. */
  private final case class Piece(letter: Char, size: Int):
    def written: String = letter.toString * size

  /** What is wrong with a pattern for the type `kind`. `reads` is for `parse`. */
  def problem(pattern: String, kind: String, reads: Boolean): Option[String] =
    val found = pieces(pattern)
    found.iterator.flatMap(pieceProblem(_, kind, reads)).nextOption().orElse(if reads then missing(found.map(_.letter).toSet, kind) else None)

  private def hasDate(kind: String): Boolean = kind != "Time"
  private def hasTime(kind: String): Boolean = kind != "Date"
  private def hasZone(kind: String): Boolean = kind == "Zoned"

  /** The letters and texts of a pattern. A quote that isn't closed gives a piece with that letter. */
  private def pieces(pattern: String): List[Piece] =
    val found = List.newBuilder[Piece]
    var i = 0
    while i < pattern.length do
      val c = pattern(i)
      if c == '\'' then
        // Two quotes stand for one, so they don't end the text.
        var end = i + 1
        while end < pattern.length && (pattern(end) != '\'' || (end > i + 1 && pattern.startsWith("''", end))) do end += (if pattern(end) == '\'' then 2 else 1)
        found += Piece(if end < pattern.length then ' ' else '\'', 0)
        i = end + 1
      else if (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') then
        val size = pattern.drop(i).takeWhile(_ == c).length
        found += Piece(c, size)
        i += size
      else i += 1
    found.result()

  private def pieceProblem(piece: Piece, kind: String, reads: Boolean): Option[String] =
    val letter = piece.letter
    val inDate = "yMdE".contains(letter)
    val inTime = "HhmsSa".contains(letter)
    val inZone = "xXVz".contains(letter)
    val sizes = letter match
      case 'S'             => 1 to 9
      case 'y'             => List(1, 2, 4)
      case 'M' | 'E'       => 1 to 4
      case 'x' | 'X'       => 1 to 3
      case 'V'             => List(2)
      case 'a' | 'z'       => List(1)
      case _               => 1 to 2
    if letter == ' ' then None
    else if letter == '\'' then Some("a single quote in this pattern isn't closed")
    else if !inDate && !inTime && !inZone then
      val advice = letter match
        case 'Y' | 'u' => "Write 'y' for the year"
        case 'D'       => "Write 'd' for the day"
        case _         => "Put text in single quotes"
      Some(s"'$letter' has no meaning in a pattern. $advice")
    else if (inDate && !hasDate(kind)) || (inTime && !hasTime(kind)) || (inZone && !hasZone(kind)) then Some(s"a $kind has no '${piece.written}'")
    else if !sizes.contains(piece.size) then Some(s"'${piece.written}' has no meaning in a pattern")
    else if reads && letter == 'z' then Some("'z' can't be read, because such names are not unique")
    else None

  private def missing(letters: Set[Char], kind: String): Option[String] =
    def has(any: String) = any.exists(letters)
    if hasDate(kind) && !has("y") then Some(s"a $kind can't be read without a year")
    else if hasDate(kind) && !has("M") then Some(s"a $kind can't be read without a month")
    else if hasDate(kind) && !has("d") then Some(s"a $kind can't be read without a day")
    else if hasTime(kind) && !has("Hh") then Some(s"a $kind can't be read without an hour")
    else if has("h") && !has("a") then Some("'h' can't be read without 'a'")
    else if has("H") && has("ha") then Some("'H' doesn't go with 'h' or 'a'")
    else if hasZone(kind) && !has("xXV") then Some(s"a $kind can't be read without an offset or a zone")
    else None
