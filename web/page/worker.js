// Compiles and runs programs, away from the page, which can end this at any time.
//
// It gets { source } to run a program, and { line } for its input, which is null at the end. It sends { kind } of:
// 'ready', 'problem' with a text, 'running', 'output' with a text and whether it isError, 'input', and 'ended' with the status.

import * as compiler from './compiler.js';
import { makeOutput } from './output.js';
import { isTooDeep, run } from './runtime.js';

const at = (name) => new URL(name, import.meta.url);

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
