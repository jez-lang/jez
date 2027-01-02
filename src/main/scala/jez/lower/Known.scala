package jez.lower

import jez.typed.{DataType, Library, Place, Signature}

/** A type of the library that `Lowering` treats in its own way. `origin` is its package, or empty for `library.jez`. */
private[jez] enum KnownType(val origin: String, val name: String):
  case Windows extends KnownType("", "_Windows")
  case Scope extends KnownType("", "Scope")
  case Server extends KnownType("jez.http", "Server")
  case Listener extends KnownType("jez.net", "Listener")
  case Stream extends KnownType("jez.stream", "Stream")
  case Topic extends KnownType("jez.stream", "Topic")
  case Json extends KnownType("jez.json", "Json")
  case JsonPlaces extends KnownType("jez.json", "JsonPlaces")

  def is(definition: DataType): Boolean = definition.isLibrary && definition.name == name && definition.origin == origin

/** Every function and method of the library that `Lowering` calls or recognizes by its name, with its declaration.
  * `home` is its type, with `.object` behind it if it belongs to the type itself. It is empty for functions in `library.jez`.
  *
  * Nothing in this package may use such a name in another way. `KnownSuite` checks that, and that the library
  * declares all of them exactly like this. So whoever changes one there finds out here, and not from a broken program.
  */
