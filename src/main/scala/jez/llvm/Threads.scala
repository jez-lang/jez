package jez.llvm

/** What a program needs so that several threads can work with its data.
  *
  * Without them, a reference count is always above 0. Otherwise, data that
  * several threads can use has a count below 0, and only that is counted with
  * atomic operations. The constants of the program have a count that never changes.
  */
enum Threads:
  /** Only one thread, so nothing is needed. */
  case One

  /** Several threads. */
  case Several

  /** Like `Several`, but all data counts as shared from the start. This is only
    * for small tests, because it copies a collection for every change.
    */
  case AllShared

  def isOne: Boolean = this == One

  /** The reference count of new data. */
  private[llvm] def oneReference: String = if this == AllShared then "-1" else "1"

  /** The reference count of data that is part of the program. */
  private[llvm] def constantReferences: String = if isOne then "1" else Threads.constant.toString

  /** Options for the C files. */
  private[jez] def options: List[String] =
    val several = if isOne then Nil else List("-DJEZ_THREADS", "-pthread")
    val slot = Option.when(!isOne && Threads.hasSlots)("-DJEZ_OWN_SLOT")
    val moves = Option.when(!isOne && Threads.movesWork)("-DJEZ_MOVES_WORK")
    several ++ slot ++ moves ++ Option.when(this == AllShared)("-DJEZ_ALL_SHARED")

object Threads:
  /** Set `JEZ_THREADS` to `several` to compile every program for several threads. The tests use this. */
  def default: Threads = if sys.env.get("JEZ_THREADS").contains("several") then Several else One

  /** The count of data that is never freed, so that threads don't have to change it. */
  private[llvm] val constant = Int.MinValue

  /** A count below this one belongs to such data. */
  private[llvm] val lastConstant = Int.MinValue / 2

  /** What data that several threads used has as its count once nothing refers to it any more. So a weak reference can't bring it back. */
  private[llvm] val dead = lastConstant - 1

  /** Whether the data of a thread is read through a register, as `runtime.c` explains. */
  private[llvm] val hasSlots: Boolean = jez.Platform.isMac && sys.props("os.arch") == "aarch64"

  /** Whether a `Future` can go on with another thread after it has waited. Then every function has to look again where the
    * data of its thread is after everything that can wait. On other systems, clang gives no way to do that.
    */
  private[jez] val movesWork: Boolean = hasSlots || jez.Platform.isLinux
