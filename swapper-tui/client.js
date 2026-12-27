import { menu, visibleParams, buildPayload } from './src/protocol.ts'
import { edit } from './editor.js'

export function options(args) {
  const option = (name) => {
    const i = args.indexOf(name)
    return i < 0 ? undefined : args[i + 1]
  }
  const host = option('--host') ?? '127.0.0.1'
  const port = option('--port') ?? option('--ws_port') ?? '8000'
  return {
    url: args[0] && !args[0].startsWith('-') ? args[0] : 'http://' + host + ':' + port,
    enabled: option('--connect') !== 'false',
  }
}

export const values = (draft) => draft.map((v) => v.text)
export const makeDraft = (tool) => tool.params.map((p) => edit({ text: p.value }, {}))
export const multi = (p) => p?.inputType === 'textarea' || /^(Script \(|Kotlin libraries)/.test(p?.name ?? '')
export const label = (p) => p.name.split(' (')[0]

export function cycle(tab, draft, index, step) {
  const opts = menu[tab].params[index].options
  const current = opts.findIndex((o) => o.value === draft[index].text)
  const value = opts[(current + step + opts.length) % opts.length].value
  const formValues = values(draft)
  if (menu[tab].name === 'Exec' && menu[tab].params[index].name === 'Engine') {
    const java = menu[tab].params[0].value
    const kotlin = 'fun exec() = listOf(1, 2, 3).sum()'
    if (formValues[0] === (formValues[index] === 'kotlin' ? kotlin : java)) {
      formValues[0] = value === 'kotlin' ? kotlin : java
    }
  }
  formValues[index] = value
  return draft.map((v, i) => (v.text === formValues[i] ? v : edit({ text: formValues[i] }, {})))
}

export function prepare(tab, draft) {
  const args = values(draft)
  const fields = visibleParams(tab, args)
  const bad = fields.findIndex(
    (p, i) => !p.checker(args[i]) || (p.name.includes('#') && !/^[^#\s]+#[^#\s]+$/.test(args[i])),
  )
  if (bad >= 0) return { bad, error: 'Invalid field: ' + fields[bad].name }
  try {
    return { payload: buildPayload(tab, args) }
  } catch (error) {
    return { error: String(error) }
  }
}
