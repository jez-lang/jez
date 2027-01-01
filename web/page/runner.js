// Runs the programs of the REPL, away from the page, which can end this at any time.
//
// It gets { code, values } to run an entry, and { line } for its input, which is null at the end. It sends { kind } of:
// 'output' with a text and whether it isError, 'full', 'input', 'ended' with the status, the notes and the values, and
// 'failed' with a text.

import { makeOutput } from './output.js';
import { run } from './runtime.js';

const wasm = fetch(new URL('runtime.wasm', import.meta.url)).then((answer) => {
  if (!answer.ok) throw new Error(`runtime.wasm can't be loaded: ${answer.status}`);
  return answer.arrayBuffer();
}).then((bytes) => WebAssembly.compile(bytes));
// Who asks for it gets the error.
wasm.catch(() => {});

let lines = [];
let readers = [];

async function start({ code, values }) {
  lines = [];
  readers = [];
  const output = makeOutput();
  let kept;
  try {
    const status = await run(await wasm, code, {
      write: output.write,
      flush: output.flush,
      values,
      keep: (found) => {
        kept = found;
      },
      line: () => {
        output.flush();
        postMessage({ kind: 'input' });
        return lines.length > 0 ? Promise.resolve(lines.shift()) : new Promise((done) => readers.push(done));
      },
    });
    output.flush();
    postMessage({ kind: 'ended', status, ...kept });
  } catch (error) {
    postMessage({ kind: 'failed', text: error.message });
  }
}

onmessage = ({ data }) => {
  if (data.code !== undefined) start(data);
  else if (readers.length > 0) readers.shift()(data.line);
  else lines.push(data.line);
};
