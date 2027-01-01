// Compiles and runs programs, away from the page, which can end this at any time.
//
// It gets { source } to run a program, and { line } for its input, which is null at the end. It sends { kind } of:
// 'ready', 'problem' with a text, 'running', 'output' with a text and whether it isError, 'input', and 'ended' with the status.

import * as compiler from './compiler.js';
import { isTooDeep, run } from './runtime.js';

const at = (name) => new URL(name, import.meta.url);

/** The characters that a program can print. More would only fill the memory of the page. */
const MOST = 1_000_000;
const PAUSE = 50; // milliseconds between two messages with output

let lines = [];
let readers = [];

async function load() {
  const get = async (name) => {
    const answer = await fetch(at(name));
    if (!answer.ok) throw new Error(`${name} can't be loaded: ${answer.status}`);
    return answer;
  };
  const [library, wasm] = await Promise.all([get('library.json').then((answer) => answer.json()), get('runtime.wasm').then((answer) => answer.arrayBuffer())]);
  compiler.start(library);
  return WebAssembly.compile(wasm);
}

const loaded = load();
loaded.then(
  () => postMessage({ kind: 'ready' }),
  (error) => postMessage({ kind: 'failed', text: error.message }),
);

/** Collects what a program prints, because a message for each line would be slow. */
function makeOutput() {
  const decoders = { 1: new TextDecoder(), 2: new TextDecoder() };
  let [text, isError, sent, size] = ['', false, 0, 0];
  const flush = () => {
    if (text !== '') postMessage({ kind: 'output', text, isError });
    text = '';
    sent = performance.now();
  };
  return {
    flush,
    write(stream, bytes) {
      if (size > MOST) return;
      if (isError !== (stream === 2)) {
        flush();
        isError = stream === 2;
      }
      const more = decoders[stream].decode(bytes, { stream: true });
      size += more.length;
      text += more;
      if (size > MOST) {
        flush();
        postMessage({ kind: 'full' });
      } else if (performance.now() - sent > PAUSE) flush();
    },
  };
}

async function start(source) {
  const wasm = await loaded;
  let result;
  try {
    result = compiler.compile(source);
  } catch (error) {
    result = { problem: isTooDeep(error) ? 'this program is nested too deeply for the playground' : `this is a mistake in the compiler: ${error}` };
  }
  if (result.problem !== undefined) return postMessage({ kind: 'problem', text: result.problem });
  postMessage({ kind: 'running' });
  lines = [];
  readers = [];
  const output = makeOutput();
  const status = await run(wasm, result.code, {
    write: output.write,
    flush: output.flush,
    line: () => {
      output.flush();
      postMessage({ kind: 'input' });
      return lines.length > 0 ? Promise.resolve(lines.shift()) : new Promise((done) => readers.push(done));
    },
  });
  output.flush();
  postMessage({ kind: 'ended', status });
}

onmessage = ({ data }) => {
  if (data.source !== undefined) start(data.source);
  else if (readers.length > 0) readers.shift()(data.line);
  else lines.push(data.line);
};
