// The page with the editor. `docs/src/components/Playground.astro` has its elements.

import { highlight } from './highlight.js';
import { fromHash, toHash } from './link.js';
import { makeSession } from './session.js';

const KEY = 'jez-playground';

const get = (name) => document.querySelector(`[data-jez="${name}"]`);
const [editor, colors, runButton, copyButton, chooser, notice, place] = ['editor', 'colors', 'run', 'copy', 'examples', 'notice', 'session'].map(get);

let isRunning = false;
const session = makeSession(place, {
  changed: (value) => {
    isRunning = value;
    runButton.textContent = value ? 'Stop' : 'Run';
  },
  goTo(line, column) {
    const before = editor.value.split('\n').slice(0, line - 1).join('\n').length + (line > 1 ? 1 : 0);
    // The compiler counts characters, and the page counts an emoji twice.
    const inLine = [...editor.value.slice(before).split('\n')[0]].slice(0, column - 1).join('').length;
    editor.focus();
    editor.setSelectionRange(before + inLine, before + inLine);
  },
});

function update() {
  highlight(colors, editor.value);
  try {
    sessionStorage.setItem(KEY, editor.value);
  } catch {
    // It only keeps the text when the page is loaded again.
  }
}

function setSource(source) {
  editor.value = source;
  editor.setSelectionRange(0, 0);
  editor.scrollTop = 0;
  update();
}

/** Like typing, so that it can be undone. */
function insert(text) {
  // Browsers have no other way to change a field and keep its undo.
  if (!document.execCommand('insertText', false, text)) {
    editor.setRangeText(text, editor.selectionStart, editor.selectionEnd, 'end');
    update();
  }
}

const run = () => session.run(editor.value);

editor.addEventListener('input', update);
editor.addEventListener('scroll', () => {
  colors.scrollTop = editor.scrollTop;
  colors.scrollLeft = editor.scrollLeft;
});

// Tab indents, but after Escape it goes to the next element, as everywhere else. Otherwise, nobody gets out with the keyboard.
let tabLeaves = false;
editor.addEventListener('keydown', (event) => {
  if (event.isComposing) return;
  if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) {
    event.preventDefault();
    run();
  } else if (event.key === 'Tab' && !event.shiftKey && !tabLeaves) {
    event.preventDefault();
    insert('  ');
  } else if (event.key === 'Enter' && !event.shiftKey && !event.altKey) {
    event.preventDefault();
    const before = editor.value.slice(0, editor.selectionStart);
    const indentation = before.slice(before.lastIndexOf('\n') + 1).match(/^ */)[0];
    insert(`\n${indentation}${/[{(]$/.test(before) ? '  ' : ''}`);
  }
  if (event.key === '}' && editor.selectionStart === editor.selectionEnd) {
    // The end of a block goes back to where the block has started.
    const before = editor.value.slice(0, editor.selectionStart);
    if (/(^|\n) {2,}$/.test(before)) editor.setSelectionRange(before.length - 2, before.length);
  }
  tabLeaves = event.key === 'Escape';
});

runButton.addEventListener('click', () => (isRunning ? session.stop() : run()));

let noticeTimer;
function tell(text) {
  clearTimeout(noticeTimer);
  notice.textContent = text;
  noticeTimer = setTimeout(() => {
    notice.textContent = '';
  }, 5000);
}

copyButton.addEventListener('click', async () => {
  try {
    const hash = await toHash(editor.value);
    history.replaceState(null, '', hash);
    await navigator.clipboard.writeText(location.href);
    tell('Copied. The link has the whole program in it.');
  } catch {
    tell('The address of this page is the link now.');
  }
});

const examples = await fetch(new URL('examples.json', import.meta.url)).then((answer) => answer.json());
for (const { title } of examples) chooser.append(new Option(title, title));
chooser.addEventListener('change', () => {
  const found = examples.find((example) => example.title === chooser.value);
  if (!found) return;
  session.stop();
  history.replaceState(null, '', location.pathname);
  setSource(found.source);
});

/** A program from a link waits for a click, because somebody else may have written it. */
async function open() {
  let source = null;
  try {
    source = await fromHash(location.hash);
  } catch {
    tell('The link is damaged, so its program is missing.');
  }
  try {
    source ??= sessionStorage.getItem(KEY);
  } catch {
    // The page may not store anything.
  }
  setSource(source ?? examples[0].source);
}
await open();
addEventListener('hashchange', () => {
  if (location.hash === '') return;
  session.stop();
  open();
});
for (const element of [editor, runButton, copyButton, chooser]) element.disabled = false;
session.getReady();
