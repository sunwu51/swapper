import { useEffect, useRef } from 'react'

// Ink discards mouse reports as non-key events. Observe the same bytes without
// consuming stdin, including fragmented reports and bracketed paste boundaries.
export function mouseDecoder(report, release = () => {}) {
  let tail = '',
    pasting = false
  return (chunk) => {
    const data = tail + chunk
    tail = ''
    for (const match of data.matchAll(/\x1b\[(?:(200|201)~|<(\d+);(\d+);(\d+)([Mm]))/g)) {
      if (match[1]) pasting = match[1] === '200'
      else if (!pasting && match[5] === 'M') report(+match[2], +match[3], +match[4])
      else if (!pasting && match[2] === '0') release(+match[3], +match[4])
    }
    const last = data.slice(data.lastIndexOf('\x1b'))
    if (last.length < 40 && /^\x1b(?:\[(?:[0-9]*|<[0-9;]*))?$/.test(last)) tail = last
  }
}

export function useMouse(onMouse) {
  const handler = useRef(onMouse)
  handler.current = onMouse
  useEffect(() => {
    if (!process.stdin.isTTY || !process.stdout.isTTY || process.env.SWAPPER_MOUSE === '0') return
    const read = mouseDecoder(
      (...args) => handler.current(...args),
      (x, y) => handler.current(-1, x, y),
    )
    const disable = () => process.stdout.write('\x1b[?1000l\x1b[?1006l')
    process.stdin.on('data', read)
    process.once('exit', disable)
    process.stdout.write('\x1b[?1006h\x1b[?1000h')
    return () => {
      process.stdin.off('data', read)
      process.off('exit', disable)
      disable()
    }
  }, [])
}
