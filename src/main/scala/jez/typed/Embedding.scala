package jez.typed

import jez.Packages
import jez.syntax.{Argument as SourceArgument, Expr as Source, Span, TextPiece}

/** `embedText("page.html")` and the like in `jez.io`, which make files a part of the program. */
private[typed] object Embedding:
  /** A program with more is hard to start and to build. */
  val mostBytes: Long = 100L * 1024 * 1024

  private val examples = Map("embedText" -> "page.html", "embedBytes" -> "logo.png", "embedFolder" -> "pages")

  def isOwn(function: Signature): Boolean = function.isLibrary && function.origin == "jez.io" && examples.contains(function.name)

  def form(name: String): String =
    s"'$name' needs a name that is written here, as in '$name(\"${examples(name)}\")', because the compiler reads it"

  /** What stands for the call in the program, or why there is nothing. `file` is the source file with the call. */
  def read(function: Signature, args: List[SourceArgument], file: String): Either[(String, Option[Span]), Expr] =
    args match
      case List(SourceArgument(_, text @ Source.Text(List(TextPiece.Characters(path))), false)) =>
        val result = function.name match
          case "embedText"  => Packages.textBeside(file, path, mostBytes).map(Expr.Text(_))
          case "embedBytes" => Packages.bytesBeside(file, path, mostBytes).map(bytes)
          case _ =>
            Packages.folderBeside(file, path, mostBytes).map { all =>
              val found = Library.standard.function(List("jez", "io"), "_embeddedFolder")
              val values = List(Expr.MakeArray(Type.String, all.map((name, _) => Expr.Text(name))), Expr.MakeArray(Type.bytes, all.map((_, value) => bytes(value))))
              Expr.Call(found, Nil, None, found.parameters.zip(values).map(Argument(_, _)), isExact = false)(text.span)
            }
        result.left.map((_, Some(text.span)))
      case _ => Left((form(function.name), None))

  private def bytes(value: String): Expr = Expr.FromArray(Expr.FileBytes(value), Type.bytes)