private[jez] enum Known(val home: String, val declaration: String):
  // What literals, patterns and comparisons turn into.
  case TextOf extends Known("", "fn _textOf(characters: Array[Char]): String")
  case ListOf extends Known("", "fn _listOf[T](items: Array[T]): List[T]")
  case MtListOf extends Known("", "fn _mtListOf[T](items: Array[T]): MtList[T]")
  case DatasetOf extends Known("", "fn _datasetOf[T](items: Array[T]): Dataset[T]")
  case MapOf extends Known("", "fn _mapOf[K, V](pairs: Array[(K, V)]): Map[K, V]")
  case MtMapOf extends Known("", "fn _mtMapOf[K, V](pairs: Array[(K, V)]): MtMap[K, V]")
  case SetOf extends Known("", "fn _setOf[T](items: Array[T]): Set[T]")
  case MtSetOf extends Known("", "fn _mtSetOf[T](items: Array[T]): MtSet[T]")
  case LazyOf extends Known("", "fn _lazyOf[T](items: Array[T]): Lazy[T]")
  case SortedMapOf extends Known("", "fn _sortedMapOf[K, V](pairs: Array[(K, V)]): SortedMap[K, V]")
  case SortedSetOf extends Known("", "fn _sortedSetOf[T](items: Array[T]): SortedSet[T]")
  case ExactOf extends Known("", "fn _exactOf(value: Long): Decimal")
  case General extends Known("", "fn _general[A, B](items: Array[A], f: A => B): Array[B]")
  case Part extends Known("", "fn _part[T](items: Array[T], start: Int, end: Int): Array[T]")
  case HasHoles extends Known("", "fn _hasHoles(text: String, texts: String): Bool")
  case Hole extends Known("", "fn _hole(text: String, texts: String, index: Int): String")
  case SameLists extends Known("", "fn _sameLists[T](first: List[T], second: List[T]): Bool")
  case SameTables extends Known("", "fn _sameTables[K, V](first: _Table[K, V], second: _Table[K, V]): Bool")
  case SameMaps extends Known("", "fn _sameMaps[K, V](left: SortedMap[K, V], right: SortedMap[K, V]): Bool")
  case SameSets extends Known("", "fn _sameSets[T](left: SortedSet[T], right: SortedSet[T]): Bool")
  case Mixed extends Known("", "fn _mixed(number: Long): Long")
  case Started extends Known("", "fn _started[T](values: Lazy[T]): () => T+")
  case NextOf extends Known("", "fn _nextOf[T](next: () => T+): T+")
  case RunTask extends Known("", "fn _run_task(task: _Task): Unit")
  case Compare extends Known("Ordered", "fn compare(other: T): Int")
  case AddExact extends Known("Decimal", "fn +(other: Decimal): Decimal")
  case WriteJson extends Known("jez.json.Json", "fn _writeTo(): Unit")
  case WritePlaces extends Known("jez.json.JsonPlaces", "fn _writeTo(): Unit")

  // What each collection can do in a way of its own, and some other types too.
  case ToArray extends Known("_Collection", "fn _toArray: Array[T]")
  case Expected extends Known("_Collection", "fn _expected: Int")
  case Hash extends Known("_Collection", "fn _hash: Int")
  case LongHash extends Known("_Collection", "fn _longHash: Long")
  case LongHashInAnyOrder extends Known("_Collection", "fn _longHashInAnyOrder: Long")
  case Write extends Known("_Collection", "fn _write(name: String): Unit")

  // The steps of a chain, and what can come before or after them.
  case Map extends Known("_Collection", "fn map[B](f: T => B): _")
  case Filter extends Known("_Collection", "fn filter(f: T => Bool): _")
  case FlatMap extends Known("_Collection", "fn flatMap[B](f: T => _Items[B]): _")
  case Flatten extends Known("_Collection", "fn flatten[B](_each: T => _Items[B]): _")
  case TakeWhile extends Known("_Collection", "fn takeWhile(f: T => Bool): _")
  case DropWhile extends Known("_Collection", "fn dropWhile(f: T => Bool): _")
  case Take extends Known("_Collection", "fn take(count: Int): _")
  case Drop extends Known("_Collection", "fn drop(count: Int): _")
  case Zip extends Known("_Collection", "fn zip[B](other: _Items[B]): _")
  case ZipWithIndex extends Known("_Collection", "fn zipWithIndex: _")
  case Enumerate extends Known("_Collection", "fn enumerate(start: Int = ...): _")
  case Lazily extends Known("_Collection", "fn lazy: Lazy[T]")
  case Size extends Known("_Collection", "fn size: Int")
  case Sum extends Known("_Collection", "fn sum: T")
  case JoinedBy extends Known("_Collection", "fn _joinedBy(separator: String): String")
  case SortedBy extends Known("_Collection", "fn _sortedBy[K](key: T => K, reverse: Bool = ...): _")
  case SortedByReversed extends Known("_Collection", "fn _sortedByReversed[K](key: T => K, reverse: Bool = ...): _")
  case SortedByTwo extends Known("_Collection", "fn _sortedByTwo[A, B](key: T => (A, B), reverse: Bool, turnsEqual: Bool): _")
  case SortedByThree extends Known("_Collection", "fn _sortedByThree[A, B, C](key: T => (A, B, C), reverse: Bool, turnsEqual: Bool): _")
  case ParallelMap extends Known("_Collection", "fn _parallelMap[B](f: T => B): _")
  case ParallelFilter extends Known("_Collection", "fn _parallelFilter(f: T => Bool): _")
  case ParallelFlatMap extends Known("_Collection", "fn _parallelFlatMap[B](f: T => _Items[B]): _")
  case ParallelForeach extends Known("_Collection", "fn _parallelForeach(f: T => Unit): Unit")
  case ParallelCount extends Known("_Collection", "fn _parallelCount(f: T => Bool): Int")
  case ParallelReduce extends Known("_Collection", "fn _parallelReduce(f: (T, T) => T): T")
  case ParallelSum extends Known("_Collection", "fn _parallelSum: T")
  case ParallelMapSum extends Known("_Collection", "fn _parallelMapSum[B](f: T => B): B")
  case ParallelFilterSum extends Known("_Collection", "fn _parallelFilterSum(f: T => Bool): T")

  // Work for other threads, whose data has to be checked.
  case MakeFuture extends Known("Future.object", "fn _create[T](work: => T): Future[T]")
  case MakeShared extends Known("Shared.object", "fn _create[T](value: => T): Shared[T]")
  case UseShared extends Known("Shared", "fn use[R](f: T => R): R")
  case MakeChannel extends Known("Channel.object", "fn _create[T](size: Int): Channel[T]")
  case StartTask extends Known("Scope", "fn start[T](work: => Result[T, Error]): Task[T]")
  case Send extends Known("jez.stream.Topic", "fn send(value: T): Unit")
  case StreamForeach extends Known("jez.stream.Stream", "fn foreach(f: T => Unit): Result[Unit, Error]")
  case StreamFold extends Known("jez.stream.Stream", "fn foldLeft[B](start: B, f: (B, T) => B): Result[B, Error]")
  case StreamAhead extends Known("jez.stream.Stream", "fn ahead(count: Int): Stream[T]")
  case StreamFrom extends Known("jez.stream.Stream.object", "fn from[T](work: Outlet[T] => Unit, room: Int = ...): Stream[T]")
  case StreamGrouped extends Known("jez.stream.Stream", "fn groupedWithin(size: Int, limit: Duration): Stream[Vector[T]]")
  case StreamParallel extends Known("jez.stream.Stream", "fn mapParallel[B](count: Int, f: T => B): Stream[B]")
  case StreamMerge extends Known("jez.stream.Stream", "fn merge(others: Stream[T]*): Stream[T]")
  case StreamTimeout extends Known("jez.stream.Stream", "fn timeout(limit: Duration): Stream[T]")

  val name: String = declaration.stripPrefix("fn ").takeWhile(!"[(:".contains(_))

  val isStatic: Boolean = home.endsWith(".object")

  /** The package of its type, and the name of that type. */
  val (origin, owner) =
    val parts = home.stripSuffix(".object").split('.').toList
    (parts.init.mkString("."), parts.last)

  /** Whether a call of this function is one of it. A type that extends `_Collection` can have a method of its own with the same name, which isn't the same. */
  def is(function: Signature): Boolean = function.isLibrary && function.name == name && function.owner.fold(home.isEmpty) { found =>
    found.isLibrary && found.name == owner && found.origin == origin && function.place.isInstanceOf[Place.Companion] == isStatic
  }

  /** Whether this function does the same for its type, as all methods with this name of a collection do. */
  def isNamed(function: Signature): Boolean = function.isLibrary && function.name == name

  /** The function itself, or the method of `_Collection`. */
  def signature: Signature = if home.isEmpty then Library.standard.function(name) else DataType.Collection.methods(name)

private[jez] object Known:
  /** The steps that call a function for each element. */
  val applying: List[Known] = List(Map, Filter, FlatMap, Flatten, TakeWhile, DropWhile)

  /** The steps that take a number of elements. */
  val counting: List[Known] = List(Take, Drop)

  /** The steps that add an index. */
  val numbering: List[Known] = List(ZipWithIndex, Enumerate)

  private val steps = (applying ++ counting ++ numbering :+ Zip).map(step => step.name -> step).toMap

  def step(name: String): Option[Known] = steps.get(name)

  private val parallel = values.filter(_.toString.startsWith("Parallel")).map(one => one.name -> one).toMap

  /** The method behind `parallel` that a call uses. */
  def inParallel(function: Signature): Option[Known] = parallel.get(function.name).filter(_.is(function))

  /** The steps of a stream that hand elements to another thread. */
  val handing: List[Known] = List(StreamAhead, StreamFrom, StreamGrouped, StreamParallel, StreamMerge, StreamTimeout)
