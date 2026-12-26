// Starts `jez lsp`, which is a part of the compiler.

const { commands, window, workspace } = require('vscode')
const { LanguageClient } = require('vscode-languageclient/node')

let client

function start() {
  const command = workspace.getConfiguration('jez').get('path') || 'jez'
  client = new LanguageClient(
    'jez',
    'jez',
    { command, args: ['lsp'] },
    {
      documentSelector: [{ scheme: 'file', language: 'jez' }, { scheme: 'file', pattern: '**/project.jp' }],
      synchronize: { fileEvents: workspace.createFileSystemWatcher('**/{*.jez,project.jp,project.lock}') },
    },
  )
  return client.start().catch(error => {
    window.showErrorMessage(`The jez command could not start. Install it, or write its path into the setting 'jez.path'. (${error.message ?? error})`)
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
    workspace.onDidChangeConfiguration(event => { if (client && event.affectsConfiguration('jez.path')) restart() }),
    workspace.onDidGrantWorkspaceTrust(trusted),
  )
  if (workspace.isTrusted) await trusted()
}

module.exports = { activate, deactivate: stop }
