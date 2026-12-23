package jez.typed

import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable
import scala.util.Using

import jez.syntax.Parser

/** The part of jez that is written in jez, in `library.jez`. Every program can
  * use it without an import. Only what a program calls is compiled into it.
  *
  * Names that start with `_` are for the library itself, so programs can't use them.
  */
final class Library private[typed] (types: Map[String, DataType], functions: Map[String, Signature]):

  /** The types that programs can name. */
  val visibleTypes: Map[String, DataType] = types.filter((name, _) => !name.startsWith("_") && name != DataType.Option.name)

  def function(name: String): Signature = functions(name)

  /** The names of the functions and methods that can stop the program. They get the
    * place of their call, so that the message can name a line of the program and
    * not one of the library.
    */
  val stopping: Set[String] =
    val all = functions.values ++ types.values.flatMap(_.methods.values)
    val found = mutable.Set.empty[String]
    def stops(part: Any): Boolean = part match
      case Expr.Builtin(Operation.Stop | Operation.StopAt | Operation.Fail | Operation.Add, _, _) => true
      case call: Expr.Call    => found(call.function.name) || call.receiver.exists(stops) || call.args.exists(stops)
      case _: (DataType | Signature | DataCase | Variable | Type) => false
      case parts: Iterable[?] => parts.exists(stops)
      case part: Product      => part.productIterator.exists(stops)
      case _                  => false
    var before = -1
    while found.size != before do
      before = found.size
      for function <- all if stops(function.body) do found += function.name
    found.toSet

object Library:
  lazy val standard: Library =
    val source = String(Using.resource(getClass.getResourceAsStream("/jez/library.jez"))(_.readAllBytes()), UTF_8)
    Parser.parse(source).left.map(List(_)).flatMap(Typer.library) match
      case Right(library) => library
      case Left(errors)   => throw IllegalStateException(errors.map(_.render("library.jez", source)).mkString("\n\n"))
