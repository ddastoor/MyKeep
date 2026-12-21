// Read-mode Markdown, like MarkdownReader.kt: headings, quotes, fenced code with a copy button,
// bullets, numbered lists, tasks you can tick, **bold**, *italic*, `code`, links and [[note links]].
import { Fragment, type ReactNode } from 'react'
import { Icon } from './Icon'
import { splitRow } from '../domain/editing'
import { parseInlineSpans } from '../domain/richMarkdown'

const TABLE_ROW = /^\s*\|.*\|\s*$/
const TABLE_DIVIDER = /^\s*\|(\s*:?-{3,}:?\s*\|)+\s*$/

type Block =
  | { k: 'h'; level: number; text: string; line: number }
  | { k: 'table'; rows: string[][]; line: number }
  | { k: 'quote'; text: string }
  | { k: 'code'; lang: string; code: string }
  | { k: 'bullet'; text: string; indent: number; ordered?: string }
  | { k: 'task'; text: string; checked: boolean; indent: number; line: number }
  | { k: 'hr' }
  | { k: 'p'; text: string }

export function parseBlocks(raw: string): Block[] {
  const lines = raw.split('\n')
  const out: Block[] = []
  let i = 0
  while (i < lines.length) {
    const line = lines[i]
    const t = line.trim()
    if (t.startsWith('```')) {
      const lang = t.slice(3).trim()
      const code: string[] = []
      i++
      while (i < lines.length && !lines[i].trim().startsWith('```')) code.push(lines[i++])
      i++
      out.push({ k: 'code', lang, code: code.join('\n') })
      continue
    }
    if (TABLE_ROW.test(line) && i + 1 < lines.length && TABLE_DIVIDER.test(lines[i + 1])) {
      const start = i
      const rows = [splitRow(line)]
      i += 2
      while (i < lines.length && TABLE_ROW.test(lines[i]) && !TABLE_DIVIDER.test(lines[i])) rows.push(splitRow(lines[i++]))
      const width = Math.max(...rows.map((r) => r.length))
      out.push({ k: 'table', rows: rows.map((r) => [...r, ...Array(width - r.length).fill('')]), line: start })
      continue
    }
    const indent = Math.floor((line.length - line.trimStart().length) / 2)
    let m: RegExpExecArray | null
    if ((m = /^(#{1,6})\s+(.*?)\s*#*\s*$/.exec(t))) out.push({ k: 'h', level: m[1].length, text: m[2], line: i })
    else if (/^(-{3,}|\*{3,})$/.test(t)) out.push({ k: 'hr' })
    else if (t.startsWith('>')) {
      const q: string[] = []
      while (i < lines.length && lines[i].trim().startsWith('>')) q.push(lines[i++].trim().replace(/^>\s?/, ''))
      out.push({ k: 'quote', text: q.join('\n') })
      continue
    } else if ((m = /^[-*+]\s+\[([ xX])]\s?(.*)$/.exec(t))) out.push({ k: 'task', checked: m[1] !== ' ', text: m[2], indent, line: i })
    else if ((m = /^[-*+]\s+(.*)$/.exec(t))) out.push({ k: 'bullet', text: m[1], indent })
    else if ((m = /^(\d+)[.)]\s+(.*)$/.exec(t))) out.push({ k: 'bullet', text: m[2], indent, ordered: m[1] })
    else if (t === '') { /* paragraph break */ }
    else {
      const p: string[] = [t]
      while (i + 1 < lines.length && lines[i + 1].trim() && !/^(#{1,6}\s|>|```|[-*+]\s|\d+[.)]\s|\|)/.test(lines[i + 1].trim())) p.push(lines[++i].trim())
      out.push({ k: 'p', text: p.join('\n') })
    }
    i++
  }
  return out
}

const BARE_URL = /https?:\/\/[^\s<>()]+[^\s<>().,;:!?'"]/g

function linkifyBareUrls(text: string, plain?: boolean): ReactNode[] {
  const parts: ReactNode[] = []
  let last = 0
  let key = 0
  for (const m of text.matchAll(BARE_URL)) {
    if (m.index > last) parts.push(text.slice(last, m.index))
    const url = m[0]
    if (plain) parts.push(<span key={`u${key++}`} className="md-plain-link">{url}</span>)
    else parts.push(<a key={`u${key++}`} href={url} target="_blank" rel="noopener noreferrer" onClick={(e) => e.stopPropagation()}>{url}</a>)
    last = m.index + url.length
  }
  if (last < text.length) parts.push(text.slice(last))
  return parts
}

export function Inline({ text, onOpenLink, plain }: { text: string; onOpenLink?: (title: string) => void; plain?: boolean }) {
  const spans = parseInlineSpans(text)
  return (
    <>
      {spans.map((s, i) => {
        if (s.noteLink) {
          if (plain) return <span key={i} className="md-plain-link">{s.text}</span>
          return (
            <button key={i} type="button" className="md-note-link" onClick={(e) => { e.stopPropagation(); onOpenLink?.(s.noteLink!) }}>
              {s.text}
            </button>
          )
        }
        const marks = new Set(s.marks)
        let node: ReactNode = s.linkUrl || marks.has('CODE') ? s.text : linkifyBareUrls(s.text, plain)
        if (marks.has('CODE')) node = <code className="md-inline-code">{node}</code>
        if (marks.has('BOLD')) node = <strong>{node}</strong>
        if (marks.has('ITALIC')) node = <em>{node}</em>
        if (marks.has('UNDERLINE')) node = <u>{node}</u>
        if (marks.has('STRIKE')) node = <del>{node}</del>
        if (marks.has('HIGHLIGHT')) node = <mark className="md-mark">{node}</mark>
        if (s.linkUrl) {
          node = plain
            ? <span className="md-plain-link">{node}</span>
            : <a href={s.linkUrl} target="_blank" rel="noopener noreferrer" onClick={(e) => e.stopPropagation()}>{node}</a>
        }
        return <Fragment key={i}>{node}</Fragment>
      })}
    </>
  )
}

export function Markdown({ text, onOpenLink, onToggleTask, onCopy, onEditTable, plain }: {
  text: string
  /** READ mode: tapping a table's edit button (the table's index among the note's tables). */
  onEditTable?: (index: number) => void
  /** Note cards: links render as text, so a click anywhere opens the note. */
  plain?: boolean
  onOpenLink?: (title: string) => void
  onToggleTask?: (line: number) => void
  onCopy?: (code: string) => void
}) {
  const blocks = parseBlocks(text)
  let tableIndex = 0
  return (
    <div className="md">
      {blocks.map((b, i) => {
        switch (b.k) {
          case 'h': {
            const Tag = (`h${Math.min(b.level + 1, 6)}`) as 'h2'
            return <Tag key={i} className={`md-h md-h${b.level}`} data-line={b.line}><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} /></Tag>
          }
          case 'table': {
            const index = tableIndex++
            return (
              <div key={i} className="md-table-wrap" data-testid="md-table">
                <table className="md-table">
                  <thead><tr>{b.rows[0].map((c, j) => <th key={j}><Inline text={c} onOpenLink={onOpenLink} plain={plain} /></th>)}</tr></thead>
                  <tbody>{b.rows.slice(1).map((r, ri) => <tr key={ri}>{r.map((c, j) => <td key={j}><Inline text={c} onOpenLink={onOpenLink} plain={plain} /></td>)}</tr>)}</tbody>
                </table>
                {onEditTable && (
                  <button type="button" className="icon-btn sm md-table-edit" aria-label="Edit table" title="Edit table" data-testid="edit-table" onClick={(e) => { e.stopPropagation(); onEditTable(index) }}>
                    <Icon name="edit" size={18} />
                  </button>
                )}
              </div>
            )
          }
          case 'quote': return <blockquote key={i}><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} /></blockquote>
          case 'code':
            return (
              <div key={i} className="md-code" data-testid="md-code">
                {b.lang && <span className="md-code-lang">{b.lang}</span>}
                <pre><code>{b.code}</code></pre>
                {onCopy && (
                  <button type="button" className="icon-btn md-copy" aria-label="Copy code" title="Copy" onClick={(e) => { e.stopPropagation(); onCopy(b.code) }}>
                    <Icon name="copy" />
                  </button>
                )}
              </div>
            )
          case 'bullet':
            return (
              <div key={i} className="md-li" style={{ paddingInlineStart: `${b.indent * 1.25}rem` }}>
                <span className="md-bullet" aria-hidden="true">{b.ordered ? `${b.ordered}.` : '•'}</span>
                <span><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} /></span>
              </div>
            )
          case 'task':
            return (
              <label key={i} className={`md-li md-task${b.checked ? ' done' : ''}`} style={{ paddingInlineStart: `${b.indent * 1.25}rem` }} onClick={(e) => { if (onToggleTask) e.stopPropagation() }}>
                <input type="checkbox" checked={b.checked} disabled={!onToggleTask} onChange={() => onToggleTask?.(b.line)} />
                <span><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} /></span>
              </label>
            )
          case 'hr': return <hr key={i} />
          default: return <p key={i}><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} /></p>
        }
      })}
    </div>
  )
}

/** Ticks or unticks the Markdown task on [line]. */
export function toggleTaskLine(body: string, line: number): string {
  const lines = body.split('\n')
  const l = lines[line]
  if (l == null) return body
  lines[line] = l.replace(/^(\s*[-*+]\s+)\[([ xX])]/, (_, p: string, c: string) => `${p}[${c === ' ' ? 'x' : ' '}]`)
  return lines.join('\n')
}
