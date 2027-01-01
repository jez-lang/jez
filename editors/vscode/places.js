// Finds what a file can start: its `fn main` and its tests. Nothing here needs VS Code, so `command.test.js` can try it.

const { existsSync } = require('fs')
const { dirname, join } = require('path')

// The folder of the project that a file belongs to, if there is one.
function projectOf(file, exists = existsSync) {
  for (let folder = dirname(file); ; folder = dirname(folder)) {
    if (exists(join(folder, 'project.jp'))) return folder
    if (folder === dirname(folder)) return undefined
  }
}

function placesIn(text) {
  const places = []
  let test = -1
  text.split('\n').forEach((line, index) => {
    if (/^@test\b/.test(line)) test = index
    const name = /^(?:@.*\s)?(?:private\s+)?fn\s+([\p{L}_][\p{L}\p{N}_]*)/u.exec(line)?.[1]
    if (name && test >= 0) places.push({ line: test, test: name })
    else if (name === 'main') places.push({ line: index })
    // Comments and other annotations can stand between both.
    if (name || !/^(@|\/\/|\s|$)/.test(line)) test = -1
  })
  return places
}

// What the debugger gets for one of them.
const debugFor = (file, { test } = {}) => ({ type: 'jez', request: 'launch', name: test ?? 'jez', program: file, ...(test && { test }) })

module.exports = { projectOf, placesIn, debugFor }
