// The page with the REPL. `docs/src/components/Repl.astro` has its elements.

import { highlight } from './highlight.js';

const HISTORY = 'jez-repl';
const MOST_ENTRIES = 500; // on the page and in the history

const get = (name) => document.querySelector(`[data-jez="${name}"]`);
const [log, form, prompt, field, colors, names, runButton, resetButton, status] = ['log', 'entry', 'prompt', 'field', 'colors', 'names', 'run', 'reset', 'status'].map(get);

let number = 1;
let runner = null;
/** What the program that runs now ends with, or null. */
let ends = null;
let isBusy = true;
let wantsInput = false;

// The compiler

const compiler = new Worker(new URL('repl-compiler.js', import.meta.url), { type: 'module' });
const answers = new Map();
let calls = 0;
compiler.onmessage = ({ data: { id, result, problem } }) => {
  const [done, failed] = answers.get(id);
  answers.delete(id);
  if (problem === undefined) done(result);
  else failed(new Error(problem));
};
compiler.onerror = (event) => {
  event.preventDefault();
  for (const [, failed] of answers.values()) failed(new Error(event.message || 'the compiler has ended'));
  answers.clear();
};
const ask = (call, ...args) => new Promise((done, failed) => {
  answers.set(++calls, [done, failed]);
  compiler.postMessage({ id: calls, call, args });
});

// What the page shows

const isAtEnd = () => log.scrollHeight - log.scrollTop - log.clientHeight < 40;

function show(element) {
  const follows = isAtEnd();
  log.append(element);
  while (log.childElementCount > 4 * MOST_ENTRIES) log.firstElementChild.remove();
  if (follows) log.scrollTop = log.scrollHeight;
}

/** Programs can print anything, so this is never HTML. */
function say(text, isError = false) {
  const last = log.lastElementChild;
  const kind = isError ? 'jez-error' : 'jez-said';
  // A program that prints without ending a line goes on in the same one.
  if (last?.className === kind && last.textContent.length < 10000) {
    const follows = isAtEnd();
    last.append(text);
    if (follows) log.scrollTop = log.scrollHeight;
    return;
  }
  const part = document.createElement('span');
  part.className = kind;
  part.textContent = text;
  show(part);
}

function showEntry(text) {
  const line = document.createElement('div');
  line.className = 'jez-entered';
  const start = document.createElement('span');
  start.className = 'jez-prompt';
  start.textContent = `${number}> `;
  const code = document.createElement('code');
  highlight(code, text);
  line.append(start, code);
  show(line);
}

function update() {
  highlight(colors, field.value);
  field.rows = field.value.split('\n').length;
  names.textContent = '';
}

function setText(text, at = text.length) {
  field.value = text;
  field.setSelectionRange(at, at);
  update();
}

/** `isBusy` stands for an entry that runs, and then the field is for what it reads. */
function setBusy(value, text = '') {
  isBusy = value;
  wantsInput = false;
  prompt.textContent = value ? '' : `${number}>`;
  field.readOnly = value;
  field.setAttribute('aria-label', 'Entry');
  form.classList.toggle('jez-busy', value);
  runButton.textContent = value ? 'Stop' : 'Run';
  status.textContent = text;
}

// Entries

function makeRunner() {
  runner = new Worker(new URL('runner.js', import.meta.url), { type: 'module' });
  runner.onmessage = ({ data }) => {
    if (data.kind === 'output') say(data.text, data.isError);
    else if (data.kind === 'input') {
      wantsInput = true;
      field.readOnly = false;
      form.classList.remove('jez-busy');
      field.setAttribute('aria-label', 'Input of the program');
      prompt.textContent = 'input:';
      status.textContent = 'The program waits for a line. Ctrl+D ends the input.';
      field.focus();
    } else if (data.kind === 'full') endProgram('Stopped, because the program prints too much for a page');
    else if (data.kind === 'failed') endProgram(data.text);
    else finish(data);
  };
  runner.onerror = (event) => {
    event.preventDefault();
    endProgram(event.message || "programs can't run here");
  };
}

function finish(result) {
  const done = ends;
  ends = null;
  done?.(result);
}

/** Ends the program in the middle. What the entries before have defined stays. */
function endProgram(text) {
  if (ends === null) return;
  runner.terminate();
  makeRunner();
  say(`${text}\n`, true);
  finish({ status: -1, notes: '', values: null, isStopped: true });
}

const runCode = (code, values) => new Promise((done) => {
  ends = done;
  runner.postMessage({ code, values });
});

async function enter(text) {
  remember(text);
  showEntry(text);
  setText('');
  setBusy(true, 'Running …');
  try {
    let answer = await ask('enter', text);
    for (;;) {
      number = answer.number;
      for (const one of answer.said) say(`${one.text}\n`, one.isError);
      if (answer.code === null) break;
      const { status, notes, values, isStopped } = await runCode(answer.code, answer.values);
      answer = await ask('ended', status, notes, values);
      if (isStopped) answer.said = [];
    }
  } catch (error) {
    say(`The REPL can't go on with this entry: ${error.message}\n`, true);
  }
  setBusy(false);
  field.focus();
}

