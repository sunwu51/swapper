import test from 'node:test'
import assert from 'node:assert/strict'
import { menu, visibleParams } from './src/protocol.ts'
import { formatJsonRpcResponse } from './src/ws.ts'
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
    'mbean',
    'mbean_write',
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
      if (p.name.startsWith('ObjectName (exact')) draft[j].text = 'java.lang:type=Memory'
      if (p.name === 'Attribute or operation') draft[j].text = 'Verbose'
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

const mbeanIndex = menu.findIndex((a) => a.name === 'MBean')
const mbeanText = (data, query) =>
  formatJsonRpcResponse(
    { result: { structuredContent: { success: true, message: 'ok', data } } },
    { params: { name: 'mbean', arguments: { query } } },
  )
test('MBean sends only the fields of the selected action', () => {
  const draft = makeDraft(menu[mbeanIndex])
  draft[0].text = 'read'
  assert.match(prepare(mbeanIndex, draft).error, /^ObjectName is required/)
  draft[1].text = ' java.lang:type=Memory '
  draft[2].text = 'HeapMemoryUsage, Verbose,'
  const args = JSON.parse(prepare(mbeanIndex, draft).payload).params.arguments
  assert.equal(args.objectName, 'java.lang:type=Memory')
  assert.deepEqual(args.attributes, ['HeapMemoryUsage', 'Verbose'])
  draft[0].text = 'list'
  const list = JSON.parse(prepare(mbeanIndex, draft).payload).params.arguments
  assert.equal(list.query, 'java.lang:type=Memory')
  assert.ok(!('attributes' in list) && !('objectName' in list))
})
test('MBean results are readable text that fits one event', () => {
  const mbeans = Array.from({ length: 200 }, (_, i) => ({
    objectName: 'demo:type=Worker,name=worker-number-' + i,
    server: i ? 'platform' : 'jboss',
  }))
  const list = { matched: 500, domains: { demo: 499, 'java.lang': 1 }, mbeans }
  assert.match(mbeanText(list), /500 MBeans in 2 domains[^]*\ndemo {7}499\njava\.lang {2}1$/)
  const names = mbeanText(list, 'demo')
  assert.match(names, /number-0  \(jboss\)\n.*number-1\n/)
  const shown = names.split('\n').filter((line) => line.startsWith('demo:')).length
  assert.ok(shown > 50 && shown < 200)
  assert.ok(names.endsWith(`... ${500 - shown} more MBeans, narrow the request to see them`))

  const classPath = [{ name: 'ClassPath', value: 'a'.repeat(20000) }]
  assert.match(mbeanText({ matched: 1, mbeans: [{ objectName: 'demo:type=A', attributes: classPath }] }), /ClassPath {2}a+\.\.\.$/)

  const attributes = [
    { name: 'Usage', value: { used: 5, max: 9 } },
    { name: 'Ids', value: [1, 2] },
    { name: 'Threshold', error: 'UnsupportedOperationException' },
    { name: 'Empty' },
  ]
  assert.equal(
    mbeanText({ matched: 1, mbeans: [{ objectName: 'demo:type=A', attributes }] }),
    `[response] demo:type=A
  Usage
    used  5
    max   9
  Ids        [1, 2]
  Threshold  ! UnsupportedOperationException
  Empty      null`,
  )
})

test('MBeanWrite keeps values as typed and shows what changed', () => {
  const i = menu.findIndex((a) => a.name === 'MBeanWrite')
  const draft = makeDraft(menu[i])
  const args = () => JSON.parse(prepare(i, draft).payload).params.arguments
  assert.ok(prepare(i, draft).error)
  draft[1].text = 'demo:type=Cache'
  draft[2].text = 'Name'
  assert.equal(args().value, '', 'an empty text is a value')
  draft[3].text = ' 007 '
  assert.equal(args().value, ' 007 ')
  assert.ok(!('args' in args()))

  draft[0].text = 'invoke'
  assert.match(prepare(i, draft).error, /./)
  draft[3].text = ''
  assert.deepEqual(args().args, [])
  draft[3].text = '["a", 2]'
  draft[4].text = '["java.lang.String", "int"]'
  assert.deepEqual(args().args, ['a', 2])
  assert.deepEqual(args().signature, ['java.lang.String', 'int'])
  assert.ok(!('value' in args()))

  const text = (data) =>
    formatJsonRpcResponse({ result: { structuredContent: { success: true, data } } }, { params: { name: 'mbean_write' } })
  assert.equal(
    text({ objectName: 'demo:type=Cache', previous: 5, attribute: { name: 'Size', value: 10 } }),
    '[response] demo:type=Cache Size\n  before  5\n  now     10',
  )
  assert.equal(
    text({ objectName: 'demo:type=Cache', operation: 'void clear()', elapsedMs: 3, void: true }),
    '[response] demo:type=Cache\n  void clear() finished in 3ms',
  )
})
