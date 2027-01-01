// node --test: with a `jez` on the PATH, it also starts the language server in the way the extension does.

const assert = require('assert')
const { spawn, spawnSync } = require('child_process')
const { mkdtempSync, writeFileSync } = require('fs')
const { tmpdir } = require('os')
const { join } = require('path')
const test = require('node:test')
const { commandFor } = require('./command.js')
const { projectOf, placesIn, debugFor } = require('./places.js')

const windows = files => ({ platform: 'win32', environment: { Path: 'C:\\a;"C:\\Program Files\\jez\\bin";' }, exists: file => files.includes(file) })

test('finds the command', () => {
  assert.deepStrictEqual(commandFor('jez', ['lsp'], { platform: 'linux' }), { command: 'jez', args: ['lsp'] })
  const script = 'C:\\Program Files\\jez\\bin\\jez.cmd'
  const expected = { command: `"${script}"`, args: ['lsp'], options: { shell: true } }
  assert.deepStrictEqual(commandFor('jez', ['lsp'], windows([script])), expected)
  assert.deepStrictEqual(commandFor('C:\\Program Files\\jez\\bin\\jez', ['lsp'], windows([script])), expected)
  assert.deepStrictEqual(commandFor('jez', ['lsp'], windows(['C:\\a\\jez.exe'])), { command: 'C:\\a\\jez.exe', args: ['lsp'] })
  assert.throws(() => commandFor('jez', ['lsp'], windows([])), /there is no 'jez'/)
})

test('finds main and the tests', () => {
  const text = `import a
@test("a name")
// more
@simulated
fn first(): Unit = ()
fn other(): Unit = ()
@test fn zażółć(n: Int): Unit = ()
  fn main(): Unit = ()
fn main(): Unit = {
}`
  assert.deepStrictEqual(placesIn(text), [{ line: 1, test: 'first' }, { line: 6, test: 'zażółć' }, { line: 8 }])
  assert.deepStrictEqual(debugFor('a.jez', { test: 'first' }), { type: 'jez', request: 'launch', name: 'first', program: 'a.jez', test: 'first' })
  assert.deepStrictEqual(debugFor('a.jez'), { type: 'jez', request: 'launch', name: 'jez', program: 'a.jez' })
})

test('finds the project', () => {
  const project = join('/a', 'shop')
  const exists = file => file === join(project, 'project.jp')
  assert.strictEqual(projectOf(join(project, 'src', 'deep', 'main.jez'), exists), project)
  assert.strictEqual(projectOf(join('/a', 'main.jez'), exists), undefined)
})

const isInstalled = spawnSync('jez', ['version'], { shell: true }).status === 0

test('starts the language server', { skip: !isInstalled && 'there is no jez', timeout: 120000 }, async () => {
  const { command, args, options } = commandFor('jez', ['lsp'])
  const folder = mkdtempSync(join(tmpdir(), 'jez vscode '))
  // As VS Code writes it: file:///c%3A/Users/ann/main.jez
  const uri = 'file://' + `/${join(folder, 'main.jez').replace(/\\/g, '/').replace(/^\//, '').replace(/^[A-Z]:/, drive => drive.toLowerCase())}`.split('/').map(encodeURIComponent).join('/')
  writeFileSync(join(folder, 'main.jez'), '')
  const server = spawn(command, args, { ...options, cwd: folder })
  let received = Buffer.alloc(0), look = () => {}
  server.stdout.on('data', data => { received = Buffer.concat([received, data]); look() })
  const send = message => {
    const text = JSON.stringify({ jsonrpc: '2.0', ...message })
    server.stdin.write(`Content-Length: ${Buffer.byteLength(text)}\r\n\r\n${text}`)
  }
  const ended = new Promise(resolve => server.on('exit', resolve))
  const answer = pattern => new Promise((resolve, reject) => {
    look = () => { if (pattern.test(received.toString())) resolve(received.toString()) }
    ended.then(status => reject(new Error(`it ended with ${status}: ${received}`)))
    look()
  })
  send({ id: 1, method: 'initialize', params: { processId: process.pid, rootUri: null, capabilities: {} } })
  await answer(/"id":1/)
  send({ method: 'initialized', params: {} })
  send({ method: 'textDocument/didOpen', params: { textDocument: { uri, languageId: 'jez', version: 1, text: 'fn main(): Unit = print(żółw)\n' } } })
  assert.match(await answer(/publishDiagnostics.*żółw/s), /main\.jez/)
  send({ id: 2, method: 'shutdown' })
  await answer(/"id":2/)
  send({ method: 'exit' })
  assert.strictEqual(await ended, 0)
})
