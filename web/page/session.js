// A place on a page that runs programs and shows what they print. The playground has one, and each sample that is run.

const POSITION = /\bmain\.jez:(\d+):(\d+)/g;

/**
 * Adds the output to `place`. `changed(isRunning)` is called when a program starts and ends, and `goTo(line, column)`
 * when somebody clicks a position in a message, if it is there.
 */
export function makeSession(place, { changed, goTo }) {
  let worker = null;
  let isRunning = false;
  let started = 0;

  place.classList.add('jez-session');
  place.innerHTML = `
    <p class="jez-status" role="status"></p>
    <pre class="jez-output" tabindex="0" role="region" aria-label="Output" hidden></pre>
    <form class="jez-input" hidden>
      <input type="text" aria-label="Input of the program" autocomplete="off" autocapitalize="off" spellcheck="false">
      <button type="submit">Send</button>
      <button type="button">End of input</button>
    </form>`;
  const [status, output, form] = place.children;
  const [field, , end] = form.children;

  function say(text) {
    status.textContent = text;
  }

  /** Programs of others can print anything, so this is never HTML. */
  function show(text, isError) {
    output.hidden = false;
    const isAtEnd = output.scrollHeight - output.scrollTop - output.clientHeight < 40;
    const part = document.createElement('span');
    if (isError) part.className = 'jez-error';
    let done = 0;
    if (isError && goTo) {
      for (const match of text.matchAll(POSITION)) {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'jez-position';
        button.textContent = match[0];
        button.addEventListener('click', () => goTo(Number(match[1]), Number(match[2])));
        part.append(text.slice(done, match.index), button);
        done = match.index + match[0].length;
      }
    }
    part.append(text.slice(done));
    output.append(part);
    if (isAtEnd) output.scrollTop = output.scrollHeight;
  }

  function setRunning(value) {
    isRunning = value;
    if (!value) form.hidden = true;
    changed(value);
  }

  function endWorker() {
    worker?.terminate();
    worker = null;
  }

  function fail(text) {
    endWorker();
    say(text);
    setRunning(false);
  }

  const handlers = {
    ready: () => {
      if (isRunning) say('Compiling …');
    },
    failed: ({ text }) => fail(`The playground doesn't work here: ${text}`),
    problem: ({ text }) => {
      show(`${text}\n`, true);
      say('The program has mistakes');
      setRunning(false);
    },
    running: () => {
      started = performance.now();
      say('Running …');
    },
    output: ({ text, isError }) => show(text, isError),
    full: () => fail('Stopped, because the program prints too much for the playground'),
    input: () => {
      form.hidden = false;
      field.focus();
    },
    ended: ({ status: result }) => {
      const time = performance.now() - started;
      const shown = time < 1000 ? `${Math.round(time)} ms` : `${(time / 1000).toFixed(1)} s`;
      say(result === 0 ? `Finished in ${shown}` : `Ended with status ${result} after ${shown}`);
      setRunning(false);
    },
  };

  function getReady() {
    if (worker !== null) return;
    worker = new Worker(new URL('worker.js', import.meta.url), { type: 'module' });
    worker.onmessage = ({ data }) => handlers[data.kind](data);
    worker.onerror = (event) => {
      event.preventDefault();
      fail(`The playground doesn't work here${event.message ? `: ${event.message}` : ''}`);
    };
  }

  function send(line) {
    form.hidden = true;
    if (line !== null) show(`${line}\n`, false);
    worker?.postMessage({ line });
  }
  form.addEventListener('submit', (event) => {
    event.preventDefault();
    send(field.value);
    field.value = '';
  });
  end.addEventListener('click', () => send(null));

  return {
    /** Loads the compiler, so that the first program starts sooner. */
    getReady,
    run(source) {
      if (isRunning) endWorker();
      getReady();
      output.textContent = '';
      output.hidden = true;
      form.hidden = true;
      say('Loading the compiler …');
      setRunning(true);
      worker.postMessage({ source });
    },
    stop() {
      // This also ends a loop that never does.
      if (isRunning) fail('Stopped');
    },
  };
}
