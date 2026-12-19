// Port of Android's NoteHtml: a note as HTML that Google Docs imports with its formatting
// (Markdown headings, lists, task boxes, quotes, bold/italic/code, links), then the checklist.
import { sortedChecklist, type Note } from '../model'

export const escapeHtml = (raw: string) => raw.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')

/** Inline Markdown on escaped text: `code`, **bold**, *italic*, ~~strike~~, [text](url), [[note links]]. */
export function inline(text: string): string {
  let s = escapeHtml(text)
  const codes: string[] = []
  s = s.replace(/`([^`]+)`/g, (_, c: string) => { codes.push(c); return `\u0000${codes.length - 1}\u0000` })
  s = s.replace(/\[([^\]]+)]\((https?:\/\/[^)\s]+)\)/g, '<a href="$2">$1</a>')
  s = s.replace(/\[\[([^\]]+)]]/g, '$1')
  s = s.replace(/\*\*(.+?)\*\*/g, '<b>$1</b>')
  s = s.replace(/__(.+?)__/g, '<b>$1</b>')
  s = s.replace(/(?<![*\w])\*(?!\s)(.+?)(?<!\s)\*(?![*\w])/g, '<i>$1</i>')
  s = s.replace(/~~(.+?)~~/g, '<s>$1</s>')
  s = s.replace(/\u0000(\d+)\u0000/g, (_, i: string) => `<code>${codes[Number(i)]}</code>`)
  return s
}

/** Block-level Markdown: headings, bullet/numbered/task lists, quotes, code fences, rules, paragraphs. */
export function markdownToHtml(markdown: string): string {
  if (!markdown.trim()) return ''
  let out = ''
  let list: 'ul' | 'ol' | null = null
  let inCode = false
  const paragraph: string[] = []
  const flush = () => { if (paragraph.length) { out += `<p>${paragraph.map(inline).join('<br/>')}</p>`; paragraph.length = 0 } }
  const closeList = () => { if (list) { out += `</${list}>`; list = null } }
  const openList = (k: 'ul' | 'ol') => { if (list !== k) { closeList(); out += `<${k}>`; list = k } }
  for (const raw of markdown.split('\n')) {
    const line = raw.trimEnd()
    if (line.trimStart().startsWith('```')) { flush(); closeList(); out += inCode ? '</pre>' : '<pre>'; inCode = !inCode; continue }
    if (inCode) { out += escapeHtml(raw) + '\n'; continue }
    const t = line.trimStart()
    const heading = /^(#{1,6})\s+(.*)$/.exec(t)
    const task = /^[-*+]\s+\[( |x|X)]\s+(.*)$/.exec(t)
    const bullet = /^[-*+]\s+(.*)$/.exec(t)
    const numbered = /^\d+[.)]\s+(.*)$/.exec(t)
    if (!t) { flush(); closeList() }
    else if (heading) { flush(); closeList(); const l = Math.min(6, heading[1].length + 1); out += `<h${l}>${inline(heading[2])}</h${l}>` }
    else if (/^(-{3,}|\*{3,}|_{3,})$/.test(t)) { flush(); closeList(); out += '<hr/>' }
    else if (task) { flush(); openList('ul'); const x = inline(task[2]); out += `<li>${task[1].trim() ? `&#9745; <s>${x}</s>` : `&#9744; ${x}`}</li>` }
    else if (bullet) { flush(); openList('ul'); out += `<li>${inline(bullet[1])}</li>` }
    else if (numbered) { flush(); openList('ol'); out += `<li>${inline(numbered[1])}</li>` }
    else if (t.startsWith('>')) { flush(); closeList(); out += `<blockquote>${inline(t.slice(1).trim())}</blockquote>` }
    else { closeList(); paragraph.push(line) }
  }
  if (inCode) out += '</pre>'
  flush()
  closeList()
  return out
}

/** The whole note as an HTML document, with a link back to it in MyKeep when [backLink] is given. */
export function noteToHtml(n: Note, backLink: string | null): string {
  const title = n.title.trim() || 'MyKeep note'
  let out = `<!DOCTYPE html><html><head><meta charset="UTF-8"><title>${escapeHtml(title)}</title></head><body>`
  out += `<h1>${escapeHtml(title)}</h1>`
  if (backLink) out += `<p><a href="${escapeHtml(backLink)}">Open this note in MyKeep</a></p>`
  out += markdownToHtml(n.body)
  const items = n.noteType === 'CHECKLIST' ? sortedChecklist(n) : []
  if (items.length) {
    out += '<ul>'
    for (const it of items) {
      const text = inline(it.text)
      const indent = it.indentLevel > 0 ? ` style="margin-left:${it.indentLevel * 24}px"` : ''
      out += `<li${indent}>${it.isChecked ? '&#9745;' : '&#9744;'} ${it.isChecked ? `<s>${text}</s>` : text}</li>`
    }
    out += '</ul>'
  }
  return out + '</body></html>'
}

/** Gmail's web compose window with the note as the message, like Android's "Send via Gmail". */
export function gmailComposeUrl(subject: string, body: string): string {
  return `https://mail.google.com/mail/?view=cm&fs=1&su=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`
}
