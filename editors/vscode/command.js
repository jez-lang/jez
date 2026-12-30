// Finds the `jez` command, and tells how to start it. Nothing here needs VS Code, so `command.test.js` can try it.

const { existsSync } = require('fs')
const path = require('path')

// On Windows the command is `jez.exe`, or `jez.cmd` in the archive for all systems. That is a script. Only `cmd.exe` can start one, and it takes the whole line as text.
function commandFor(name, args, { platform = process.platform, environment = process.env, exists = existsSync } = {}) {
  if (platform !== 'win32') return { command: name, args }
  const { join, isAbsolute, extname, delimiter } = path.win32
  const variable = Object.keys(environment).find(key => key.toUpperCase() === 'PATH')
  const folders = isAbsolute(name) || /[\\/]/.test(name) ? [''] : (environment[variable] ?? '').split(delimiter).filter(folder => folder).map(folder => folder.replace(/"/g, ''))
  const endings = extname(name) ? [''] : ['.exe', '.cmd', '.bat']
  const found = folders.flatMap(folder => endings.map(ending => join(folder, name + ending))).find(exists)
  if (!found) throw new Error(`there is no '${name}'`)
  // The text can't have quotes, because names of files can't.
  return /\.exe$/i.test(found) ? { command: found, args } : { command: `"${found}"`, args, options: { shell: true } }
}

module.exports = { commandFor }
