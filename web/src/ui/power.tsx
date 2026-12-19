// Organising and list power features on the web, matching Android's com.example.power screens:
// the Organise & lists page (smart folders, Kanban board, week view with time-blocking, packing
// lists, capture, clean up, color rules) and the note's list and reminder tools.
import { useEffect, useMemo, useRef, useState } from 'react'
import * as store from '../store'
import * as power from '../power'
import { NOTE_COLORS, isPrivate, newChecklistItem, noteColor, sortedChecklist, type ChecklistItem, type Note, type Tag } from '../model'
import {
  ACTIVITIES, BLOCK_DURATIONS, KANBAN_COLUMNS, WEATHERS, dayStart, describeFolder, folderMatches, humanBytes, kanbanColumn, kanbanMove,
  listTotals, messengerText, money, newSmartFolder, packingList, packingTitle, splitSpokenList, telegramShareUrl, weekEntries, weekStart,
  type Activity, type ColorRule, type KanbanColumn, type SmartFolder, type Weather,
} from '../domain/powerLists'
import { Dialog, copyText, go, openNote, useRoute } from './common'
import { Icon } from './Icon'
import { flattenTags } from './pickers'
import { buildPdf } from '../noteImage'
import { NoteCard } from './NoteCard'

const titleOf = (n: Note) => n.title || sortedChecklist(n)[0]?.text || n.body.split('\n')[0] || 'Untitled'

function tagClosure(tags: Tag[]) {
  return (id: string) => {
    const out = new Set([id])
    let grew = true
    while (grew) { grew = false; for (const t of tags) if (t.parentId && out.has(t.parentId) && !out.has(t.id)) { out.add(t.id); grew = true } }
    return out
  }
}

// ---------------------------------------------------------------- note tools
/** Running total for checklists whose items have prices, e.g. "2 x Milk @ 1.20". */
export function ChecklistTotals({ items }: { items: ChecklistItem[] }) {
  const t = listTotals(items)
  if (!t) return null
  return (
    <div className="power-totals" data-testid="checklist-totals">
      <strong>Total {money(t.total, t.currency)}</strong>
      <span className="muted small">In cart {money(t.inCart, t.currency)} · Left {money(t.remaining, t.currency)}</span>
    </div>
  )
}

type SpeechRec = { continuous: boolean; interimResults: boolean; lang: string; start(): void; stop(): void; onresult: ((e: { resultIndex: number; results: { isFinal: boolean; 0: { transcript: string } }[] & { length: number } }) => void) | null; onend: (() => void) | null; onerror: (() => void) | null }
function speechCtor(): (new () => SpeechRec) | undefined {
  const w = window as unknown as { SpeechRecognition?: new () => SpeechRec; webkitSpeechRecognition?: new () => SpeechRec }
  return w.SpeechRecognition ?? w.webkitSpeechRecognition
}

/** Voice to checklist: say "milk, eggs and bread" and get three items. */
export function VoiceListDialog({ onClose, onItems }: { onClose: () => void; onItems: (items: string[]) => void }) {
  const [text, setText] = useState('')
  const [listening, setListening] = useState(false)
  const rec = useRef<SpeechRec | null>(null)
  const Ctor = speechCtor()
  const start = () => {
    if (!Ctor) return
    const r = new Ctor()
    r.continuous = true
    r.interimResults = false
    r.lang = navigator.language || 'en-US'
    r.onresult = (e) => {
      let said = ''
      for (let i = e.resultIndex; i < e.results.length; i++) if (e.results[i].isFinal) said += e.results[i][0].transcript
      if (said) setText((t) => (t ? `${t}, ${said.trim()}` : said.trim()))
    }
    r.onend = () => setListening(false)
    r.onerror = () => setListening(false)
    try { r.start(); rec.current = r; setListening(true) } catch { setListening(false) }
  }
  useEffect(() => () => { try { rec.current?.stop() } catch { /* ignore */ } }, [])
  const items = splitSpokenList(text)
  return (
    <Dialog title="Add items by voice" onClose={onClose} testId="voice-list-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={!items.length} data-testid="voice-list-add" onClick={() => { onItems(items); onClose() }}>Add {items.length || ''} item{items.length === 1 ? '' : 's'}</button>
    </>}>
      <p className="muted small">Say the items, like “milk, eggs and bread”. Commas, “and” and “then” split them.</p>
      {Ctor
        ? <button type="button" className={`btn${listening ? ' primary' : ''}`} onClick={() => (listening ? rec.current?.stop() : start())} data-testid="voice-list-mic"><Icon name="mic" /> {listening ? 'Listening… tap to stop' : 'Start talking'}</button>
        : <p className="muted small">This browser can't turn speech into text. Type the list instead, or use dictation from your keyboard.</p>}
      <textarea className="input" rows={3} value={text} onChange={(e) => setText(e.target.value)} placeholder="milk, eggs and bread" aria-label="Spoken list" data-testid="voice-list-text" style={{ marginTop: 10, width: '100%' }} />
      {items.length > 0 && <ul className="power-preview">{items.map((i, k) => <li key={k}>{i}</li>)}</ul>}
    </Dialog>
  )
}

