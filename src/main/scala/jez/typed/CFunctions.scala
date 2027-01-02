package jez.typed

import jez.core.Effect
import jez.syntax
import jez.syntax.Span

/** A function of a program that is written in C. `name` is the one it has there, and `declaration` is how C declares it. */
final case class CFunction(from: NativePackage, name: String, declaration: String)

/** Functions in C of packages that anybody can write, with `c = 1` in their project. They know nothing about how jez
  * stores its data: `native/jez-c.h` has all that C can use. The library and its native packages have `_native`
  * functions of another kind, which can do more.
  */
private object CFunctions:
  private val path = List("jez", "native")
  private val elements = Set(Type.Byte, Type.Int, Type.Long, Type.Float, Type.Double)

  def isBody(body: syntax.Expr): Boolean = body match
    case syntax.Expr.Name("_native") => true
    case _                           => false

  /** What is wrong with such a function, or how C declares it. */
  def read(function: Signature, from: Option[NativePackage]): Either[String, CFunction] =
    val problems = function.parameters.iterator.flatMap(one => inC(one.variable.tpe).left.toOption) ++ resultInC(function.result).left.toOption
    from match
      case None => Left("only a project with 'c = 1' in its 'project.jp' can have functions in C")
      case _ if function.place != Place.File        => Left("a function in C stands outside of types and other functions")
      case _ if function.typeParams.nonEmpty        => Left("a function in C has no type parameters")
      case _ if !function.name.matches("[A-Za-z][A-Za-z0-9_]*") => Left("the name of a function in C has only the letters A to Z, digits and '_', and starts with a letter")
      case Some(from) =>
        problems.nextOption().toLeft {
          val name = s"${from.name.replace('-', '_')}_${function.name}"
          val params = function.parameters.flatMap(one => inC(one.variable.tpe).toOption)
          CFunction(from, name, s"${resultInC(function.result).getOrElse("")}$name(${if params.isEmpty then "void" else params.mkString(", ")});")
        }

  /** Calls the function in C. Handles and lists that it makes have another form there than in jez. */
  def body(function: Signature, name: String, span: Span): Expr =
    val params = function.parameters.map(one => Variable(one.name, if isHandle(one.variable.tpe) then library("_heldBy").result else one.variable.tpe, mutable = false))
    val result = function.result.known match
      case tpe if isHandle(tpe)               => Type.Long
      case Type.Data(DataType.Vector, _)      => Type.String
      case tpe                                => tpe
    val inC = Signature(s"_c_$name", Place.File, Nil, Some(params.map(Parameter(_, writesDefault = false))), result, isPrivate = true, isInfix = false, isOverride = false, isFinished = true, isLibrary = true)
    inC.body = Expr.Native(result, Set.empty[Effect])
    val args = function.parameters.map { one =>
      val value = Expr.Read(one.variable)
      if isHandle(one.variable.tpe) then call(library("_heldBy"), Nil, span, value) else value
    }
    val called = call(inC, Nil, span, args*)
    function.result.known match
      case tpe if isHandle(tpe)              => call(library("_handleAt"), Nil, span, called)
      case Type.Data(DataType.Vector, types) => call(library(s"_${types.head.show.toLowerCase}sFrom"), Nil, span, called)
      case _                                 => called

  private def library(name: String): Signature = Library.standard.function(path, name)

  private def call(function: Signature, typeArgs: List[Type], span: Span, args: Expr*): Expr =
    Expr.Call(function, typeArgs, None, function.parameters.zip(args).map(Argument(_, _)), isExact = false)(span)

  private def isHandle(tpe: Type): Boolean = tpe.known match
    case Type.Data(definition, _) => definition.isLibrary && definition.name == "Handle" && definition.origin == path.mkString(".")
    case _                        => false

  private def number(tpe: Type): Option[String] = tpe.known match
    case Type.Bool   => Some("bool ")
    case Type.Int    => Some("int32_t ")
    case Type.Long   => Some("int64_t ")
    case Type.Float  => Some("float ")
    case Type.Double => Some("double ")
    case _           => None

  private def isList(tpe: Type): Boolean = tpe.known match
    case Type.Data(DataType.Vector, List(element)) => elements.exists(_ == element.known)
    case _                                         => false

  private val known = "It knows Int, Long, Float, Double, Bool, String, the Handle of jez.native, and a Vector of Byte, Int, Long, Float or Double"

  private def inC(tpe: Type): Either[String, String] =
    number(tpe).map(_.trim).orElse(
      if tpe.known == Type.String then Some("const JezText *")
      else if isHandle(tpe) then Some("const JezHandle *")
      else Option.when(isList(tpe))("const JezVector *")
    ).toRight(s"a function in C can't get a value of the type ${tpe.show}. $known")

  private def resultInC(tpe: Type): Either[String, String] =
    number(tpe).orElse(
      if tpe.known == Type.Unit then Some("void ")
      else if tpe.known == Type.String then Some("JezText *")
      else if isHandle(tpe) then Some("JezNewHandle *")
      else Option.when(isList(tpe))("JezNewVector *")
    ).toRight(s"a function in C can't return a value of the type ${tpe.show}. $known")
