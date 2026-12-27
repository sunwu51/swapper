import width from 'string-width'

const segmenter = new Intl.Segmenter(undefined, { granularity: 'grapheme' })
const cells = (s) => Array.from(segmenter.segment(s), (g) => g.segment)
export const clean = (s) =>
  s
    .replace(/\r\n?/g, '\n')
    .replace(/\t/g, '  ')
    .replace(/[\x00-\x09\x0b-\x1f\x7f-\x9f]/g, '')

export function edit({ text, pos }, key, input = '') {
  const a = cells(text)
  pos ??= a.length
  const start = a.slice(0, pos).lastIndexOf('\n') + 1
  const end = [...a, '\n'].indexOf('\n', pos)
  if (key.leftArrow) pos = Math.max(0, pos - 1)
  else if (key.rightArrow) pos = Math.min(a.length, pos + 1)
  else if (key.home) pos = start
  else if (key.end) pos = end
  else if (key.upArrow && start) {
    const prev = a.slice(0, start - 1).lastIndexOf('\n') + 1
    pos = Math.min(start - 1, prev + pos - start)
  } else if (key.downArrow && end < a.length) {
    pos = Math.min([...a, '\n'].indexOf('\n', end + 1), end + 1 + pos - start)
  } else if (key.backspace && pos) a.splice(--pos, 1)
  else if (key.delete) a.splice(pos, 1)
  else if (key.return || input) {
    const insert = key.return ? '\n' : clean(input)
    text = a.slice(0, pos).join('') + insert
    return { text: text + a.slice(pos).join(''), pos: cells(text).length }
  }
  return { text: a.join(''), pos }
}

export function wrap(text, columns, pos = -1) {
  const lines = ['']
  const numbers = [1]
  let lineNumber = 1
  let used = 0,
    row = 0
  const a = cells(text)
  for (let i = 0; i <= a.length; i++) {
    const c = a[i]
    if (pos === i) {
      if (used === columns) {
        lines.push('')
        numbers.push(null)
        used = 0
      }
      row = lines.length - 1
      lines[row] += '▏'
      used++
    }
    if (!c) break
    const n = width(c)
    if (c === '\n' || used + n > columns) {
      lines.push('')
      numbers.push(c === '\n' ? ++lineNumber : null)
      used = 0
    }
    if (c !== '\n') {
      lines[lines.length - 1] += c
      used += n
    }
  }
  return { lines, row, numbers }
}

export function append(state, batch, page) {
  const lines = state.lines.concat(batch).slice(-1200)
  const offset = state.offset ? Math.min(state.offset + batch.length, Math.max(0, lines.length - page)) : 0
  return { lines, offset }
}

export function selectedText(lines, from, to) {
  if (from.y > to.y || (from.y === to.y && from.x > to.x)) [from, to] = [to, from]
  return lines
    .slice(from.y, to.y + 1)
    .map((line, i) => {
      let x = 0
      return cells(line)
        .filter((c) => {
          const start = x
          x += width(c)
          return (i > 0 || x > from.x) && (from.y + i < to.y || start <= to.x)
        })
        .join('')
    })
    .join('\n')
}