/** Pick a day, a start time and a length; opens Google Calendar with the slot filled in. */
export function TimeBlockDialog({ note, initialDay, onClose }: { note: Note; initialDay?: number; onClose: () => void }) {
  const today = useMemo(() => { const d = new Date(); d.setHours(0, 0, 0, 0); return d.getTime() }, [])
  const [day, setDay] = useState(initialDay ?? today)
  const [hour, setHour] = useState(Math.min(22, Math.max(6, new Date().getHours() + 1)))
  const [minutes, setMinutes] = useState(30)
  const days = Array.from({ length: 7 }, (_, i) => dayStart(initialDay && initialDay < today ? initialDay : today, i))
  return (
    <Dialog title="Put on the calendar" onClose={onClose} testId="time-block-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" data-testid="time-block-confirm" onClick={() => {
        window.open(power.calendarTemplateUrl(note, day + hour * 3_600_000, minutes), '_blank', 'noopener')
        onClose()
      }}>Open in Google Calendar</button>
    </>}>
      <p className="muted small">Google Calendar opens with the time filled in. Press Save there.</p>
      <h4>Day</h4>
      <div className="chips">{days.map((d) => (
        <button key={d} type="button" className={`chip${day === d ? ' selected' : ''}`} onClick={() => setDay(d)}>
          {d === today ? 'Today' : d === dayStart(today, 1) ? 'Tomorrow' : new Date(d).toLocaleDateString([], { weekday: 'short', day: 'numeric' })}
        </button>
      ))}</div>
      <h4>Starts</h4>
      <div className="chips">{Array.from({ length: 17 }, (_, i) => i + 6).map((h) => (
        <button key={h} type="button" className={`chip${hour === h ? ' selected' : ''}`} onClick={() => setHour(h)}>
          {new Date(2000, 0, 1, h).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}
        </button>
      ))}</div>
      <h4>Length</h4>
      <div className="chips">{BLOCK_DURATIONS.map((m) => (
        <button key={m} type="button" className={`chip${minutes === m ? ' selected' : ''}`} onClick={() => setMinutes(m)}>{m < 60 ? `${m} min` : `${Math.floor(m / 60)}h${m % 60 ? ` ${m % 60}m` : ''}`}</button>
      ))}</div>
    </Dialog>
  )
}

/** Shopping mode: big tap targets, the screen stays on (Wake Lock), ticked items hide. */
export function ShoppingMode({ noteId, onClose }: { noteId: string; onClose: () => void }) {
  const note = store.useStore(() => store.noteById(noteId))
  const [showTicked, setShowTicked] = useState(false)
  const [awake, setAwake] = useState(false)
  useEffect(() => {
    let lock: { release(): Promise<void> } | null = null
    const nav = navigator as unknown as { wakeLock?: { request(t: 'screen'): Promise<{ release(): Promise<void> }> } }
    const get = () => nav.wakeLock?.request('screen').then((l) => { lock = l; setAwake(true) }).catch(() => setAwake(false))
    void get()
    const onVis = () => { if (document.visibilityState === 'visible') void get() }
    document.addEventListener('visibilitychange', onVis)
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose() }
    window.addEventListener('keydown', onKey)
    return () => { document.removeEventListener('visibilitychange', onVis); window.removeEventListener('keydown', onKey); void lock?.release().catch(() => undefined) }
  }, [onClose])
  if (!note) return null
  const items = sortedChecklist(note)
  const open = items.filter((c) => !c.isChecked)
  const ticked = items.filter((c) => c.isChecked)
  const shown = showTicked ? [...open, ...ticked] : open
  return (
    <div className="shopping" role="dialog" aria-modal="true" aria-label="Shopping mode" data-testid="shopping-mode">
      <header>
        <button type="button" className="icon-btn" aria-label="Leave shopping mode" onClick={onClose} data-testid="shopping-close"><Icon name="close" /></button>
        <div style={{ flex: 1, minWidth: 0 }}>
          <h2>{note.title || 'Shopping'}</h2>
          <span className="muted small">{open.length} left · {ticked.length} in cart{awake ? ' · screen stays on' : ''}</span>
        </div>
        <button type="button" className="btn text" onClick={() => setShowTicked(!showTicked)}>{showTicked ? 'Hide ticked' : 'Show ticked'}</button>
      </header>
      <ChecklistTotals items={items} />
      <div className="shopping-list">
        {shown.map((c) => (
          <button key={c.id} type="button" className={`shopping-item${c.isChecked ? ' done' : ''}`} style={{ marginInlineStart: c.indentLevel * 20 }}
            data-testid="shopping-item" onClick={() => void store.toggleChecklistItem(noteId, c.id)}>
            <Icon name={c.isChecked ? 'checkbox' : 'checkbox_blank'} size={30} /><span>{c.text}</span>
          </button>
        ))}
        {open.length === 0 && <p className="empty">All done. Everything is in the cart.</p>}
      </div>
    </div>
  )
}

