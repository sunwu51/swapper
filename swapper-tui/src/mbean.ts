// The transport keeps 8000 characters per event. Stop on a whole line before that and say what is missing.
const MAX_TEXT = 7500
const MAX_LINE = 2000

type Attribute = { name: string; value?: unknown; error?: string }
type MBean = { objectName: string; server?: string; error?: string; attributes?: Attribute[] }
export type MBeanResult = {
  matched: number
  domains?: Record<string, number>
  mbeans: MBean[]
}

export type MBeanWriteResult = {
  objectName: string
  previous?: unknown
  attribute?: Attribute
  operation?: string
  elapsedMs?: number
  void?: boolean
  result?: unknown
}

function bounded(lines: string[], total: number, unit: string): string {
  const shown: string[] = []
  let size = 0
  let count = 0
  for (const full of lines) {
    const line = full.length > MAX_LINE ? full.slice(0, MAX_LINE) + "..." : full
    size += line.length + 1
    if (size > MAX_TEXT) break
    shown.push(line)
    count += 1
  }
  if (count < total) shown.push(`... ${total - count} more ${unit}, narrow the request to see them`)
  return shown.join("\n")
}

function scalar(value: unknown): string {
  return value === undefined || value === null ? "null" : String(value)
}

// Nested maps and lists become indented lines, the same shape as the attribute table above them.
function valueLines(name: string, value: unknown, width: number, indent: string): string[] {
  if (value === null || typeof value !== "object") return [`${indent}${name.padEnd(width)}  ${scalar(value)}`]
  const entries = Object.entries(value)
  if (Array.isArray(value) && value.every((item) => item === null || typeof item !== "object")) {
    return [`${indent}${name.padEnd(width)}  [${value.map(scalar).join(", ")}]`]
  }
  if (!entries.length) return [`${indent}${name.padEnd(width)}  {}`]
  const inner = Math.max(...entries.map(([key]) => key.length))
  return [`${indent}${name}`, ...entries.flatMap(([key, item]) => valueLines(key, item, Math.min(inner, 32), indent + "  "))]
}

export function formatMBeanWrite(data: MBeanWriteResult): string {
  const { attribute } = data
  const lines = attribute
    ? [`${data.objectName} ${attribute.name}`, ...valueLines("before", data.previous, 6, "  "),
      ...(attribute.error ? [`  now     ! ${attribute.error}`] : valueLines("now", attribute.value, 6, "  "))]
    : [data.objectName, `  ${data.operation} finished in ${data.elapsedMs}ms`,
      ...(data.void ? [] : valueLines("result", data.result, 6, "  "))]
  return bounded(lines, lines.length, "lines")
}

export function formatMBeans(data: MBeanResult, query = ""): string {
  if (data.domains) {
    if (!query) {
      const domains = Object.entries(data.domains)
      const width = Math.max(0, ...domains.map(([name]) => name.length))
      return `${data.matched} MBeans in ${domains.length} domains. Enter a domain or text to see names.\n` +
        bounded(domains.map(([name, count]) => `${name.padEnd(width)}  ${count}`), domains.length, "domains")
    }
    const names = data.mbeans.map(({ objectName, server }) => server === "platform" ? objectName : `${objectName}  (${server})`)
    return `${data.matched} MBeans match ${query}\n` + bounded(names, data.matched, "MBeans")
  }
  const lines = data.mbeans.flatMap((mbean) => {
    if (mbean.error) return [mbean.objectName, `  ! ${mbean.error}`]
    const attributes = mbean.attributes ?? []
    const width = Math.min(32, Math.max(0, ...attributes.map((attribute) => attribute.name.length)))
    return [mbean.objectName, ...attributes.flatMap((attribute) => attribute.error
      ? [`  ${attribute.name.padEnd(width)}  ! ${attribute.error}`]
      : valueLines(attribute.name, attribute.value, width, "  "))]
  })
  const unread = data.matched - data.mbeans.length
  return (unread > 0 ? `Read ${data.mbeans.length} of ${data.matched} matching MBeans\n` : "") +
    bounded(lines, lines.length, "lines")
}