function sendInput(line) {
  if (line !== null) say(`${line}\n`);
  setText('');
  setBusy(true, 'Running …');
  runner.postMessage({ line });
}

// Earlier entries. They stay until the tab of the browser closes.

let earlier = [];
try {
  earlier = JSON.parse(sessionStorage.getItem(HISTORY) ?? '[]');
} catch {
  // Then there are none.
}
let place = earlier.length;
let draft = '';

function remember(text) {
  if (earlier.at(-1) !== text) earlier = [...earlier, text].slice(-MOST_ENTRIES);
  place = earlier.length;
  try {
    sessionStorage.setItem(HISTORY, JSON.stringify(earlier));
  } catch {
    // The page may not store anything, or not that much.
  }
}

function browse(to) {
  if (to < 0 || to > earlier.length) return;
  if (place === earlier.length) draft = field.value;
  place = to;
  setText(to === earlier.length ? draft : earlier[to]);
}

// Keys

async function complete() {
  const [text, at] = [field.value, field.selectionStart];
  const found = await ask('complete', text, at).catch(() => null);
  // Somebody can have written more in the meantime.
  if (found === null || field.value !== text || field.selectionStart !== at || found.names.length === 0) return;
  let common = found.names[0];
  for (const name of found.names) while (!name.startsWith(common)) common = common.slice(0, -1);
  const more = common.slice(found.known);
  if (more !== '') setText(text.slice(0, at) + more + text.slice(at), at + more.length);
  else if (found.names.length > 1) names.textContent = found.names.slice(0, 200).join('  ') + (found.names.length > 200 ? '  …' : '');
}

/** An entry that isn't complete goes on in the next line, and an empty line at the end ends it. */
async function submit() {
  const text = field.value;
  if (text.trim() === '') return;
  const isEnded = /\n[ \t]*$/.test(text);
  const goesOn = !isEnded && await ask('isIncomplete', text).catch(() => false);
  if (isBusy || field.value !== text) return;
  if (!goesOn) return enter(text.trimEnd());
  const indentation = text.slice(text.lastIndexOf('\n') + 1).match(/^ */)[0];
  setText(`${text}\n${indentation}${/[{(]$/.test(text.trimEnd()) ? '  ' : ''}`);
}

// Tab completes, but after Escape it goes to the next element, as in the playground.
let tabLeaves = false;
field.addEventListener('keydown', (event) => {
  if (event.isComposing) return;
  const leaves = tabLeaves;
  tabLeaves = event.key === 'Escape';
  const isPlain = !event.shiftKey && !event.ctrlKey && !event.metaKey && !event.altKey;
  const [before, after] = [field.value.slice(0, field.selectionStart), field.value.slice(field.selectionEnd)];
  const use = (action) => {
    event.preventDefault();
    action();
  };
  if (event.ctrlKey && event.key === 'c' && field.selectionStart === field.selectionEnd) use(() => (isBusy ? endProgram('Stopped') : setText('')));
  else if (event.ctrlKey && event.key === 'l') use(() => log.replaceChildren());
  else if (wantsInput) {
    if (event.key === 'Enter') use(() => sendInput(field.value));
    else if (event.ctrlKey && event.key === 'd') use(() => sendInput(null));
  } else if (isBusy) return;
  else if (event.key === 'Enter' && isPlain && after.trim() === '') use(submit);
  else if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) use(submit);
  else if (event.key === 'ArrowUp' && isPlain && !before.includes('\n')) use(() => browse(place - 1));
  else if (event.key === 'ArrowDown' && isPlain && !after.includes('\n')) use(() => browse(place + 1));
  else if (event.key === 'Tab' && isPlain && !leaves) use(() => (before.trim() === '' ? setText(`${before}  ${after}`, before.length + 2) : complete()));
  // The end of a block goes back to where the block has started.
  else if (event.key === '}' && /\n {2,}$/.test(before)) use(() => setText(`${before.slice(0, -2)}}${after}`, before.length - 1));
});
field.addEventListener('input', update);
field.addEventListener('scroll', () => {
  colors.scrollLeft = field.scrollLeft;
});
form.addEventListener('submit', (event) => {
  event.preventDefault();
  if (wantsInput) sendInput(field.value);
  else if (isBusy) endProgram('Stopped');
  else submit();
});
resetButton.addEventListener('click', async () => {
  if (isBusy) return;
  await ask('enter', ':reset').catch(() => {});
  log.replaceChildren();
  field.focus();
});

makeRunner();
update();
setBusy(true, 'Loading the compiler …');
try {
  await ask('ready');
  setBusy(false);
  resetButton.disabled = false;
} catch (error) {
  status.textContent = `The REPL doesn't work here: ${error.message}`;
}