/** The note menu's "List & reminder tools…". */
export function NoteToolsDialog({ note, onClose, beforeAction }: { note: Note; onClose: () => void; beforeAction: () => Promise<void> | void }) {
  const nagging = power.usePower((p) => p.nagNotes.includes(note.id))
  const link = power.usePower((p) => p.liveLinks[note.id])
  const [panel, setPanel] = useState<null | 'shopping' | 'voice' | 'block'>(null)
  const [busy, setBusy] = useState('')
  const isList = note.noteType === 'CHECKLIST' || note.checklist.length > 0
  const text = () => messengerText(store.noteById(note.id) ?? note)
  const row = (icon: string, label: string, sub: string, onClick: () => void, testId: string, disabled = false) => (
    <button type="button" className="power-row" onClick={onClick} disabled={disabled} data-testid={testId}>
      <Icon name={icon} /><span><strong>{label}</strong><small className="muted">{sub}</small></span>
    </button>
  )
  if (panel === 'shopping') return <ShoppingMode noteId={note.id} onClose={() => { setPanel(null); onClose() }} />
  if (panel === 'block') return <TimeBlockDialog note={store.noteById(note.id) ?? note} onClose={onClose} />
  if (panel === 'voice') return <VoiceListDialog onClose={onClose} onItems={async (said) => {
    const n = store.noteById(note.id)
    if (!n) return
    const list = [...sortedChecklist(n), ...said.map((t) => newChecklistItem(t))].map((c, i) => ({ ...c, sortOrder: i }))
    await store.saveNote({ ...n, noteType: 'CHECKLIST', checklist: list }, { recordVersion: true, label: 'Added by voice' })
    store.toast(`Added ${said.length} item${said.length === 1 ? '' : 's'}: ${said.join(', ')}`)
  }} />
  return (
    <Dialog title="List & reminder tools" onClose={onClose} testId="note-tools">
      <div className="power-rows">
        {isList && row('cart', 'Shopping mode', 'Big tap targets, screen stays on, ticked items hide', async () => { await beforeAction(); setPanel('shopping') }, 'tool-shopping')}
        {row('mic', 'Add items by voice', 'Say “milk, eggs and bread” to add three items', async () => { await beforeAction(); setPanel('voice') }, 'tool-voice')}
        <label className="power-row" data-testid="tool-nag">
          <Icon name="alarm" />
          <span><strong>Nag mode</strong><small className="muted">{note.reminderTimeMillis == null ? 'Set a reminder first; it then repeats every 10 minutes until you mark it done' : 'The reminder repeats every 10 minutes (while MyKeep is open) until you mark it done'}</small></span>
          <input type="checkbox" checked={nagging} onChange={(e) => void power.setNag(note.id, e.target.checked)} aria-label="Nag mode" />
        </label>
        {row('event', 'Put on the calendar', 'Block time for this note in Google Calendar', async () => { await beforeAction(); setPanel('block') }, 'tool-block')}
        {row('share', 'Send to Telegram', 'Opens Telegram with the list ready to send', async () => { await beforeAction(); window.open(telegramShareUrl(text()), '_blank', 'noopener'); onClose() }, 'tool-telegram')}
        {row('share', 'Send to Signal', 'Shares the list; on a computer it is copied for Signal Desktop', async () => {
          await beforeAction()
          const t = text()
          if (typeof navigator.share === 'function' && matchMedia('(pointer: coarse)').matches) { await navigator.share({ text: t }).catch(() => undefined) }
          else { copyText(t, 'List copied. Paste it into a Signal chat.'); window.open('sgnl://', '_self') }
          onClose()
        }, 'tool-signal')}
        {row('link', link ? 'Copy read-only link' : 'Make a read-only link', busy || (link ? 'Anyone with the link can read it; it updates when you edit' : 'A web page anyone can open, served from your Google Drive'), async () => {
          await beforeAction()
          if (link) { copyText(power.viewUrl(link), 'Link copied'); return }
          setBusy('Making the link…')
          try { const url = await power.publishLink(store.noteById(note.id) ?? note); copyText(url, 'Read-only link copied') }
          catch (e) { store.toast(e instanceof Error ? e.message : "Couldn't make the link") }
          finally { setBusy('') }
        }, 'tool-link', !!busy || isPrivate(note))}
        {link && <button type="button" className="btn text" style={{ marginInlineStart: 40 }} onClick={async () => {
          try { await power.unpublishLink(note.id); store.toast('The link no longer works') } catch (e) { store.toast(e instanceof Error ? e.message : "Couldn't turn the link off") }
        }}>Stop sharing the link</button>}
        {row('pdf', 'Export as PDF', 'A printable file of this note', async () => { await beforeAction(); await exportPdf([store.noteById(note.id) ?? note], note.title || 'MyKeep note') }, 'tool-pdf')}
      </div>
    </Dialog>
  )
}

// ---------------------------------------------------------------- PDF export
/** Lays notes out as text on A4 pages and downloads one PDF. */
export async function exportPdf(notes: Note[], title: string) {
  const W = 1240, H = 1754, M = 100
  const pages: { jpeg: Uint8Array; h: number }[] = []
  let canvas = document.createElement('canvas')
  let ctx = canvas.getContext('2d')!
  let y = M
  const newPage = async () => {
    if (pages.length || y > M) {
      const blob = await new Promise<Blob | null>((r) => canvas.toBlob(r, 'image/jpeg', 0.85))
      if (blob) pages.push({ jpeg: new Uint8Array(await blob.arrayBuffer()), h: H })
    }
    canvas = document.createElement('canvas'); canvas.width = W; canvas.height = H
    ctx = canvas.getContext('2d')!
    ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, W, H)
    y = M
  }
  canvas.width = W; canvas.height = H; ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, W, H)
  const draw = async (text: string, size: number, opts: { bold?: boolean; color?: string; indent?: number; gap?: number } = {}) => {
    ctx.font = `${opts.bold ? '700 ' : ''}${size}px system-ui, sans-serif`
    const maxW = W - 2 * M - (opts.indent ?? 0)
    for (const para of text.split('\n')) {
      const words = para.split(/(\s+)/)
      let line = ''
      const lines: string[] = []
      for (const w of words) {
        if (ctx.measureText(line + w).width > maxW && line.trim()) { lines.push(line); line = w.trimStart() }
        else line += w
        while (ctx.measureText(line).width > maxW && line.length > 1) {
          let cut = line.length - 1
          while (cut > 1 && ctx.measureText(line.slice(0, cut)).width > maxW) cut--
          lines.push(line.slice(0, cut)); line = line.slice(cut)
        }
      }
      lines.push(line)
      for (const l of lines) {
        if (y + size * 1.4 > H - M) await newPage()
        ctx.font = `${opts.bold ? '700 ' : ''}${size}px system-ui, sans-serif`
        ctx.fillStyle = opts.color ?? '#222'
        ctx.fillText(l, M + (opts.indent ?? 0), y + size)
        y += size * 1.4
      }
    }
    y += opts.gap ?? 6
  }
  await draw(title, 44, { bold: true, gap: 4 })
  await draw(`${notes.length} note${notes.length === 1 ? '' : 's'} · exported ${new Date().toLocaleString()}`, 20, { color: '#777', gap: 30 })
  const tags = store.getState().tags
  for (const n of notes) {
    if (y > H - M - 160) await newPage()
    await draw(n.title || 'Untitled', 32, { bold: true, gap: 2 })
    const tagNames = n.tagIds.map((id) => tags.find((t) => t.id === id)?.name).filter(Boolean).join(', ')
    await draw(new Date(n.updatedAt).toLocaleDateString() + (tagNames ? ` · ${tagNames}` : ''), 18, { color: '#777', gap: 10 })
    if (n.body.trim()) await draw(n.body.trim(), 24, { gap: 8 })
    for (const c of sortedChecklist(n)) await draw(`${c.isChecked ? '☑' : '☐'} ${c.text}`, 24, { indent: Math.min(3, c.indentLevel) * 40, gap: 0 })
    const att = n.attachments.filter((a) => a.type !== 'LINK_PREVIEW').length
    if (att) await draw(`${att} attachment${att === 1 ? '' : 's'} not included`, 18, { color: '#777', gap: 0 })
    y += 36
  }
  await newPage()
  const pdf = buildPdf(pages, W, H)
  const url = URL.createObjectURL(pdf)
  const a = document.createElement('a')
  a.href = url
  a.download = `${title.replace(/[\\/:*?"<>|]+/g, ' ').trim().slice(0, 60) || 'MyKeep'}.pdf`
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 5000)
}

