// Programs in links: the part after '#' has the text, compressed. Servers don't get to see that part.

const MOST = 500_000; // bytes

async function read(stream, most) {
  const parts = [];
  let size = 0;
  for (const reader = stream.getReader(); ; ) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.length;
    if (size > most) throw new Error('the program in the link is too large');
    parts.push(value);
  }
  return new Uint8Array(await new Blob(parts).arrayBuffer());
}

export async function toHash(source) {
  const bytes = await read(new Blob([source]).stream().pipeThrough(new CompressionStream('deflate-raw')), Infinity);
  let text = '';
  for (const byte of bytes) text += String.fromCharCode(byte);
  return `#code=${btoa(text).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')}`;
}

/** Returns null if there is no program in it. */
export async function fromHash(hash) {
  const found = hash.match(/^#code=([\w-]+)$/);
  if (!found) return null;
  const bytes = Uint8Array.from(atob(found[1].replaceAll('-', '+').replaceAll('_', '/')), (c) => c.charCodeAt(0));
  return new TextDecoder().decode(await read(new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate-raw')), MOST));
}
