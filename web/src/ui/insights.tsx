// Screens and panels for the knowledge and insight features: Ask MyKeep, knowledge graph,
// dashboard (today, habits, journal, resurfaced note, stats), habits, statistics, map, and the
// note editor's Insights panel (related notes, entities, tag suggestions).
import { useEffect, useMemo, useRef, useState } from 'react'
import * as store from '../store'
import * as prefsStore from '../insightsStore'
import { isPrivate, newChecklistItem, noteColor, uuid, type Note } from '../model'
import {
  DASHBOARD_CARDS, DASHBOARD_LABELS, TILE_SIZE, askMyKeep, buildGraph, dailySummary, dayKey, extractEntities, fitMap,
  fullText, habitDays, habitGrid, habitStats, isHabit, mapPoints, moveCard, noteStats, noteTitle, project, randomNote, relatedNotes,
  resurfacedNote, suggestTags, visibleTiles, type AskResult, type DashboardCard, type Entities, type NoteStats,
} from '../domain/insights'
import { linkedTitleKeys, normalizeTitle } from '../domain/notes'
import { summarizeSpending } from '../domain/knowledgeTools'
import { Icon } from './Icon'
import { QrPhotoSection } from './attachmentsExtra'
import { Dialog, copyText, formatWhen, freshNotes, go, openNote } from './common'
import { WebImageLightbox, WebImageThumb } from './WebImageLightbox'
import * as vault from '../ai/keyVault'
import * as keySync from '../ai/keySync'
import { type WebImageResult } from '../domain/webImages'
import * as deep from '../ai/deepInsights'
import { providerInfo } from '../ai/providers'
import { hostOf } from '../ai/providers'
import { MASK_LABELS } from '../ai/redact'
import { parseLocalTime } from '../ai/tools'
import { AiUnlock } from './AiScreen'
import './insights.css'

// ---------------- Ask MyKeep ----------------
export function AskScreen() {
  const notes = store.useNotes()
  const [q, setQ] = useState(() => new URLSearchParams(location.hash.split('?')[1] ?? '').get('q') ?? '')
  const [result, setResult] = useState<AskResult | null>(null)
  const ask = (question = q) => {
    if (!question.trim()) return
    setResult(askMyKeep(notes, question))
    prefsStore.rememberSearch(question)
  }
  useEffect(() => { if (q) ask(q) }, []) // eslint-disable-line react-hooks/exhaustive-deps
  return (
    <div data-testid="ask-screen" style={{ maxWidth: 760 }}>
      <h1 className="page-title">Ask MyKeep</h1>
      <p className="page-sub muted">Ask a question in plain words. MyKeep looks through your notes on this device and shows the passages that answer it, with links to each note. Locked notes are left out.</p>
      <form className="row" style={{ gap: 8, flexWrap: 'wrap' }} onSubmit={(e) => { e.preventDefault(); ask() }}>
        <input className="input" style={{ flex: '1 1 260px' }} value={q} autoFocus data-testid="ask-input" placeholder="e.g. What is the wifi password?" onChange={(e) => setQ(e.target.value)} aria-label="Your question" />
        <button type="submit" className="btn primary" data-testid="ask-submit" disabled={!q.trim()}>Ask</button>
      </form>
      {result && <AskAnswer result={result} />}
    </div>
  )
}

function AskAnswer({ result }: { result: AskResult }) {
  if (!result.sources.length) return <p className="muted" data-testid="ask-empty">Nothing in your notes matches that. Try other words, or check the spelling.</p>
  const index = new Map(result.sources.map((s, i) => [s.noteId, i + 1]))
  const cite = (text: string) => result.sources.find((s) => s.passages.some((p) => p.text === text))
  return (
    <div data-testid="ask-result">
      <section className="panel" style={{ marginTop: 16 }}>
        <h2 className="section-label">Answer from your notes</h2>
        {result.answer.map((a) => {
          const s = cite(a)
          return <p key={a} style={{ margin: '8px 0' }}>{a} {s && <button type="button" className="md-note-link" onClick={() => openNote(s.noteId)} title={s.title}>[{index.get(s.noteId)}]</button>}</p>
        })}
      </section>
      <h2 className="section-label" style={{ marginTop: 20 }}>Sources</h2>
      {result.sources.map((s, i) => (
        <button key={s.noteId} type="button" className="card source-card" data-testid="ask-source" onClick={() => openNote(s.noteId)}>
          <strong>[{i + 1}] {s.title}</strong>
          {s.passages.map((p) => <span key={p.text} className="muted small" style={{ display: 'block', marginTop: 4 }}>“{p.text}”</span>)}
        </button>
      ))}
    </div>
  )
}

// ---------------- Knowledge graph ----------------
export function GraphScreen({ dark }: { dark: boolean }) {
  const notes = store.useNotes()
  const [similar, setSimilar] = useState(true)
  const [tags, setTags] = useState(true)
  const [hover, setHover] = useState<string | null>(null)
  const g = useMemo(() => buildGraph(notes, { similar, tags }), [notes, similar, tags])
  const pos = new Map(g.nodes.map((n) => [n.id, n]))
  // Fit the view to the dots, so a few notes aren't lost in the corners, and size labels to the view.
  const xs = g.nodes.map((n) => n.x), ys = g.nodes.map((n) => n.y)
  const minX = Math.min(...xs) - 150, minY = Math.min(...ys) - 60
  const vw = Math.max(400, Math.max(...xs) + 150 - minX), vh = Math.max(300, Math.max(...ys) + 40 - minY)
  const font = Math.max(14, vw * 0.026)
  const near = hover ? new Set(g.edges.filter((e) => e.from === hover || e.to === hover).flatMap((e) => [e.from, e.to])) : null
  return (
    <div data-testid="graph-screen">
      <h1 className="page-title">Knowledge graph</h1>
      <p className="page-sub muted">Each dot is a note. Lines show [[links]], notes that say similar things and shared tags. Click a dot to open the note.</p>
      <div className="chips">
        <span className="chip selected" style={{ cursor: 'default' }}><span className="legend link" />Links</span>
        <button type="button" className={`chip${similar ? ' selected' : ''}`} aria-pressed={similar} onClick={() => setSimilar(!similar)}><span className="legend similar" />Similar</button>
        <button type="button" className={`chip${tags ? ' selected' : ''}`} aria-pressed={tags} onClick={() => setTags(!tags)}><span className="legend tag" />Shared tags</button>
      </div>
      {g.nodes.length === 0 ? <p className="muted">No notes yet.</p> : (
        <div className="graph-wrap">
          <svg viewBox={`${minX} ${minY} ${vw} ${vh}`} style={{ fontSize: font }} role="img" aria-label={`Graph of ${g.nodes.length} notes and ${g.edges.length} connections`} data-testid="graph-svg">
            {g.edges.map((e) => {
              const a = pos.get(e.from)!, b = pos.get(e.to)!
              const dim = near && !(near.has(e.from) && near.has(e.to) && (e.from === hover || e.to === hover))
              return <line key={e.from + e.to} x1={a.x} y1={a.y} x2={b.x} y2={b.y} className={`edge ${e.kind}`} opacity={dim ? 0.12 : 1} strokeWidth={e.kind === 'link' ? 2.5 : 1 + e.weight * 2} />
            })}
            {g.nodes.map((n) => {
              const c = noteColor(n.colorKey)
              const r = (7 + Math.min(10, n.degree * 1.5)) * (font / 18)
              const dim = near && !near.has(n.id)
              return (
                <g key={n.id} className="node" opacity={dim ? 0.25 : 1} tabIndex={0} role="button" aria-label={n.title}
                  onMouseEnter={() => setHover(n.id)} onMouseLeave={() => setHover(null)} onFocus={() => setHover(n.id)} onBlur={() => setHover(null)}
                  onClick={() => openNote(n.id)} onKeyDown={(e) => { if (e.key === 'Enter') openNote(n.id) }}>
                  <circle cx={n.x} cy={n.y} r={r} fill={dark ? c.darkBorder : c.lightBorder} stroke="var(--secondary)" strokeWidth={2} />
                  {(n.degree > 1 || hover === n.id || g.nodes.length < 40) && <text x={n.x} y={n.y - r - 6} textAnchor="middle">{n.title.length > 28 ? n.title.slice(0, 27) + '…' : n.title}</text>}
                </g>
              )
            })}
          </svg>
        </div>
      )}
    </div>
  )
}

