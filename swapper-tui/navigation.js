import width from 'string-width'

// One-based terminal coordinates shared by the renderer and mouse hit testing.
export function navigation(tabs, active, columns) {
  const pages = [[]]
  let x = 1
  for (const [index, tab] of tabs.entries()) {
    const label = ' ' + tab.name + ' '
    const span = width(label)
    if (x + span - 1 > columns - 4 && pages.at(-1).length) {
      pages.push([])
      x = 5
    }
    pages.at(-1).push({ index, label, x, end: x + span })
    x += span
  }
  const page = pages.findIndex((items) => items.some((item) => item.index === active))
  const items = pages[page]
  if (page > 0) items.unshift({ index: items[0].index - 1, label: ' ‹  ', x: 1, end: 5 })
  if (page < pages.length - 1) {
    const last = items.at(-1)
    items.push({ index: last.index + 1, label: '  › ', x: last.end, end: last.end + 4 })
  }
  return items
}
