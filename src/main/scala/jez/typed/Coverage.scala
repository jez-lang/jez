package jez.typed

/** Finds out which values a list of patterns leaves out, and which patterns
  * can never be reached. A row holds one pattern for each of the types, and
  * covers the values that fit all of them.
  */
object Coverage:

  /** Returns what a missing row could look like, as written in jez. */
  def missing(patterns: List[Pattern], tpe: Type): Option[String] =
    missingRow(patterns.map(List(_)), List(tpe)).map(_.head)

  /** Whether `pattern` covers a value that none of `earlier` does. */
  def isReachable(pattern: Pattern, earlier: List[Pattern], tpe: Type): Boolean =
    addsTo(earlier.map(List(_)), List(pattern), List(tpe))

  private type Row = List[Pattern]

  /** What the first pattern of a row can ask for. */
  private enum Test:
    case Has(dataCase: DataCase)
    case Equals(value: Expr)
    case HasType(tpe: Type)
    case HasItems(count: Int, hasRest: Boolean, element: Type)

  /** Splits rows whose first pattern has options, and drops names. */
  private def simplified(row: Row): List[Row] = row match
    case Pattern.Bind(_, pattern) :: rest => simplified(pattern :: rest)
    case Pattern.OneOf(options) :: rest   => options.flatMap(option => simplified(option :: rest))
    case _                                => List(row)

  private def testOf(row: Row): Option[Test] = row.head match
    case Pattern.Fits(dataCase, _) => Some(Test.Has(dataCase))
    case Pattern.Is(value)         => Some(Test.Equals(value))
    case Pattern.HasType(_, tpe, _)   => Some(Test.HasType(tpe.replace(Map.empty)))
    case Pattern.Items(elements, rest, tpe) => Some(Test.HasItems(elements.length, rest.isDefined, elementOf(tpe)))
    case _                         => None

  private def elementOf(tpe: Type): Type = tpe.known match
    case Type.Data(_, List(element)) => element.replace(Map.empty)
    case _                           => Type.Unknown

  /** The tests that together cover every value of the type, or `Nil` if there are too many. */
  private def allTests(tpe: Type): List[Test] = tpe.known match
    case Type.Data(definition, _) if definition.isRecord || definition.isEnum => definition.cases.map(Test.Has(_))
    case Type.Bool             => List(true, false).map(value => Test.Equals(Expr.Bool(value)))
    case _                        => Nil

  private def fieldTypes(test: Test, tpe: Type): List[Type] = (test, tpe.known) match
    case (Test.Has(dataCase), Type.Data(_, args)) => dataCase.fieldTypes(args)
    case (Test.HasType(found), _)                 => List(found)
    case (Test.HasItems(count, _, element), _)    => List.fill(count)(element)
    case _                                        => Nil

  /** What remains to be tested of a simplified row, once its first value has passed `test`. */
  private def afterTest(row: Row, test: Test, fields: Int): Option[Row] = row match
    case Pattern.Fits(dataCase, patterns) :: rest => Option.when(test == Test.Has(dataCase))(patterns ++ rest)
    case Pattern.Is(value) :: rest                => Option.when(test == Test.Equals(value))(rest)
    case Pattern.HasType(_, tpe, pattern) :: rest =>
      Option.when(test == Test.HasType(tpe.replace(Map.empty)))(pattern :: rest)
    case Pattern.Items(elements, more, tpe) :: rest =>
      Option.when(test == Test.HasItems(elements.length, more.isDefined, elementOf(tpe)))(elements ++ rest)
    case _ :: rest                                => Some(List.fill(fields)(Pattern.Anything) ++ rest)
    case Nil                                      => None

  private def withoutTest(rows: List[Row]): List[Row] = rows.filter(testOf(_).isEmpty).map(_.tail)

  private def missingRow(allRows: List[Row], types: List[Type]): Option[List[String]] = types match
    case Nil => Option.when(allRows.isEmpty)(Nil)
    case tpe :: otherTypes =>
      val rows = allRows.flatMap(simplified)
      val tested = rows.flatMap(testOf)
      val tests = allTests(tpe)
      if tested.isEmpty || tests.isEmpty then missingRow(withoutTest(rows), otherTypes).map("_" :: _)
      else
        tests.view.flatMap { test =>
          val fields = fieldTypes(test, tpe)
          missingRow(rows.flatMap(afterTest(_, test, fields.length)), fields ++ otherTypes).map { row =>
            val (inside, rest) = row.splitAt(fields.length)
            show(test, inside) :: rest
          }
        }.headOption

  private def show(test: Test, fields: List[String]): String = test match
    case Test.Has(dataCase) if dataCase.definition eq DataType.List =>
      if fields.isEmpty then dataCase.name else fields.mkString(" :: ")
    case Test.Has(dataCase) => dataCase.fullName + dataCase.params.fold("")(_ => fields.mkString("(", ", ", ")"))
    case Test.Equals(Expr.Bool(value)) => value.toString
    case Test.Equals(_) | Test.HasType(_) | Test.HasItems(_, _, _) => "_"

  private def addsTo(allRows: List[Row], row: Row, types: List[Type]): Boolean = types match
    case Nil => allRows.isEmpty
    case tpe :: otherTypes =>
      val rows = allRows.flatMap(simplified)
      def passes(row: Row, test: Test): Boolean =
        val fields = fieldTypes(test, tpe)
        afterTest(row, test, fields.length).exists { rest =>
          addsTo(rows.flatMap(afterTest(_, test, fields.length)), rest, fields ++ otherTypes)
        }
      simplified(row).exists { option =>
        testOf(option) match
          case Some(test) => passes(option, test)
          case None =>
            val tests = allTests(tpe)
            if tests.nonEmpty && rows.exists(testOf(_).isDefined) then tests.exists(passes(option, _))
            else addsTo(withoutTest(rows), option.tail, otherTypes)
      }
