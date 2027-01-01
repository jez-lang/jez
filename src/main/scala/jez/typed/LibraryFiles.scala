package jez.typed

import java.nio.charset.StandardCharsets.UTF_8

import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Reads the files of the library from the class path. The compiler in a browser gets them in another way, see `web/`. */
private[typed] object LibraryFiles:
  def text(file: String): String = String(Using.resource(getClass.getResourceAsStream(s"/jez/$file"))(_.readAllBytes()), UTF_8)

  /** The texts of all files `packages.txt`. */
  def packageLists: List[String] =
    val lists = getClass.getClassLoader.getResources("jez/packages.txt").asScala.toList
    lists.map(list => String(Using.resource(list.openStream())(_.readAllBytes()), UTF_8))
