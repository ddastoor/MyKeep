// Read-mode Markdown, like MarkdownReader.kt: headings, quotes, fenced code with a copy button,
// bullets, numbered lists, tasks you can tick, **bold**, *italic*, `code`, links and [[note links]].
import { Fragment, type ReactNode } from 'react'
import { Icon } from './Icon'

type Block =
  | { k: 'h'; level: number; text: string }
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
    const indent = Math.floor((line.length - line.trimStart().length) / 2)
    let m: RegExpExecArray | null
    if ((m = /^(#{1,6})\s+(.*)$/.exec(t))) out.push({ k: 'h', level: m[1].length, text: m[2] })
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
      while (i + 1 < lines.length && lines[i + 1].trim() && !/^(#{1,6}\s|>|```|[-*+]\s|\d+[.)]\s)/.test(lines[i + 1].trim())) p.push(lines[++i].trim())
      out.push({ k: 'p', text: p.join('\n') })
    }
    i++
  }
  return out
}

const INLINE = /(\*\*[^*]+\*\*|__[^_]+__|\*[^*\s][^*]*\*|_[^_\s][^_]*_|~~[^~]+~~|`[^`]+`|\[\[[^[\]\n]+]]|\[[^\]]+]\((?:https?:\/\/|mailto:)[^)\s]+\)|https?:\/\/[^\s<>()]+[^\s<>().,;:!?'"])/g

export function Inline({ text, onOpenLink, plain }: { text: string; onOpenLink?: (title: string) => void; plain?: boolean }) {
  const parts: ReactNode[] = []
  let last = 0
  let key = 0
  for (const m of text.matchAll(INLINE)) {
    if (m.index > last) parts.push(text.slice(last, m.index))
    const s = m[0]
    if (s.startsWith('**') || s.startsWith('__')) parts.push(<strong key={key++}>{s.slice(2, -2)}</strong>)
    else if (s.startsWith('~~')) parts.push(<del key={key++}>{s.slice(2, -2)}</del>)
    else if (s.startsWith('`')) parts.push(<code key={key++} className="md-inline-code">{s.slice(1, -1)}</code>)
    else if (plain && (s.startsWith('[') || s.startsWith('http'))) {
      parts.push(<span key={key++} className="md-plain-link">{s.startsWith('[[') ? s.slice(2, -2) : s.startsWith('[') ? /^\[([^\]]+)]/.exec(s)![1] : s}</span>)
    } else if (s.startsWith('[[')) {
      const title = s.slice(2, -2).trim()
      parts.push(
        <button key={key++} type="button" className="md-note-link" onClick={(e) => { e.stopPropagation(); onOpenLink?.(title) }}>
          {title}
        </button>,
      )
    } else if (s.startsWith('[')) {
      const mm = /^\[([^\]]+)]\(([^)]+)\)$/.exec(s)!
      parts.push(<a key={key++} href={mm[2]} target="_blank" rel="noopener noreferrer" onClick={(e) => e.stopPropagation()}>{mm[1]}</a>)
    } else if (s.startsWith('http')) parts.push(<a key={key++} href={s} target="_blank" rel="noopener noreferrer" onClick={(e) => e.stopPropagation()}>{s}</a>)
    else parts.push(<em key={key++}>{s.slice(1, -1)}</em>)
    last = m.index + s.length
  }
  if (last < text.length) parts.push(text.slice(last))
  return <>{parts.map((p, i) => (typeof p === 'string' ? <Fragment key={`t${i}`}>{p}</Fragment> : p))}</>
}

export function Markdown({ text, onOpenLink, onToggleTask, onCopy, plain }: {
  text: string
  /** Note cards: links render as text, so a click anywhere opens the note. */
  plain?: boolean
  onOpenLink?: (title: string) => void
  onToggleTask?: (line: number) => void
  onCopy?: (code: string) => void
}) {
  const blocks = parseBlocks(text)
  return (
    <div className="md">
      {blocks.map((b, i) => {
        switch (b.k) {
          case 'h': {
            const Tag = (`h${Math.min(b.level + 1, 6)}`) as 'h2'
            return <Tag key={i} className={`md-h md-h${b.level}`}><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} /></Tag>
          }
          case 'quote': return <blockquote key={i}><Inline text={b.text} onOpenLink={onOpenLink} plain={plain} /></blockquote>
          case 'code':
            return (
              <div key={i} className="md-code">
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