// ---------------------------------------------------------------- Organise & lists page
const TABS = [
  { id: 'folders', label: 'Smart folders' }, { id: 'board', label: 'Board' }, { id: 'week', label: 'Week' },
  { id: 'packing', label: 'Packing' }, { id: 'capture', label: 'Capture' }, { id: 'cleanup', label: 'Clean up' }, { id: 'colors', label: 'Color rules' },
] as const

export function OrganiseScreen({ dark }: { dark: boolean }) {
  const route = useRoute()
  const tab = TABS.find((t) => t.id === route.path[1])?.id ?? 'folders'
  return (
    <div>
      <h1 className="page-title">Organise &amp; lists</h1>
      <div className="chips power-tabs" role="tablist">
        {TABS.map((t) => (
          <button key={t.id} type="button" role="tab" aria-selected={tab === t.id} className={`chip${tab === t.id ? ' selected' : ''}`} data-testid={`organise-tab-${t.id}`} onClick={() => go(`organise/${t.id}`)}>{t.label}</button>
        ))}
      </div>
      {tab === 'folders' && <FoldersTab dark={dark} />}
      {tab === 'board' && <BoardTab dark={dark} />}
      {tab === 'week' && <WeekTab />}
      {tab === 'packing' && <PackingTab />}
      {tab === 'capture' && <CaptureTab />}
      {tab === 'cleanup' && <CleanupTab />}
      {tab === 'colors' && <ColorsTab dark={dark} />}
    </div>
  )
}

function FoldersTab({ dark }: { dark: boolean }) {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const folders = power.usePower((p) => p.smartFolders)
  const [editing, setEditing] = useState<SmartFolder | null>(null)
  const [open, setOpen] = useState<string | null>(null)
  const closure = useMemo(() => tagClosure(s.tags), [s.tags])
  const tagName = (id: string) => s.tags.find((t) => t.id === id)?.name ?? '?'
  const storedById = new Map(s.stored.map((n) => [n.id, n]))
  return (
    <div>
      <p className="muted">A smart folder is a saved rule, like “tag Bills and has a reminder”. It fills itself as notes match.</p>
      {folders.map((f) => {
        const matches = notes.filter((n) => folderMatches(f, n, closure))
        return (
          <section key={f.id} className="panel power-folder" data-testid="smart-folder">
            <div className="row" style={{ justifyContent: 'space-between' }}>
              <button type="button" className="btn text" onClick={() => setOpen(open === f.id ? null : f.id)} aria-expanded={open === f.id}>
                <strong>{f.name} ({matches.length})</strong>
              </button>
              <span className="row">
                <button type="button" className="icon-btn sm" aria-label={`Edit ${f.name}`} onClick={() => setEditing(f)}><Icon name="edit" size={18} /></button>
                <button type="button" className="icon-btn sm" aria-label={`Delete ${f.name}`} onClick={() => void power.updatePower({ smartFolders: folders.filter((x) => x.id !== f.id) })}><Icon name="delete" size={18} /></button>
              </span>
            </div>
            <p className="muted small">{describeFolder(f, tagName)}</p>
            {open === f.id && (matches.length
              ? <div className="grid">{matches.map((n) => <NoteCard key={n.id} note={n} open={store.isOpen(storedById.get(n.id)!, s)} tags={s.tags} dark={dark} selected={false} selecting={false} onOpen={(x) => openNote(x.id)} onToggleSelect={() => undefined} />)}</div>
              : <p className="muted small">No notes match yet.</p>)}
          </section>
        )
      })}
      <button type="button" className="btn primary" data-testid="new-smart-folder" onClick={() => setEditing(newSmartFolder())}><Icon name="add" /> New smart folder</button>
      {editing && <FolderDialog initial={editing} tags={s.tags} dark={dark} onClose={() => setEditing(null)} onSave={(f) => {
        void power.updatePower({ smartFolders: folders.some((x) => x.id === f.id) ? folders.map((x) => (x.id === f.id ? f : x)) : [...folders, f] })
        setEditing(null); setOpen(f.id)
      }} />}
    </div>
  )
}

