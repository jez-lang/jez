package jez

import java.lang.Long.{compareUnsigned, numberOfLeadingZeros}

/** Looks for a simpler run of a test that still fails. A run is the list of its choices, see `tests.c`. One is simpler than
  * another if it has fewer choices, or as many and a smaller one at the first difference. The program adds zeros at the
  * end by itself, so they don't count.
  */
object Shrinking:
  type Run = Vector[Choice]

  /** A number below `bound`, which is 0 for all 64 bits. Both have no sign. */
  final case class Choice(value: Long, bound: Long)

  /** `attempt` gives the choices that a run has really made, if it fails too. */
  def simplest(start: Run, canGoOn: () => Boolean)(attempt: Run => Option[Run]): Run =
    def withoutZeros(run: Run): Run = run.take(run.lastIndexWhere(_.value != 0) + 1)
    var best = withoutZeros(start)

    def isBetter(run: Run): Boolean =
      if run.length != best.length then run.length < best.length
      else run.zip(best).map((a, b) => compareUnsigned(a.value, b.value)).find(_ != 0).exists(_ < 0)

    def works(run: Run): Boolean =
      val short = withoutZeros(run)
      canGoOn() && isBetter(short) && attempt(short).map(withoutZeros).filter(isBetter).exists { made =>
        best = made
        true
      }

    /** Leaves out parts of this length, from the end on. */
    def leaveOut(size: Int): Unit =
      var at = best.length - size
      while at >= 0 do
        if works(best.patch(at, Nil, size)) then at = at.min(best.length) - size
        else at -= (size / 2).max(1)

    /** Lowers the choices at these places, which are all the same. Even steps come first, because the sign of a number is in the last bit. */
    def lower(places: List[Int]): Unit =
      def changed(value: Long) = places.foldLeft(best)((run, at) => run.updated(at, run(at).copy(value = value)))
      def value = if places.forall(best.indices.contains) then best(places.head).value else 0L
      if value != 0 && !works(changed(0)) then
        for bit <- (63 - numberOfLeadingZeros(value)) to 0 by -1 do
          val step = 1L << bit
          if compareUnsigned(value, step) >= 0 then works(changed(value - step)): Unit

    works(Vector.empty): Unit
    var before = Option.empty[Run]
    while canGoOn() && !before.contains(best) do
      before = Some(best)
      var size = best.length / 2
      while size > 8 do
        leaveOut(size)
        size /= 2
      for size <- 8 to 1 by -1 do leaveOut(size)
      for places <- best.indices.groupBy(best(_)).values.toList.map(_.toList).filter(_.length > 1).sortBy(_.head) do
        if places.forall(at => best.isDefinedAt(at) && best(at) == best(places.head)) then lower(places)
      var at = 0
      while at < best.length do
        lower(List(at))
        at += 1
    best
