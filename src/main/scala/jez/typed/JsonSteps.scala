package jez.typed

/** Makes the code for places in a `Json`, such as `json.user.tags[0]`. A whole chain is one search, which needs no memory
  * if it finds something. `named` gives a value a name, so that it can be read several times.
  */
private final class JsonSteps(named: Expr => (List[Statement], Expr), isInLibrary: Boolean):
  import JsonSteps.*
  import JsonCode.{call, callOf}

  /** The places that chains have made so far. A longer one starts again from the root. */
  private val places = java.util.IdentityHashMap[Expr, Place]()

  def json: Type = Library.standard.function(JsonCode.path, "_keyOf").result
  def written: DataType = Library.standard.requirement(JsonCode.path, "_Written")

  def canStep(value: Expr): Boolean = !isInLibrary && (JsonCode.isOwn(value.tpe, "Json") || isSeveral(value))
  def isPlace(value: Expr): Boolean = places.containsKey(value)
  private def isSeveral(value: Expr): Boolean = JsonCode.isOwn(value.tpe, "JsonPlaces")

  def key(receiver: Expr, name: Expr): Expr = step(receiver, name)(Step.Key(_))
  def item(receiver: Expr, index: Expr): Expr = step(receiver, index)(Step.Item(_))
  def part(receiver: Expr, choose: Expr): Expr = add(placeOf(receiver), Nil, Step.Several(call("_stepPart", choose)))

  private def step(receiver: Expr, value: Expr)(make: Expr => Step): Expr = value match
    case _: (Expr.Text | Expr.WholeNumber) => add(placeOf(receiver), Nil, make(value))
    case _ =>
      val (setup, read) = named(value)
      add(placeOf(receiver), setup, make(read))

  private def placeOf(receiver: Expr): Place = Option(places.get(receiver)).getOrElse {
    val (setup, root) = named(receiver)
    Place(setup, root, Nil)
  }

  private def add(place: Place, setup: List[Statement], step: Step): Expr =
    val longer = Place(place.setup ++ setup, place.root, place.steps :+ step)
    val made = inside(longer)(found(longer))
    places.put(made, longer)
    made

  private def inside(place: Place)(value: Expr): Expr = if place.setup.isEmpty then value else Expr.Block(place.setup, value)

  private def found(place: Place): Expr =
    if isSeveral(place.root) then call("_continued", place.root, pathTo(place))
    else if place.steps.exists(_.isInstanceOf[Step.Several]) then call("_placesOf", place.root, pathTo(place))
    else
      val value = place.steps.foldLeft(place.root) {
        case (value, Step.Key(name))   => call("_keyOf", value, name)
        case (value, Step.Item(index)) => call("_itemOf", value, index)
        case (value, _)                => value
      }
      // The path is only made if something is missing.
      call("_reached", place.root, value, Expr.Lambda(Nil, pathTo(place)))

  private def pathTo(place: Place): Expr =
    val steps = place.steps.map {
      case Step.Key(name)      => call("_stepKey", name)
      case Step.Item(index)    => call("_stepItem", index)
      case Step.Several(value) => value
    }
    call("_pathOf", Expr.MakeArray(call("_stepEach").tpe, steps))

  /** The path that a function with the parameter `start` takes from there, if it does nothing else. */
  def path(body: Expr, start: Variable): Option[Expr] =
    def isStart(value: Expr) = value match
      case Expr.Read(variable) => variable eq start
      case _                   => false
    def uses(part: Any): Boolean = part match
      case value: Expr if isStart(value) => true
      case parts: Iterable[?]            => parts.exists(uses)
      case _: (Type | Signature | DataType | DataCase | Variable) => false
      case part: Product                 => part.productIterator.exists(uses)
      case _                             => false
    if isStart(body) then Some(pathTo(Place(Nil, body, Nil)))
    else Option(places.get(body)).filter(place => isStart(place.root) && !place.setup.exists(uses)).map(place => inside(place)(pathTo(place)))

  /** Calls of `each`, `where` and `as` continue a chain. */
  def called(made: Expr.Call): Expr =
    val receiver = made.receiver.get
    made.function.name match
      case "each"  => add(placeOf(receiver), Nil, Step.Several(call("_stepEach")))
      case "where" => add(placeOf(receiver), Nil, Step.Several(callOf("_stepWhere", made.typeArgs, made.args.map(_.value)*)))
      case "as" if isPlace(receiver) && !isSeveral(receiver) =>
        val place = places.get(receiver)
        val strict = made.args.headOption.fold(Expr.Bool(false))(_.value)
        val name = Expr.Lambda(Nil, call("_shownPath", pathTo(place)))
        inside(place)(callOf("_asAt", made.typeArgs, found(place), strict, name))
      case _ => made

  def objectOf(pairs: List[(Expr, Expr)]): Expr =
    val tpe = Type.tuple(List(Type.String, json))
    val pair = tpe.definition.cases.head
    val made = pairs.map((key, value) => Expr.Create(pair, tpe.args, pair.parameters.zip(List(key, callOf("_jsonOf", List(value.tpe), value))).map(Argument(_, _))))
    call("_objectOf", Expr.MakeArray(tpe, made))

private object JsonSteps:

  /** A place, as the steps from a `Json` to it. `setup` gives names to what the steps use. */
  private final class Place(val setup: List[Statement], val root: Expr, val steps: List[Step])

  private enum Step:
    case Key(name: Expr)
    case Item(index: Expr)

    /** One that can lead to several places. */
    case Several(step: Expr)

  def isImported(types: Map[String, DataType]): Boolean = types.values.exists(_.origin == JsonCode.path.mkString("."))
