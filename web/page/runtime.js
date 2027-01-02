// Runs a program that `web/src/JavaScript.scala` has made. The runtime in C does most of the work, as WebAssembly.
// What is here are the parts of a computer that a page doesn't have: threads, waiting, and the output.

/** Thrown to end the program. */
class Ended extends Error {
  constructor(status) {
    super(`the program has ended with status ${status}`);
    this.status = status;
  }
}

/** How long cleanup in cancelled work can wait, as in `futures.c`. Times are in nanoseconds. */
const CLEANUP_TIME = 5e9;

/** How long a fiber calculates before others have a turn, and the page, which can have an input. */
const TURN = 5e6;
const PAGE_TURN = 50e6;

const [RUNS, DONE, CANCELLED, STUCK] = [0, 1, 2, 3];

const NOT_HERE = 'the playground has no files, network, processes or databases, and this program needs one of them';
const NEEDS_COMPUTER = /^jez_(file|folder|path|net|socket|process|sql|pg|http_file|terminal)_/;

/**
 * Runs a program until its end and returns its status.
 *
 * `io.write(stream, bytes)` gets what the program writes: 1 is the output, and 2 is for errors. `io.line()` returns
 * a promise of the next line of the input without its end, or of null if there is none. Both others are optional:
 * `io.flush()` is called before nothing happens for a while, and `io.end(count)` with the objects that aren't freed.
 *
 * An entry of the REPL has the bytes of the values from before as `io.values`, or null for the first one. At the end,
 * `io.keep({ notes, values })` gets what `keep.c` has written. `values` is null if the entry didn't get to its end.
 */
