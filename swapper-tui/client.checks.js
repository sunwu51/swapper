import test from 'node:test'
import assert from 'node:assert/strict'
import { menu, visibleParams } from './src/protocol.ts'
import { makeDraft, cycle, values, prepare, options } from './client.js'

test('all Swapper actions produce a request using their original protocol', () => {
  const names = [
    'watch',
    'outer_watch',
    'trace',
    'line_watch',
    'monitor',
    'change_body',
    'change_result',
    'decompile',
    'find_subclasses',
    'eval',
    'exec',
    'groovy_library',
    'kotlin_plugin',
    'reset',
  ]
  assert.equal(menu.length, names.length)
  for (const [i, tool] of menu.entries()) {
    const draft = makeDraft(tool)
    tool.params.forEach((p, j) => {
      if (p.name.includes('#')) draft[j].text = 'demo.Example#run'
      if (p.name === 'Source line') draft[j].text = '12'
      if (p.name === 'ClassName') draft[j].text = 'demo.Example'
      if (p.name === 'Body') draft[j].text = 'return 42'
    })
    const result = prepare(i, draft)
    assert.ok(result.payload, tool.name + ' ' + result.error)
    assert.equal(JSON.parse(result.payload).params.name, names[i])
  }
})
test('Kotlin changes the Exec template and exposes library validation', () => {
  const i = menu.findIndex((a) => a.name === 'Exec')
  const java = makeDraft(menu[i])
  const kt = cycle(i, java, 2, 1)
  assert.match(kt[0].text, /fun exec/)
  kt[3].text = 'bad'
  assert.equal(prepare(i, kt).bad, 3)
  kt[0].text = 'custom'
  const back = cycle(i, kt, 2, -1)
  assert.equal(back[0].text, 'custom')
  assert.equal(visibleParams(i, values(back)).length, 3)
  assert.ok(prepare(i, back).payload)
})
test('legacy CLI options and positional URL', () => {
  assert.deepEqual(options(['--host', 'demo', '--ws_port', '9000', '--connect', 'false']), {
    enabled: false,
    url: 'http://demo:9000',
  })
  assert.equal(options(['http://localhost:18001']).url, 'http://localhost:18001')
})
