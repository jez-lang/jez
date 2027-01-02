package jez

import java.nio.file.Files

import jez.lower.BuildMode

/** `jez.diff`: patches of maps, vectors and texts, and merges. */
class DiffSuite extends WorkerChecks:

  private def program(body: String): String = s"import jez.diff.*\nfn main(): Unit = {\n$body\n}"

  private def testBody(name: String, body: String)(expected: String*)(using munit.Location): Unit =
    testProgram(name, program(body.stripMargin))(expected*)

  testBody(
    "patches of maps",
    """vl before = Map("a" -> 1, "b" -> 2, "c" -> 3)
      |vl after = Map("b" -> 2, "c" -> 4, "d" -> 5)
      |vl p = Diff.maps(before, after)
      |print(p)
      |print("${p.applyTo(before) == Ok(after)} ${p.inverse.applyTo(after) == Ok(before)}")
      |print(p.applyTo(Map("x" -> 9, "a" -> 1, "c" -> 3)))
      |print(p.applyTo(Map("a" -> 1, "c" -> 8)).mapErr(e => e.message))
      |print(p.applyTo(Map("a" -> 1)).mapErr(e => e.message))
      |print(p.applyTo(Map("a" -> 1, "c" -> 3, "d" -> 0)).mapErr(e => e.message))
      |print("${Diff.maps(before, before)} ${Diff.maps(before, before).isEmpty} ${p.isEmpty}")"""
  )(
    "MapPatch(Map(a -> Removed(1), c -> Replaced(3, 4), d -> Added(5)))",
    "true true",
    "Ok(Map(x -> 9, c -> 4, d -> 5))",
    "Err(the patch expects '3' for the key 'c', and not '8')",
    "Err(the patch expects '3' for the key 'c', and not nothing)",
    "Err(the patch expects nothing for the key 'd', and not '0')",
    "MapPatch(Map()) true false"
  )

  testBody(
    "patches of vectors",
    """vl before = Vector(1, 2, 3, 4, 5)
      |vl after = Vector(2, 3, 9, 8, 5, 6)
      |vl p = Diff.items(before, after)
      |print(p)
      |print(p.inverse)
      |print("${p.applyTo(before) == Ok(after)} ${p.inverse.applyTo(after) == Ok(before)}")
      |print(p.applyTo(Vector(1, 2, 3, 7, 5)).mapErr(e => e.message))
      |print(p.applyTo(Vector(1, 2)).mapErr(e => e.message))
      |print("${Diff.items(Vector[Int](), Vector[Int]()).isEmpty} ${Diff.items(Vector[Int](), before)}")
      |print(Diff.items(before, Vector[Int]()))"""
  )(
    "Patch(Vector(Hunk(0, Vector(1), Vector()), Hunk(3, Vector(4), Vector(9, 8)), Hunk(5, Vector(), Vector(6))))",
    "Patch(Vector(Hunk(0, Vector(), Vector(1)), Hunk(2, Vector(9, 8), Vector(4)), Hunk(5, Vector(6), Vector())))",
    "true true",
    "Err(the patch doesn't fit at 3, where something else is now)",
    "Err(the patch doesn't fit at 3, where something else is now)",
    "true Patch(Vector(Hunk(0, Vector(), Vector(1, 2, 3, 4, 5))))",
    "Patch(Vector(Hunk(0, Vector(1, 2, 3, 4, 5), Vector())))"
  )

  testBody(
    "merges of maps",
    """vl base = Map("a" -> 1, "b" -> 2, "c" -> 3, "d" -> 4)
      |vl clean = Merge.maps(base, Map("a" -> 5, "b" -> 2, "c" -> 3, "e" -> 7), Map("a" -> 1, "b" -> 6, "c" -> 3, "e" -> 7))
      |print("$clean ${clean.isClean}")
      |vl m = Merge.maps(base, Map("a" -> 5, "b" -> 2, "c" -> 3), Map("a" -> 6, "b" -> 2, "c" -> 3, "d" -> 8))
      |print("$m ${m.isClean}")
      |print(m.resolved((key, c) => c.ours))
      |print(m.resolved((key, c) => c.theirs))"""
  )(
    "MergedMap(Map(a -> 5, b -> 6, c -> 3, e -> 7), Map()) true",
    "MergedMap(Map(c -> 3, b -> 2), Map(a -> MapConflict(Some(1), Some(5), Some(6)), d -> MapConflict(Some(4), None, Some(8)))) false",
    "Map(c -> 3, b -> 2, a -> 5)",
    "Map(c -> 3, b -> 2, a -> 6, d -> 8)"
  )

  testBody(
    "merges of vectors and texts",
    """vl base = Vector(1, 2, 3, 4, 5)
      |print(Merge.items(base, Vector(0, 1, 2, 3, 4, 5), Vector(1, 2, 3, 5)).items)
      |vl m = Merge.items(base, Vector(1, 9, 3, 4, 5), Vector(1, 8, 3, 4, 6))
      |print("$m ${m.isClean} ${m.conflictCount} ${m.items}")
      |print(m.resolved((base, ours, theirs) => ours + theirs))
      |print(Merge.items(base, Vector(1, 9, 3, 4, 5), Vector(1, 9, 3, 4, 5)).items)
      |print(Merge.items(Vector[Int](), Vector(1), Vector(2)))
      |vl t = Merge.texts("a\nb", "a\nc", "a\nd")
      |print("${t.isClean} ${t.conflictCount} ${t.text}")
      |printil(t.withMarks("mine", "other"))"""
  )(
    "Some(Vector(0, 1, 2, 3, 5))",
    "Merged(Vector(Clean(Vector(1)), Conflict(Vector(2), Vector(9), Vector(8)), Clean(Vector(3, 4, 6)))) false 1 None",
    "Vector(1, 9, 8, 3, 4, 6)",
    "Some(Vector(1, 9, 3, 4, 5))",
    "Merged(Vector(Conflict(Vector(), Vector(1), Vector(2))))",
    "false 1 None",
    "a", "<<<<<<< mine", "c", "=======", "d", ">>>>>>> other"
  )

  // The longest common part, found in the slow way, tells how short a patch can be.
  testProgram(
    "patches are as short as possible, and merges with something the same change nothing",
    """import jez.diff.*
      |import jez.random.Random
      |fn common(a: Vector[Int], b: Vector[Int]): Int = {
      |  vl best = Array.fill(b.size + 1, 0)
      |  for (x : a) {
      |    mt corner = 0
      |    for (j : 0 until b.size) {
      |      vl above = best[j + 1]
      |      if (x == b[j]) best[j + 1] = corner + 1
      |      else if (best[j] > above) best[j + 1] = best[j]
      |      corner = above
      |    }
      |  }
      |  best[b.size]
      |}
      |fn main(): Unit = {
      |  vl random = Random(7L)
      |  mt wrong = 0
      |  for (round : 0 until 3000) {
      |    vl kinds = random.int(1 to 8)
      |    vl a = Array.fill(random.int(0 to 25), random.int(0 until kinds)).toVector
      |    vl b = if (random.bool()) Array.fill(random.int(0 to 25), random.int(0 until kinds)).toVector else a.filter(x => random.bool(0.8))
      |    vl p = Diff.items(a, b)
      |    vl changed = p.hunks.map(h => h.before.size + h.after.size).sum
      |    if (changed != a.size + b.size - 2 * common(a, b)) wrong += 1
      |    if (p.applyTo(a) != Ok(b) || p.inverse.applyTo(b) != Ok(a) || p.inverse.inverse != p) wrong += 1
      |    if (Merge.items(a, b, a).items != Some(b) || Merge.items(a, a, b).items != Some(b) || Merge.items(a, b, b).items != Some(b)) wrong += 1
      |    vl c = a.filter(x => random.bool(0.7))
      |    vl m = Merge.items(a, b, c)
      |    vl other = Merge.items(a, c, b)
      |    if (m.resolved((x, y, z) => y) != other.resolved((x, y, z) => z) || m.conflictCount != other.conflictCount) wrong += 1
      |  }
      |  print(wrong)
      |  // So much is different that the shortest patch would take too long.
      |  vl a = Array.fill(20000, random.int(0 until 50)).toVector
      |  vl b = Array.fill(20000, random.int(0 until 50)).toVector
      |  print(Diff.items(a, b).applyTo(a) == Ok(b))
      |}""".stripMargin
  )("0", "true")

  test("'patch' understands what 'show' gives, and 'git merge-file' makes the same") {
    assume(!Platform.isWindows, "there is no 'patch'")
    val source =
      """import jez.diff.*
        |import jez.random.Random
        |import jez.io.*
        |fn main(arguments: Array[String]): Result[Unit, Error] = {
        |  vl folder = arguments[0]
        |  vl random = Random(11L)
        |  fn changed(lines: Vector[String], chance: Double): Vector[String] =
        |    lines.flatMap(line => if (random.bool(1.0 - chance)) Vector(line) else Array.fill(random.int(0 to 2), "${random.int(0 until 9)}").toVector)
        |  fn text(lines: Vector[String]): String = if (random.bool()) lines.join("\n") else lines.map(line => "$line\n").join("")
        |  for (round : 0 until 40) {
        |    vl lines = Array.fill(random.int(0 to 40), "line ${random.int(0 until 60)}").toVector
        |    vl base = text(lines)
        |    vl ours = text(changed(lines, 0.1))
        |    vl theirs = lines.map(line => "$line\n").join("")
        |    File("$folder/$round.base").write(base)?
        |    File("$folder/$round.ours").write(ours)?
        |    File("$folder/$round.patch").write(Diff.texts(base, ours).show(base, random.int(0 to 4)))?
        |    vl plain = changed(lines, 0.1).map(line => "$line\n").join("")
        |    vl other = changed(lines, 0.1).map(line => "$line\n").join("")
        |    File("$folder/$round.0").write(theirs)?
        |    File("$folder/$round.1").write(plain)?
        |    File("$folder/$round.2").write(other)?
        |    File("$folder/$round.merged").write(Merge.texts(theirs, plain, other).text.getOrElse("conflict"))?
        |  }
        |  Ok(())
        |}""".stripMargin
    inFolder { folder =>
      assertEquals(run(source, BuildMode.Development, arguments = List(folder.toString)), Outcome(0, "", ""))
      def call(command: String*): (Int, String) =
        val process = ProcessBuilder(command*).directory(folder.toFile).redirectErrorStream(true).start()
        process.getOutputStream.close()
        val output = String(process.getInputStream.readAllBytes(), "UTF-8")
        (process.waitFor(), output)
      var clean = 0
      for round <- 0 until 40 do
        def read(name: String): String = Files.readString(folder.resolve(s"$round.$name"))
        if read("patch").nonEmpty then
          val (status, output) = call("patch", "-s", "-o", s"$round.result", s"$round.base", s"$round.patch")
          assertEquals((status, output), (0, ""), read("patch"))
          assertEquals(read("result"), read("ours"))
        else assertEquals(read("base"), read("ours"))
        if read("merged") != "conflict" then
          clean += 1
          assertEquals(call("git", "merge-file", "-p", s"$round.1", s"$round.0", s"$round.2"), (0, read("merged")))
      assert(clean > 5, clean)
    }
  }
