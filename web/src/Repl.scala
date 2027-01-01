package jez

import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.scalajs.js.annotation.JSExportTopLevel
import scala.scalajs.js.typedarray.{Int8Array, int8Array2ByteArray}

import jez.core.Session as Kept
import jez.lower.{BuildMode, Lowering}
import jez.lsp.Exports
import jez.repl.{Commands, Machine, Session}

/** `jez repl` in a page. Each entry becomes a program in JavaScript, which the page runs. */
private[jez] final class Repl extends Machine:
  /** What the session has said since the last answer. */
  private val said = js.Array[js.Dynamic]()
  private def say(isError: Boolean)(text: String): Unit = said.push(js.Dynamic.literal(text = text, isError = isError)): Unit

  private var values: Int8Array | Null = null
  private var next: Int8Array | Null = null

  /** A program that has to run now, and what to do with its end. */
  private var waiting = Option.empty[(String, Machine.Ended => Unit, Map[String, List[String]])]

  private val session = Session(this, Packages.none, say(false), say(true))
  private val commands = Commands(session, say(false), say(true), None, searches = false)
  private lazy val exports = Exports.library.view.mapValues(_.map(_.name)).toMap

  def check(loaded: Loaded, program: typed.Program): Either[String, Unit] =
    Lowering.lower(program, BuildMode.Development, loaded.sources, Web.leftOut).map(_ => ())

  def run(loaded: Loaded, program: typed.Program, code: Set[String], saved: Set[String])(ended: Machine.Ended => Unit): Either[String, Unit] =
    Lowering.lower(program, BuildMode.Development, loaded.sources, Web.leftOut, session = Some(Kept(code))).map { lowered =>
      val known = lowered.session.map(_.copy(loaded = lowered.globals.filter(!_.isOwn).map(_.name).filter(name => saved(name) && !code(name)).toSet))
      waiting = Some((JavaScript.emit(Web.steps(lowered.copy(session = known))), ended, known.fold(Map.empty)(_.cases)))
    }

  def keep(): Array[Byte] =
    values = next
    next = null
    values match
      case null                => Array.emptyByteArray
      case bytes: Int8Array => int8Array2ByteArray(bytes)

  def reset(): Unit = values = null

  /** What the page has to show, the next number, and a program if one has to run with these values before all is done. */
  private def answer(): js.Dynamic =
    val code = waiting.fold[js.Any](null)(_._1)
    js.Dynamic.literal(said = said.splice(0, said.length), number = session.next, code = code, values = values.asInstanceOf[js.Any])

  def enter(text: String): js.Dynamic =
    if text.trim.startsWith(":") then commands.run(text) else session.enter(text)
    answer()

  /** The program of the last answer has ended. `values` are null if it didn't get to its end. */
  def ended(status: Int, notes: String, values: Int8Array | Null): js.Dynamic =
    for (_, ended, cases) <- waiting do
      waiting = None
      next = values
      ended(Machine.Ended(cases, status, Machine.notesIn(notes), values != null))
    answer()

  def isIncomplete(text: String): Boolean = !text.trim.startsWith(":") && Session.isIncomplete(session.continued(text))

  def complete(text: String, at: Int): js.Dynamic =
    val (known, names) = commands.completed("", text, at, exports)
    js.Dynamic.literal(known = known, names = names.toJSArray)

object Repl:
  @JSExportTopLevel("repl")
  def repl(): js.Dynamic =
    val one = Repl()
    js.Dynamic.literal(
      enter = (text: String) => one.enter(text),
      ended = (status: Int, notes: String, values: Int8Array | Null) => one.ended(status, notes, values),
      isIncomplete = (text: String) => one.isIncomplete(text),
      complete = (text: String, at: Int) => one.complete(text, at)
    )
