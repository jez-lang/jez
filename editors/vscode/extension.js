// Starts `jez lsp` and `jez debug --adapter`, which are parts of the compiler.

const { CodeLens, commands, debug, DebugAdapterExecutable, env, EventEmitter, languages, Range, Task, tasks, TaskScope, ShellExecution, ProcessExecution, Uri, window, workspace } = require('vscode')
const { LanguageClient } = require('vscode-languageclient/node')
const { commandFor } = require('./command.js')
const { projectOf, placesIn, debugFor } = require('./places.js')

let client

const nameOf = () => workspace.getConfiguration('jez').get('path') || 'jez'
const folderOf = uri => projectOf(uri.fsPath) ?? Uri.joinPath(uri, '..').fsPath

async function start() {
  let command
  try {
    command = commandFor(nameOf(), ['lsp'])
  } catch (error) {
    return explain(error)
  }
  client = new LanguageClient(
    'jez',
    'jez',
    command,
    {
      documentSelector: [{ scheme: 'file', language: 'jez' }, { scheme: 'file', pattern: '**/project.jp' }],
      synchronize: { fileEvents: workspace.createFileSystemWatcher('**/{*.jez,project.jp,project.lock}') },
    },
  )
  return client.start().catch(explain)
}

function explain(error) {
  const install = 'How to install it', settings = 'Settings'
  // Nobody has to answer, so nothing waits for this.
  window.showErrorMessage(`The jez command could not start. Install it, or write its path into the setting 'jez.path'. (${error.message ?? error})`, install, settings).then(answer => {
    if (answer === install) env.openExternal(Uri.parse('https://jez-lang.github.io/jez/start/first-program/'))
    if (answer === settings) commands.executeCommand('workbench.action.openSettings', 'jez.path')
  })
}

async function stop() {
  const old = client
  client = undefined
  if (old && old.needsStop()) await old.stop()
}

async function restart() {
  await stop()
  await start()
}

// Without an argument, a command is for the file in front.
const fileOf = uri => uri ?? window.activeTextEditor?.document.uri

async function saved(uri) {
  const document = workspace.textDocuments.find(one => one.uri.toString() === uri.toString())
  return !document?.isDirty || document.save()
}

async function runFile(uri, test) {
  const file = fileOf(uri)
  if (!workspace.isTrusted || !file || !await saved(file)) return
  // Outside of a project, a test only has its file as a name.
  const args = !test ? ['run', file.fsPath] : ['test', projectOf(file.fsPath) ? test : file.fsPath]
  let found
  try {
    found = commandFor(nameOf(), args)
  } catch (error) {
    return explain(error)
  }
  const options = { cwd: folderOf(file) }
  const execution = found.options?.shell ? new ShellExecution(found.command, args, options) : new ProcessExecution(found.command, args, options)
  const scope = workspace.getWorkspaceFolder(file) ?? TaskScope.Workspace
  return tasks.executeTask(new Task({ type: 'jez' }, scope, test ?? 'run', 'jez', execution))
}

async function debugFile(uri, test) {
  const file = fileOf(uri)
  if (workspace.isTrusted && file && await saved(file)) return debug.startDebugging(workspace.getWorkspaceFolder(file), debugFor(file.fsPath, { test }))
}

const changed = new EventEmitter()
const links = {
  onDidChangeCodeLenses: changed.event,
  provideCodeLenses(document) {
    if (!workspace.getConfiguration('jez').get('links')) return []
    return placesIn(document.getText()).flatMap(({ line, test }) => {
      const range = new Range(line, 0, line, 0), args = [document.uri, test]
      return [new CodeLens(range, { title: 'Run', command: 'jez.run', arguments: args }), new CodeLens(range, { title: 'Debug', command: 'jez.debug', arguments: args })]
    })
  },
}

const debugging = {
  // F5 without a `launch.json` sends an empty one.
  resolveDebugConfiguration(folder, wanted) {
    if (wanted.type) return wanted
    const document = window.activeTextEditor?.document
    return document?.languageId === 'jez' ? debugFor(document.uri.fsPath) : undefined
  },
  createDebugAdapterDescriptor(session) {
    const { program } = session.configuration
    const cwd = program ? folderOf(Uri.file(program)) : session.workspaceFolder?.uri.fsPath
    const { command, args, options } = commandFor(nameOf(), ['debug', '--adapter'])
    // VS Code starts this without a shell, so a script needs `cmd.exe`, which takes the quotes around the whole line away.
    return options?.shell ? new DebugAdapterExecutable(process.env.ComSpec ?? 'cmd.exe', ['/d', '/s', '/c', command.replace(/"/g, ''), ...args], { cwd }) : new DebugAdapterExecutable(command, args, { cwd })
  },
}

async function activate(context) {
  // The command can come from the folder's own settings, so it needs trust.
  const trusted = () => { if (!client) return start() }
  context.subscriptions.push(
    commands.registerCommand('jez.restart', () => workspace.isTrusted ? restart() : undefined),
    // Menus send more behind the file, which isn't the name of a test.
    commands.registerCommand('jez.run', (uri, test) => runFile(uri, typeof test === 'string' ? test : undefined)),
    commands.registerCommand('jez.debug', (uri, test) => debugFile(uri, typeof test === 'string' ? test : undefined)),
    languages.registerCodeLensProvider({ scheme: 'file', language: 'jez' }, links),
    debug.registerDebugConfigurationProvider('jez', debugging),
    debug.registerDebugAdapterDescriptorFactory('jez', debugging),
    workspace.onDidChangeConfiguration(event => { if (event.affectsConfiguration('jez.links')) changed.fire() }),
    workspace.onDidChangeConfiguration(event => { if (workspace.isTrusted && event.affectsConfiguration('jez.path')) restart() }),
    workspace.onDidGrantWorkspaceTrust(trusted),
  )
  if (workspace.isTrusted) await trusted()
}

module.exports = { activate, deactivate: stop }