function FolderDialog({ initial, tags, dark, onClose, onSave }: { initial: SmartFolder; tags: Tag[]; dark: boolean; onClose: () => void; onSave: (f: SmartFolder) => void }) {
  const [f, setF] = useState(initial)
  const chip = (on: boolean, label: string, toggle: () => void) => <button type="button" className={`chip${on ? ' selected' : ''}`} aria-pressed={on} onClick={toggle}>{label}</button>
  return (
    <Dialog title={initial.name ? 'Edit smart folder' : 'New smart folder'} onClose={onClose} testId="folder-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={!f.name.trim()} data-testid="folder-save" onClick={() => onSave({ ...f, name: f.name.trim() })}>Save</button>
    </>}>
      <label className="field"><span>Name</span><input className="input" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} data-testid="folder-name" autoFocus /></label>
      <label className="field"><span>Mentions these words (optional)</span><input className="input" value={f.text} onChange={(e) => setF({ ...f, text: e.target.value })} /></label>
      {tags.length > 0 && <><h4>Has every tag</h4><div className="chips">{flattenTags(tags).map(({ tag }) => chip(f.tagIds.includes(tag.id), tag.name, () => setF({ ...f, tagIds: f.tagIds.includes(tag.id) ? f.tagIds.filter((x) => x !== tag.id) : [...f.tagIds, tag.id] })))}</div></>}
      <h4>Only notes that</h4>
      <div className="chips">
        {chip(f.hasReminder, 'Have a reminder', () => setF({ ...f, hasReminder: !f.hasReminder }))}
        {chip(f.hasOpenItems, 'Have open items', () => setF({ ...f, hasOpenItems: !f.hasOpenItems }))}
        {chip(f.hasImages, 'Have images', () => setF({ ...f, hasImages: !f.hasImages }))}
        {chip(f.pinnedOnly, 'Are pinned', () => setF({ ...f, pinnedOnly: !f.pinnedOnly }))}
        {chip(f.noteType === 'CHECKLIST', 'Are checklists', () => setF({ ...f, noteType: f.noteType === 'CHECKLIST' ? null : 'CHECKLIST' }))}
        {chip(f.withinDays === 7, 'Changed this week', () => setF({ ...f, withinDays: f.withinDays === 7 ? 0 : 7 }))}
        {chip(f.withinDays === 30, 'Changed in 30 days', () => setF({ ...f, withinDays: f.withinDays === 30 ? 0 : 30 }))}
      </div>
      <h4>Color</h4>
      <div className="chips">
        {chip(f.colorKey == null, 'Any', () => setF({ ...f, colorKey: null }))}
        {NOTE_COLORS.map((c) => (
          <button key={c.key} type="button" className={`chip${f.colorKey === c.key ? ' selected' : ''}`} aria-pressed={f.colorKey === c.key} onClick={() => setF({ ...f, colorKey: c.key })}>
            <span className="dot" style={{ background: dark ? c.darkBg : c.lightBg, border: `1px solid ${dark ? c.darkBorder : c.lightBorder}` }} />{c.name}
          </button>
        ))}
      </div>
    </Dialog>
  )
}

function BoardTab({ dark }: { dark: boolean }) {
  const notes = store.useNotes()
  const lists = notes.filter((n) => !n.isTrashed && !n.isArchived && !isPrivate(n) && (n.noteType === 'CHECKLIST' || n.checklist.length > 0))
  const [over, setOver] = useState<KanbanColumn | null>(null)
  const move = async (id: string, target: KanbanColumn) => {
    const n = store.noteById(id)
    if (!n) return
    const items = sortedChecklist(n)
    const next = kanbanMove(items.map((c) => c.isChecked), target)
    await store.saveNote({ ...n, checklist: items.map((c, i) => ({ ...c, isChecked: next[i] })) }, { recordVersion: true, label: `Moved to ${KANBAN_COLUMNS.find((k) => k.id === target)!.label}` })
  }
  return (
    <div>
      <p className="muted">Checklist notes by progress. Drag a card to another column, or use its menu. Done ticks every item; To do unticks them.</p>
      <div className="kanban">
        {KANBAN_COLUMNS.map((col) => {
          const inCol = lists.filter((n) => kanbanColumn(sortedChecklist(n).map((c) => c.isChecked), n.doneAt) === col.id)
          return (
            <section key={col.id} className={`kanban-col${over === col.id ? ' over' : ''}`} data-testid={`kanban-${col.id.toLowerCase()}`}
              onDragOver={(e) => { e.preventDefault(); setOver(col.id) }} onDragLeave={() => setOver(null)}
              onDrop={(e) => { e.preventDefault(); setOver(null); const id = e.dataTransfer.getData('application/x-mykeep-note'); if (id) void move(id, col.id) }}>
              <h3>{col.label} · {inCol.length}</h3>
              {inCol.map((n) => {
                const done = n.checklist.filter((c) => c.isChecked).length
                const c = noteColor(n.colorKey)
                return (
                  <article key={n.id} className="kanban-card" draggable data-testid="kanban-card"
                    style={{ background: dark ? c.darkBg : c.lightBg, borderColor: dark ? c.darkBorder : c.lightBorder }}
                    onDragStart={(e) => { e.dataTransfer.setData('application/x-mykeep-note', n.id); e.dataTransfer.effectAllowed = 'move' }}>
                    <button type="button" className="btn text kanban-title" onClick={() => openNote(n.id)}>{titleOf(n)}</button>
                    <progress max={n.checklist.length || 1} value={done} aria-label={`${done} of ${n.checklist.length} done`} />
                    <div className="row" style={{ justifyContent: 'space-between' }}>
                      <span className="muted small">{done} of {n.checklist.length}</span>
                      <select className="input sm" aria-label={`Move ${titleOf(n)}`} value={col.id} onChange={(e) => void move(n.id, e.target.value as KanbanColumn)}>
                        {KANBAN_COLUMNS.map((k) => <option key={k.id} value={k.id}>{k.label}</option>)}
                      </select>
                    </div>
                  </article>
                )
              })}
            </section>
          )
        })}
      </div>
    </div>
  )
}

