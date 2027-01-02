package jez

import java.nio.file.{Files, Path}
import java.security.MessageDigest

import jez.core.{Phase, Watch}
import jez.lower.BuildMode

/** Prints a checksum of the LLVM text or of the messages for each file, in all kinds of builds. Two versions of the
  * compiler that print the same make the same programs. The file `args(0)` has the path of one program in each line.
  * Run with Test / runMain jez.Fingerprints files.txt */
object Fingerprints:
  def main(args: Array[String]): Unit =
    // As deep code needs.
    val worker = Thread(null, () => print(Files.readString(Path.of(args.head)).linesIterator.toList), "jez", 1L << 29)
    worker.start()
    worker.join()

  /** Ends the work once the text is there, because `clang` would take far longer than all before it. */
  private final class Finished(val text: String) extends RuntimeException(null, null, false, false)

  private object UntilText extends Watch:
    def around[A](phase: Phase)(work: => A): A =
      val result = work
      if phase == Phase.Emitting then throw Finished(result.toString)
      result

  private def print(files: List[String]): Unit =
    for file <- files; mode <- BuildMode.values; debugs <- List(false, true) do
      val path = Path.of(file)
      val result =
        try Compiler(checkMemory = mode == BuildMode.Development, debugs = debugs, watch = UntilText).compile(file, Files.readString(path), mode, Path.of("unused"), Packages.around(path.toAbsolutePath)).left.getOrElse("nothing")
        catch
          case finished: Finished => finished.text
          case problem: Exception => problem.toString
      val sum = MessageDigest.getInstance("SHA-256").digest(result.getBytes("UTF-8")).take(8).map(b => f"$b%02x").mkString
      println(s"$file $mode $debugs $sum")
