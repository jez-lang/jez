// Colors for the editor. The documentation uses the grammar of the editors, which needs a library of its own. This only
// knows the words of the language, and it is fast enough for each key.

const KEYWORDS = new Set(
  'case class else enum extends extension false fn for if import infix match mt object override private record repeat super this trait true type vl weak while yield'.split(' '),
);

// Comments, texts, annotations, numbers and names. A text that doesn't end yet goes until the end of its line.
const TOKENS = /(\/\/.*|\/\*[^]*?(?:\*\/|$))|("""[^]*?(?:"""|$)|"(?:\\.|[^"\\\n])*"?|'(?:\\.|[^'\\\n])')|(@\w+)|(\b\d[\w]*(?:\.\d\w*)?)|(\b[A-Za-z_]\w*\b)/g;

/** Fills an element with the source in colors. */
export function highlight(element, source) {
  const parts = [];
  let done = 0;
  for (const match of source.matchAll(TOKENS)) {
    const [text, comment, string, annotation, number, name] = match;
    const kind = comment ? 'comment' : string ? 'text' : annotation ? 'annotation' : number ? 'number' : KEYWORDS.has(name) ? 'keyword' : /^[A-Z]/.test(name) ? 'type' : null;
    if (kind === null) continue;
    const part = document.createElement('span');
    part.className = `jez-${kind}`;
    part.textContent = text;
    parts.push(source.slice(done, match.index), part);
    done = match.index + text.length;
  }
  // An empty last line has no height without the space.
  parts.push(`${source.slice(done)} `);
  element.replaceChildren(...parts);
}
