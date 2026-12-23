package jez.typed

import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable
import scala.util.Using

import jez.syntax.{Parser, Source, Sources}

/** The part of jez that is written in jez. Every program can use what is in
  * `library.jez` without an import. The packages have a file each. Only what a program calls is compiled into it.
  *
  * Names that start with `_` are for the library itself, so programs can't use them.
  */
final class Library private[typed] (
    types: Map[String, DataType],
    functions: Map[String, Signature],
    private[typed] val packages: Map[List[String], Typer],
    everything: List[Signature]
):

  /** The types that programs can name. */
  val visibleTypes: Map[String, DataType] = types.filter((name, _) => !name.startsWith("_") && name != DataType.Option.name)

  /** The names in a package that programs can import, and whether they are private. Empty if there is no such package. */
  def definitions(path: List[String]): Option[Map[String, Boolean]] = packages.get(path).map(_.definitions)

  def function(name: String): Signature = functions(name)

  /** The names of the functions and methods that can stop the program. They get the
    * place of their call, so that the message can name a line of the program and
    * not one of the library.
    */
  val stopping: Set[String] =
    val found = mutable.Set.empty[String]
    def stops(part: Any): Boolean = part match
      case Expr.Builtin(Operation.Stop | Operation.StopAt | Operation.Fail | Operation.Add | Operation.TooBig(_), _, _) => true
      case call: Expr.Call    => found(call.function.name) || call.receiver.exists(stops) || call.args.exists(stops)
      case _: (DataType | Signature | DataCase | Variable | Type) => false
      case parts: Iterable[?] => parts.exists(stops)
      case part: Product      => part.productIterator.exists(stops)
      case _                  => false
    var before = -1
    while found.size != before do
      before = found.size
      for function <- everything if stops(function.body) do found += function.name
    found.toSet

object Library:
  private val files = List(
    "library.jez" -> Nil,
    "io.jez" -> List("jez", "io"),
    "math.jez" -> List("jez", "math"),
    "precise.jez" -> List("jez", "math", "precise"),
    "vector.jez" -> List("jez", "math", "vector")
  )

  lazy val standard: Library =
    val sources = files.map(_._1).foldLeft(List.empty[Source]) { (before, name) =>
      val text = String(Using.resource(getClass.getResourceAsStream(s"/jez/$name"))(_.readAllBytes()), UTF_8)
      before :+ Source(name, text, before.lastOption.fold(0)(_.next))
    }
    val (broken, parsed) = sources.zip(files.map(_._2)).partitionMap { (source, path) =>
      Parser.parse(source.text, source.start).map(ProgramFile(_, path.mkString("."), path))
    }
    val checked = if broken.isEmpty then Typer.library(parsed) else Left(broken)
    checked match
      case Right(library) => library
      case Left(errors)   => throw IllegalStateException(errors.map(Sources(sources).render).mkString("\n\n"))
