'use strict'

// Only a change of display affects menu state during a window move.
function displayTracker(initial, refresh) {
  let current = initial
  return id => {
    if (id === current) return
    current = id
    refresh()
  }
}

function shortcut(input, bar, fullscreen, htmlFullscreen) {
  if (input.type !== 'keyDown' || input.control || input.alt || input.shift) return
  if (input.meta) return input.code
  if (input.key === 'Escape') {
    if (bar) return 'CloseBar'
    if (fullscreen && !htmlFullscreen) return 'ExitFullscreen'
  }
}

function projectMatches(status, dir, real) {
  return status.split(/\r?\n/).some(line => /^open:\s/.test(line) &&
    [dir, real].some(p => p && [p, p + '/.threert/build'].some(s => line.trimEnd().endsWith(' ' + s))))
}

function frameCount(result) {
  const n = Number(result.match(/(?:^|\s)(\d+) frames accumulated/)?.[1])
  return Number.isSafeInteger(n) ? n : 0
}

module.exports = {displayTracker, shortcut, projectMatches, frameCount}
