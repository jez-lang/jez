package jez

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*

import jez.lower.{Known, KnownType}
import jez.typed.{DataType, Descriptions, Library, Signature}

/** Compares what the compiler knows about the library by name with the library itself. */
class KnownSuite extends munit.FunSuite:
  private val library = Library.standard

  private def typeOf(origin: String, name: String): Option[DataType] =
    library.typesOf(if origin.isEmpty then Nil else origin.split('.').toList).get(name)

  private def declared(known: Known): Option[Signature] =
    if known.home.isEmpty then library.functionsOf(Nil).get(known.name)
    else typeOf(known.origin, known.owner).flatMap(owner => (if known.isStatic then owner.companion else owner.methods).get(known.name))

  test("the library declares each known function like this") {
    val different = Known.values.toList.flatMap { known =>
      declared(known) match
        case None                                                                  => Some(s"${known.home} has no '${known.name}'")
        case Some(found) if Descriptions.function(found) != known.declaration => Some(s"$known is '${Descriptions.function(found)}', and not '${known.declaration}'")
        case Some(found) if !known.is(found)                                       => Some(s"$known doesn't recognize its own function")
        case _                                                                     => None
    }
    assertEquals(different, Nil)
  }

  test("the library has each known type") {
    assertEquals(KnownType.values.toList.filterNot(known => typeOf(known.origin, known.name).exists(known.is)), Nil)
  }

  // The compiler finds these by their name in all types, also outside of collections.
  test("methods with the name of a hidden one of collections can be called like it") {
    val hidden = Known.values.toList.filter(known => known.home == "_Collection" && known.name.startsWith("_"))
    def shape(function: Signature) = (function.params.map(_.map(_.variable.tpe.show)), if function.name == Known.ToArray.name then "" else function.result.show)
    val different =
      for
        path <- Nil :: library.packagePaths
        tpe <- library.typesOf(path).values
        known <- hidden
        method <- tpe.methods.get(known.name)
        if shape(method) != shape(known.signature)
      yield s"${path.mkString(".")} ${tpe.name}: ${Descriptions.function(method)}"
    assertEquals(different, Nil)
  }

  test("the lowering uses no other names of the library") {
    val folder = Path.of("src/main/scala/jez/lower")
    val files = scala.util.Using.resource(Files.list(folder))(_.iterator.asScala.toList).filter(file => file.toString.endsWith(".scala") && file.getFileName.toString != "Known.scala")
    assert(files.size > 3)
    // These end in the name of a function of LLVM or C, and not of one that the library defines.
    val natives = Set("_llvm_", "_exact_", "_c_")
    val hidden = """"(_[A-Za-z]\w*)""".r
    val compared = """(?:function|method|definition|owner|start)\.name (?:==|!=|startsWith)|(?:methods|companion|library\.function)\("""".r
    val found =
      for
        file <- files
        (line, number) <- Files.readString(file).linesIterator.zipWithIndex.toList
        if !line.trim.startsWith("//") && !line.trim.startsWith("*")
        name <- hidden.findAllMatchIn(line).map(_.group(1)).filterNot(natives).toList ++ compared.findAllIn(line)
      yield s"${file.getFileName}:${number + 1}: $name"
    assertEquals(found, Nil)
  }
