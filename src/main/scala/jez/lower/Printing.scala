package jez.lower

import jez.core
import jez.core.BinaryOp
import jez.core.Expr as Core
import jez.typed.*

/** Functions that write data as text. */
private final class Printing(lowering: Lowering):
  import Lowering.*
  import lowering.*

  /** Adds a string to another one. If it is written with values inside, each
    * piece is added on its own, so that no string is made only to be copied.
    */
  def join(left: Core, right: Expr): Core = right match
    case Expr.Format(pieces) if pieces.forall(isText) =>
      once(left) { start =>
        comparisons.withValues(pieces) { read =>
          read.foldLeft(start) {
            case (text, (PrintPiece.Characters(more), _))                             => Core.Call(Runtime.join, List(text, Core.TextConst(more)))
            case (text, (PrintPiece.Value(value), found)) if actual(value.tpe) == Type.Char => Core.Call(Runtime.joinCharacter, List(text, found))
            case (text, (_, found))                                                   => Core.Call(Runtime.join, List(text, found))
          }
        }
      }
    case _ => Core.Call(Runtime.join, List(left, expr(right)))

  private def isText(piece: PrintPiece): Boolean = piece match
    case PrintPiece.Characters(_) => true
    case PrintPiece.Value(value)  => List(Type.Char, Type.String).contains(actual(value.tpe))

  def format(pieces: List[PrintPiece]): Core = pieces match
    case List(PrintPiece.Value(value)) if actual(value.tpe) == Type.String => expr(value)
    case List(PrintPiece.Value(value)) if actual(value.tpe) == Type.Char   => join(Core.TextConst(""), Expr.Format(pieces))
    case _ =>
      withPieces(pieces) { writes =>
        Core.Then(Core.Call(Runtime.beginText, Nil), Core.Then(comparisons.inOrder(writes), Core.Call(Runtime.endText, Nil)))
      }

  private def arrayWriter(element: Type): String =
    val tpe = Type.array(element)
    val name = s"${keyOf(tpe)} (write)"
    requestOnce(name) {
      val array = Core.Local("value")
      val elements = arrays.counting(Core.Length(array)) { index =>
        val separator = Core.If(Core.Binary(BinaryOp.Equal, index, Core.Int32Const(0)), Core.UnitConst, Core.WriteText(", "))
        Core.Then(separator, once(Core.Element(array, index)())(write(element, _)))
      }
      val body = comparisons.inOrder(List(Core.WriteText("Array("), elements, Core.WriteText(")")))
      core.Function(name, List(core.Param("value", coreType(tpe))), core.Type.Unit, body)
    }

  def write(tpe: Type, value: Core): Core = tpe match
    case Type.String => Core.Call(Runtime.writeString, List(value))
    case Type.Char   => Core.Call(Runtime.writeCharacter, List(value))
    case Type.Data(DataType.Array, List(element)) => Core.Call(arrayWriter(element), List(value))
    case data @ Type.Data(definition, _) if definition.isCollection || definition.isLibrary && definition.methods.contains(Known.Write.name) =>
      callMethod(data, Known.Write, value, Core.TextConst(definition.name))
    case Type.Data(definition, _) if definition.isClass =>
      Core.Then(Core.WriteText(s"${definition.name}@"), at(value)(Core.WriteIdentity(_)))
    case data: Type.Data if data.definition.isTrait     => Core.Call(writerBehind(data), List(value))
    case data: Type.Data => Core.Call(writer(data), List(value))
    case _: Type.Function => throw Unsupported(s"'$current' prints a function, which is not possible")
    case Type.Unit       => Core.Then(value, Core.WriteText("()"))
    case _               => Core.Write(numbers.withSign(tpe, value), isUnsigned = tpe == Type.ULong)

  private def writer(data: Type.Data): String =
    val name = s"${keyOf(data)} (write)"
    requestOnce(name) {
      val value = Core.Local("value")
      // `Json` prints as the text that it stands for.
      val body = if KnownType.Json.is(data.definition) || KnownType.JsonPlaces.is(data.definition) then callFunction(data.definition.methods(Known.WriteJson.name), Nil, List(value)) else perCase(data, value) { dataCase =>
        val fields = dataCase.fieldTypes(data.args).zipWithIndex.map((tpe, index) => write(tpe, Core.Field(value, dataCase.index, index)))
        val separated = fields.flatMap(field => List(Core.WriteText(", "), field)).drop(1)
        val parts = if dataCase.params.isEmpty then Nil else (Core.WriteText("(") :: separated) :+ Core.WriteText(")")
        comparisons.inOrder(Core.WriteText(dataCase.name) :: parts)
      }
      core.Function(name, List(core.Param("value", coreType(data))), core.Type.Unit, body)
    }

  private def writerBehind(data: Type.Data): String =
    val name = s"${keyOf(data)} (write)"
    requestOver(name) {
      val value = Core.Local("value")
      val params = List(core.Param("value", coreType(data)))
      val choices = functionValues.behind(data).zipWithIndex.map((tpe, index) => write(tpe, Core.Field(value, index, 0)))
      core.Function(name, params, core.Type.Unit, functionValues.choosing(value, choices, name, params))
    }

  def print(pieces: List[PrintPiece], endsLine: Boolean): Core =
    withPieces(pieces) { writes =>
      // The library only does this as a part of something else that is written.
      if isInLibrary && !endsLine then comparisons.inOrder(writes)
      else comparisons.inOrder((Core.Call(Runtime.beginLine, Nil) :: writes) ++ Option.when(endsLine)(Core.WriteText("\n")) :+ Core.Call(Runtime.endLine, Nil))
    }

  /** Evaluates all the values before `use` can write anything. */
  private def withPieces(pieces: List[PrintPiece])(use: List[Core] => Core): Core =
    comparisons.withValues(pieces) { read =>
      use(read.map {
        case (PrintPiece.Characters(text), _)  => Core.WriteText(text)
        case (PrintPiece.Value(value), found) => write(actual(value.tpe), found)
      })
    }
