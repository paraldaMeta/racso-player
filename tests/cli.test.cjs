const { test } = require('node:test')
const assert = require('node:assert/strict')
const { spawnSync } = require('node:child_process')
const { mkdtempSync } = require('node:fs')
const home = mkdtempSync(require('node:os').tmpdir() + '/racso-test-')
function run(...args) {
  return spawnSync(process.execPath, ['racso.cjs', ...args], {
    encoding: 'utf8', env: {...process.env, HOME: home}, timeout: 5000
  })
}
test('help works offline', () => {
  const result = run('help')
  assert.equal(result.status, 0)
  assert.match(result.stdout, /snapshot/)
})
for (const args of [['status'], ['click','-1'], ['eval','1+1']]) {
  test('rejects ' + args.join(' ') + ' without a session', () => {
    const result = run(...args,'--json')
    assert.notEqual(result.status, 0)
    assert.equal(JSON.parse(result.stdout).ok, false)
  })
}
