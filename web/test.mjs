// Runs the samples of the documentation as the playground does: `node web/test.mjs [<folder> [<part of a path>]]`.
//
// The folder is the one that `web/build.mjs` has filled. Each sample must print what its page says. Samples that need
// files, a network, a database or other packages only have to say so. `DocsSuite` checks the same samples as programs
// for a computer.

import { globSync, readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { Worker, isMainThread, parentPort } from 'node:worker_threads';

import { canRun, isFile } from './page/sample.js';

const web = dirname(fileURLToPath(import.meta.url));
const built = resolve(process.argv[2] || join(web, 'target/playground'));
const wanted = process.argv[3] ?? '';
const LIMIT = 20000; // milliseconds for one sample

function blocksOf(page) {
  const blocks = [];
  const lines = page.split('\n');
  for (let i = 0; i < lines.length; i++) {
    const opening = lines[i].match(/^```(\w+)(.*)$/);
    if (!opening) continue;
    const start = i + 1;
    const code = [];
    for (i++; i < lines.length && lines[i] !== '```'; i++) code.push(`${lines[i]}\n`);
    blocks.push({ language: opening[1], title: opening[2].match(/\btitle="([^"]*)"/)?.[1] ?? '', code: code.join(''), line: start });
  }
  return blocks;
}

/** The programs to choose from. They only have to work. */
const examples = () =>
  globSync('examples/*.jez', { cwd: web }).sort().filter((file) => file.includes(wanted)).map((file) => ({ name: file, source: readFileSync(join(web, file), 'utf8'), title: '', isExample: true }));

function samples() {
  const docs = join(dirname(web), 'docs/src/content/docs');
  return globSync('**/*.{md,mdx}', { cwd: docs }).sort().filter((page) => page.includes(wanted) && !page.startsWith('api')).flatMap((page) => {
    const blocks = blocksOf(readFileSync(join(docs, page), 'utf8'));
    return blocks.flatMap((block, index) => {
      if (block.language !== 'jez' || isFile(block.title) || isFile(blocks[index - 1]?.title ?? '') || /^@test/m.test(block.code)) return [];
      const after = blocks[index + 1]?.language === 'text' ? blocks[index + 1] : undefined;
      const source = /^fn main\(/m.test(block.code) ? block.code : `fn main(): Unit = {\n${block.code}\n}\n`;
      return [{ name: `${page}:${block.line}`, source, title: block.title, hasButton: canRun(block.code, block.title), kind: after?.title, expected: after?.code ?? '' }];
    });
  });
}

/** Returns what is wrong, 'left out' or nothing. */
function judge(sample, { problem, status, output, leaked }) {
  const plain = (text) => text.replaceAll(/@[0-9a-f]{8}/g, '@#').replaceAll('main.jez:', 'test.jez:');
  if (sample.title.includes("Doesn't run yet")) return problem === undefined ? 'it compiles' : '';
  if (sample.isExample) return problem ?? (status === 0 ? '' : `status ${status}\n${output}`);
  if (problem !== undefined && /there is no package|has no '/.test(problem) && sample.kind !== 'Compiler error') return 'left out';
  if (sample.title.startsWith('Needs ')) return problem ?? '';
  if (sample.kind === 'Compiler error') return `${plain(problem ?? '')}\n` === sample.expected ? '' : `the compiler says:\n${problem}`;
  if (problem !== undefined) return problem;
  if (output.includes('the playground has no files')) return 'left out';
  const expected = ['Output', 'The program stops'].includes(sample.kind) ? sample.expected : '';
  if (status !== (sample.kind === 'The program stops' ? 1 : 0)) return `status ${status}\n${output}`;
  // One is what the runtime in C collects the output in. It also keeps zones and some room for groups.
  const kept = /Zone\(|toDataset/.test(sample.source) ? 11 : 1;
  if (status === 0 && leaked > kept) return `${leaked - kept} objects not freed`;
  return plain(output) === plain(expected) ? '' : `it prints:\n${output}instead of:\n${expected}`;
}

async function main() {
  const all = [...examples(), ...samples()];
  let buttons = 0;
  let [next, failed, leftOut] = [0, 0, 0];
  const slow = [];
  const runAll = () => new Promise((done) => {
    let worker, timer, sample;
    const give = () => {
      sample = all[next++];
      if (sample === undefined) return worker.terminate().then(done);
      timer = setTimeout(() => {
        report('it takes too long');
        worker.terminate();
        begin();
      }, LIMIT);
      worker.postMessage(sample.source);
    };
    const report = (problem) => {
      if (sample.hasButton) buttons++;
      if (problem === 'left out' && !sample.hasButton) leftOut++;
      else if (problem !== '') {
        failed++;
        console.log(`==> ${sample.name}: ${problem === 'left out' ? 'it has a button, but needs a computer' : problem}\n`);
      }
    };
    const begin = () => {
      worker = new Worker(fileURLToPath(import.meta.url), { argv: process.argv.slice(2) });
      worker.on('message', (result) => {
        clearTimeout(timer);
        if (result !== 'ready') {
          slow.push([result.compiling + result.running, `${sample.name} ${Math.round(result.compiling)} + ${Math.round(result.running)} ms`]);
          report(judge(sample, result));
        }
        give();
      });
      worker.on('error', (error) => {
        clearTimeout(timer);
        report(`the playground fails: ${error.stack}`);
        begin();
      });
    };
    begin();
  });
  await Promise.all([runAll(), runAll(), runAll()]);
  slow.sort((a, b) => b[0] - a[0]);
  console.log(`slowest: ${slow.slice(0, 5).map((one) => one[1]).join(', ')}`);
  console.log(`${all.length - failed - leftOut} samples passed, ${failed} failed, ${leftOut} need a computer, ${buttons} have a button`);
  process.exitCode = failed > 0 || all.length === 0 ? 1 : 0;
}

async function work() {
  const { run } = await import(pathToFileURL(join(built, 'runtime.js')));
  const compiler = await import(pathToFileURL(join(built, 'compiler.js')));
  compiler.start(JSON.parse(readFileSync(join(built, 'library.json'), 'utf8')));
  const wasm = new WebAssembly.Module(readFileSync(join(built, 'runtime.wasm')));
  parentPort.on('message', async (source) => {
    const start = performance.now();
    let result;
    try {
      result = compiler.compile(source);
    } catch (error) {
      result = { problem: `the compiler fails: ${String(error.stack ?? error).split('\n').slice(0, 8).join('\n')}` };
    }
    const compiling = performance.now() - start;
    if (result.problem !== undefined) return parentPort.postMessage({ problem: result.problem, compiling, running: 0 });
    const output = { 1: [], 2: [] };
    let leaked = 0;
    const status = await run(wasm, result.code, { write: (stream, bytes) => output[stream].push(bytes), line: async () => null, end: (count) => { leaked = count; } });
    parentPort.postMessage({ status, leaked, output: Buffer.concat([...output[1], ...output[2]]).toString(), compiling, running: performance.now() - start - compiling });
  });
  parentPort.postMessage('ready');
}

if (isMainThread) await main();
else await work();