// ---------------- Dashboard ----------------
export function DashboardScreen() {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const prefs = prefsStore.usePrefs()
  const cards = prefsStore.dashboardCards()
  const [editing, setEditing] = useState(false)
  const now = Date.now()
  const summary = useMemo(() => dailySummary(notes, now), [notes]) // eslint-disable-line react-hooks/exhaustive-deps
  const stats = useMemo(() => noteStats(notes, s.tags, now), [notes, s.tags]) // eslint-disable-line react-hooks/exhaustive-deps
  const resurfaced = useMemo(() => resurfacedNote(notes, now), [notes]) // eslint-disable-line react-hooks/exhaustive-deps
  const habits = notes.filter(isHabit)
  const journal = notes.find((n) => n.sourceFingerprint === `journal:${dayKey(now)}` && !n.isTrashed)
  const live = notes.filter((n) => !n.isTrashed && !n.isArchived && !isHabit(n))
  const body: Record<DashboardCard, React.ReactNode> = {
    today: (
      <>
        {summary.dueToday.length + summary.overdue.length + summary.openTasks.length + summary.habitsLeft.length === 0 && <p className="muted">Nothing due today.</p>}
        {summary.overdue.length > 0 && <NoteLinks label="Overdue" notes={summary.overdue} when />}
        {summary.dueToday.length > 0 && <NoteLinks label="Due today" notes={summary.dueToday} when />}
        {summary.openTasks.length > 0 && <div><strong className="small">Open in today's note</strong><ul className="dash-list">{summary.openTasks.map((t) => <li key={t.text}><button type="button" className="md-note-link" onClick={() => openNote(t.note.id)}>{t.text}</button></li>)}</ul></div>}
        {summary.habitsLeft.length > 0 && <p className="small"><strong>Habits left today:</strong> {summary.habitsLeft.map((h) => h.title).join(', ')}</p>}
      </>
    ),
    habits: habits.length === 0 ? <p className="muted">No habits yet. <a href="#/habits">Add one</a></p> : (
      <div className="habit-today">
        {habits.map((h) => {
          const done = habitDays(h).has(dayKey(now))
          return <button key={h.id} type="button" className={`chip${done ? ' selected' : ''}`} aria-pressed={done} onClick={() => void prefsStore.toggleHabit(h.id, dayKey(now))}><Icon name={done ? 'checkbox' : 'checkbox_blank'} size={18} />{h.title}</button>
        })}
      </div>
    ),
    journal: (
      <div>
        <p className="muted small" style={{ marginTop: 0 }}>{journal ? `Today's entry: ${fullText(journal).split(/\s+/).length} words` : "You haven't written today."}</p>
        <button type="button" className="btn tonal" data-testid="dash-journal-open" onClick={() => void openJournal()}>{journal ? 'Open today\u2019s entry' : 'Write today\u2019s entry'}</button>
      </div>
    ),
    resurfaced: resurfaced ? (
      <button type="button" className="card source-card" onClick={() => openNote(resurfaced.id)}>
        <strong>{noteTitle(resurfaced)}</strong>
        <span className="muted small" style={{ display: 'block' }}>From {new Date(resurfaced.createdAt).toLocaleDateString(undefined, { month: 'long', year: 'numeric' })}</span>
        <span className="small" style={{ display: 'block', marginTop: 4 }}>{fullText({ ...resurfaced, title: '' }).slice(0, 160)}</span>
      </button>
    ) : <p className="muted">Older notes will resurface here, one a day.</p>,
    stats: <StatsSummary stats={stats} />,
    recent: <NoteLinks notes={[...live].sort((a, b) => b.updatedAt - a.updatedAt).slice(0, 5)} />,
    pinned: <NoteLinks notes={live.filter((n) => n.isPinned).slice(0, 8)} />,
  }
  return (
    <div data-testid="dashboard-screen">
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'wrap', gap: 8 }}>
        <h1 className="page-title">Dashboard</h1>
        <div className="chips" style={{ margin: 0 }}>
          <button type="button" className="chip" data-testid="random-note" onClick={() => openRandom(notes)}><Icon name="shuffle" size={18} />Random note</button>
          <button type="button" className={`chip${editing ? ' selected' : ''}`} data-testid="customize-dashboard" onClick={() => setEditing(!editing)}><Icon name="dashboard" size={18} />{editing ? 'Done' : 'Customize'}</button>
        </div>
      </div>
      {editing && (
        <section className="panel" data-testid="dashboard-editor">
          <p className="muted small" style={{ marginTop: 0 }}>Choose the cards to show and their order. Saved on this device.</p>
          {DASHBOARD_CARDS.map((c) => {
            const on = cards.includes(c)
            return (
              <div key={c} className="row" style={{ gap: 8, padding: '4px 0' }}>
                <label className="row" style={{ flex: 1, gap: 8 }}><input type="checkbox" checked={on} onChange={() => void prefsStore.updatePrefs({ dashboardCards: on ? cards.filter((x) => x !== c) : [...cards, c] })} />{DASHBOARD_LABELS[c]}</label>
                <button type="button" className="icon-btn sm" aria-label={`Move ${DASHBOARD_LABELS[c]} up`} disabled={!on || cards.indexOf(c) === 0} onClick={() => void prefsStore.updatePrefs({ dashboardCards: moveCard(cards, c, -1) })}>↑</button>
                <button type="button" className="icon-btn sm" aria-label={`Move ${DASHBOARD_LABELS[c]} down`} disabled={!on || cards.indexOf(c) === cards.length - 1} onClick={() => void prefsStore.updatePrefs({ dashboardCards: moveCard(cards, c, 1) })}>↓</button>
              </div>
            )
          })}
          <label className="row" style={{ gap: 8, marginTop: 8 }}><input type="checkbox" checked={prefs.autoJournal} onChange={(e) => void prefsStore.updatePrefs({ autoJournal: e.target.checked })} />Create a journal entry automatically each day</label>
        </section>
      )}
      <div className="dash-grid">
        {cards.map((c) => (
          <section key={c} className="panel dash-card" data-testid={`dash-${c}`}>
            <h2 className="section-label">{DASHBOARD_LABELS[c]}</h2>
            {body[c]}
          </section>
        ))}
      </div>
    </div>
  )
}

function NoteLinks({ notes, label, when }: { notes: Note[]; label?: string; when?: boolean }) {
  if (!notes.length) return <p className="muted small">None.</p>
  return (
    <div>
      {label && <strong className="small">{label}</strong>}
      <ul className="dash-list">{notes.map((n) => (
        <li key={n.id}><button type="button" className="md-note-link" onClick={() => openNote(n.id)}>{noteTitle(n)}</button>{when && n.reminderTimeMillis && <span className="muted small"> · {formatWhen(n.reminderTimeMillis)}</span>}</li>
      ))}</ul>
    </div>
  )
}

export function openRandom(notes: Note[], excludeId: string | null = null) {
  const n = randomNote(notes, Math.random(), excludeId)
  if (n) openNote(n.id)
  else store.toast('No notes to pick from yet')
}

export async function openJournal() {
  const r = await prefsStore.openOrCreateJournal()
  if (r.created) freshNotes.add(r.note.id)
  openNote(r.note.id)
}

// ---------------- Statistics ----------------
function StatsSummary({ stats }: { stats: NoteStats }) {
  return (
    <div className="stat-tiles">
      <div><b>{stats.total}</b><span>notes</span></div>
      <div><b>{stats.words.toLocaleString()}</b><span>words</span></div>
      <div><b>{stats.createdThisMonth}</b><span>this month</span></div>
      <div><b>{stats.currentStreak}</b><span>day streak</span></div>
      <a href="#/stats" className="small" style={{ gridColumn: '1 / -1' }}>All statistics</a>
    </div>
  )
}

function Bars({ data, label }: { data: { label: string; count: number }[]; label: string }) {
  const max = Math.max(1, ...data.map((d) => d.count))
  return (
    <figure className="bars" aria-label={label}>
      {data.map((d) => (
        <div key={d.label} className="bar" title={`${d.label}: ${d.count}`}>
          <span className="bar-val">{d.count || ''}</span>
          <span className="bar-fill" style={{ height: `${(d.count / max) * 100}%` }} />
          <span className="bar-lbl">{d.label}</span>
        </div>
      ))}
    </figure>
  )
}

export function StatsScreen() {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const stats = useMemo(() => noteStats(notes, s.tags), [notes, s.tags])
  const spending = useMemo(() => summarizeSpending(notes, s.tags), [notes, s.tags])
  return (
    <div data-testid="stats-screen" style={{ maxWidth: 900 }}>
      <h1 className="page-title">Statistics</h1>
      <div className="panel spending-banner" data-testid="stats-open-spending" onClick={() => go('spending')} role="button" tabIndex={0} onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); go('spending') } }}>
        <div className="row" style={{ justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}>
          <div className="row" style={{ gap: 10, minWidth: 0 }}>
            <Icon name="receipt" size={22} />
            <div style={{ minWidth: 0 }}>
              <strong>Spending &amp; receipts</strong>
              <div className="muted small">
                {spending.byCurrency.length === 0
                  ? 'Roll up totals from receipts and amounts in your notes'
                  : `${spending.byCurrency.slice(0, 3).map((c) => c.formatted).join(' · ')} across ${spending.noteCount} note${spending.noteCount === 1 ? '' : 's'}`}
              </div>
            </div>
          </div>
          <span className="btn tonal" aria-hidden="true">View</span>
        </div>
      </div>
      <div className="stat-tiles wide">
        <div><b>{stats.total}</b><span>notes</span></div>
        <div><b>{stats.checklists}</b><span>checklists</span></div>
        <div><b>{stats.archived}</b><span>archived</span></div>
        <div><b>{stats.words.toLocaleString()}</b><span>words written</span></div>
        <div><b>{stats.attachments}</b><span>attachments</span></div>
        <div><b>{stats.activeDays}</b><span>active days</span></div>
        <div><b>{stats.currentStreak}</b><span>current streak</span></div>
        <div><b>{stats.longestStreak}</b><span>longest streak</span></div>
      </div>
      <section className="panel"><h2 className="section-label">Notes created per month</h2><Bars data={stats.perMonth} label="Notes created per month" /></section>
      <section className="panel"><h2 className="section-label">Busiest days (created or edited)</h2><Bars data={stats.perWeekday} label="Notes by weekday" /></section>
      <section className="panel"><h2 className="section-label">Top tags</h2>
        {stats.topTags.length ? <Bars data={stats.topTags.map((t) => ({ label: t.name, count: t.count }))} label="Top tags" /> : <p className="muted">No tags yet.</p>}
      </section>
    </div>
  )
}

