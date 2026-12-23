// Read-mode Markdown, like MarkdownReader.kt: headings, quotes, fenced code with a copy button,
// bullets, numbered lists, tasks you can tick, **bold**, *italic*, `code`, links and [[note links]].
import { Fragment, type ReactNode } from 'react'
import { Icon } from './Icon'
import { findMatches, splitRow, type FindOptions } from '../domain/editing'
import { parseInlineSpans } from '../domain/richMarkdown'

export interface FindHighlightSpec {
  query: string
  opts: FindOptions
  activeIndex: number
}

/** Splits [text] into plain spans and `<mark className="find-hit [active]">` elements while advancing [cursor.n]. */
export function renderFindHighlighted(text: string, find: FindHighlightSpec | null | undefined, cursor: { n: number }, keyPrefix = 'fh'): ReactNode {
  if (!find?.query || !text) return text
  const hits = findMatches(text, find.query, find.opts)
  if (!hits.length) return text
  const parts: ReactNode[] = []
  let last = 0
  hits.forEach((h, i) => {
    if (h.start > last) parts.push(text.slice(last, h.start))
    const globalIdx = cursor.n++
    const isActive = globalIdx === find.activeIndex
    parts.push(
      <mark
        key={`${keyPrefix}-${i}-${globalIdx}`}
        className={isActive ? 'find-hit active' : 'find-hit'}
        data-find-hit={globalIdx}
        data-find-active={isActive ? 'true' : undefined}
      >
        {text.slice(h.start, h.end)}
      </mark>,
    )
    last = h.end
  })
  if (last < text.length) parts.push(text.slice(last))
  return <>{parts}</>
}

export function HighlightText({ text, find, startIndex = 0 }: { text: string; find?: FindHighlightSpec | null; startIndex?: number }) {
  const cursor = { n: startIndex }
  return <>{renderFindHighlighted(text, find, cursor, 'ht')}</>
}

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

function linkifyBareUrls(text: string, plain?: boolean, find?: FindHighlightSpec | null, cursor?: { n: number }): ReactNode[] {
  const parts: ReactNode[] = []
  let last = 0
  let key = 0
  const renderPiece = (seg: string, k: string) => (find?.query && cursor ? renderFindHighlighted(seg, find, cursor, k) : seg)
  for (const m of text.matchAll(BARE_URL)) {
    if (m.index > last) parts.push(<Fragment key={`t${key++}`}>{renderPiece(text.slice(last, m.index), `ut${key}`)}</Fragment>)
    const url = m[0]
    const inner = renderPiece(url, `uu${key}`)
    if (plain) parts.push(<span key={`u${key++}`} className="md-plain-link">{inner}</span>)
    else parts.push(<a key={`u${key++}`} href={url} target="_blank" rel="noopener noreferrer" onClick={(e) => e.stopPropagation()}>{inner}</a>)
    last = m.index + url.length
  }
  if (last < text.length) parts.push(<Fragment key={`t${key++}`}>{renderPiece(text.slice(last), `ue${key}`)}</Fragment>)
  return parts
}

export function Inline({ text, onOpenLink, plain, find, cursor }: { text: string; onOpenLink?: (title: string) => void; plain?: boolean; find?: FindHighlightSpec | null; cursor?: { n: number } }) {
  const spans = parseInlineSpans(text)
  return (
    <>
      {spans.map((s, i) => {
        if (s.noteLink) {
          const content = find?.query && cursor ? renderFindHighlighted(s.text, find, cursor, `nl${i}`) : s.text
          if (plain) return <span key={i} className="md-plain-link">{content}</span>
          return (
            <button key={i} type="button" className="md-note-link" onClick={(e) => { e.stopPropagation(); onOpenLink?.(s.noteLink!) }}>
              {content}
            </button>
          )
        }
        const marks = new Set(s.marks)
        let node: ReactNode = s.linkUrl || marks.has('CODE')
          ? (find?.query && cursor ? renderFindHighlighted(s.text, find, cursor, `sp${i}`) : s.text)
          : linkifyBareUrls(s.text, plain, find, cursor)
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

export function Markdown({ text, onOpenLink, onToggleTask, onCopy, onEditTable, plain, find, findStartIndex = 0 }: {
  text: string
  /** READ mode: tapping a table's edit button (the table's index among the note's tables). */
  onEditTable?: (index: number) => void
  /** Note cards: links render as text, so a click anywhere opens the note. */
  plain?: boolean
  onOpenLink?: (title: string) => void
  onToggleTask?: (line: number) => void
  onCopy?: (code: string) => void
  /** Optional in-note find highlights in READ mode. */
  find?: FindHighlightSpec | null
  findStartIndex?: number
}) {
  const blocks = parseBlocks(text)
  const cursor = { n: findStartIndex }
  let tableIndex = 0
  return (
    <div className="md">
      {blocks.map((b, i) => {
        switch (b.k) {
          case 'h': {
            const Tag = (`h${Math.min(b.level + 1, 6)}`) as 'h2'
            return <Tag key={i} className={`md-h md-h${b.level}`} data-line={b.line}><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} find={find} cursor={cursor} /></Tag>
          }
          case 'table': {
            const index = tableIndex++
            return (
              <div key={i} className="md-table-wrap" data-testid="md-table">
                <table className="md-table">
                  <thead><tr>{b.rows[0].map((c, j) => <th key={j}><Inline text={c} onOpenLink={onOpenLink} plain={plain} find={find} cursor={cursor} /></th>)}</tr></thead>
                  <tbody>{b.rows.slice(1).map((r, ri) => <tr key={ri}>{r.map((c, j) => <td key={j}><Inline text={c} onOpenLink={onOpenLink} plain={plain} find={find} cursor={cursor} /></td>)}</tr>)}</tbody>
                </table>
                {onEditTable && (
                  <button type="button" className="icon-btn sm md-table-edit" aria-label="Edit table" title="Edit table" data-testid="edit-table" onClick={(e) => { e.stopPropagation(); onEditTable(index) }}>
                    <Icon name="edit" size={18} />
                  </button>
                )}
              </div>
            )
          }
          case 'quote': return <blockquote key={i}><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} find={find} cursor={cursor} /></blockquote>
          case 'code':
            return (
              <div key={i} className="md-code" data-testid="md-code">
                {b.lang && <span className="md-code-lang">{b.lang}</span>}
                <pre><code>{find?.query ? renderFindHighlighted(b.code, find, cursor, `code${i}`) : b.code}</code></pre>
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
                <span><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} find={find} cursor={cursor} /></span>
              </div>
            )
          case 'task':
            return (
              <label key={i} className={`md-li md-task${b.checked ? ' done' : ''}`} style={{ paddingInlineStart: `${b.indent * 1.25}rem` }} onClick={(e) => { if (onToggleTask) e.stopPropagation() }}>
                <input type="checkbox" checked={b.checked} disabled={!onToggleTask} onChange={() => onToggleTask?.(b.line)} />
                <span><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} find={find} cursor={cursor} /></span>
              </label>
            )
          case 'hr': return <hr key={i} />
          default: return <p key={i}><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} find={find} cursor={cursor} /></p>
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