function WeekTab() {
  const notes = store.useNotes()
  const [offset, setOffset] = useState(0)
  const [block, setBlock] = useState<{ note: Note; day?: number } | null>(null)
  const [over, setOver] = useState<number | null>(null)
  const start = weekStart(Date.now(), offset)
  const entries = weekEntries(notes, start)
  const todayStart = new Date(new Date().setHours(0, 0, 0, 0)).getTime()
  const toPlan = notes.filter((n) => !n.isTrashed && !n.isArchived && !isPrivate(n) && n.reminderTimeMillis == null && (n.checklist.some((c) => !c.isChecked) || n.isPinned)).slice(0, 30)
  return (
    <div>
      <div className="row">
        <button type="button" className="icon-btn" aria-label="Previous week" onClick={() => setOffset(offset - 1)}><Icon name="back" /></button>
        <h3 style={{ margin: 0, flex: 1 }}>{offset === 0 ? 'This week' : `${new Date(start).toLocaleDateString([], { month: 'short', day: 'numeric' })} – ${new Date(dayStart(start, 6)).toLocaleDateString([], { month: 'short', day: 'numeric' })}`}</h3>
        {offset !== 0 && <button type="button" className="btn text" onClick={() => setOffset(0)}>Today</button>}
        <button type="button" className="icon-btn" aria-label="Next week" onClick={() => setOffset(offset + 1)}><Icon name="chevron_right" /></button>
      </div>
      <p className="muted small">Reminders and checklist items with a date (“pay rent friday”). Drag a note from “Plan your week” onto a day to block time for it in Google Calendar.</p>
      <div className="week">
        {Array.from({ length: 7 }, (_, d) => {
          const ds = dayStart(start, d)
          const de = dayStart(start, d + 1)
          const items = entries.filter((e) => e.at >= ds && e.at < de)
          return (
            <section key={d} className={`week-day${ds === todayStart ? ' today' : ''}${over === ds ? ' over' : ''}`} data-testid="week-day"
              onDragOver={(e) => { e.preventDefault(); setOver(ds) }} onDragLeave={() => setOver(null)}
              onDrop={(e) => { e.preventDefault(); setOver(null); const n = store.noteById(e.dataTransfer.getData('application/x-mykeep-note')); if (n) setBlock({ note: n, day: ds }) }}>
              <h4>{new Date(ds).toLocaleDateString([], { weekday: 'long', month: 'short', day: 'numeric' })}</h4>
              {items.length === 0 && <p className="muted small">Nothing planned</p>}
              {items.map((e, i) => (
                <button key={i} type="button" className="week-entry" onClick={() => openNote(e.noteId)}>
                  <span className="muted small">{new Date(e.at).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}</span>
                  <span>{e.kind === 'ITEM' ? `${e.checked ? '☑' : '☐'} ${e.text} · ${e.noteTitle}` : `⏰ ${e.text}`}</span>
                </button>
              ))}
            </section>
          )
        })}
      </div>
      <h3>Plan your week</h3>
      <p className="muted small">Open lists and pinned notes without a reminder.</p>
      <div className="plan-list">
        {toPlan.map((n) => (
          <div key={n.id} className="plan-note" draggable data-testid="plan-note" onDragStart={(e) => { e.dataTransfer.setData('application/x-mykeep-note', n.id) }}>
            <button type="button" className="btn text" onClick={() => openNote(n.id)}>{titleOf(n)}</button>
            <button type="button" className="icon-btn sm" aria-label={`Put ${titleOf(n)} on the calendar`} onClick={() => setBlock({ note: n })}><Icon name="event" size={18} /></button>
          </div>
        ))}
      </div>
      {block && <TimeBlockDialog note={block.note} initialDay={block.day} onClose={() => setBlock(null)} />}
    </div>
  )
}