export async function run(wasm, code, io) {
  let memory, c;
  let onMemory = () => {};
  const bytesAt = (at, size) => new Uint8Array(memory.buffer, at, size);
  const encoder = new TextEncoder();
  const decoder = new TextDecoder();

  // The input

  let line = null;

  const imports = {
    write: (stream, at, size) => io.write(stream, bytesAt(at, size).slice()),
    exit: (status) => {
      throw new Ended(status);
    },
    clock: (kind) => (kind === 0 ? performance.timeOrigin : 0) + performance.now(),
    random: (at, size) => {
      // More than this at once is an error.
      for (let done = 0; done < size; done += 65536) crypto.getRandomValues(bytesAt(at + done, Math.min(65536, size - done)));
    },
    number: (at, size) => Number(decoder.decode(bytesAt(at, size))),
    single: (at, size) => singleOf(decoder.decode(bytesAt(at, size))),
    digits: (value, digits, to) => {
      const text = value.toExponential(digits).replace(/e([+-])(\d)$/, 'e$10$2');
      return encoder.encodeInto(text, bytesAt(to, 64)).written;
    },
    line: () => (line === null ? -1 : line.length),
    take: (to) => bytesAt(to, line.length).set(line),
    zone: (to, size) => {
      const name = encoder.encode(Intl.DateTimeFormat().resolvedOptions().timeZone ?? '');
      if (name.length >= size) return 0;
      bytesAt(to, size).set(name);
      bytesAt(to, size)[name.length] = 0;
      return name.length;
    },
    grown: () => onMemory(memory.buffer),
  };

  const instance = new WebAssembly.Instance(wasm, { web: imports });
  c = instance.exports;
  memory = c.memory;
  c._initialize();

  const longs = (at) => new BigInt64Array(memory.buffer, at, 1);
  const getLong = (array, index) => Number(longs(array + 16 + 8 * index)[0]);
  const setLong = (array, index, value) => {
    longs(array + 16 + 8 * index)[0] = BigInt(value);
  };

  function newText(text) {
    const bytes = encoder.encode(text);
    const at = c.new_text(BigInt(bytes.length), BigInt(text.length === bytes.length ? bytes.length : [...text].length));
    bytesAt(at + 16, bytes.length).set(bytes);
    return at;
  }

  function stop(message) {
    io.write(2, encoder.encode(`${message}\n`));
    throw new Ended(1);
  }

  // Work at the same time. This does what `futures.c` does with one worker, and `main` is a fiber like the others. Here,
  // a fiber is a generator. It leaves with `yield`, and `wake` lets it go on.

  const newFiber = (steps, state) => ({
    steps, state, waits: false, needsOthers: false, goesOn: false, isMarked: false, held: 0, usings: 0, cleanups: 0,
    cleansUntil: 0, limits: null, deadline: 0, wakesAt: 0,
  });
  let program;
  const main = newFiber(null, 0);
  let current = main;
  let ready = [];
  const sleeping = new Set();
  // What belongs to an array of the library, by its address. Nothing is left here once nobody waits or works.
  const fiberOf = new Map();
  const waitingFor = new Map();
  const pool = { tasks: 0, active: 1, isStuck: false, cancelsAll: false, cancelsUsings: false, usings: 0, cleansUntil: 0, mainWaits: false };
  let callScheduler = () => {};
  let turnStart = 0;

  const now = () => Math.round(performance.now() * 1e6);

  function wake(fiber) {
    ready.push(fiber);
    callScheduler();
  }

  function wakeWaiting(fiber) {
    if (!fiber.waits) return;
    fiber.waits = false;
    if (fiber.needsOthers) pool.active++;
    wake(fiber);
  }

  function endStuck() {
    if (pool.cancelsAll) return;
    pool.isStuck = true;
    wakeWaiting(main);
  }

  const isStuck = (fiber) => fiber === main && pool.isStuck;
  const isCalledOff = (fiber) => fiber !== main && (fiber.isMarked || pool.cancelsAll || (fiber.usings > 0 && pool.cancelsUsings));

  /** The time from which on the fiber is cancelled, as far as that is known now, or 0. */
  function endOf(fiber) {
    const isOff = isCalledOff(fiber);
    if ((!isOff && fiber.limits === null) || fiber.held > 0) return 0;
    if (isOff && fiber.cleanups === 0) return 1;
    const time = now();
    let end = 0;
    if (isOff) {
      if (fiber.cleansUntil === 0) {
        fiber.cleansUntil = time + CLEANUP_TIME;
        if (pool.cancelsUsings && pool.cleansUntil < fiber.cleansUntil) fiber.cleansUntil = pool.cleansUntil;
      }
      end = fiber.cleansUntil;
    }
    for (let limit = fiber.limits; limit !== null; limit = limit.outer) {
      let at = limit.scope === 0 ? limit.endsAt : getLong(limit.scope, 0) !== 0 ? 1 : Infinity;
      if (at === Infinity) continue;
      if (time >= at && fiber.cleanups > limit.cleanups) {
        if (limit.cleansUntil === 0) limit.cleansUntil = time + CLEANUP_TIME;
        at = limit.cleansUntil;
      }
      if (end === 0 || at < end) end = at;
    }
    return end;
  }

  function isCancelled(fiber) {
    const end = endOf(fiber);
    return end === 1 || (end !== 0 && now() >= end);
  }

  function* leave() {
    // Another fiber can put together a text in the meantime.
    const text = c.jez_web_leave();
    yield;
    if (text !== 0) c.jez_web_return(text);
  }

  function beginWait(fiber, needsOthers) {
    fiber.needsOthers = needsOthers && endOf(fiber) === 0;
    fiber.waits = true;
  }

  function countWait(fiber) {
    if (fiber.needsOthers && --pool.active === 0) endStuck();
  }

  /** Waits until something calls `wake`, or until a time if it isn't 0. It can come back too early. */
  function* waitForCall(time) {
    const fiber = current;
    const end = endOf(fiber);
    if ((isCancelled(fiber) || (end !== 0 && fiber.needsOthers)) && fiber.waits) {
      fiber.waits = false;
      return;
    }
    if (end !== 0 && (time === 0 || end < time)) time = end;
    if (time !== 0 && time !== Infinity) {
      fiber.wakesAt = time;
      sleeping.add(fiber);
    }
    countWait(fiber);
    yield* leave();
    sleeping.delete(fiber);
  }

  /** Work that calculates for a long time stops here now and then, as there is only one thread. */
  function* letOthers() {
    if (now() - turnStart < TURN) return;
    ready.push(current);
    yield* leave();
  }

  const timeAfter = (seconds, nanoseconds) => now() + Number(seconds) * 1e9 + nanoseconds;

  function setStatus(state, status) {
    fiberOf.delete(state);
    setLong(state, 0, status);
    const waiting = waitingFor.get(state) ?? [];
    waitingFor.delete(state);
    for (const fiber of waiting.reverse()) wakeWaiting(fiber);
  }

  function addWaiting(list, fiber) {
    const waiting = waitingFor.get(list);
    if (waiting === undefined) waitingFor.set(list, [fiber]);
    else if (!waiting.includes(fiber)) waiting.push(fiber);
  }

  function removeWaiting(list, fiber) {
    const waiting = waitingFor.get(list)?.filter((other) => other !== fiber) ?? [];
    if (waiting.length === 0) waitingFor.delete(list);
    else waitingFor.set(list, waiting);
  }

  function wakeFirst(list) {
    const fiber = waitingFor.get(list)?.[0];
    if (fiber === undefined) return;
    removeWaiting(list, fiber);
    wakeWaiting(fiber);
  }

  function wakeMain() {
    if (!pool.mainWaits) return;
    pool.mainWaits = false;
    wakeWaiting(main);
  }

  function countEnd() {
    pool.tasks--;
    pool.active--;
    if (pool.tasks === 0) wakeMain();
    if (pool.active === 0) endStuck();
  }

  function* work(task, state) {
    const fiber = current;
    fiberOf.set(state, fiber);
    if (getLong(state, 1) !== 0) fiber.isMarked = true;
    yield* program.runTask(task);
    if (getLong(state, 0) === RUNS) {
      setStatus(state, CANCELLED);
      c.jez_web_forget();
    }
    program.drop(state);
    countEnd();
  }

  function* stayUntilEnd() {
    if (current === main || current.held === 0 || !pool.cancelsAll) return;
    countEnd();
    for (;;) yield* leave();
  }

  function* waitForStatus(state, end) {
    const fiber = current;
    beginWait(fiber, end === 0);
    addWaiting(state, fiber);
    yield* waitForCall(end);
    removeWaiting(state, fiber);
  }

  const statusFor = (fiber, state) => (getLong(state, 0) === RUNS && isStuck(fiber) ? STUCK : getLong(state, 0));

  function start(task, state) {
    pool.tasks++;
    pool.active++;
    const fiber = newFiber(null, state);
    fiber.steps = work(task, state);
    fiber.deadline = deadlineOf(current);
    wake(fiber);
  }

  function deadlineOf(fiber) {
    let result = fiber.deadline;
    for (let limit = fiber.limits; limit !== null; limit = limit.outer)
      if (limit.scope === 0 && (result === 0 || limit.endsAt < result)) result = limit.endsAt;
    return result;
  }

  function beginLimit(scope, endsAt) {
    current.limits = { outer: current.limits, scope, endsAt, cleansUntil: 0, cleanups: current.cleanups };
  }

  function* endWorkers() {
    pool.cleansUntil = now() + CLEANUP_TIME;
    pool.cancelsUsings = true;
    wakeAll();
    while (pool.usings > 0 && now() < pool.cleansUntil) {
      beginWait(main, false);
      pool.mainWaits = true;
      yield* waitForCall(pool.cleansUntil);
    }
    pool.cancelsAll = true;
    wakeAll();
    while (pool.tasks > 0) {
      beginWait(main, false);
      pool.mainWaits = true;
      yield* waitForCall(0);
    }
    pool.mainWaits = false;
  }

  /** So that they see that they are cancelled. */
  function wakeAll() {
    for (const fiber of started) if (isCalledOff(fiber)) wakeWaiting(fiber);
  }

  const started = new Set();

  // A channel lies in an array: its size, where its first value is, how many it has, and whether it is closed.
  const canUse = (channel, sends) => getLong(channel, 3) !== 0 || (sends ? getLong(channel, 2) < getLong(channel, 0) : getLong(channel, 2) > 0);
  const listOf = (channel, sends) => `${channel}${sends ? ' sends' : ' receives'}`;

  // The functions of the library in C that are different here. Those that can wait are generators.
  const own = {
    jez_terminal_is_there: () => false,
    jez_terminal_size: () => 0n,
    *jez_clock_sleep(seconds, nanoseconds) {
      const fiber = current;
      const end = timeAfter(seconds, nanoseconds);
      while (!isCancelled(fiber) && now() < end) {
        beginWait(fiber, false);
        yield* waitForCall(end);
      }
      return 0;
    },
    *jez_input_read(question) {
      io.write(1, bytesAt(question + 16, new Int32Array(memory.buffer, question + 8, 1)[0]).slice());
      const fiber = current;
      let isThere = false;
      let found = null;
      io.line().then((text) => {
        isThere = true;
        found = text;
        wakeWaiting(fiber);
      });
      while (!isThere && !isCancelled(fiber)) {
        beginWait(fiber, false);
        yield* waitForCall(0);
      }
      line = found === null ? null : encoder.encode(`${found}\n`);
      const nothing = newText('');
      const result = c.jez_input_read(nothing);
      line = null;
      program.drop(nothing);
      return result;
    },

    // The one of the system, for a computer.
    tan: c.cr_tan,
    tanf: c.cr_tanf,

    jez_future_start: start,
    *jez_future_wait(state, seconds, nanoseconds) {
      const fiber = current;
      const end = seconds < 0n ? 0 : timeAfter(seconds, nanoseconds);
      while (getLong(state, 0) === RUNS && !isCancelled(fiber) && !isStuck(fiber) && (end === 0 || now() < end)) yield* waitForStatus(state, end);
      if (getLong(state, 0) === CANCELLED) {
        yield* stayUntilEnd();
        if (fiber !== main && (pool.cancelsAll || pool.cancelsUsings)) {
          fiber.isMarked = true;
          if (fiber.cleanups > 0) fiber.cleansUntil = 1;
        }
      }
      return statusFor(fiber, state);
    },
    // The compiler's code asks whether it is cancelled after these.
    *jez_future_check() {
      yield* letOthers();
    },
    *jez_parallel_check() {
      yield* letOthers();
    },
    jez_future_finish: (state) => setStatus(state, DONE),
    jez_future_cancel(state) {
      if (getLong(state, 0) !== RUNS || getLong(state, 1) !== 0) return;
      setLong(state, 1, 1);
      const fiber = fiberOf.get(state);
      if (fiber === undefined) return;
      fiber.isMarked = true;
      wakeWaiting(fiber);
    },
    jez_future_ended: (state) => (getLong(state, 0) !== RUNS ? 1 : 0),
    jez_is_cancelled() {
      if (current.goesOn) {
        current.goesOn = false;
        return 0;
      }
      if (!isCancelled(current)) return 0;
      if (isCalledOff(current)) current.isMarked = true;
      return 1;
    },
    jez_hold_cancel() {
      current.held++;
    },
    jez_release_cancel() {
      if (current.held > 0) current.held--;
    },

    jez_using_begin() {
      if (current === main) return;
      current.usings++;
      pool.usings++;
    },
    jez_using_closes() {
      current.cleanups++;
      return 1;
    },
    jez_using_end(isFinished, counts) {
      if (counts) current.cleanups--;
      if (isFinished && current.held === 0) current.goesOn = true;
      if (current === main) return;
      current.usings--;
      if (--pool.usings === 0 && pool.cancelsUsings) wakeMain();
    },

    jez_limit_begin: (seconds, nanoseconds) => beginLimit(0, timeAfter(seconds, nanoseconds)),
    jez_limit_end(isFinished) {
      current.limits = current.limits.outer;
      if (isFinished && current.held === 0) current.goesOn = true;
      return !isFinished && !isCancelled(current) ? 1 : 0;
    },
    jez_limit_left() {
      const end = deadlineOf(current);
      return end === 0 ? -1n : end === Infinity ? 2n ** 63n - 1n : BigInt(Math.max(0, Math.round(end - now())));
    },
    jez_scope_begin(scope) {
      beginLimit(scope, Infinity);
      fiberOf.set(scope, current);
    },
    jez_scope_stop(scope) {
      setLong(scope, 0, 1);
      const fiber = fiberOf.get(scope);
      if (fiber !== undefined) wakeWaiting(fiber);
    },
    jez_scope_end(scope) {
      fiberOf.delete(scope);
      current.limits = current.limits.outer;
    },
    jez_scope_leave() {
      for (let limit = current.limits; limit !== null; limit = limit.outer) {
        if (limit.scope === 0 || getLong(limit.scope, 0) === 0) continue;
        if (current.cleanups > limit.cleanups) limit.cleansUntil = 1;
        return;
      }
      if (current === main) return;
      current.isMarked = true;
      if (current.cleanups > 0) current.cleansUntil = 1;
    },

    jez_channel_make: (channel, size) => setLong(channel, 0, size),
    *jez_channel_wait(channel, sends) {
      const fiber = current;
      const list = listOf(channel, sends);
      while (!canUse(channel, sends) && !isCancelled(fiber) && !isStuck(fiber)) {
        addWaiting(list, fiber);
        beginWait(fiber, true);
        yield* waitForCall(0);
        if (fiber.held > 0 && pool.cancelsAll) {
          removeWaiting(list, fiber);
          yield* stayUntilEnd();
        }
      }
      removeWaiting(list, fiber);
      const isPossible = !isStuck(fiber) || canUse(channel, sends);
      if (isCancelled(fiber)) {
        if (canUse(channel, sends)) wakeFirst(list);
      } else if ((fiber !== main || fiber.limits !== null) && fiber.held === 0) fiber.goesOn = true;
      return isPossible ? 1 : 0;
    },
    jez_channel_begin(channel, sends) {
      const [size, first, count] = [0, 1, 2].map((index) => getLong(channel, index));
      const isClosed = getLong(channel, 3) !== 0;
      if (!(sends ? !isClosed && count < size : count > 0)) return isClosed ? -2 : -1;
      if (count === 0) setLong(channel, 1, 0);
      return sends ? ((count === 0 ? 0 : first) + count) % size : first;
    },
    jez_channel_end(channel, sends) {
      const count = getLong(channel, 2);
      if (!sends) setLong(channel, 1, (getLong(channel, 1) + 1) % getLong(channel, 0));
      setLong(channel, 2, sends ? count + 1 : count - 1);
      wakeFirst(listOf(channel, !sends));
    },
    jez_channel_close(channel) {
      setLong(channel, 3, 1);
      for (const sends of [true, false]) while (waitingFor.has(listOf(channel, sends))) wakeFirst(listOf(channel, sends));
    },

    jez_parallel_threads: () => 1,
    jez_parallel_start: start,
    *jez_parallel_wait(state, canWait) {
      const fiber = current;
      while (getLong(state, 0) === RUNS && !isCancelled(fiber) && !isStuck(fiber)) {
        if (canWait) yield* stayUntilEnd();
        yield* waitForStatus(state, 0);
      }
      return statusFor(fiber, state);
    },
  };

  function external(name, waits) {
    const found = Object.hasOwn(own, name) ? own[name] : c[name];
    if (found === undefined) {
      const fail = () => {
        if (NEEDS_COMPUTER.test(name)) stop(NOT_HERE);
        throw new Error(`there is no function ${name}`);
      };
      return waits ? function* () { fail(); } : fail;
    }
    if (!waits || Object.getPrototypeOf(found) === GeneratorFunction) return found;
    return function* (...values) { return found(...values); };
  }

  // Numbers

  const asInt = BigInt.asIntN;
  const asUint = BigInt.asUintN;
  const scratch = new DataView(new ArrayBuffer(8));
  const checked = (message, result, fits) => (fits ? result : stop(message));
  const clamp = (value, low, high) => (Number.isNaN(value) ? 0 : Math.trunc(Math.min(high, Math.max(low, value))));

  const R = {
    onMemory(use) {
      onMemory = use;
      use(memory.buffer);
    },
    text: newText,
    external,
    allocate: c.jez_web_new,
    release: c.jez_web_release,
    newArray: c.jez_web_array,
    growArray: c.jez_web_grow,
    stop,
    stopAtIndex: (message, index, size) => stop(`${message}there is no element ${index}, because the size is ${size}`),
    fround: Math.fround,
    // Halves go away from 0.
    round: (value) => {
      const size = Math.abs(value);
      const whole = Math.floor(size);
      const result = size - whole >= 0.5 ? whole + 1 : whole;
      return value < 0 || Object.is(value, -0) ? -result : result;
    },
    asInt,
    asUint,
    roundToHalf: (value) => c.jez_web_of_half(c.jez_web_half(value)),
    toHalf: c.jez_web_half,
    ofHalf: c.jez_web_of_half,
    add32: (a, b, message) => checked(message, (a + b) | 0, ((a + b) | 0) === a + b),
    sub32: (a, b, message) => checked(message, (a - b) | 0, ((a - b) | 0) === a - b),
    // A product that isn't exact is far too large anyway.
    mul32: (a, b, message) => checked(message, (a * b) | 0, ((a * b) | 0) === a * b),
    unsignedAdd32: (a, b, message) => checked(message, (a + b) | 0, (a >>> 0) + (b >>> 0) <= 0xffffffff),
    unsignedSub32: (a, b, message) => checked(message, (a - b) | 0, a >>> 0 >= b >>> 0),
    unsignedMul32: (a, b, message) => checked(message, Math.imul(a, b), (a >>> 0) * (b >>> 0) <= 0xffffffff),
    add64: (a, b, message) => checked(message, a + b, asInt(64, a + b) === a + b),
    sub64: (a, b, message) => checked(message, a - b, asInt(64, a - b) === a - b),
    mul64: (a, b, message) => checked(message, a * b, asInt(64, a * b) === a * b),
    unsignedAdd64: (a, b, message) => checked(message, asInt(64, a + b), asUint(64, a) + asUint(64, b) < 2n ** 64n),
    unsignedSub64: (a, b, message) => checked(message, asInt(64, a - b), asUint(64, a) >= asUint(64, b)),
    unsignedMul64: (a, b, message) => checked(message, asInt(64, a * b), asUint(64, a) * asUint(64, b) < 2n ** 64n),
    toInt: (value) => clamp(value, -2147483648, 2147483647) | 0,
    toUnsignedInt: (value) => clamp(value, 0, 4294967295) | 0,
    toLong: (value) => (Number.isNaN(value) ? 0n : value >= 2 ** 63 ? 2n ** 63n - 1n : value <= -(2 ** 63) ? -(2n ** 63n) : BigInt(Math.trunc(value))),
    toUnsignedLong: (value) => (!(value > 0) ? 0n : value >= 2 ** 64 ? -1n : asInt(64, BigInt(Math.trunc(value)))),
    toSmall: (value, bits, isUnsigned) => {
      const limit = 2 ** (isUnsigned ? bits : bits - 1);
      const found = clamp(value, isUnsigned ? 0 : -limit, limit - 1);
      return (found << (32 - bits)) >> (32 - bits);
    },
    longToSingle: c.jez_web_single,
    unsignedToSingle: c.jez_web_unsigned_single,
    bitsOf: (value) => {
      scratch.setFloat64(0, value);
      return scratch.getBigInt64(0);
    },
    /** Gives `keep.c` a place for each global, and returns these places. */
    keepLoad(table, names, sizes, layouts, largest) {
      const places = sizes.map((size) => c.calloc(1, size + 16));
      const numbers = (values) => {
        const at = c.malloc(4 * values.length + 4);
        new Int32Array(memory.buffer, at, values.length).set(values);
        return at;
      };
      const text = encoder.encode(names);
      const name = c.malloc(text.length);
      bytesAt(name, text.length).set(text);
      const blank = c.calloc(1, largest + 16);
      c.jez_keep_load(numbers(table), numbers(places), numbers(new Array(layouts).fill(blank)), name, 0);
      return places;
    },
    keepSave: c.jez_keep_save,
    matchingBytes: c.jez_web_matching,
    firstMatch: (bits) => {
      const found = Number(bits);
      return 31 - Math.clz32(found & -found);
    },
  };

  // The program itself

  const errors = { stack: 'the functions of the program call each other too deeply for the playground', memory: 'the program needs more memory than the playground has' };

  if (io.values !== undefined) {
    const size = io.values?.length ?? 0;
    const at = c.malloc(size + 1);
    bytesAt(at, size).set(io.values ?? []);
    c.jez_web_keeps(at, size);
  }
  const fileOf = (index) => {
    const at = c.jez_web_file(index);
    return at === 0 ? null : bytesAt(at, c.jez_web_file_size(index)).slice();
  };

  try {
    program = new Function('R', code)(R);
    let status = 0;
    const used = c.jez_web_used();
    main.steps = (function* () {
      yield* program.start();
      status = yield* program.main();
      yield* endWorkers();
      program.end(status);
      io.end?.(c.jez_web_used() - used);
    })();
    wake(main);
    let pageTurn = now();
    for (;;) {
      const time = now();
      if (time - pageTurn > PAGE_TURN) {
        await new Promise((done) => setTimeout(done));
        pageTurn = now();
      }
      for (const fiber of sleeping) if (fiber.wakesAt <= time) wakeWaiting(fiber);
      if (ready.length === 0) {
        // Nothing can go on, so the page shows what there is, and the time passes.
        let next = Infinity;
        for (const fiber of sleeping) next = Math.min(next, fiber.wakesAt);
        io.flush?.();
        await new Promise((done) => {
          const timer = next === Infinity ? null : setTimeout(done, Math.min(2 ** 31 - 1, Math.ceil(Math.max(0, next - now()) / 1e6)));
          callScheduler = () => {
            clearTimeout(timer);
            done();
          };
        });
        callScheduler = () => {};
        pageTurn = now();
        continue;
      }
      const runnable = ready;
      ready = [];
      for (const fiber of runnable) {
        current = fiber;
        turnStart = now();
        if (fiber !== main) started.add(fiber);
        if (!fiber.steps.next().done) continue;
        if (fiber === main) return status;
        started.delete(fiber);
      }
    }
  } catch (error) {
    if (error instanceof Ended) return error.status;
    const message = isTooDeep(error) ? errors.stack : error instanceof RangeError ? errors.memory : `this is a mistake in the playground: ${error.stack ?? error}`;
    io.write(2, encoder.encode(`${message}\n`));
    return 1;
  } finally {
    if (io.values !== undefined) io.keep({ notes: decoder.decode(fileOf(2) ?? new Uint8Array()), values: fileOf(1) });
  }
}

