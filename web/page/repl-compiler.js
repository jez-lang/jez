// Compiles the entries of the REPL, away from the page, and knows what they have defined. `runner.js` runs them, so that
// the page can end a program without losing this.
//
// It answers each message { id, call, args } for a function of `repl()` with { id, result }, or with { id, problem }.

import * as compiler from './compiler.js';
import { isTooDeep } from './runtime.js';

async function load() {
  const answer = await fetch(new URL('library.json', import.meta.url));
  if (!answer.ok) throw new Error(`library.json can't be loaded: ${answer.status}`);
  compiler.start(await answer.json());
  return compiler.repl();
}

const loaded = load();

onmessage = async ({ data: { id, call, args } }) => {
  try {
    const repl = await loaded;
    postMessage({ id, result: call === 'ready' ? null : repl[call](...args) });
  } catch (error) {
    postMessage({ id, problem: isTooDeep(error) ? 'this entry is nested too deeply for a page' : String(error.message ?? error) });
  }
};