function PackingTab() {
  const [days, setDays] = useState(4)
  const [place, setPlace] = useState('')
  const [weather, setWeather] = useState<Set<Weather>>(new Set(['MILD']))
  const [acts, setActs] = useState<Set<Activity>>(new Set())
  const preview = packingList(days, weather, acts)
  const sections = [...new Set(preview.map((p) => p.section))]
  const toggle = <T,>(set: Set<T>, v: T) => { const n = new Set(set); if (n.has(v)) n.delete(v); else n.add(v); return n }
  return (
    <div className="panel" style={{ maxWidth: 720 }}>
      <p className="muted">Trip length and weather fill in a starter checklist, grouped by section. Edit it like any list.</p>
      <label className="field"><span>Where to (optional)</span><input className="input" value={place} onChange={(e) => setPlace(e.target.value)} /></label>
      <label className="field"><span>Days</span><input className="input" type="number" min={1} max={60} value={days} data-testid="packing-days" onChange={(e) => setDays(Math.min(60, Math.max(1, Number(e.target.value) || 1)))} /></label>
      <h4>Weather</h4>
      <div className="chips">{WEATHERS.map((w) => <button key={w.id} type="button" className={`chip${weather.has(w.id) ? ' selected' : ''}`} aria-pressed={weather.has(w.id)} onClick={() => setWeather(toggle(weather, w.id))}>{w.label}</button>)}</div>
      <h4>Plans</h4>
      <div className="chips">{ACTIVITIES.map((a) => <button key={a.id} type="button" className={`chip${acts.has(a.id) ? ' selected' : ''}`} aria-pressed={acts.has(a.id)} onClick={() => setActs(toggle(acts, a.id))}>{a.label}</button>)}</div>
      <p><button type="button" className="btn primary" data-testid="packing-create" onClick={async () => {
        const checklist = sections.flatMap((sec) => [newChecklistItem(sec), ...preview.filter((p) => p.section === sec).map((p) => newChecklistItem(p.text, { indentLevel: 1 }))]).map((c, i) => ({ ...c, sortOrder: i }))
        const n = await store.createNote({ title: packingTitle(days, place), noteType: 'CHECKLIST', checklist })
        store.toast(`Packing list ready: ${preview.length} items`)
        openNote(n.id)
      }}>Create packing list ({preview.length} items)</button></p>
      {sections.map((sec) => <p key={sec} className="small"><strong>{sec}:</strong> {preview.filter((p) => p.section === sec).map((p) => p.text).join(' · ')}</p>)}
    </div>
  )
}

function CaptureTab() {
  const label = power.usePower((p) => p.gmailLabel)
  const last = power.usePower((p) => p.gmailLastImport)
  const [draft, setDraft] = useState(label)
  const [busy, setBusy] = useState(false)
  return (
    <div className="panels">
      <div className="panel">
        <h3>Email to notes through a Gmail label</h3>
        <p className="muted small">In Gmail, put the label below on an email (or make a filter do it). MyKeep turns each labelled email into a note with a link back to the email. After the first import it checks each time MyKeep opens; emails already imported are skipped.</p>
        <label className="field"><span>Gmail label</span><input className="input" value={draft} onChange={(e) => setDraft(e.target.value)} data-testid="gmail-label" /></label>
        <button type="button" className="btn primary" disabled={busy} data-testid="gmail-import" onClick={async () => {
          await power.updatePower({ gmailLabel: draft.trim() || 'MyKeep' })
          setBusy(true)
          try {
            const r = await power.importGmailLabel(true)
            store.toast(!r.labelFound ? `No Gmail label called “${draft.trim() || 'MyKeep'}” yet. Create it in Gmail and label an email.` : r.imported ? `Imported ${r.imported} email${r.imported === 1 ? '' : 's'} as notes` : 'No new labelled emails')
          } catch (e) { store.toast(e instanceof Error ? e.message : "Couldn't read Gmail") } finally { setBusy(false) }
        }}>{busy ? 'Checking Gmail…' : 'Import labelled emails now'}</button>
        {last > 0 && <p className="muted small">Last checked {new Date(last).toLocaleString()}</p>}
      </div>
      <div className="panel">
        <h3>Screenshot inbox</h3>
        <p className="muted small"><strong>Phone only.</strong> The Android app offers new screenshots as notes, with their text read. Browsers can't watch your screenshots folder; on a computer, paste or drop a screenshot onto the notes page instead.</p>
      </div>
      <div className="panel">
        <h3>Quick add from a notification</h3>
        <p className="muted small"><strong>Phone only.</strong> The Android app can pin a notification with a reply box that adds items straight to a list. On a computer, press <kbd>l</kbd> for a new list or <kbd>Ctrl</kbd>+<kbd>K</kbd> to jump to one.</p>
      </div>
    </div>
  )
}