const GeneratorFunction = Object.getPrototypeOf(function* () {});

/** Whether functions have called each other too deeply, for which each browser has an error of its own. */
export const isTooDeep = (error) => (error instanceof RangeError && /call stack/i.test(error.message)) || /too much recursion/.test(error?.message);

const power = (exponent) => 10n ** BigInt(exponent);

/** The closest number with 32 bits. Going over 64 bits rounds twice, which only matters in the middle between two of them. */
function singleOf(text) {
  const value = Number(text);
  const single = Math.fround(value);
  if (single === value || !Number.isFinite(value)) return single;
  // The neighbor on the other side of `value`.
  const view = new DataView(new ArrayBuffer(4));
  view.setFloat32(0, single);
  view.setInt32(0, view.getInt32(0) + (Math.abs(single) < Math.abs(value) ? 1 : -1));
  const other = view.getFloat32(0);
  const middle = Number.isFinite(other) && Number.isFinite(single) ? (single + other) / 2 : NaN;
  if (value !== middle) return single;
  const order = compareExactly(text.replace(/^[+-]/, ''), Math.abs(value));
  const [smaller, larger] = Math.abs(single) < Math.abs(other) ? [single, other] : [other, single];
  return order < 0 ? smaller : order > 0 ? larger : single;
}

/** Compares a number in decimal digits with one of 64 bits. */
function compareExactly(text, value) {
  const [digits, exponent = '0'] = text.toLowerCase().split('e');
  const [whole, fraction = ''] = digits.split('.');
  let left = BigInt(whole + fraction || '0');
  let right = 1n;
  const scale = Number(exponent) - fraction.length;
  if (scale >= 0) left *= power(scale);
  else right = power(-scale);
  const view = new DataView(new ArrayBuffer(8));
  view.setFloat64(0, value);
  const bits = view.getBigUint64(0);
  const size = Number(bits >> 52n);
  const mantissa = (bits & (2n ** 52n - 1n)) | (size === 0 ? 0n : 2n ** 52n);
  const shift = (size === 0 ? 1 : size) - 1075;
  const [a, b] = shift >= 0 ? [left, mantissa * right * 2n ** BigInt(shift)] : [left * 2n ** BigInt(-shift), mantissa * right];
  return a < b ? -1 : a > b ? 1 : 0;
}
