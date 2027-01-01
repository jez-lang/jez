// Builds what the playground needs: `node web/build.mjs <folder>`.
//
// - compiler.js: the compiler, which Scala.js makes of its source
// - library.json: the files of the library in jez
// - runtime.wasm: the part of the library in C, as WebAssembly
// - examples.json: the programs in `web/examples`
// - the scripts and the styles in `web/page`
//
// It needs sbt, and clang with `wasm-ld` of LLVM. The one of Rust does too, which `CLANG` and `WASM_LD` can name.

import { execFileSync, spawnSync } from 'node:child_process';
import { copyFileSync, existsSync, globSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { availableParallelism, homedir, tmpdir } from 'node:os';
import { dirname, join, relative, resolve } from 'node:path';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const web = dirname(fileURLToPath(import.meta.url));
const root = dirname(web);
const library = join(root, 'src/main/resources/jez');
const target = resolve(process.argv[2] || join(web, 'target/playground'));
const only = process.argv[3];

// The same order as in `Clang.scala`, without what needs files, processes, the network or a database.
const runtime = [
  'native/jez.h', 'native/jez-json.h',
  'characters.c', 'rapidhash.c', 'decimals.c', 'runtime.c', 'exact.c', 'tests.c', 'futures.c', 'bytes.c', 'json.c', 'json/tools.c',
  'deflate.c', 'yaml/parser.c', 'yaml/convert.c', 'yaml/write.c', 'yaml/yaml.c', 'hocon/parser.c', 'hocon/resolver.c',
  'hocon/write.c', 'hocon/hocon.c', 'input.c', 'csv.c', 'math.c', 'random.c', 'time/clock.c', 'keep.c', 'http/messages.c', 'http/two.c', 'http/sockets.c',
];

function works(command) {
  return spawnSync(command, ['--version']).status === 0;
}

function findLinker() {
  const names = [process.env.WASM_LD, 'wasm-ld', ...Array.from({ length: 20 }, (_, i) => `wasm-ld-${40 - i}`), ...globSync(join(homedir(), '.rustup/toolchains/*/lib/rustlib/*/bin/gcc-ld/wasm-ld')).sort().reverse()];
  const found = names.find((name) => name && works(name));
  if (!found) throw new Error('there is no wasm-ld, which is a part of LLVM. WASM_LD can say where it is');
  return found;
}

function compileAll(clang, options, files, folder) {
  let next = 0;
  const work = async () => {
    while (next < files.length) {
      const [file, more] = files[next++];
      await new Promise((done, failed) => {
        const process = spawn(clang, [...options, ...more, '-c', file, '-o', join(folder, `${next}-${files.length}.o`)], { stdio: 'inherit', cwd: folder });
        process.on('error', failed);
        process.on('exit', (status) => (status === 0 ? done() : failed(new Error(`clang failed for ${file}`))));
      });
    }
  };
  // All have to end before their folder goes away.
  return Promise.allSettled(Array.from({ length: Math.min(8, availableParallelism()) }, work)).then((all) => {
    for (const one of all) if (one.status === 'rejected') throw one.reason;
  });
}

async function buildRuntime() {
  const clang = process.env.CLANG ?? 'clang';
  const folder = mkdtempSync(join(tmpdir(), 'jez-web-'));
  try {
    const headers = join(folder, 'include');
    for (const name of ['assert', 'errno', 'fcntl', 'fenv', 'inttypes', 'malloc', 'math', 'pthread', 'sched', 'setjmp', 'stdio', 'stdlib', 'string', 'strings', 'time', 'unistd', 'sys/random']) {
      mkdirSync(dirname(join(headers, name)), { recursive: true });
      writeFileSync(join(headers, `${name}.h`), '#include "libc.h"\n');
    }
    const code = runtime.map((file) => readFileSync(join(library, file), 'utf8').replaceAll(/#include "jez[a-z-]*\.h"\n/g, '')).join('');
    writeFileSync(join(folder, 'program.c'), code + readFileSync(join(web, 'libc/web.c'), 'utf8'));
    mkdirSync(join(folder, 'source'));
    copyFileSync(join(library, 'time/zones.bin'), join(folder, 'source/zones.bin'));
    copyFileSync(join(library, 'text/unicode.h'), join(folder, 'source/unicode.h'));
    copyFileSync(join(library, 'text/unicode.c'), join(folder, 'unicode.c'));
    copyFileSync(join(library, 'vector.c'), join(folder, 'source/vector.c'));
    const exact = globSync(join(library, 'core-math/*/*.c')).sort();
    const vector = ['sqrt', 'exp', 'tanh', 'log', 'sin', 'cos'];
    const files = [
      [join(web, 'libc/libc.c'), ['-fno-builtin']],
      [join(folder, 'program.c'), []],
      [join(library, 'time/zones.c'), []],
      [join(folder, 'unicode.c'), []],
      [join(library, 'matrix.c'), []],
      ...exact.map((file) => [file, []]),
      ...vector.map((name) => [join(folder, 'source/vector.c'), [`-DFUNCTION=${name}`]]),
    ];
    const options = ['--target=wasm32-unknown-unknown', '-O2', '-nostdlibinc', '-ffp-contract=on', '-fno-math-errno', '-ffunction-sections', '-fdata-sections', '-mbulk-memory', '-mnontrapping-fptoint', '-msign-ext', '-mexception-handling', '-mllvm', '-wasm-enable-sjlj', '-w', `-I${join(web, 'libc')}`, `-I${headers}`, '-DJEZ_WEB', '-Werror=implicit-function-declaration', '-Werror=incompatible-pointer-types'];
    await compileAll(clang, options, files, folder);
    const objects = readdirSync(folder).filter((name) => name.endsWith('.o')).map((name) => join(folder, name));
    execFileSync(findLinker(), ['--no-entry', '--error-limit=0', '--export-all', '--strip-all', '-O2', '--gc-sections', '-z', 'stack-size=1048576', '--max-memory=2147418112', '-o', join(target, 'runtime.wasm'), ...objects], { stdio: 'inherit' });
  } finally {
    rmSync(folder, { recursive: true });
  }
}

function buildLibrary() {
  const files = globSync('**/*.{jez,txt}', { cwd: library }).sort();
  const all = Object.fromEntries(files.map((file) => [file.replaceAll('\\', '/'), readFileSync(join(library, file), 'utf8')]));
  writeFileSync(join(target, 'library.json'), JSON.stringify(all));
}

function buildCompiler() {
  execFileSync('sbt', [...(process.env.CI ? [] : ['--client']), 'fullLinkJS'], { cwd: web, stdio: 'inherit' });
  const made = globSync(join(web, 'target/**/jez-web-opt/main.js'));
  const newest = made.sort((a, b) => statSync(b).mtimeMs - statSync(a).mtimeMs)[0];
  // Browsers don't know modules of CommonJS.
  const code = readFileSync(newest, 'utf8').replace(/\n\/\/# sourceMappingURL=.*\s*$/, '\n');
  writeFileSync(join(target, 'compiler.js'), `// The compiler of jez. The code of others in it: https://github.com/jez-lang/jez/blob/main/THIRD-PARTY.md\nconst exports = {};\n${code}\nexport const { start, compile, repl } = exports;\n`);
}

/** The first line of each example is a comment with its title. */
function buildExamples() {
  const all = globSync('*.jez', { cwd: join(web, 'examples') }).sort().map((file) => {
    const source = readFileSync(join(web, 'examples', file), 'utf8');
    return { title: source.split('\n')[0].replace('// ', ''), source };
  });
  writeFileSync(join(target, 'examples.json'), JSON.stringify(all));
}

mkdirSync(target, { recursive: true });
if (!only || only === 'runtime') await buildRuntime();
if (!only || only === 'library') buildLibrary();
if (!only || only === 'compiler') buildCompiler();
buildExamples();
for (const file of globSync(join(web, 'page/*.{js,css}'))) copyFileSync(file, join(target, relative(join(web, 'page'), file)));
