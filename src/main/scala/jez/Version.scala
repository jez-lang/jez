package jez

/** `before` is what follows a `-`, as in `1.2.0-rc.1`. Such a version comes before `1.2.0`. */
final case class Version(major: Int, minor: Int, patch: Int, before: String = ""):
  /** Versions with the same line only add to each other. Below 1.0, the second number counts as the major one. */
  def line: (Int, Int) = if major > 0 then (major, 0) else (0, minor)

  override def toString: String = s"$major.$minor.$patch" + (if before.isEmpty then "" else s"-$before")

object Version:
  // As in Semantic Versioning, a number has no zeros in front of it. So no two texts mean the same version.
  private val number = "0|[1-9][0-9]{0,8}"
  private val part = "0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*"
  private val written = s"""($number)\\.($number)\\.($number)(?:-((?:$part)(?:\\.(?:$part))*))?""".r

  def parse(text: String): Option[Version] = text match
    case written(major, minor, patch, before) => Some(Version(major.toInt, minor.toInt, patch.toInt, Option(before).getOrElse("")))
    case _                                    => None

  given Ordering[Version] = (one, two) =>
    val numbers = Ordering[(Int, Int, Int)].compare((one.major, one.minor, one.patch), (two.major, two.minor, two.patch))
    if numbers != 0 then numbers
    else if one.before == two.before then 0
    else if one.before.isEmpty then 1
    else if two.before.isEmpty then -1
    else
      val parts = one.before.split('.').zipAll(two.before.split('.'), "", "")
      parts.map(comparePart).find(_ != 0).getOrElse(0)

  /** As in Semantic Versioning: numbers come before words, and nothing comes before everything. */
  private def comparePart(one: String, two: String): Int =
    def isNumber(text: String) = text.nonEmpty && text.forall(c => c >= '0' && c <= '9')
    (isNumber(one), isNumber(two)) match
      case (true, true)               => BigInt(one).compare(BigInt(two))
      case (true, false) if two != "" => -1
      case (false, true) if one != "" => 1
      case _                          => one.compareTo(two)

/** Which versions a dependency can have. `least` is the only one if `isExact`. */
final case class Requirement(least: Version, isExact: Boolean, text: String):
  def line: (Int, Int) = least.line

  def fits(version: Version): Boolean =
    if isExact then version == least
    else version.line == line && version.before.isEmpty && Ordering[Version].gteq(version, least)

object Requirement:
  private val short = """(0|[1-9][0-9]{0,8})(?:\.(0|[1-9][0-9]{0,8}))?""".r

  def parse(text: String): Option[Requirement] = text match
    case _ if text.startsWith("=")           => Version.parse(text.drop(1).trim).map(Requirement(_, isExact = true, text))
    // `0` doesn't say which line is meant.
    case short(major, minor) if major.toInt > 0 || minor != null => Some(Requirement(Version(major.toInt, Option(minor).fold(0)(_.toInt), 0), isExact = false, text))
    case _                                   => Version.parse(text).filter(_.before.isEmpty).map(Requirement(_, isExact = false, text))
