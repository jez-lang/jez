package jez.core

import scala.collection.mutable

/** Lets new data take the place of old data that nothing refers to any more.
  *
  * When a function takes a node of a tree apart and then makes a new one of the
  * same size, the memory of the old node is right for the new one. Then the
  * program neither frees nor asks for memory, and writes only the fields that
  * change. This follows "Reference Counting with Frame Limited Reuse" by Lorenzen
  * and Leijen: memory only goes to a `Make` in the same call, or in a function
  * that it calls and that isn't recursive. Wherever no `Make` follows, the memory
  * is freed right away. So a call never holds on to more than the data that it
  * has taken apart.
  *
  * This comes after `Counting`. It turns an `Open` into an `Open` with a name for
  * the memory, and a `Make` into a `MakeIn`. On each way through the program, exactly
  * one `MakeIn`, `FreeRoom` or call uses up the memory. `sizeOf` gives the size of a
  * case on the heap, or nothing if it takes no memory there.
  */
object Reuse:

  def insert(program: Program, sizeOf: (String, Int) => Option[Int]): Program = ProgramReuse(program, sizeOf).insert()

private final class ProgramReuse(program: Program, sizeOf: (String, Int) => Option[Int]):
  private val byName = program.functions.map(function => function.name -> function).toMap
  private val callees = program.functions.map(function => function.name -> Ownership.callees(function.body).filter(byName.contains)).toMap
  private val quickTypes = QuickTypes(program)
  private val finished = mutable.Map.empty[String, Function]
  private val making = mutable.Map.empty[(String, Int), Boolean]

  /** The functions with one more parameter, for memory of a size. */
  private val taking = mutable.LinkedHashMap.empty[(String, Int), Function]

  def insert(): Program =
    val functions = program.functions.map(function => changed(function.name))
    program.copy(functions = functions ++ taking.values)

  private lazy val recursive: Set[String] =
    // What is left after taking away all functions that only lead to functions already taken away.
    val callers = callees.toList.flatMap((name, others) => others.map(_ -> name)).groupMap(_._1)(_._2)
    val open = mutable.Map.from(callees.map((name, others) => name -> others.size))
    val waiting = mutable.Queue.from(open.collect { case (name, 0) => name })
    while waiting.nonEmpty do
      val name = waiting.dequeue()
      open -= name
      for caller <- callers.getOrElse(name, Nil) if open.contains(caller) do
        open(caller) -= 1
        if open(caller) == 0 then waiting += caller
    open.keySet.toSet

  private def changed(name: String): Function = finished.getOrElseUpdate(name, {
    val function = byName(name)
    function.copy(body = if opens(function.body) then FunctionReuse(function).change(function.body) else function.body)
  })

  private def opens(expr: Expr): Boolean = expr match
    case _: Expr.Open => true
    case other        => other.parts.exists(opens)

  /** Whether a function could use memory of the size that its caller has left. */
  private def canTake(name: String, size: Int): Boolean =
    byName.contains(name) && !recursive(name) && making.getOrElseUpdate((name, size), isUsedIn(changed(name).body, size))

  private def functionTaking(name: String, size: Int): String =
    val function = changed(name)
    val room = "...given"
    taking.getOrElseUpdate((name, size), {
      val body = FunctionReuse(function).using(function.body, Room(room, size, None))
      function.copy(name = s"$name in $size bytes", params = function.params :+ Param(room, Type.Text), body = body)
    }).name

  private def fits(expr: Expr, size: Int): Boolean = expr match
    case Expr.Make(layout, caseIndex, _) => sizeOf(layout, caseIndex).contains(size)
    case Expr.Call(name, _)              => canTake(name, size)
    case _                               => false

  /** Whether some way through the expression makes data of the size. What is in a loop could do that several times. */
  private def isUsedIn(expr: Expr, size: Int): Boolean = expr match
    case Expr.While(_, _) => false
    case other            => fits(other, size) || other.parts.exists(isUsedIn(_, size))

  /** Memory in the local `name`, and the data that it comes from, if that is known. */
  private final case class Room(name: String, size: Int, old: Option[Old])
  private final case class Old(data: String, layout: String, caseIndex: Int, fields: Map[String, Int])

  private final class FunctionReuse(function: Function):
    private lazy val types = quickTypes.localsOf(function)
    private var rooms = 0

    /** The fields of other locals that have names of their own. */
    private lazy val values: Map[String, Expr] =
      val found = mutable.Map.empty[String, Set[Expr]]
      def visit(expr: Expr): Unit =
        expr match
          case Expr.Let(name, value, _) => found(name) = found.getOrElse(name, Set.empty) + value
          case _                        => ()
        expr.parts.foreach(visit)
      visit(function.body)
      found.collect { case (name, values) if values.size == 1 => name -> values.head }.toMap

    /** What is inside goes first, so that memory is held as shortly as possible. */
    def change(expr: Expr): Expr = expr.mapParts(change) match
      case open @ Expr.Open(data, caseIndex, names, body, None) =>
        val found = for
          case Type.Data(layout) <- types.get(data)
          size <- sizeOf(layout, caseIndex) if isUsedIn(body, size)
        yield
          rooms += 1
          val room = s"...$rooms"
          open.copy(body = using(body, Room(room, size, Some(Old(data, layout, caseIndex, names.toMap)))), room = Some(room))
        found.getOrElse(open)
      case other => other

    /** Makes the expression use up the memory exactly once. */
    def using(expr: Expr, room: Room): Expr =
      def isIn(part: Expr): Boolean = isUsedIn(part, room.size)
      if !isIn(expr) then Expr.Then(Expr.FreeRoom(room.name, room.size), expr)
      else
        expr match
          case Expr.If(condition, yes, no) if !isIn(condition) => Expr.If(condition, using(yes, room), using(no, room))
          case Expr.Make(layout, caseIndex, fields) if !fields.exists(isIn) =>
            val old = room.old.filter(old => layout == old.layout && caseIndex == old.caseIndex)
            val unchanged = old.fold(Set.empty)(old => fields.indices.filter(index => stays(fields(index), index, old)).toSet)
            Expr.MakeIn(room.name, layout, caseIndex, fields, old.isDefined, unchanged)
          case Expr.Call(name, args) if !args.exists(isIn) => Expr.Call(functionTaking(name, room.size), args :+ Expr.Local(room.name))
          case _ =>
            // The parts are evaluated one after the other, so the first one that can use the memory gets it.
            var isDone = false
            expr.mapParts { part =>
              if isDone || !isIn(part) then part
              else
                isDone = true
                using(part, room)
            }

    /** Whether a field of new data gets the value that it had in the old data. */
    private def stays(field: Expr, index: Int, old: Old): Boolean = field match
      case Expr.Local(name) =>
        old.fields.get(name).contains(index) || values.get(name).contains(Expr.Field(Expr.Local(old.data), old.caseIndex, index))
      case Expr.Keep(value) => stays(value, index, old)
      case _                => false
