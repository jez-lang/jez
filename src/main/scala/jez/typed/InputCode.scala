package jez.typed

import scala.collection.mutable

import jez.syntax.Span

/** Makes the code that gives the parameters of a test random values. Records and enums get functions of their own, which
  * take how many others are around the value, so that recursive data ends. The rest is in `library.jez`.
  */
private final class InputCode:
  import InputCode.*
  import JsonCode.{elementOf, isCollection, none, some}

  private val makers = mutable.Map.empty[Type, Signature]

  /** `depth` is an `Int`. */
  def make(tpe: Type, depth: Expr): Expr = tpe.known match
    case Type.Bool                     => call("_anyBool")
    case Type.Char                     => call("_anyChar")
    case Type.String                   => call("_anyString", depth)
    case Type.ULong                    => call("_unsigned", call("_test_whole", number(-64)))
    case whole: Type.Whole             => Expr.Convert(call("_test_whole", number(whole.signedBits)), whole)(nowhere)
    case Type.Double                   => call("_test_decimal", Expr.Bool(true))
    case decimal @ (Type.Float | Type.Half) => Expr.Convert(call("_test_decimal", Expr.Bool(false)), decimal)(nowhere)
    case exact if exact.isExact        => call("_anyDecimal")
    case Type.Data(DataType.Option, List(inner)) =>
      Expr.If(call("_test_more", depth), some(make(inner, next(depth))), none(inner))
    case data: Type.Data if ofPackages.contains(nameOf(data)) =>
      callTo(Library.standard.function(data.definition.origin.split('.').toList, ofPackages(nameOf(data))), Nil)
    case data: Type.Data if isCollection(data) =>
      val element = elementOf(data)
      val items = callTo(Library.standard.function("_anyItems"), List(element), depth, Expr.Lambda(Nil, make(element, next(depth))))
      if data.definition eq DataType.Array then items
      else if !data.definition.isImported then Expr.FromArray(items, data)
      else
        val from = data.definition.companion("from")
        callTo(from, data.args, Expr.FromArray(items, Type.Data(DataType.Items, List(element))))
    case data: Type.Data => callTo(maker(data), Nil, depth)
    case Type.Unknown    => Expr.Invalid // An error is known already.
    case other           => throw IllegalArgumentException(s"there are no random values of $other")

  private def maker(data: Type.Data): Signature = makers.getOrElseUpdate(data, {
    val depth = Variable("depth", Type.Int, mutable = false)
    val made = Signature(s"any ${data.show} ${makers.size}", Place.File, Nil, Some(List(Parameter(depth, writesDefault = false))), data, isPrivate = false, isInfix = false, isOverride = false, isFinished = true, isLibrary = true)
    made.checkBodyLater { () =>
      def create(one: DataCase) =
        Expr.Create(one, data.args, one.parameters.zip(one.fieldTypes(data.args)).map((parameter, tpe) => Argument(parameter, make(tpe, next(Expr.Read(depth))))))
      // The cases that end soonest come first, and deep inside there are no others.
      val cases = data.definition.cases.map(one => one -> heightOf(one, data.args, Set(data))).sortBy(_._2)
      val lowest = cases.count(_._2 == cases.head._2)
      if cases.length == 1 then create(cases.head._1)
      else
        val count = Expr.If(Expr.Compare(CompareOp.Less, Expr.Read(depth), number(deepest)), number(cases.length), number(lowest))
        val branches = cases.map(_._1).zipWithIndex.map((one, index) =>
          Branch(if index == cases.length - 1 then Pattern.Anything else Pattern.Is(number(index)), None, create(one)))
        Expr.Match(call("_anyIndex", count), branches)
    }
    made
  })

private object InputCode:
  private val nowhere = Span(0, 0)
  private val deepest = 5

  /** Types of the library with a function that makes random values. */
  private val ofPackages = Map(
    "jez.random.Random" -> "_randomForTest",
    "jez.time.Date" -> "_anyDate",
    "jez.time.Time" -> "_anyTime",
    "jez.time.DateTime" -> "_anyDateTime",
    "jez.time.Instant" -> "_anyInstant",
    "jez.time.Duration" -> "_anyDuration"
  )

  private def nameOf(data: Type.Data): String = if data.definition.isLibrary then s"${data.definition.origin}.${data.definition.name}" else ""

  private def number(value: Int): Expr = Expr.WholeNumber(value, Type.Int)
  private def next(depth: Expr): Expr = depth match
    case Expr.WholeNumber(value, tpe) => Expr.WholeNumber(value + 1, tpe)
    case other                        => call("_deeper", other)

  private def callTo(function: Signature, typeArgs: List[Type], args: Expr*): Expr =
    Expr.Call(function, typeArgs, None, function.parameters.zip(args).map(Argument(_, _)), isExact = false)(nowhere)

  private def call(name: String, args: Expr*): Expr = callTo(Library.standard.function(name), Nil, args*)

  /** How many records and enums are inside of the smallest value of a case. It is `endless` if it needs itself. */
  private def heightOf(one: DataCase, args: List[Type], around: Set[Type]): Int =
    one.fieldTypes(args).map(heightOf(_, around)).maxOption.fold(0)(height => if height >= endless then endless else height + 1)

  private def heightOf(tpe: Type, around: Set[Type]): Int = tpe.known match
    case Type.Data(DataType.Option, _)                          => 0
    case data: Type.Data if JsonCode.isCollection(data)         => 0
    case data: Type.Data if around(data)                        => endless
    case data: Type.Data if data.definition.cases.nonEmpty && !ofPackages.contains(nameOf(data)) =>
      data.definition.cases.map(heightOf(_, data.args, around + data)).min
    case _ => 0

  private val endless = 1000000

  /** Says why there are no random values of a type. */
  def problem(tpe: Type): Option[String] =
    val seen = mutable.Set.empty[Type]
    def look(tpe: Type, path: String): Option[String] =
      def because(why: String) = Some(if path.isEmpty then s"it $why" else s"$path is ${JsonCode.article(tpe)}, which $why")
      def within(what: String) = if path.isEmpty then what else s"$what of $path"
      tpe.known match
        case Type.Unit             => because("holds nothing")
        case _: Type.Function      => because("is a function")
        case data: Type.Data if !seen.add(data) || data.isExact || ofPackages.contains(nameOf(data)) => None
        case data: Type.Data =>
          val definition = data.definition
          if definition eq DataType.Option then look(data.args.head, path)
          else if definition.isTrait then because("is a trait")
          else if JsonCode.isCollection(data) then
            val canMake = if definition.isImported then definition.companion.get("from").exists(_.parameters.length == 1) else !unfit(definition.name)
            if canMake then look(JsonCode.elementOf(data), within("an element")) else because("isn't made from its elements alone")
          else if definition.isTuple then data.args.iterator.map(look(_, within("a value"))).collectFirst { case Some(found) => found }
          else if definition.isClass then because("is a class")
          else if definition.isLibrary && !JsonCode.hasOnlyNames(definition) && !(definition eq DataType.Result) then because("has rules of its own")
          else if heightOf(data, Set.empty) >= endless then because("always contains itself")
          else
            val fields = for one <- definition.cases.iterator; (field, tpe) <- one.parameters.zip(one.fieldTypes(data.args)) yield look(tpe, s"the field '${field.name}' of ${one.name}")
            fields.collectFirst { case Some(found) => found }
        case _ => None
    look(tpe, "")

  private val unfit = Set("Dataset", "MtPriorityQueue", "Range", "LongRange")
