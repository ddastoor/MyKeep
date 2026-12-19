// Screens and panels for the knowledge and insight features: Ask MyKeep, knowledge graph,
// dashboard (today, habits, journal, resurfaced note, stats), habits, statistics, map, and the
// note editor's Insights panel (related notes, entities, tag suggestions).
import { useEffect, useMemo, useRef, useState } from 'react'
import * as store from '../store'
import * as prefsStore from '../insightsStore'
import { noteColor, type Note } from '../model'
import {
  DASHBOARD_CARDS, DASHBOARD_LABELS, TILE_SIZE, askGeminiPrompt, askMyKeep, buildGraph, dailySummary, dayKey, extractEntities, fitMap,
  fullText, habitDays, habitGrid, habitStats, isHabit, mapPoints, moveCard, noteStats, noteTitle, project, randomNote, relatedNotes,
  resurfacedNote, searchSuggestions, suggestTags, visibleTiles, type AskResult, type DashboardCard, type Entities, type NoteStats,
} from '../domain/insights'
import { Icon } from './Icon'
import { Dialog, copyText, formatWhen, go, openNote } from './common'
import { freshNotes } from './NoteEditor'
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
        <div className="chips" style={{ marginTop: 8 }}>
          <button type="button" className="chip" data-testid="ask-gemini" onClick={async () => {
            await copyText(askGeminiPrompt(result), 'Question and sources copied. Paste them into Gemini.')
            window.open('https://gemini.google.com/app', '_blank', 'noopener')
          }}><Icon name="sparkle" size={18} />Ask Gemini with these sources</button>
        </div>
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
  return (
    <div data-testid="stats-screen" style={{ maxWidth: 900 }}>
      <h1 className="page-title">Statistics</h1>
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

/** Related notes (with "link it"), suggested tags and what the note mentions. */
export function NoteInsights({ note, onInsertLink }: { note: Note; onInsertLink?: (title: string) => void }) {
  const notes = store.useNotes()
  const tags = store.useStore((s) => s.tags)
  const [open, setOpen] = useState(false)
  const related = useMemo(() => (open ? relatedNotes(note, notes, tags) : []), [open, note, notes, tags])
  const tagSuggestions = useMemo(() => (open ? suggestTags(note, notes, tags) : []), [open, note, notes, tags])
  const entities = useMemo(() => (open ? extractEntities(fullText(note)) : null), [open, note])
  if (note.isLocked || note.sensitiveKey) return null
  return (
    <details className="insights" data-testid="note-insights" open={open} onToggle={(e) => setOpen((e.target as HTMLDetailsElement).open)}>
      <summary><Icon name="hub" size={18} />Insights: related notes, tags and mentions</summary>
      {open && <>
        <div className="insights-sec">
          <strong>Related notes</strong>
          {related.length === 0 ? <p className="muted small">No similar notes found.</p> : (
            <ul className="dash-list" data-testid="related-notes">{related.map((r) => (
              <li key={r.note.id}>
                <button type="button" className="md-note-link" onClick={() => openNote(r.note.id)}>{noteTitle(r.note)}</button>
                <span className="muted small"> · {r.reasons.join(', ')}</span>
                {onInsertLink && r.note.title.trim() && <button type="button" className="btn text sm" onClick={() => onInsertLink(r.note.title.trim())}>Link it</button>}
              </li>
            ))}</ul>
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

// ---------------- Search suggestions ----------------
export function SearchSuggestions({ query, onPick, onClose }: { query: string; onPick: (q: string) => void; onClose: () => void }) {
  const notes = store.useNotes()
  const tags = store.useStore((s) => s.tags)
  const prefs = prefsStore.usePrefs()
  const list = useMemo(() => searchSuggestions(query, notes, tags, prefs.recentSearches), [query, notes, tags, prefs.recentSearches])
  if (!list.length) return null
  const icon = { recent: 'history', tag: 'label', title: 'text', word: 'search' } as const
  return (
    <div className="suggest search-suggest" role="listbox" data-testid="search-suggestions" onMouseDown={(e) => e.preventDefault()}>
      {list.map((s) => (
        <button key={s.kind + s.text} type="button" role="option" aria-selected={false} className="switcher-row" onClick={() => { onPick(s.text); onClose() }}>
          <Icon name={icon[s.kind]} size={18} /><span>{s.text}</span>
        </button>
      ))}
      {prefs.recentSearches.length > 0 && !query && <button type="button" className="btn text sm" onClick={() => void prefsStore.updatePrefs({ recentSearches: [] })}>Clear recent searches</button>}
      <p className="muted small" style={{ margin: '6px 10px' }}>Tip: "quotes" for an exact phrase, in:all to include Archive and Trash. <a href={`#/ask?q=${encodeURIComponent(query)}`}>Ask MyKeep</a></p>
    </div>
  )
}

/** A one-off confirmation used by the random-note and journal shortcuts. */
export function InfoDialog({ title, text, onClose }: { title: string; text: string; onClose: () => void }) {
  return <Dialog title={title} onClose={onClose} footer={<button type="button" className="btn primary" onClick={onClose}>OK</button>}><p>{text}</p></Dialog>
}
