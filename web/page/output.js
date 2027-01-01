// What a program prints, on its way from a worker to the page.

/** The characters that a program can print. More would only fill the memory of the page. */
const MOST = 1_000_000;
const PAUSE = 50; // milliseconds between two messages with output

/** Collects what a program prints, because a message for each line would be slow. */
export function makeOutput() {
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