// ---------------- Habits ----------------
export function HabitsScreen() {
  const notes = store.useNotes()
  const habits = notes.filter(isHabit)
  const [name, setName] = useState('')
  const now = Date.now()
  const grid = habitGrid(12, now)
  const today = dayKey(now)
  return (
    <div data-testid="habits-screen" style={{ maxWidth: 820 }}>
      <h1 className="page-title">Habits</h1>
      <p className="page-sub muted">Tick a habit each day you do it. Each habit is a note, so it syncs to your phone.</p>
      <form className="row" style={{ gap: 8, flexWrap: 'wrap' }} onSubmit={async (e) => { e.preventDefault(); if (!name.trim()) return; await prefsStore.createHabit(name); setName('') }}>
        <input className="input" style={{ flex: '1 1 220px' }} value={name} placeholder="New habit, e.g. Walk 30 minutes" data-testid="habit-name" onChange={(e) => setName(e.target.value)} aria-label="New habit" />
        <button type="submit" className="btn primary" disabled={!name.trim()} data-testid="habit-add">Add habit</button>
      </form>
      {habits.length === 0 && <p className="muted">No habits yet.</p>}
      {habits.map((h) => {
        const days = habitDays(h)
        const st = habitStats(days, now)
        return (
          <section key={h.id} className="panel habit" data-testid="habit">
            <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
              <button type="button" className={`chip${st.doneToday ? ' selected' : ''}`} aria-pressed={st.doneToday} data-testid="habit-today" onClick={() => void prefsStore.toggleHabit(h.id, today)}>
                <Icon name={st.doneToday ? 'checkbox' : 'checkbox_blank'} size={18} />Today
              </button>
              <button type="button" className="md-note-link" style={{ fontWeight: 600, fontSize: 17 }} onClick={() => openNote(h.id)}>{h.title || 'Habit'}</button>
              <span className="muted small" style={{ marginLeft: 'auto' }}>{st.current} day streak · best {st.longest} · {st.last30}/30 days</span>
            </div>
            <div className="habit-grid" role="grid" aria-label={`${h.title}: last 12 weeks`}>
              {grid.map((week) => (
                <div key={week[0]} role="row">
                  {week.map((d) => (
                    <button key={d} type="button" role="gridcell" disabled={d > today} aria-label={`${d}${days.has(d) ? ', done' : ''}`} title={d}
                      className={`habit-cell${days.has(d) ? ' on' : ''}${d === today ? ' today' : ''}`} onClick={() => void prefsStore.toggleHabit(h.id, d)} />
                  ))}
                </div>
              ))}
            </div>
          </section>
        )
      })}
    </div>
  )
}

// ---------------- Map ----------------
export function MapScreen() {
  const notes = store.useNotes()
  const points = useMemo(() => mapPoints(notes), [notes])
  const wrap = useRef<HTMLDivElement>(null)
  const [size, setSize] = useState({ w: 800, h: 520 })
  const [view, setView] = useState<{ zoom: number; cx: number; cy: number } | null>(null)
  const [sel, setSel] = useState<string | null>(null)
  const drag = useRef<{ x: number; y: number; cx: number; cy: number } | null>(null)
  useEffect(() => {
    const el = wrap.current
    if (!el) return
    const ro = new ResizeObserver(() => setSize({ w: el.clientWidth, h: el.clientHeight }))
    ro.observe(el)
    return () => ro.disconnect()
  }, [])
  const v = view ?? fitMap(points, size.w, size.h)
  const zoomBy = (d: number) => {
    const z = Math.max(1, Math.min(18, v.zoom + d))
    const f = 2 ** (z - v.zoom)
    setView({ zoom: z, cx: v.cx * f, cy: v.cy * f })
  }
  const selected = points.find((p) => p.id === sel)
  return (
    <div data-testid="map-screen">
      <h1 className="page-title">Map</h1>
      <p className="page-sub muted">Notes that have a place. {points.length === 0 ? 'Add a location to a note to see it here.' : `${points.length} note${points.length === 1 ? '' : 's'}.`}</p>
      <div className="map" ref={wrap}
        onPointerDown={(e) => { (e.target as HTMLElement).setPointerCapture?.(e.pointerId); drag.current = { x: e.clientX, y: e.clientY, cx: v.cx, cy: v.cy } }}
        onPointerMove={(e) => { const d = drag.current; if (d) setView({ zoom: v.zoom, cx: d.cx - (e.clientX - d.x), cy: d.cy - (e.clientY - d.y) }) }}
        onPointerUp={() => { drag.current = null }}
        onWheel={(e) => zoomBy(e.deltaY < 0 ? 1 : -1)}>
        {visibleTiles(v.zoom, v.cx, v.cy, size.w, size.h).map((t) => (
          <img key={`${v.zoom}/${t.x}/${t.y}`} src={t.url} alt="" draggable={false} onError={(e) => { e.currentTarget.style.visibility = 'hidden' }} className="map-tile" style={{ left: t.left, top: t.top, width: TILE_SIZE, height: TILE_SIZE }} />
        ))}
        {points.map((p) => {
          const [x, y] = project(p.lat, p.lng, v.zoom)
          return (
            <button key={p.id} type="button" className={`map-pin${sel === p.id ? ' sel' : ''}`} aria-label={p.title} title={p.title} data-testid="map-pin"
              style={{ left: x - (v.cx - size.w / 2), top: y - (v.cy - size.h / 2) }}
              onPointerDown={(e) => e.stopPropagation()} onClick={() => setSel(p.id)}><Icon name="place" size={30} /></button>
          )
        })}
        <div className="map-zoom">
          <button type="button" className="icon-btn" aria-label="Zoom in" onPointerDown={(e) => e.stopPropagation()} onClick={() => zoomBy(1)}>+</button>
          <button type="button" className="icon-btn" aria-label="Zoom out" onPointerDown={(e) => e.stopPropagation()} onClick={() => zoomBy(-1)}>−</button>
        </div>
        <span className="map-credit">© <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">OpenStreetMap</a> contributors</span>
      </div>
      {selected && (
        <div className="panel row" style={{ gap: 8 }}>
          <strong style={{ flex: 1 }}>{selected.title}</strong>
          <button type="button" className="btn tonal" onClick={() => openNote(selected.id)}>Open note</button>
        </div>
      )}
      {points.length > 0 && (
        <ul className="dash-list">{points.map((p) => <li key={p.id}><button type="button" className="md-note-link" onClick={() => { setSel(p.id); const [x, y] = project(p.lat, p.lng, Math.max(v.zoom, 13)); setView({ zoom: Math.max(v.zoom, 13), cx: x, cy: y }) }}>{p.title}</button></li>)}</ul>
      )}
    </div>
  )
}

// ---------------- Note insights panel ----------------
const ENTITY_LABELS: [keyof Entities, string][] = [
  ['people', 'People'], ['places', 'Places'], ['dates', 'Dates'], ['amounts', 'Amounts'], ['emails', 'Emails'], ['phones', 'Phones'], ['links', 'Links'], ['topics', 'Topics'],
]

