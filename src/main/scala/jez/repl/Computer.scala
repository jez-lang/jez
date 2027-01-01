package jez.repl

import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.{Files, Path}

import jez.typed.Program
import jez.{Compiler, Loaded, Platform}

/** Runs each entry as a program for this computer. `folder` is for its files. `start` runs a program. */
private[jez] final class Computer(compiler: Compiler, folder: Path, start: ProcessBuilder => Int = _.inheritIO().start().waitFor()) extends Machine:
  private val List(values, next, notes) = List("values", "next", "notes").map(folder.resolve): @unchecked

  def check(loaded: Loaded, program: Program): Either[String, Unit] = compiler.checkEntry(loaded, program)

  def run(loaded: Loaded, program: Program, code: Set[String], saved: Set[String])(ended: Machine.Ended => Unit): Either[String, Unit] =
    val executable = folder.resolve(s"entry${Platform.programEnd}")
    for file <- List(next, notes) do Files.deleteIfExists(file)
    compiler.compileEntry(loaded, program, code, saved, executable).map { compiled =>
      val builder = ProcessBuilder(executable.toString)
      builder.environment().put("JEZ_REPL", folder.toString)
      val status = start(builder)
      val found = if Files.exists(notes) then Machine.notesIn(Files.readString(notes)) else Nil
      ended(Machine.Ended(compiled.session.fold(Map.empty)(_.cases), status, found, Files.exists(next)))
    }

  def keep(): Array[Byte] =
    Files.move(next, values, REPLACE_EXISTING)
    Files.readAllBytes(values)

  def reset(): Unit = Files.deleteIfExists(values): Unit
