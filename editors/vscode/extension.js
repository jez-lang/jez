// Starts `jez lsp`, which is a part of the compiler.

const { commands, env, Uri, window, workspace } = require('vscode')
const { LanguageClient } = require('vscode-languageclient/node')
const { commandFor } = require('./command.js')

let client

async function start() {
  const name = workspace.getConfiguration('jez').get('path') || 'jez'
  let command
  try {
    command = commandFor(name, ['lsp'])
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

async function activate(context) {
  // The command can come from the folder's own settings, so it needs trust.
  const trusted = () => { if (!client) return start() }
  context.subscriptions.push(
    commands.registerCommand('jez.restart', () => workspace.isTrusted ? restart() : undefined),
    workspace.onDidChangeConfiguration(event => { if (workspace.isTrusted && event.affectsConfiguration('jez.path')) restart() }),
    workspace.onDidGrantWorkspaceTrust(trusted),
  )
  if (workspace.isTrusted) await trusted()
}

module.exports = { activate, deactivate: stop }