/** Related notes (with "link it"), suggested tags and what the note mentions; ✨ Deeper insights with an AI key. */
export function NoteInsights({ note, onInsertLink, onPatch, onAddImages, onInsertQr, onSetupAiKey, openRequest = 0, autoRun = false, onAutoRunConsumed }: {
  note: Note
  onInsertLink?: (title: string) => void
  /** Saves a change to the note through the editor, as one version; absent when the note can't be edited. */
  onPatch?: (patch: Partial<Note>, label: string) => Promise<void>
  /** Downloads and attaches selected suggested web images offline to this note. */
  onAddImages?: (images: WebImageResult[]) => Promise<{ added: number; corsBlocked: number }>
  /** Inserts a freshly reconstructed crisp square QR PNG from a note photo. */
  onInsertQr?: (payload: string) => Promise<void>
  /** Opens the "Add an AI key" screen safely (e.g. checking for unsaved note changes first). */
  onSetupAiKey?: () => void
  /** Increment to expand the panel and scroll it into view (e.g. from the top-bar ✨ AI dialog). */
  openRequest?: number
  /** When true, runs Deeper insights once when open and notifies [onAutoRunConsumed]. */
  autoRun?: boolean
  onAutoRunConsumed?: () => void
}) {
  const ai = vault.useAiState()
  const notes = store.useNotes()
  const tags = store.useStore((s) => s.tags)
  const [open, setOpen] = useState(false)
  const detailsRef = useRef<HTMLDetailsElement>(null)
  const handledOpenRef = useRef(0)
  useEffect(() => {
    if (openRequest > handledOpenRef.current) {
      handledOpenRef.current = openRequest
      setOpen(true)
      requestAnimationFrame(() => detailsRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' }))
    }
  }, [openRequest])
  const related = useMemo(() => (open ? relatedNotes(note, notes, tags) : []), [open, note, notes, tags])
  const linkedKeys = useMemo(() => (open ? linkedTitleKeys(note) : new Set<string>()), [open, note])
  const tagSuggestions = useMemo(() => (open ? suggestTags(note, notes, tags) : []), [open, note, notes, tags])
  const entities = useMemo(() => (open ? extractEntities(fullText(note)) : null), [open, note])
  if (note.isLocked || note.sensitiveKey) return null
  return (
    <details ref={detailsRef} className="insights" data-testid="note-insights" open={open} onToggle={(e) => setOpen((e.target as HTMLDetailsElement).open)}>
      <summary><Icon name="hub" size={18} /><span>{ai.sealed ? 'Insights: related notes, tags & Deeper insights' : 'Insights: related notes, tags and mentions'}</span></summary>
      {open && <>
        <DeepInsightsSection note={note} onInsertLink={onInsertLink} onPatch={onPatch} onAddImages={onAddImages} onSetupAiKey={onSetupAiKey} autoRun={autoRun} onAutoRunConsumed={onAutoRunConsumed} />
        <QrPhotoSection note={note} onInsertQr={onInsertQr} inInsights />
        <div className="insights-sec">
          <strong>Related notes</strong>
          {related.length === 0 ? <p className="muted small">No similar notes found.</p> : (
            <ul className="dash-list" data-testid="related-notes">{related.map((r) => {
              const title = r.note.title.trim()
              const already = !!title && linkedKeys.has(normalizeTitle(title))
              return (
                <li key={r.note.id}>
                  <button type="button" className="md-note-link" onClick={() => openNote(r.note.id)}>{noteTitle(r.note)}</button>
                  <span className="muted small"> · {r.reasons.join(', ')}</span>
                  {onInsertLink && title && (already
                    ? <span className="muted small" data-testid="related-linked" style={{ marginLeft: 6 }}><Icon name="check" size={14} /> Linked</span>
                    : <button type="button" className="btn text sm" onClick={() => onInsertLink(title)}>Link it</button>)}
                </li>
              )
            })}</ul>
          )}
        </div>
        {tagSuggestions.length > 0 && (
          <div className="insights-sec">
            <strong>Suggested tags</strong>
            <div className="chips" data-testid="tag-suggestions">{tagSuggestions.map((t) => (
              <button key={t.id} type="button" className="chip" onClick={() => void store.setNoteTags([note.id], t.id, true)}><Icon name="add" size={16} />{t.name}</button>
            ))}</div>
          </div>
        )}
        {entities && (
          <div className="insights-sec" data-testid="entities">
            <strong>Mentioned</strong>
            {ENTITY_LABELS.filter(([k]) => entities[k].length).map(([k, label]) => (
              <div key={k} className="small"><span className="muted">{label}:</span> {entities[k].map((v, i) => (
                <span key={v}>{i > 0 && ', '}<button type="button" className="md-note-link" onClick={() => { go(`ask?q=${encodeURIComponent(v)}`) }}>{v}</button></span>
              ))}</div>
            ))}
            {ENTITY_LABELS.every(([k]) => !entities[k].length) && <p className="muted small">Nothing found.</p>}
          </div>
        )}
      </>}
    </details>
  )
}

/**
 * ✨ Conversational Deeper insights: starts with either a one-tap full web-grounded research report
 * or a direct custom question, then continues as a multi-turn thread where every reply returns a
 * direct answer plus fresh actionable facts, links, suggestions, to-dos, dates, tags, and tappable
 * next-question chips. Persisted locally per note with an Expand modal for longer threads.
 * Same section on Android (DeepInsightsSection in AiDeepInsightsUi.kt).
 */
function DeepInsightsSection({ note, onInsertLink, onPatch, onAddImages, onSetupAiKey, autoRun = false, onAutoRunConsumed }: { note: Note; onInsertLink?: (title: string) => void; onPatch?: (patch: Partial<Note>, label: string) => Promise<void>; onAddImages?: (images: WebImageResult[]) => Promise<{ added: number; corsBlocked: number }>; onSetupAiKey?: () => void; autoRun?: boolean; onAutoRunConsumed?: () => void }) {
  const ai = vault.useAiState()
  const keySyncState = keySync.useAiKeySyncState()
  const notes = store.useNotes()
  const tags = store.useStore((s) => s.tags)
  const [syncPw, setSyncPw] = useState('')
  const [syncErr, setSyncErr] = useState('')
  const [syncBusy, setSyncBusy] = useState(false)
  const [thread, setThread] = useState<deep.DeepThread | null>(() => (isPrivate(note) ? null : deep.loadThread(note.id)))
  const [includeImages, setIncludeImages] = useState<boolean>(() => deep.getIncludeWebImages())
  const [hasSeen, setHasSeen] = useState<boolean>(() => !isPrivate(note) && deep.hasSeenHistory(note.id))
  const [selectedImages, setSelectedImages] = useState<Record<string, string[]>>({})
  const [savingImagesFor, setSavingImagesFor] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [busyMode, setBusyMode] = useState<'initial' | 'more' | 'followup_web' | 'followup_local'>('initial')
  const [error, setError] = useState('')
  const [wantUnlock, setWantUnlock] = useState(false)
  const [pendingAction, setPendingAction] = useState<{ kind: 'initial'; unmasked: boolean } | { kind: 'more'; unmasked: boolean } | { kind: 'followup'; question: string; unmasked: boolean } | null>(null)
  const [draftQ, setDraftQ] = useState('')
  const [webSearch, setWebSearch] = useState(true)
  const [expanded, setExpanded] = useState(false)
  const [preview, setPreview] = useState<{ turnId: string; images: WebImageResult[]; index: number } | null>(null)
  const controller = useRef<AbortController | null>(null)
  const expandedScrollRef = useRef<HTMLDivElement>(null)

  useEffect(() => () => controller.current?.abort(), [])
  useEffect(() => {
    if (isPrivate(note)) {
      deep.clearThread(note.id)
      deep.resetSeenHistory(note.id)
      setThread(null)
      setHasSeen(false)
      return
    }
    setThread(deep.loadThread(note.id))
    setHasSeen(deep.hasSeenHistory(note.id))
    setSelectedImages({})
    setPreview(null)
    setError('')
    setDraftQ('')
  }, [note.id, note.isLocked, note.sensitiveKey])

  const mask = ai.prefs.maskPersonal
  const tagPath = (id: string) => store.tagPath(id).replace(/ › /g, '/')
  const turns = thread?.turns ?? []

  const commitThread = (nextTurns: deep.DeepTurn[]) => {
    const next: deep.DeepThread = { noteId: note.id, updatedAt: Date.now(), turns: nextTurns }
    deep.saveThread(next)
    setThread(next)
  }

  const runInitial = async (unmasked = false) => {
    const cfg = vault.config()
    if (!cfg) { setPendingAction({ kind: 'initial', unmasked }); setWantUnlock(true); return }
    setWantUnlock(false)
    setPendingAction(null)
    setBusy(true)
    setBusyMode(hasSeen ? 'more' : 'initial')
    setError('')
    controller.current = new AbortController()
    try {
      const priorSeen = deep.loadSeenHistory(note.id)
      const allTags = [...new Set(tags.map((t) => tagPath(t.id)))].sort()
      const opts: deep.DeepOptions = { mask: mask && !unmasked, maskNames: ai.prefs.maskNames, webSearch: true, includeImages }
      const r = await deep.runDeepInsights(cfg, note, notes, tags, note.tagIds.map(tagPath), allTags, opts, controller.current.signal)
      const updatedSeen = deep.recordSeenHistory(note.id, r)
      setHasSeen(deep.hasSeenHistory(note.id))
      deep.remember(note, r)
      const roundLabel = !deep.isSeenHistoryEmpty(priorSeen) ? `Fresh insights · Round ${Math.max(2, updatedSeen.rounds ?? 2)}` : null
      const turn: deep.DeepTurn = { id: uuid(), question: null, webSearch: true, result: r, createdAt: Date.now(), addedKeys: [], roundLabel }
      commitThread([turn])
    } catch (e) {
      if ((e as Error).name !== 'AbortError') setError((e as Error).message)
    } finally {
      setBusy(false)
      controller.current = null
    }
  }

  const runMore = async (unmasked = false) => {
    if (busy) return
    const cfg = vault.config()
    if (!cfg) { setPendingAction({ kind: 'more', unmasked }); setWantUnlock(true); return }
    setWantUnlock(false)
    setPendingAction(null)
    setBusy(true)
    setBusyMode('more')
    setError('')
    controller.current = new AbortController()
    try {
      const allTags = [...new Set(tags.map((t) => tagPath(t.id)))].sort()
      const opts: deep.DeepOptions = { mask: mask && !unmasked, maskNames: ai.prefs.maskNames, webSearch: true, includeImages }
      const r = await deep.runDeepInsights(cfg, note, notes, tags, note.tagIds.map(tagPath), allTags, opts, controller.current.signal)
      const updatedSeen = deep.recordSeenHistory(note.id, r)
      setHasSeen(deep.hasSeenHistory(note.id))
      const nextRound = Math.max(turns.length + 1, updatedSeen.rounds ?? turns.length + 1)
      const turn: deep.DeepTurn = {
        id: uuid(),
        question: null,
        webSearch: true,
        result: r,
        createdAt: Date.now(),
        addedKeys: [],
        roundLabel: `More insights · Round ${nextRound}`,
      }
      commitThread([...turns, turn])
      requestAnimationFrame(() => {
        if (expandedScrollRef.current) expandedScrollRef.current.scrollTop = expandedScrollRef.current.scrollHeight
      })
    } catch (e) {
      if ((e as Error).name !== 'AbortError') setError((e as Error).message)
    } finally {
      setBusy(false)
      controller.current = null
    }
  }

  const sendQuestion = async (rawQuestion: string, unmasked = false) => {
    const q = rawQuestion.trim()
    if (!q || busy) return
    const cfg = vault.config()
    if (!cfg) { setPendingAction({ kind: 'followup', question: q, unmasked }); setWantUnlock(true); return }
    setWantUnlock(false)
    setPendingAction(null)
    setDraftQ('')
    setBusy(true)
    setBusyMode(webSearch ? 'followup_web' : 'followup_local')
    setError('')
    controller.current = new AbortController()
    try {
      const allTags = [...new Set(tags.map((t) => tagPath(t.id)))].sort()
      const opts: deep.DeepOptions = { mask: mask && !unmasked, maskNames: ai.prefs.maskNames, webSearch, includeImages }
      const r = await deep.runDeepFollowUp(cfg, note, notes, tags, note.tagIds.map(tagPath), allTags, turns, q, opts, controller.current.signal)
      deep.recordSeenHistory(note.id, r)
      setHasSeen(deep.hasSeenHistory(note.id))
      const turn: deep.DeepTurn = { id: uuid(), question: q, webSearch, result: r, createdAt: Date.now(), addedKeys: [] }
      commitThread([...turns, turn])
      requestAnimationFrame(() => {
        if (expandedScrollRef.current) expandedScrollRef.current.scrollTop = expandedScrollRef.current.scrollHeight
      })
    } catch (e) {
      if ((e as Error).name !== 'AbortError') {
        setError((e as Error).message)
        setDraftQ(q)
      }
    } finally {
      setBusy(false)
      controller.current = null
    }
  }

  // Unlocking from here carries straight on with the pending request.
  useEffect(() => {
    if (!wantUnlock || !ai.unlocked || !pendingAction) return
    if (pendingAction.kind === 'initial') void runInitial(pendingAction.unmasked)
    else if (pendingAction.kind === 'more') void runMore(pendingAction.unmasked)
    else void sendQuestion(pendingAction.question, pendingAction.unmasked)
  }, [wantUnlock, ai.unlocked]) // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (autoRun) {
      onAutoRunConsumed?.()
      if (!turns.length && !busy) void runInitial()
    }
  }, [autoRun]) // eslint-disable-line react-hooks/exhaustive-deps

  if (isPrivate(note)) return null
  if (!ai.sealed) {
    const remoteEnv = keySync.hasImportableRemote(keySyncState, false) ? keySyncState.remoteEnvelope : null
    if (remoteEnv) {
      const pInfo = providerInfo(remoteEnv.provider)
      const unlockSynced = async () => {
        if (!syncPw || syncBusy) return
        setSyncBusy(true)
        setSyncErr('')
        try {
          const payload = await keySync.openSyncEnvelope(remoteEnv, syncPw)
          if (!payload) { setSyncErr('Wrong AI sync passphrase.'); return }
          await vault.importFromSyncPayload(payload, syncPw)
          keySync.markImportedRemote(remoteEnv)
          setSyncPw('')
          store.toast(`${pInfo.name} key unlocked and ready`)
        } finally {
          setSyncBusy(false)
        }
      }
      return (
        <form
          className="insights-sec deep-insights-setup"
          data-testid="deep-insights-sync-unlock"
          onSubmit={(e) => { e.preventDefault(); void unlockSynced() }}
        >
          <div className="row" style={{ gap: 6, alignItems: 'flex-start', flexWrap: 'nowrap', marginBottom: 6 }}>
            <span style={{ flex: 'none', marginTop: 2, display: 'inline-flex' }}><Icon name="sparkle" size={16} /></span>
            <span>
              <strong>Synced {pInfo.name} key found</strong> — unlock once to use Deeper insights on this browser.
            </span>
          </div>
          <div className="row" style={{ gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
            <input
              className="input"
              type="password"
              style={{ flex: '1 1 180px' }}
              placeholder="AI sync passphrase"
              aria-label="AI sync passphrase"
              autoComplete="current-password"
              value={syncPw}
              onChange={(e) => { setSyncPw(e.target.value); setSyncErr('') }}
              data-testid="deep-insights-sync-password"
            />
            <button
              type="submit"
              className="btn primary sm"
              disabled={!syncPw || syncBusy}
              data-testid="deep-insights-sync-submit"
            >
              {syncBusy ? 'Unlocking…' : 'Unlock & import'}
            </button>
            <button
              type="button"
              className="btn text sm"
              data-testid="deep-insights-setup-btn"
              onClick={() => { if (onSetupAiKey) onSetupAiKey(); else go('ai') }}
            >
              Add different key
            </button>
          </div>
          {syncErr && <p className="error-text small" role="alert" style={{ margin: '6px 0 0' }}>{syncErr}</p>}
          <p className="muted small" style={{ margin: '4px 0 0' }}>
            {remoteEnv.updatedBy ? `Synced from ${remoteEnv.updatedBy} · ` : ''}End-to-end encrypted in Google Drive AppData.
          </p>
        </form>
      )
    }
    return (
      <div className="insights-sec deep-insights-setup" data-testid="deep-insights-setup">
        <div className="row" style={{ gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
          <span className="row" style={{ gap: 6, alignItems: 'flex-start', flexWrap: 'nowrap', flex: '1 1 180px' }}>
            <span style={{ flex: 'none', marginTop: 2, display: 'inline-flex' }}><Icon name="sparkle" size={16} /></span>
            <span><strong>Deeper insights</strong> — set up an AI key on this device to research notes on the web.</span>
          </span>
          <button
            type="button"
            className="btn tonal sm"
            data-testid="deep-insights-setup-btn"
            onClick={() => { if (onSetupAiKey) onSetupAiKey(); else go('ai') }}
          >
            <Icon name="key" size={16} />
            Add an AI key
          </button>
        </div>
        <p className="muted small" style={{ margin: '4px 0 0' }}>
          Your AI key stays encrypted in this browser only unless you turn on encrypted AI key sync.
        </p>
      </div>
    )
  }
  const byId = new Map(notes.map((n) => [n.id, n]))
  const linkedKeys = linkedTitleKeys(note)
  const mark = (turnId: string, key: string) => {
    const updated = deep.markTurnAdded(note.id, turnId, key)
    if (updated) setThread(updated)
  }
  const appendText = async (text: string, label: string, turnId: string, key: string) => {
    if (!onPatch || !text.trim()) return
    await onPatch({ body: `${note.body.replace(/\s+$/, '')}${note.body.trim() ? '\n\n' : ''}${text}` }, label)
    mark(turnId, key)
  }
  const addTag = async (path: string, turnId: string, key: string) => {
    const tag = await store.ensureTagPath(path)
    if (!tag) return
    if (onPatch) await onPatch({ tagIds: [...new Set([...note.tagIds, tag.id])] }, 'Tag added by AI')
    else await store.setNoteTags([note.id], tag.id, true)
    mark(turnId, key)
  }
  const addTodos = async (todos: string[], turnId: string, key: string) => {
    if (!onPatch) return
    if (note.noteType === 'CHECKLIST') {
      const items = [...note.checklist].sort((a, b) => a.sortOrder - b.sortOrder)
      await onPatch({ checklist: [...items, ...todos.map((t, i) => newChecklistItem(t, { sortOrder: items.length + i }))] }, 'To-dos added by AI')
    } else {
      await onPatch({ body: `${note.body.replace(/\s+$/, '')}${note.body.trim() ? '\n\n' : ''}${todos.map((t) => `- [ ] ${t}`).join('\n')}` }, 'To-dos added by AI')
    }
    mark(turnId, key)
  }
  const todosNote = async (todos: string[], turnId: string) => {
    const n = await store.createNote({
      title: `To-dos: ${noteTitle(note)}`, noteType: 'CHECKLIST', tagIds: note.tagIds,
      checklist: todos.map((t, i) => newChecklistItem(t, { sortOrder: i })),
    }, 'AI: to-dos')
    mark(turnId, 'todos')
    store.toast('Saved as a new checklist', { label: 'Open', run: () => openNote(n.id) })
  }
  const setReminder = async (ms: number, turnId: string, key: string) => {
    if (onPatch) await onPatch({ reminderTimeMillis: ms }, 'Reminder set by AI')
    else await store.setReminders([note.id], ms)
    mark(turnId, key)
    store.toast(`Reminder set for ${new Date(ms).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })}`)
  }
  const resetThread = () => {
    controller.current?.abort()
    deep.clearThread(note.id)
    deep.clearCache()
    setThread(null)
    setError('')
    setDraftQ('')
    setExpanded(false)
    setPreview(null)
  }
  const resetSeen = () => {
    deep.resetSeenHistory(note.id)
    setHasSeen(false)
    store.toast('Deeper insights history reset for this note')
  }
  const fmt = (ms: number) => new Date(ms).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })
  const Done = () => <span className="muted small"><Icon name="check" size={14} /> Done</span>

  const renderMaskControls = (inDialog: boolean) => (
    <div className="row small" style={{ gap: 12, flexWrap: 'wrap', alignItems: 'center' }} data-testid={inDialog ? 'exp-deep-mask' : 'deep-mask'}>
      <label className="row" style={{ gap: 6 }}>
        <input
          type="checkbox"
          checked={includeImages}
          data-testid={inDialog ? 'exp-deep-include-images' : 'deep-include-images'}
          onChange={(e) => { setIncludeImages(e.target.checked); deep.setIncludeWebImages(e.target.checked) }}
        />
        Include web images
      </label>
      <label className="row" style={{ gap: 6 }}><input type="checkbox" checked={mask} data-testid={inDialog ? 'exp-deep-mask-toggle' : 'deep-mask-toggle'} onChange={(e) => vault.updatePrefs({ maskPersonal: e.target.checked })} />Mask personal details</label>
      {mask && <label className="row" style={{ gap: 6 }}><input type="checkbox" checked={ai.prefs.maskNames} onChange={(e) => vault.updatePrefs({ maskNames: e.target.checked })} />Also mask names</label>}
    </div>
  )

  const provider = providerInfo(ai.sealed.provider)
  const activeModel = ai.sealed.model || provider.defaultModel
  const firstKind = turns[0]?.result.kind ?? null
  const latestFollowUps = turns[turns.length - 1]?.result.followUps ?? []

  const renderTurn = (turn: deep.DeepTurn, idx: number, inDialog: boolean) => {
    const r = turn.result
    const isFirst = idx === 0 && !inDialog
    const done = new Set(turn.addedKeys)
    const related = r.related.filter((rel) => byId.has(rel.noteId))
    const tid = (base: string, indexed: string) => (inDialog ? `exp-${indexed}-${idx}` : isFirst ? base : `${indexed}-${idx}`)
    const addHeading = turn.question ? `### ${turn.question}` : '## From the web'

    return (
      <div key={turn.id} className={idx > 0 ? 'deep-turn deep-turn-sep' : 'deep-turn'} data-testid={inDialog ? `exp-deep-turn-${idx}` : `deep-turn-${idx}`}>
        {turn.question ? (
          <div className="deep-turn-q" data-testid={inDialog ? `exp-deep-question-${idx}` : `deep-turn-question-${idx}`}>
            <span>{turn.question}</span>
            {!turn.webSearch && <span className="muted small"> · Note only</span>}
          </div>
        ) : turn.roundLabel ? (
          <div className="deep-round-pill" data-testid={inDialog ? `exp-deep-round-label-${idx}` : `deep-round-label-${idx}`}>
            <Icon name="sparkle" size={14} />
            <span>{turn.roundLabel}</span>
          </div>
        ) : null}
        {r.usedBackupKey && <p className="muted small" style={{ margin: '4px 0' }} data-testid={isFirst ? 'deep-used-backup' : undefined}>Your main key is out of credits or quota, so your backup key answered.</p>}
        {r.summary && (
          <>
            <p className="deep-summary" data-testid={tid('deep-summary', 'deep-turn-answer')}>{r.summary}</p>
            <div className="deep-answer-actions">
              {onPatch && (done.has('answer') ? <Done /> : (
                <button
                  type="button"
                  className="btn text sm"
                  data-testid={tid('deep-add-answer', 'deep-turn-add-answer')}
                  onClick={() => void appendText(deep.answerAsMarkdown(turn.question, r.summary!), 'AI answer added', turn.id, 'answer')}
                >
                  <Icon name="add" size={14} />Add answer to note
                </button>
              ))}
              <button
                type="button"
                className="btn text sm"
                onClick={() => void copyText(r.summary!).then(() => store.toast('Copied answer'))}
              >
                <Icon name="copy" size={14} />Copy
              </button>
            </div>
          </>
        )}

        {r.facts.length > 0 && <div className="deep-block" data-testid={tid('deep-facts', 'deep-turn-facts')}>
          <div className="row" style={{ alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
            <span className="muted small" style={{ flex: '1 1 auto' }}>Key facts</span>
            {onPatch && (done.has('web') ? <Done /> : <button type="button" className="btn text sm" data-testid={tid('deep-add-all', 'deep-turn-add-all')} onClick={() => void appendText(deep.asMarkdown(r, addHeading), 'Facts and links added by AI', turn.id, 'web')}><Icon name="add" size={16} />Add facts and links to note</button>)}
          </div>
          <dl className="deep-facts">{r.facts.map((f, i) => (
            <div key={i}><dt>{f.label}</dt><dd>{f.value}{onPatch && !done.has('web') && (done.has(`fact${i}`) ? null : <button type="button" className="btn text sm" aria-label={`Add ${f.label} to note`} title="Add to note" onClick={() => void appendText(`- **${f.label}:** ${f.value}`, 'Fact added by AI', turn.id, `fact${i}`)}><Icon name="add" size={14} /></button>)}</dd></div>
          ))}</dl>
        </div>}

        {r.links.length > 0 && <div className="deep-block" data-testid={tid('deep-links', 'deep-turn-links')}>
          <span className="muted small">Useful links</span>
          <ul className="dash-list">{r.links.map((l, i) => (
            <li key={l.url}>
              <a href={l.url} target="_blank" rel="noopener noreferrer">{l.title}</a>
              <span className="muted small"> · {hostOf(l.url)}{l.why && ` · ${l.why}`}</span>
              {onPatch && !done.has('web') && !done.has(`link${i}`) && <button type="button" className="btn text sm" onClick={() => void appendText(`[${l.title}](${l.url})`, 'Link added by AI', turn.id, `link${i}`)}>Add to note</button>}
            </li>
          ))}</ul>
        </div>}

        {r.suggestions.length > 0 && <div className="deep-block" data-testid={tid('deep-suggestions', 'deep-turn-suggestions')}>
          <span className="muted small">Suggestions</span>
          <ul className="dash-list">{r.suggestions.map((s, i) => {
            const key = `sug${i}`
            const ms = s.type === 'reminder' && s.at ? parseLocalTime(s.at) : null
            const target = s.noteId ? byId.get(s.noteId) : undefined
            const action = done.has(key) ? <Done />
              : ms && ms > Date.now() ? <button type="button" className="btn text sm" onClick={() => void setReminder(ms, turn.id, key)}><Icon name="alarm" size={14} />Remind me {fmt(ms)}</button>
              : s.type === 'todo' && s.value && onPatch ? <button type="button" className="btn text sm" onClick={() => void addTodos([s.value!], turn.id, key)}>Add to-do</button>
              : s.type === 'tag' && s.value ? <button type="button" className="btn text sm" onClick={() => void addTag(s.value!, turn.id, key)}>Add tag {s.value}</button>
              : s.type === 'link_note' && target?.title.trim() && onInsertLink ? (
                linkedKeys.has(normalizeTitle(target.title))
                  ? <span className="muted small" data-testid={isFirst ? 'deep-sug-linked' : undefined}><Icon name="check" size={14} /> Linked</span>
                  : <button type="button" className="btn text sm" onClick={() => { onInsertLink(target.title.trim()); mark(turn.id, key) }}>Link {target.title.trim()}</button>
              )
              : onPatch ? <button type="button" className="btn text sm" onClick={() => void appendText(`- ${s.text}`, 'Suggestion added by AI', turn.id, key)}>Add to note</button>
              : null
            return <li key={key} className="small">{s.text} {action}</li>
          })}</ul>
        </div>}

        {related.length > 0 && <div className="deep-block">
          <span className="muted small">Related in meaning</span>
          <ul className="dash-list" data-testid={tid('deep-related', 'deep-turn-related')}>{related.map((rel) => {
            const n = byId.get(rel.noteId)!
            const title = n.title.trim()
            const relKey = `rel:${n.id}`
            const already = done.has(relKey) || (!!title && linkedKeys.has(normalizeTitle(title)))
            return (
              <li key={rel.noteId}>
                <button type="button" className="md-note-link" onClick={() => openNote(n.id)}>{noteTitle(n)}</button>
                {rel.why && <span className="muted small"> · {rel.why}</span>}
                {onInsertLink && title && (already
                  ? <span className="muted small" data-testid={isFirst ? 'deep-related-linked' : undefined} style={{ marginLeft: 6 }}><Icon name="check" size={14} /> Linked</span>
                  : <button type="button" className="btn text sm" onClick={() => { onInsertLink(title); mark(turn.id, relKey) }}>Link it</button>)}
              </li>
            )
          })}</ul>
        </div>}

        {r.tags.length > 0 && <div className="deep-block">
          <span className="muted small">Suggested tags</span>
          <div className="chips" data-testid={tid('deep-tags', 'deep-turn-tags')}>{r.tags.map((t) => {
            const added = done.has(`tag:${t}`)
            return <button key={t} type="button" className={`chip${added ? ' selected' : ''}`} disabled={added} onClick={() => void addTag(t, turn.id, `tag:${t}`)}><Icon name={added ? 'check' : 'add'} size={16} />{t}</button>
          })}</div>
        </div>}

        {r.dates.length > 0 && <div className="deep-block" data-testid={tid('deep-dates', 'deep-turn-dates')}>
          <span className="muted small">Dates</span>
          {r.dates.map((d, i) => {
            const ms = parseLocalTime(d.at)
            const key = `date${i}`
            return (
              <div key={key} className="row small" style={{ gap: 8, alignItems: 'center', flexWrap: 'wrap', margin: '2px 0' }}>
                <span style={{ flex: '1 1 140px' }}><b>{d.what || 'Date'}</b> · {ms ? fmt(ms) : d.at}</span>
                {ms && ms > Date.now() && (done.has(key) ? <span className="muted small">Reminder set</span>
                  : <button type="button" className="btn text sm" data-testid={isFirst ? 'deep-set-reminder' : undefined} onClick={() => void setReminder(ms, turn.id, key)}><Icon name="alarm" size={16} />Remind me</button>)}
              </div>
            )
          })}
        </div>}

        {r.todos.length > 0 && <div className="deep-block" data-testid={tid('deep-todos', 'deep-turn-todos')}>
          <span className="muted small">To-dos</span>
          <ul className="dash-list" style={{ marginTop: 2 }}>{r.todos.map((t) => <li key={t} className="small">{t}</li>)}</ul>
          {done.has('todos') ? <span className="muted small">Added.</span> : (
            <div className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
              {onPatch && <button type="button" className="btn text sm" data-testid={tid('deep-todos-add', 'deep-turn-todos-add')} onClick={() => void addTodos(r.todos, turn.id, 'todos')}>Add to this note</button>}
              <button type="button" className="btn text sm" data-testid={tid('deep-todos-new', 'deep-turn-todos-new')} onClick={() => void todosNote(r.todos, turn.id)}>New checklist</button>
            </div>
          )}
        </div>}

        {(r.suggestedImages?.length ?? 0) > 0 && (() => {
          const imgs = r.suggestedImages!
          const selUrls = selectedImages[turn.id] ?? []
          const saving = savingImagesFor === turn.id
          const picked = imgs.filter((img) => {
            const k = deep.normalizeUrlKey(img.imageUrl)
            return selUrls.includes(k) && !done.has(`img:${k}`)
          })
          const addImgs = async (list: WebImageResult[]) => {
            if (!onAddImages || !list.length) return
            setSavingImagesFor(turn.id)
            try {
              const res = await onAddImages(list)
              if (res.added > 0) {
                for (const img of list) mark(turn.id, `img:${deep.normalizeUrlKey(img.imageUrl)}`)
                setSelectedImages((prev) => ({ ...prev, [turn.id]: (prev[turn.id] ?? []).filter((k) => !list.some((x) => deep.normalizeUrlKey(x.imageUrl) === k)) }))
              }
            } finally {
              setSavingImagesFor(null)
            }
          }
          return (
            <div className="deep-block" data-testid={tid('deep-images-section', 'deep-turn-images-section')}>
              <div className="row" style={{ alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
                <span className="muted small" style={{ flex: '1 1 auto' }}>Suggested images</span>
                {onAddImages && picked.length > 0 && (
                  <button
                    type="button"
                    className="btn primary sm"
                    disabled={saving}
                    data-testid={tid('deep-images-add-selected', 'deep-turn-images-add-selected')}
                    onClick={() => void addImgs(picked)}
                  >
                    {saving ? 'Adding…' : `Add ${picked.length} to note`}
                  </button>
                )}
              </div>
              <div className="deep-images-strip">
                {imgs.map((img, imgIdx) => {
                  const key = deep.normalizeUrlKey(img.imageUrl)
                  const added = done.has(`img:${key}`)
                  const sel = !added && selUrls.includes(key)
                  const toggle = () => {
                    if (added || !onAddImages) return
                    setSelectedImages((prev) => {
                      const cur = prev[turn.id] ?? []
                      return { ...prev, [turn.id]: cur.includes(key) ? cur.filter((x) => x !== key) : [...cur, key] }
                    })
                  }
                  return (
                    <div
                      key={img.id || img.imageUrl}
                      className={`deep-image-card${sel ? ' selected' : ''}`}
                      data-testid={inDialog ? `exp-deep-turn-image-tile-${idx}-${imgIdx}` : isFirst ? `deep-image-tile-${imgIdx}` : `deep-turn-image-tile-${idx}-${imgIdx}`}
                    >
                      <div className="deep-image-media">
                        <button
                          type="button"
                          className="deep-image-thumb-btn"
                          data-testid={inDialog ? `exp-deep-turn-image-thumb-${idx}-${imgIdx}` : isFirst ? `deep-image-thumb-${imgIdx}` : `deep-turn-image-thumb-${idx}-${imgIdx}`}
                          aria-label={`Preview ${img.title || 'suggested web image'}`}
                          onClick={() => setPreview({ turnId: turn.id, images: imgs, index: imgIdx })}
                        >
                          <WebImageThumb item={img} />
                        </button>
                        {!added && onAddImages && (
                          <button
                            type="button"
                            className={`deep-image-select-btn${sel ? ' selected' : ''}`}
                            aria-pressed={sel}
                            aria-label={`${sel ? 'Deselect' : 'Select'} ${img.title || 'suggested web image'}`}
                            data-testid={inDialog ? `exp-deep-turn-image-select-${idx}-${imgIdx}` : isFirst ? `deep-image-select-${imgIdx}` : `deep-turn-image-select-${idx}-${imgIdx}`}
                            onClick={toggle}
                          >
                            {sel && <Icon name="check" size={14} />}
                          </button>
                        )}
                      </div>
                      <div className="deep-image-foot">
                        <span className="deep-image-cap" title={img.title || img.source}>{img.title || img.source || 'Web image'}</span>
                        {added ? <span className="muted small"><Icon name="check" size={13} /> Added</span>
                          : onAddImages && (
                            <button
                              type="button"
                              className="btn text sm"
                              disabled={saving}
                              data-testid={inDialog ? `exp-deep-turn-image-add-${idx}-${imgIdx}` : isFirst ? `deep-image-add-${imgIdx}` : `deep-turn-image-add-${idx}-${imgIdx}`}
                              onClick={() => void addImgs([img])}
                            >+ Add</button>
                          )}
                      </div>
                    </div>
                  )
                })}
              </div>
            </div>
          )
        })()}

        {r.allFilteredAsSeen && !r.facts.length && !r.links.length && !related.length && !r.suggestions.length && !r.tags.length && !r.dates.length && !r.todos.length && !(r.suggestedImages?.length ?? 0) ? (
          <p className="muted small" data-testid={tid('deep-all-seen-notice', 'deep-turn-all-seen-notice')}>Everything found was already suggested before or is already in your note. Ask a specific follow-up or click Reset history for a fresh pass.</p>
        ) : !r.summary && !r.facts.length && !r.links.length && !related.length && !r.suggestions.length && !r.tags.length && !r.dates.length && !r.todos.length && !(r.suggestedImages?.length ?? 0) && (
          <p className="muted small">The AI found nothing more to add.</p>
        )}

        {r.sources.length > 0 && <details className="deep-block small" data-testid={tid('deep-sources', 'deep-turn-sources')}>
          <summary className="muted">Sources ({r.sources.length}){r.queries.length > 0 && ` · searched for ${r.queries.slice(0, 3).map((q) => `“${q}”`).join(', ')}`}</summary>
          <ol className="deep-sources">{r.sources.slice(0, 12).map((s) => <li key={s.url}><a href={s.url} target="_blank" rel="noopener noreferrer">{s.title}</a></li>)}</ol>
        </details>}
        {r.searchWidget && <iframe className="deep-search-widget" title="Google Search suggestions" sandbox="allow-popups allow-popups-to-escape-sandbox" srcDoc={r.searchWidget} data-testid={isFirst ? 'deep-search-widget' : undefined} />}
        <details className="deep-block small" data-testid={tid('deep-sent', 'deep-turn-sent')}>
          <summary className="muted">What was sent{r.masked.length ? ` (${r.masked.length} detail${r.masked.length === 1 ? '' : 's'} masked)` : ''}{r.model ? ` · ${r.model}` : ''}</summary>
          {r.masked.length > 0 && <p className="muted">Masked before sending: {r.masked.map((m) => `${m.token} ${MASK_LABELS[m.kind]}`).join(', ')}. The real values were put back on this device.</p>}
          <pre className="deep-sent">{r.sent}</pre>
        </details>
      </div>
    )
  }

  const renderComposer = (inDialog: boolean) => (
    <div className="deep-composer" data-testid={inDialog ? 'exp-deep-composer' : 'deep-composer'}>
      {turns.length > 0 && (
        <div className="row" style={{ gap: 8, flexWrap: 'wrap', alignItems: 'center', marginBottom: 8 }}>
          <button
            type="button"
            className="btn tonal sm"
            disabled={busy}
            data-testid={inDialog ? 'exp-deep-more-insights' : 'deep-more-insights'}
            onClick={() => void runMore()}
          >
            <Icon name="sparkle" size={15} />More insights
          </button>
        </div>
      )}
      {!busy && latestFollowUps.length > 0 && turns.length > 0 && (
        <div className="chips deep-followups" data-testid={inDialog ? 'exp-deep-followups' : 'deep-followups'}>
          {latestFollowUps.map((q, i) => (
            <button
              key={q}
              type="button"
              className="chip"
              data-testid={inDialog ? `exp-deep-followup-chip-${i}` : `deep-followup-chip-${i}`}
              onClick={() => void sendQuestion(q)}
            >
              <Icon name="sparkle" size={14} />{q}
            </button>
          ))}
        </div>
      )}
      <form
        className="deep-composer-row"
        onSubmit={(e) => { e.preventDefault(); void sendQuestion(draftQ) }}
      >
        <input
          className="input deep-composer-input"
          value={draftQ}
          disabled={busy}
          placeholder={turns.length ? 'Ask a follow-up about this note or these insights…' : 'Or ask a question about this note…'}
          aria-label={turns.length ? 'Ask a follow-up question' : 'Ask a question about this note'}
          data-testid={inDialog ? 'exp-deep-followup-input' : 'deep-followup-input'}
          onChange={(e) => setDraftQ(e.target.value)}
        />
        <button
          type="submit"
          className="btn primary sm"
          disabled={busy || !draftQ.trim()}
          data-testid={inDialog ? 'exp-deep-followup-send' : 'deep-followup-send'}
        >
          Ask
        </button>
      </form>
      <div className="row small" style={{ gap: 8, flexWrap: 'wrap', alignItems: 'center', marginTop: 6 }}>
        <button
          type="button"
          className={`chip${webSearch ? ' selected' : ''}`}
          aria-pressed={webSearch}
          data-testid={inDialog ? 'exp-deep-web-toggle' : 'deep-web-toggle'}
          onClick={() => setWebSearch((w) => !w)}
        >
          <Icon name="search" size={14} />Web search: {webSearch ? 'On' : 'Off'}
        </button>
        {turns.length > 0 && mask && (
          <button
            type="button"
            className="btn text sm"
            data-testid={inDialog ? 'exp-deep-run-unmasked' : 'deep-run-unmasked'}
            onClick={() => {
              const lastQ = turns[turns.length - 1]?.question
              if (lastQ) void sendQuestion(lastQ, true)
              else void runInitial(true)
            }}
          >
            Send without masking this time
          </button>
        )}
      </div>
    </div>
  )

  const renderBusyBanner = (inDialog: boolean) => busy && (
    <p role="status" className="small" data-testid={inDialog ? 'exp-deep-insights-busy' : 'deep-insights-busy'} style={{ margin: '8px 0' }}>
      <span className="ai-dots" aria-hidden="true" />{' '}
      {busyMode === 'more'
        ? 'Finding more new insights and images…'
        : busyMode === 'followup_local'
          ? 'Thinking from your note and conversation…'
          : 'Searching the web and reading your notes…'}{' '}
      <button type="button" className="btn text sm" onClick={() => controller.current?.abort()}>Stop</button>
    </p>
  )

  return (
    <div className="insights-sec deep-insights" data-testid="deep-insights">
      {turns.length === 0 && !busy && <>
        <div className="row" style={{ gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
          <button type="button" className="btn tonal" data-testid="deep-insights-run" onClick={() => void runInitial()}><Icon name="sparkle" size={18} />Deeper insights</button>
          {hasSeen && <button type="button" className="btn text sm" data-testid="deep-reset-history" onClick={resetSeen}>Reset history</button>}
          <span className="muted small" data-testid="deep-insights-model-info">Using {provider.name} · {activeModel}{ai.unlocked ? '' : ' (locked — tap to unlock)'}</span>
        </div>
        {wantUnlock && !ai.unlocked && <AiUnlock compact />}
        <p className="muted small" style={{ margin: '4px 0' }}>Your AI researches this note on the web: facts, official links, next steps and related notes — then keep asking follow-ups. Locked notes are never sent.</p>
        {renderComposer(false)}
        {renderMaskControls(false)}
      </>}

      {(turns.length > 0 || busy) && wantUnlock && !ai.unlocked && <AiUnlock compact />}
      {turns.length === 0 && renderBusyBanner(false)}
      {error && <p className="error-text small" role="alert" data-testid="deep-insights-error">{error}</p>}

      {turns.length > 0 && (
        <div data-testid="deep-insights-result">
          <div className="row" style={{ alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
            <strong className="row" style={{ flex: '1 1 auto', gap: 6, alignItems: 'center', flexWrap: 'wrap' }}>
              <Icon name="sparkle" size={16} />Deeper insights
              {firstKind && <span className="chip" style={{ cursor: 'default', padding: '0 8px', fontWeight: 400 }}>{firstKind}</span>}
              {turns.length > 1 && <span className="muted small">· {turns.length} replies</span>}
            </strong>
            <button type="button" className="btn text sm" data-testid="deep-expand" onClick={() => setExpanded(true)}><Icon name="fullscreen" size={15} />Expand</button>
            <button type="button" className="btn text sm" data-testid="deep-insights-refresh" disabled={busy} onClick={() => void runInitial()}>Refresh</button>
            <button type="button" className="btn text sm" data-testid="deep-thread-clear" disabled={busy} onClick={resetThread}>Clear</button>
            {hasSeen && <button type="button" className="btn text sm" data-testid="deep-reset-history" disabled={busy} onClick={resetSeen}>Reset history</button>}
          </div>
          <div className="deep-thread">
            {turns.map((t, i) => renderTurn(t, i, false))}
          </div>
          {renderBusyBanner(false)}
          {renderComposer(false)}
          <div style={{ marginTop: 6 }}>{renderMaskControls(false)}</div>
        </div>
      )}

      {expanded && (
        <Dialog
          title={`Deeper insights · ${noteTitle(note)}`}
          onClose={() => setExpanded(false)}
          testId="deep-expanded-dialog"
          wide
          footer={
            <>
              {hasSeen && <button type="button" className="btn text" disabled={busy} data-testid="exp-deep-reset-history" onClick={resetSeen}>Reset history</button>}
              <button type="button" className="btn text" disabled={busy} onClick={resetThread}>Clear thread</button>
              <button type="button" className="btn primary" onClick={() => setExpanded(false)}>Done</button>
            </>
          }
        >
          <div className="deep-insights deep-expanded">
            <div ref={expandedScrollRef} className="deep-expanded-body">
              {turns.map((t, i) => renderTurn(t, i, true))}
              {renderBusyBanner(true)}
              {error && <p className="error-text small" role="alert">{error}</p>}
            </div>
            {renderComposer(true)}
            <div style={{ marginTop: 6 }}>{renderMaskControls(true)}</div>
          </div>
        </Dialog>
      )}

      {preview && preview.images.length > 0 && (() => {
        const pTurn = turns.find((t) => t.id === preview.turnId)
        const pDone = new Set(pTurn?.addedKeys ?? [])
        return (
          <WebImageLightbox
            images={preview.images}
            initialIndex={preview.index}
            isCompleted={(img) => pDone.has(`img:${deep.normalizeUrlKey(img.imageUrl)}`)}
            isBusy={savingImagesFor === preview.turnId}
            actionLabel={(_, isDone) => (isDone ? 'Added' : 'Add to note')}
            allowActionWhenCompleted={false}
            onPrimaryAction={onAddImages ? (img) => {
              const urlKey = deep.normalizeUrlKey(img.imageUrl)
              setSavingImagesFor(preview.turnId)
              void onAddImages([img]).then((res) => {
                if (res.added > 0) {
                  mark(preview.turnId, `img:${urlKey}`)
                  setSelectedImages((prev) => ({
                    ...prev,
                    [preview.turnId]: (prev[preview.turnId] ?? []).filter((k) => k !== urlKey),
                  }))
                }
              }).finally(() => setSavingImagesFor(null))
            } : undefined}
            onClose={() => setPreview(null)}
          />
        )
      })()}
    </div>
  )
}

// ---------------- Search suggestions ----------------
/** A one-off confirmation used by the random-note and journal shortcuts. */
export function InfoDialog({ title, text, onClose }: { title: string; text: string; onClose: () => void }) {
  return <Dialog title={title} onClose={onClose} footer={<button type="button" className="btn primary" onClick={onClose}>OK</button>}><p>{text}</p></Dialog>
}
