import React, { useEffect, useRef, useState } from 'react'
import { Box, Text, render, useApp, useInput, usePaste, useWindowSize } from 'ink'
import { navigation } from './navigation.js'
import { useMouse } from './mouse.js'
import { options, makeDraft, values, prepare, cycle, label, multi } from './client.js'
import { menu as tabs, visibleParams } from './src/protocol.ts'
import { connectHttpTransport } from './src/ws.ts'
import { append, clean, edit, wrap, selectedText } from './editor.js'

if (process.argv.includes('--help')) {
  console.log(`Swapper TUI · Node.js 22+
  java -jar swapper.jar <pid> --tui
  java -jar swapper.jar --tui [http://127.0.0.1:8000]
  node tui/swapper.mjs [--host HOST] [--port PORT] [--connect false]`)
  process.exit(0)
}
if (!process.stdin.isTTY || !process.stdout.isTTY) {
  console.error('Swapper TUI needs an interactive terminal. Run with --help for usage.')
  process.exit(1)
}

const config = options(process.argv.slice(2))
const cyan = '#52d9ce',
  gold = '#ffc26b',
  dim = '#8795ad'
const empty = { lines: [], offset: 0 }
function App() {
  const [url, setUrl] = useState(config.url)
  const [address, setAddress] = useState(() => edit({ text: url }, {}))
  const [notice, notify] = useState('')
  const drag = useRef(null)
  useEffect(() => {
    if (!notice) return
    const id = setTimeout(() => notify(''), 3000)
    return () => clearTimeout(id)
  }, [notice])
  const { exit } = useApp()
  const { columns, rows } = useWindowSize()
  const [drafts, setDrafts] = useState(() => tabs.map(makeDraft))
  const [tab, setTab] = useState(0)
  const [pane, setPane] = useState('form')
  const editing = pane === 'form'
  const connecting = pane === 'address'
  const reading = pane === 'logs'
  const [focusByTab, setFocusByTab] = useState(() => tabs.map(() => 0))
  const focus = focusByTab[tab]
  function setFocus(index) {
    setFocusByTab((old) => old.map((value, i) => (i === tab ? index : value)))
  }
  const [status, setStatus] = useState('connecting')
  const [logs, setLogs] = useState(empty)
  const [retry, reconnect] = useState(0)
  const [confirm, ask] = useState(false)
  const transport = useRef(null)
  const action = tabs[tab],
    draft = drafts[tab]
  const fields = visibleParams(tab, values(draft))
  const field = fields[focus],
    current = field && draft[focus]
  const buttons = confirm
    ? [' Cancel ', ' Confirm (y) ']
    : [' ' + action.name + ' Ctrl+S ', ...(fields.length ? [' Clear '] : [])]
  const count = fields.length + (fields.length ? 2 : 1)
  const left = Math.max(38, Math.floor(columns * 0.46))
  const tools = navigation(tabs, tab, columns)
  const height = Math.max(18, rows - 5),
    page = height - 4
  const logWidth = Math.max(12, columns - left - 4)
  const size = useRef({})
  size.current = { logWidth, page }
  const maxFields = height - 7
  const first = Math.max(0, Math.min(focus - maxFields + 1, fields.length - maxFields))
  const shown = fields.slice(first, first + maxFields)
  const end = logs.lines.length - logs.offset
  const displayed = logs.lines.slice(Math.max(0, end - page), end)
  const pending = useRef([])
  function log(s) {
    if (pending.current.length >= 300) pending.current.shift()
    pending.current.push(s.replace(/^\[\d{4}-\d{2}-\d{2} (.{8})\]/, '$1'))
  }

  useEffect(() => {
    let active = true
    setStatus(config.enabled ? 'connecting' : 'offline')
    const timer = setInterval(() => {
      if (!pending.current.length) return
      const batch = pending.current
        .splice(0)
        .slice(-300)
        .flatMap((s) => wrap(clean(s.slice(0, 8000)), size.current.logWidth).lines)
      setLogs((old) => append(old, batch, size.current.page))
    }, 80)
    transport.current = connectHttpTransport({
      url,
      enabled: config.enabled,
      onLog: (s) => active && log(s),
      onStatusChange: (s) => active && setStatus(s),
    })
    return () => {
      active = false
      clearInterval(timer)
      transport.current.dispose()
    }
  }, [retry, url])

  function selectTab(index) {
    setTab((index + tabs.length) % tabs.length)
  }
  function scroll(delta) {
    setLogs((old) => ({ ...old, offset: Math.max(0, Math.min(old.lines.length - page, old.offset + delta)) }))
  }
  useEffect(() => {
    setLogs((old) => ({ ...old, offset: Math.min(old.offset, Math.max(0, old.lines.length - page)) }))
  }, [page])
  function changeDraft(fn) {
    setDrafts((all) => all.map((d, i) => (i === tab ? fn(d) : d)))
  }
  function connect() {
    let value = address.text.trim()
    if (!value.includes('://')) value = 'http://' + value
    try {
      const parsed = new URL(value)
      if (
        !['http:', 'https:'].includes(parsed.protocol) ||
        parsed.username ||
        parsed.password ||
        parsed.search ||
        parsed.hash
      )
        throw Error()
    } catch {
      notify('Enter a valid HTTP or HTTPS address')
      return
    }
    if (value !== url) {
      pending.current = []
      setLogs(empty)
    }
    setUrl(value)
    setAddress(edit({ text: value }, {}))
    setPane('form')
    reconnect((n) => n + 1)
  }
  function submit() {
    const result = prepare(tab, draft)
    if (result.error) {
      if (result.bad != null) setFocus(result.bad)
      notify(result.error)
      return
    }
    if (status !== 'connected') return notify('Not connected. Use Ctrl+R to reconnect.')
    ask(result.payload)
  }
  function send() {
    if (status === 'connected') {
      log('[request] ' + confirm)
      transport.current.send(confirm)
    } else notify('Connection lost. Request cancelled.')
    ask(false)
  }
  function activate(index) {
    if (confirm) return index === 1 ? send() : ask(false)
    if (index === 0) return submit()
    changeDraft(() => makeDraft(action))
    setFocus(0)
    notify(action.name + ' defaults restored')
  }
  useMouse((button, x, y) => {
    if (columns < 80 || rows < 23) return
    if (button === -1) {
      const start = drag.current
      drag.current = null
      if (start && x >= left + 3 && y >= 5 && y < 5 + start.lines.length) {
        const stop = { x: x - left - 3, y: y - 5 }
        if (stop.x === start.x && stop.y === start.y) return
        const text = selectedText(start.lines, start, stop)
        if (text) {
          process.stdout.write('\x1b]52;c;' + Buffer.from(text).toString('base64') + '\x07')
          notify('Selection sent to terminal clipboard (OSC 52)')
        }
      }
      return
    }
    if (connecting && y !== 1) {
      setAddress(edit({ text: url }, {}))
      setPane('form')
      return
    }
    if (button === 0 && y === height + 1 && x <= left) {
      let col = 3
      for (const [i, b] of buttons.entries()) {
        if (x >= col && x < col + b.length) {
          setPane('form')
          activate(i)
          return
        }
        col += b.length + 2
      }
    }
    if (confirm) return
    if (button === 64 || button === 65) {
      if (x > left) scroll(button === 64 ? 3 : -3)
      return
    }
    if (button !== 0) return
    if (y === 1) {
      if (x > columns - 13) connect()
      else setPane('address')
    } else if (y === 2) {
      const tool = tools.find((item) => x >= item.x && x < item.end)
      if (tool) {
        selectTab(tool.index)
        setPane('form')
      }
    } else if (y >= 3 && y <= height + 2) {
      setPane(x > left ? 'logs' : 'form')
      if (x >= left + 3 && y >= 5 && y < 5 + displayed.length)
        drag.current = { x: x - left - 3, y: y - 5, lines: displayed }
      if (x <= left && field?.options && y === 5 + shown.length) {
        let start = 3
        for (const [idx, opt] of field.options.entries()) {
          if (x >= start && x < start + opt.name.length + 2) {
            const step = idx - field.options.findIndex((o) => o.value === current.text)
            changeDraft((d) => cycle(tab, d, focus, step))
            return
          }
          start += opt.name.length + 2
        }
      }
      if (x <= left && y >= 4 && y < 4 + shown.length) {
        const i = first + y - 4
        if (editing && i === focus && field?.options) changeDraft((d) => cycle(tab, d, i, 1))
        setFocus(i)
      }
    }
  })
  function update(fn) {
    setDrafts((all) => all.map((d, i) => (i === tab ? d.map((v, j) => (j === focus ? fn(v) : v)) : d)))
  }
  function insert(s) {
    if (confirm) return
    if (connecting) return setAddress((v) => edit(v, {}, s.replace(/[\r\n]+/g, '')))
    if (editing && field && !field.options)
      update((v) => edit(v, {}, multi(field) ? s : s.replace(/[\r\n]+/g, ' ')))
  }
  usePaste(insert)
  useInput((s, k) => {
    if (k.ctrl && s === 'c') return exit()
    if (columns < 80 || rows < 23) return
    if (confirm) {
      if (s === 'y' && !k.ctrl) send()
      else ask(false)
      return
    }
    if (connecting) {
      if (k.escape) {
        setAddress(edit({ text: url }, {}))
        setPane('form')
      } else if (k.return || (k.ctrl && s === 'r')) connect()
      else if (k.ctrl && s === 'u') setAddress({ text: '', pos: 0 })
      else if (!k.ctrl) setAddress((v) => edit(v, k, s.replace(/[\r\n]/g, '')))
      return
    }
    if (k.pageUp || k.pageDown) return scroll((k.pageUp ? 1 : -1) * (page - 1))
    if (k.ctrl) {
      if (s === 'p' || s === 'n' || s === 't' || k.leftArrow || k.rightArrow) {
        selectTab(tab + (s === 'p' || k.leftArrow ? -1 : 1))
        return setPane('form')
      }
      if (s === 'g') setPane(reading ? 'form' : 'logs')
      if (s === 'a') setPane('address')
      if (s === 'l') {
        pending.current = []
        setLogs(empty)
      }
      if (s === 'r') connect()
      if (s === 'u' && editing && field && !field.options) update(() => ({ text: '', pos: 0 }))
      if (s === 's' && editing) submit()
      return
    }
    if (k.escape) return setPane(editing ? 'tabs' : 'form')
    if (reading) {
      if (k.upArrow || k.downArrow) scroll(k.upArrow ? 1 : -1)
      if (k.home || k.end) scroll(k.home ? Infinity : -Infinity)
      if (k.tab || k.leftArrow) setPane('form')
      return
    }
    if (!editing) {
      if (k.leftArrow || k.rightArrow) selectTab(tab + (k.leftArrow ? -1 : 1))
      if (k.return || k.tab || k.downArrow) setPane('form')
      return
    }
    if (!multi(field) && (k.upArrow || k.downArrow)) return scroll(k.upArrow ? 1 : -1)
    if (k.tab) return setFocus((focus + (k.shift ? -1 : 1) + count) % count)
    if (!field) {
      if (k.return || s === ' ') activate(focus - fields.length)
      else if (k.leftArrow || k.rightArrow) setFocus(focus === fields.length ? count - 1 : fields.length)
      return
    }
    if (field.options) {
      if (k.leftArrow || k.rightArrow || s === ' ')
        changeDraft((d) => cycle(tab, d, focus, k.leftArrow ? -1 : 1))
      if (k.return) setFocus(focus + 1)
    } else if (k.return && !multi(field)) setFocus(focus + 1)
    else if (s && !k.meta && !k.backspace && !k.delete && !k.return) insert(s)
    else update((v) => edit(v, k))
  })

  if (columns < 80 || rows < 23) return <Text>Resize to 80 × 23 or larger · Ctrl+C quit</Text>
  const editor = field
    ? wrap(current.text, left - (multi(field) ? 11 : 6), field.options || !editing ? -1 : current.pos)
    : { lines: [], row: 0 }
  const room = height - shown.length - 5
  const start = Math.max(0, editor.row - room + 1)
  const addressView = wrap(address.text, columns - 26, address.pos)
  const option = field?.options?.find((o) => o.value === current.text)
  const warning =
    action.name.startsWith('Change') &&
    draft.some((v, i) => fields[i]?.name === 'Engine' && v.text === 'groovy')
  return (
    <Box flexDirection="column" width={columns}>
      <Box height={1}>
        <Box width={columns - 13}>
          <Text wrap="truncate">
            <Text backgroundColor={cyan} color="black" bold>
              {' '}
              SWAPPER{' '}
            </Text>{' '}
            {connecting ? (
              <Text color={gold}>{addressView.lines[addressView.row]}</Text>
            ) : (
              <>
                <Text color={status === 'connected' ? cyan : gold}>● {status} </Text>
                {url}
              </>
            )}
          </Text>
        </Box>
        <Text bold color={cyan}>
          [ Reconnect ]
        </Text>
      </Box>
      <Text wrap="truncate">
        {tools.map(({ index, label }) => (
          <Text
            key={index}
            backgroundColor={tab === index ? (pane === 'tabs' ? gold : cyan) : undefined}
            bold={tab === index}
            color={tab === index ? 'black' : dim}
          >
            {label}
          </Text>
        ))}
      </Text>
      <Box height={height}>
        <Box
          width={left}
          borderStyle="round"
          borderColor={editing ? cyan : dim}
          paddingX={1}
          flexDirection="column"
        >
          {shown.map((p, j) => {
            const i = j + first
            return (
              <Text key={p.name} wrap="truncate-end" color={editing && focus === i ? cyan : dim}>
                {editing && focus === i ? '› ' : '  '}
                {label(p)} <Text color="white">{draft[i].text.trimStart().split('\n')[0] || '—'}</Text>
              </Text>
            )
          })}
          <Box flexDirection="column" flexGrow={1}>
            {field ? (
              <>
                <Text color={gold} bold wrap="truncate">
                  {label(field)} {field.options ? ' ← / →' : multi(field) ? ' · multiline' : ''}
                </Text>
                {option ? (
                  <Text wrap="truncate">
                    {field.options.map((o) => (
                      <Text key={o.value} inverse={o === option}>
                        {' '}
                        {o.name}{' '}
                      </Text>
                    ))}
                  </Text>
                ) : (
                  editor.lines.slice(start, start + room).map((line, i) => (
                    <Text key={i} wrap="truncate">
                      <Text color={dim}>
                        {multi(field) ? String(editor.numbers[start + i] ?? '').padStart(4) + ' │ ' : '│ '}
                      </Text>
                      {line || ' '}
                    </Text>
                  ))
                )}
                {option && (
                  <Text color={dim}>
                    {wrap(option.description, left - 5)
                      .lines.slice(0, room - 1)
                      .join('\n')}
                  </Text>
                )}
              </>
            ) : (
              <Text color={gold}>
                {!fields.length
                  ? 'Reset removes all active transformations.'
                  : focus === fields.length
                    ? 'Enter to review the request'
                    : 'Restore this form to its defaults'}
              </Text>
            )}
          </Box>
          <Box gap={2} height={1}>
            {buttons.map((b, i) => (
              <Text
                key={i}
                bold
                backgroundColor={
                  editing && !confirm && focus === fields.length + i
                    ? gold
                    : i === (confirm ? 1 : 0)
                      ? cyan
                      : dim
                }
                color="black"
              >
                {b}
              </Text>
            ))}
          </Box>
        </Box>
        <Box
          width={columns - left}
          borderStyle="round"
          borderColor={reading ? cyan : dim}
          paddingX={1}
          flexDirection="column"
        >
          <Text bold color={logs.offset ? gold : cyan}>
            Events · Ctrl+G {logs.offset ? '↑ ' + logs.offset + ' lines behind' : '● live'}
          </Text>
          {displayed.map((line, i) => (
            <Text key={i} wrap="truncate" color={/error|invalid/i.test(line) ? gold : undefined}>
              {line || ' '}
            </Text>
          ))}
        </Box>
      </Box>
      <Text color={confirm ? gold : cyan} bold wrap="truncate">
        {connecting
          ? 'Address · Enter connect · Ctrl+U clear · Esc cancel'
          : confirm
            ? 'Send ' + action.name + ' to ' + url + '?  y confirm · any other key cancel'
            : reading
              ? '↑ ↓ scroll   PgUp/PgDn page   Home oldest   End live   Esc back'
              : !editing
                ? '← → choose tool   Enter open   Esc back'
                : 'Ctrl+P prev   Ctrl+N next   Tab field   Ctrl+G logs   Ctrl+S send   Esc menu'}
      </Text>
      <Text color={notice || warning ? gold : dim} wrap="truncate">
        {notice ||
          (warning
            ? 'Groovy return conversion can throw at runtime. Test before production.'
            : 'Ctrl+A address · PgUp/PgDn logs · Ctrl+U empty · Ctrl+L clear · Ctrl+C quit')}
      </Text>
    </Box>
  )
}
render(<App />, { alternateScreen: true, exitOnCtrlC: false })
