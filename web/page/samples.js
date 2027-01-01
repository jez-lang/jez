// Gives the samples in the documentation a button that runs them. The compiler is only loaded with the first click.

import { toHash } from './link.js';
import { canRun, isFile, wholeProgram } from './sample.js';
import { makeSession } from './session.js';

const blocks = [...document.querySelectorAll('.expressive-code figure')].map((figure) => ({
  figure,
  language: figure.querySelector('pre')?.dataset.language,
  title: figure.querySelector('figcaption .title')?.textContent ?? '',
  // The button that copies has the text as it is, with another character for the end of a line.
  code: figure.querySelector('.copy button')?.dataset.code?.replaceAll('\u007f', '\n'),
}));

blocks.forEach(({ figure, language, title, code }, index) => {
  if (language !== 'jez' || code === undefined || !canRun(code, title) || isFile(blocks[index - 1]?.title ?? '')) return;
  const source = wholeProgram(code);
  const bar = document.createElement('div');
  bar.className = 'jez-bar not-content';
  const button = document.createElement('button');
  button.type = 'button';
  button.textContent = 'Run';
  const link = document.createElement('a');
  link.textContent = 'Edit in the playground';
  link.href = new URL('../playground/', import.meta.url).href;
  toHash(source).then((hash) => {
    link.href += hash;
  }, () => {});
  bar.append(button, link);

  let session = null;
  let isRunning = false;
  button.addEventListener('click', () => {
    if (session === null) {
      const place = document.createElement('div');
      bar.after(place);
      place.classList.add('not-content');
      session = makeSession(place, {
        changed: (value) => {
          isRunning = value;
          button.textContent = value ? 'Stop' : 'Run';
        },
      });
    }
    if (isRunning) session.stop();
    else session.run(source);
  });
  figure.closest('.expressive-code').after(bar);
});