function CleanupTab() {
  const days = power.usePower((p) => p.trashDays)
  const warned = power.usePower((p) => p.trashWarned)
  const s = store.useStore((x) => x)
  const [scan, setScan] = useState<power.StorageItem[] | null>(null)
  const [pdfTag, setPdfTag] = useState<string | null>(null)
  const trashed = s.stored.filter((n) => n.isTrashed)
  const due = trashed.filter((n) => warned[n.id] != null).length
  return (
    <div className="panels">
      <div className="panel">
        <h3>Empty the trash automatically</h3>
        <p className="muted small">Notes left in Trash are deleted for good after this many days. You get a heads-up the day before, and nothing is deleted until a day after the heads-up.</p>
        <div className="chips">{[[0, 'Never'], [7, '7 days'], [30, '30 days'], [60, '60 days']].map(([d, l]) => (
          <button key={d} type="button" className={`chip${days === d ? ' selected' : ''}`} data-testid={`trash-days-${d}`} onClick={() => void power.updatePower({ trashDays: d as number }).then(() => power.runTrashAutoEmpty())}>{l}</button>
        ))}</div>
        <p className="muted small">{trashed.length} note{trashed.length === 1 ? '' : 's'} in Trash{due ? `, ${due} due to be deleted after the heads-up` : ''}</p>
      </div>
      <div className="panel">
        <h3>Storage cleanup</h3>
        <p className="muted small">Find the biggest images, sketches and recordings. Compress shrinks a photo to 1600 pixels; Remove deletes the attachment.</p>
        <button type="button" className="btn" data-testid="storage-scan" onClick={async () => setScan(await power.scanStorage())}>{scan ? 'Scan again' : 'Find big files'}</button>
        {scan && <>
          <p className="muted small">{scan.length} attachment{scan.length === 1 ? '' : 's'}, {humanBytes(scan.reduce((a, b) => a + b.bytes, 0))} in all</p>
          {scan.slice(0, 25).map((it) => (
            <div key={it.attId} className="row storage-row">
              <span style={{ flex: 1, minWidth: 0 }}><strong>{humanBytes(it.bytes)}</strong> · {it.type.toLowerCase()} · <button type="button" className="btn text" onClick={() => openNote(it.noteId)}>{it.noteTitle}</button></span>
              {power.shouldOfferCompress(it) && <button type="button" className="btn text" onClick={async () => { const saved = await power.compressImage(it); store.toast(saved ? `Saved ${humanBytes(saved)}` : 'That image is already small'); setScan(await power.scanStorage()) }}>Compress</button>}
              <button type="button" className="btn text" onClick={async () => { await store.removeAttachment(it.noteId, it.attId); store.toast(`Removed ${humanBytes(it.bytes)}`); setScan(scan.filter((x) => x.attId !== it.attId)) }}>Remove</button>
            </div>
          ))}
        </>}
      </div>
      <div className="panel">
        <h3>Export to PDF</h3>
        <p className="muted small">One printable file of all your notes, or of one tag. Locked and sensitive notes are left out.</p>
        <div className="chips">
          <button type="button" className={`chip${pdfTag == null ? ' selected' : ''}`} onClick={() => setPdfTag(null)}>All notes</button>
          {flattenTags(s.tags).slice(0, 30).map(({ tag }) => <button key={tag.id} type="button" className={`chip${pdfTag === tag.id ? ' selected' : ''}`} onClick={() => setPdfTag(tag.id)}>{tag.name}</button>)}
        </div>
        <button type="button" className="btn primary" data-testid="pdf-export" onClick={async () => {
          const ids = pdfTag ? tagClosure(s.tags)(pdfTag) : null
          const chosen = store.displayNotes(s).filter((n) => !n.isTrashed && !isPrivate(n) && (!ids || n.tagIds.some((t) => ids.has(t)))).sort((a, b) => b.updatedAt - a.updatedAt)
          if (!chosen.length) { store.toast('No notes to export'); return }
          await exportPdf(chosen, pdfTag ? `MyKeep · ${s.tags.find((t) => t.id === pdfTag)?.name ?? 'Tag'}` : 'MyKeep · All notes')
        }}>Make PDF</button>
      </div>
    </div>
  )
}

function ColorsTab({ dark }: { dark: boolean }) {
  const rules = power.usePower((p) => p.colorRules)
  const tags = store.useStore((s) => s.tags)
  const [kind, setKind] = useState<ColorRule['kind']>('TEXT')
  const [value, setValue] = useState('')
  const [color, setColor] = useState('CORAL')
  const describe = (r: ColorRule) => (r.kind === 'TAG' ? `Tagged ${tags.find((t) => t.id === r.value)?.name ?? '?'}` : r.kind === 'MENTION' ? `Mentions @${r.value.replace(/^@/, '')}` : `Says “${r.value}”`)
  return (
    <div style={{ maxWidth: 720 }}>
      <p className="muted">Notes left in the default color show the color of the first rule they match. A color you pick by hand always wins.</p>
      {rules.map((r, i) => {
        const c = noteColor(r.colorKey)
        return (
          <div key={r.id} className="row power-rule" data-testid="color-rule" style={{ background: dark ? c.darkBg : c.lightBg, borderColor: dark ? c.darkBorder : c.lightBorder }}>
            <span style={{ flex: 1 }}>{i + 1}. {describe(r)} → {c.name}</span>
            <button type="button" className="icon-btn sm" aria-label="Delete rule" onClick={() => void power.updatePower({ colorRules: rules.filter((x) => x.id !== r.id) })}><Icon name="delete" size={18} /></button>
          </div>
        )
      })}
      <div className="panel">
        <h3>New rule</h3>
        <div className="chips">
          {([['TEXT', 'Word or phrase'], ['MENTION', '@person'], ...(tags.length ? [['TAG', 'Tag']] : [])] as [ColorRule['kind'], string][]).map(([k, l]) => (
            <button key={k} type="button" className={`chip${kind === k ? ' selected' : ''}`} onClick={() => { setKind(k); setValue('') }}>{l}</button>
          ))}
        </div>
        {kind === 'TAG'
          ? <div className="chips">{flattenTags(tags).map(({ tag }) => <button key={tag.id} type="button" className={`chip${value === tag.id ? ' selected' : ''}`} onClick={() => setValue(tag.id)}>{tag.name}</button>)}</div>
          : <label className="field"><span>{kind === 'MENTION' ? 'Name, e.g. Shehnaz' : 'Word, e.g. urgent'}</span><input className="input" value={value} onChange={(e) => setValue(e.target.value)} data-testid="color-rule-value" /></label>}
        <div className="chips">
          {NOTE_COLORS.filter((c) => c.key !== 'DEFAULT').map((c) => (
            <button key={c.key} type="button" className={`chip${color === c.key ? ' selected' : ''}`} aria-pressed={color === c.key} onClick={() => setColor(c.key)}>
              <span className="dot" style={{ background: dark ? c.darkBg : c.lightBg, border: `1px solid ${dark ? c.darkBorder : c.lightBorder}` }} />{c.name}
            </button>
          ))}
        </div>
        <button type="button" className="btn primary" disabled={!value.trim()} data-testid="color-rule-add" onClick={() => {
          void power.updatePower({ colorRules: [...rules, { id: crypto.randomUUID(), kind, value: value.trim(), colorKey: color }] })
          setValue('')
        }}>Add rule</button>
      </div>
    </div>
  )
}
