package jez.typed

import scala.collection.mutable

import jez.syntax.{Lines, Source, Span}

/** All that changes in the library while the compiler runs, which matters to one that compiles many programs, for an
  * editor or in the background. Nothing else in the compiler outlives a program. Each part has an end:
  *
  *  - The packages of the library itself stay, as there are only so many of them. So does what the compiler finds out
  *    about their code.
  *  - A version of a native package goes when there are `versionsKept` newer ones of the same package, or when nobody has
  *    used it for `requestsKept` programs. All that belongs to it goes with it: its files and their places in `notes`,
  *    its types, and each `Stops` that knows them.
  *  - The files of a package with a mistake go at once.
  *  - Only the last `stopsKept` of the `Stops` stay, each of which belongs to one set of imports.
  *  - The offsets of files that are gone are used again, so they can't run out.
  *
  * Only used while `Library` is locked.
  */
private[typed] final class Kept(versionsKept: Int = 4, requestsKept: Int = 100):

  private final class Native(val one: NativePackage, var lastUse: Int)

  /** A file that has been read, and how many were read before it. */
  private final class Read(val source: Source, val path: List[String], val number: Int):
    lazy val lines: Lines = Lines(source.text)

  /** The native packages that programs have used so far, with the one from last time at the end. */
  private val natives = mutable.LinkedHashMap.empty[List[String], Native]
  private var added = 0
  private var requests = 0

  /** The files in the order of their offsets. */
  private val files = mutable.ArrayBuffer.empty[Read]
  private var readSoFar = 0

  /** Where the definitions of the library are. */
  val notes: Notes = Notes(onlyDefinitions = true)

  def add(one: NativePackage): List[String] =
    val path = natives.collectFirst { case (path, known) if known.one == one => path }.getOrElse {
      added += 1
      List("jez", s"${one.name}${jez.Dependencies.mark}$added")
    }
    natives.remove(path)
    natives(path) = Native(one, requests)
    path

  def native(path: List[String]): Option[NativePackage] = natives.get(path).map(_.one)
  def allNatives: Iterable[NativePackage] = natives.values.map(_.one)

  /** Counts a program, and gives up the versions whose time is over. Returns their paths. */
  def nextRequest(): List[List[String]] =
    requests += 1
    val old = natives.toList.groupBy(_._2.one.name).values.flatMap { versions =>
      val (tooMany, others) = versions.splitAt(versions.length - versionsKept)
      tooMany ++ others.filter(requests - _._2.lastUse > requestsKept)
    }.map(_._1).toList
    for path <- old do
      natives.remove(path)
      forget(files.filter(_.path == path).toList)
    old

  def sources: List[Source] = files.iterator.map(_.source).toList

  /** Gives a file the first free offsets that are enough for it. */
  def read(name: String, text: String, path: List[String]): Source =
    var (index, start) = (0, 0)
    // The one behind the last character belongs to the file too.
    while index < files.length && files(index).source.start - start <= text.length do
      start = files(index).source.next
      index += 1
    val source = Source(name, text, start)
    files.insert(index, Read(source, path, readSoFar))
    readSoFar += 1
    source

  /** How many files have been read so far, for `forgetSince`. */
  def mark: Int = readSoFar

  /** Gives up the files that were read after this mark and whose packages didn't get ready. */
  def forgetSince(mark: Int, isReady: List[String] => Boolean): Unit = forget(files.filter(one => one.number >= mark && !isReady(one.path)).toList)

  private def forget(old: List[Read]): Unit =
    if old.nonEmpty then
      files --= old
      notes.definitions.values.removeIf(one => old.exists(_.source.holds(one.span))): Unit

  /** The file with this place, and its lines. */
  def at(span: Span): (Source, Lines) =
    val found = files.findLast(_.source.start <= span.start).get
    (found.source, found.lines)

object Kept:
  /** Keeps the values of the keys that were asked for last. */
  private[typed] final class Latest[K, V](most: Int):
    private val known = mutable.LinkedHashMap.empty[K, V]
    def size: Int = known.size

    def getOrElseUpdate(key: K, make: => V): V =
      val value = known.remove(key).getOrElse(make)
      known(key) = value
      if known.size > most then known.remove(known.head._1): Unit
      value

    def removeIf(isOld: K => Boolean): Unit = known.keys.filter(isOld).toList.foreach(known.remove)
