import test from 'node:test'
import assert from 'node:assert/strict'
import { edit, wrap, append } from './editor.js'

test('paste normalizes CRLF and edits a full grapheme at a time', () => {
  const input = edit({ text: '' }, {}, '中文\r\n👨‍👩‍👧')
  assert.equal(input.pos, 4)
  const last = edit(input, { backspace: true })
  assert.equal(last.text, '中文\n')
  assert.equal(edit(last, { backspace: true }).text, '中文')
})
test('cursor travels between logical lines and clamps to the end', () => {
  const input = { text: 'abc\nz', pos: 3 }
  const next = edit(input, { downArrow: true })
  assert.equal(next.pos, 5)
  assert.equal(edit(next, { upArrow: true }).pos, 1)
  assert.equal(edit(input, { return: true }).text, 'abc\n\nz')
})
test('wrap handles wide characters and a cursor on the boundary', () => {
  assert.deepEqual(wrap('你好a', 4, 2), { lines: ['你好', '▏a'], row: 1, numbers: [1, null] })
})
test('log scroll stays anchored while new messages arrive', () => {
  const state = append({ lines: ['a', 'b', 'c'], offset: 1 }, ['d', 'e'], 2)
  assert.equal(state.offset, 3)
  assert.equal(append({ ...state, offset: 0 }, ['f'], 2).offset, 0)
  assert.equal(append(state, Array(1300).fill('x'), 2).lines.length, 1200)
})

import { mouseDecoder } from './mouse.js'
test('mouse reports survive fragmented input and ignore releases and pasted sequences', () => {
  const events = []
  const read = mouseDecoder((...event) => events.push(event))
  read('\x1b[<64;8')
  read('0;4M\x1b[<65;80;4M\x1b[<0;13;1M\x1b[<0;13;1m')
  read('\x1b[200~\x1b[<0;22;1M\x1b[201~')
  assert.deepEqual(events, [
    [64, 80, 4],
    [65, 80, 4],
    [0, 13, 1],
  ])
})

import { navigation } from './navigation.js'
test('toolbar pages keep the active tool visible and share click positions', () => {
  const tools = ['Watch', 'Trace', 'Eval', 'OuterWatch', 'LineWatch', 'Monitor'].map((name) => ({ name }))
  for (const [active] of tools.entries()) {
    const items = navigation(tools, active, 25)
    assert.ok(items.some((item) => item.label.trim() === tools[active].name))
    assert.ok(items.at(-1).end <= 26)
    assert.equal(items[0].x, 1)
    items.slice(1).forEach((item, i) => assert.equal(item.x, items[i].end))
  }
})

import { selectedText } from './editor.js'
test('drag selection uses display columns, including reverse drags over CJK', () => {
  assert.equal(selectedText(['甲乙', 'xyz'], { x: 1, y: 1 }, { x: 2, y: 0 }), '乙\nxy')
})
test('soft wraps do not advance script line numbers', () => {
  assert.deepEqual(wrap('abcde\nfoo', 4).numbers, [1, null, 2])
})
