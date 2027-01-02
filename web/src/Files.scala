// What takes the place of files that only the compiler for a computer has.

package jez

import scala.annotation.unused
import scala.scalajs.js

/** Nothing here has folders. */
trait PackagesOnDisk:
  private val none = Left("there are no files in the browser")
  def textBeside(@unused source: String, @unused path: String, @unused limit: Long): Either[String, String] = none
  def bytesBeside(@unused source: String, @unused path: String, @unused limit: Long): Either[String, String] = none
  def folderBeside(@unused source: String, @unused path: String, @unused limit: Long): Either[String, List[(String, String)]] = none

object Dependencies:
  /** As in the compiler, where it marks packages of others. */
  val mark = '\u0001'
  def shown(message: String): String = message

package typed:
  /** The page gives the files of the library to `start`. */
  private[jez] object LibraryFiles:
    var all: js.Dictionary[String] = js.Dictionary.empty
    def text(file: String): String = all(file)
    def packageLists: List[String] = List(all("packages.txt"))

  final case class NativePackage(name: String, sources: List[(String, String)], isOwn: Boolean = false)
  final class BrokenPackage(message: String) extends RuntimeException(message, null, false, false)

package llvm:
  object NativeCode:
    def of(@unused packages: List[typed.NativePackage], @unused functions: List[typed.CFunction]): Map[String, Array[Byte]] = Map.empty
