package jez.typed

import jez.syntax.Span

class KeptSuite extends munit.FunSuite:
  private def version(name: String, number: Int) = NativePackage(name, List("a.jez" -> s"// $number"), Nil)

  /** Each place belongs to one file, and the files are in order. */
  private def isInOrder(kept: Kept): Boolean = kept.sources.zip(kept.sources.drop(1)).forall((one, other) => one.next <= other.start)

  test("the offsets of files that are gone are used again") {
    val kept = Kept(versionsKept = 1)
    val first = kept.read("library.jez", "x" * 100, Nil)
    def next(number: Int): Int =
      val path = kept.add(version("a", number))
      val source = kept.read("a.jez", "y" * (number % 7 + 1), path)
      kept.notes.definitions.put(Object(), Notes.Defined("y", Span(source.start, source.start + 1)))
      kept.nextRequest(): Unit
      assert(isInOrder(kept))
      assertEquals(kept.at(Span(source.start, source.start))._1, source)
      source.next
    val ends = (1 to 1000).map(next)
    assertEquals(first.start, 0)
    assert(ends.max < 130, ends.max.toString)
    assertEquals(kept.sources.length, 2)
    assertEquals(kept.notes.definitions.size, 1)
  }

  test("a file that ends where the next one starts") {
    val kept = Kept(versionsKept = 1)
    val path = kept.add(version("a", 1))
    val gone = kept.read("a.jez", "12345", path)
    val last = kept.read("b.jez", "67890", Nil)
    kept.add(version("a", 2)): Unit
    assertEquals(kept.nextRequest(), List(path))
    assertEquals(kept.read("tooLong.jez", "123456", Nil).start, last.next)
    assertEquals(kept.read("fits.jez", "12345", Nil).start, gone.start)
    assert(isInOrder(kept))
  }

  test("how long versions of native packages stay") {
    val kept = Kept(versionsKept = 2, requestsKept = 3)
    val paths = (1 to 3).toList.map(number => kept.add(version("a", number)))
    val other = kept.add(version("b", 1))
    assertEquals(paths.distinct.length, 3)
    assertEquals(kept.nextRequest(), paths.take(1))
    // The same version again has the same path, and counts as new.
    assertEquals(kept.add(version("a", 2)), paths(1))
    assertEquals(kept.nextRequest() ++ kept.nextRequest(), Nil)
    assertEquals(kept.nextRequest().toSet, Set(paths(2), other))
    assertEquals(kept.nextRequest(), paths.slice(1, 2))
    assertEquals(kept.allNatives.toList, Nil)
  }

  test("only what didn't get ready goes after a mistake") {
    val kept = Kept()
    val before = kept.read("before.jez", "1", List("before"))
    val mark = kept.mark
    val ready = kept.read("ready.jez", "2", List("ready"))
    kept.read("broken.jez", "3", List("broken")): Unit
    kept.forgetSince(mark, _ == List("ready"))
    assertEquals(kept.sources, List(before, ready))
  }

  test("only the latest values stay") {
    val latest = Kept.Latest[Int, String](2)
    for key <- List(1, 2, 1, 3) do latest.getOrElseUpdate(key, s"first $key"): Unit
    assertEquals(List(1, 3, 2).map(key => latest.getOrElseUpdate(key, s"second $key")), List("first 1", "first 3", "second 2"))
    latest.removeIf(_ == 2)
    assertEquals(latest.size, 1)
  }
