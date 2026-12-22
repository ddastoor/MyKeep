// Messaging and capture features on the web (the Android app has the same ones, see
// CaptureTools.kt): WhatsApp lists and replies, WhatsApp chat import, tap-to-act chips,
// Google Photos, Google Maps places, slash commands, the expiry tracker, On this day,
// desktop shortcuts to a note, sharing by QR code and the browser-extension clip handoff.
import { useEffect, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type ReactNode } from 'react'
import qrcode from 'qrcode-generator'
import { unzipSync, strFromU8 } from 'fflate'
import * as store from '../store'
import * as db from '../db'
import { newChecklistItem, uuid, type Attachment, type Note } from '../model'
import {
  applySlash, chatNameFromFile, chatToChecklistItems, chatToNoteBody, dayKey, decodeQrPayload, directionsUrl, expiringNotes,
  expiryLabel, expiryRemindersToSet, expiryReminderTime, expiryState, findActions, formatDay, mapsSearchUrl, matchReply, matchSlash,
  noteExpiry, noteToWhatsApp, onThisDay, parseMapsShare, parseWhatsAppChat, qrLink, slashQuery, telUrl, upiPayUrl, whatsAppNumber,
  whatsAppSendUrl, withExpiryLine, yearsAgoLabel, type ChatMessage, type MapsPlace, type ReplyMatch, type SlashCommand, type TextAction,
} from '../domain/capture'
import { noteAsPlainText } from '../domain/notes'
import { pickFromGooglePhotos } from '../sync/googlePhotos'
import { prepareImage } from './media'
import { Icon } from './Icon'
import { Dialog, copyText, go, openNote, type MenuItem } from './common'
import { SlashSnippetDialog } from './knowledgeTools'

const isPhone = () => /Android|iPhone|iPad|iPod/i.test(navigator.userAgent)
const openExternal = (url: string) => { window.open(url, '_blank', 'noopener') }

// ---------------------------------------------------------------- note menu entries

export type CapturePanel = null | 'reply' | 'expiry' | 'qr' | 'shortcut'

/** Entries for a note's ⋮ menu. [open] shows one of the dialogs below. */
export function captureMenuItems(note: Note, open: (p: CapturePanel) => void, beforeShare: () => Promise<void>): MenuItem[] {
  const isList = note.noteType === 'CHECKLIST' || note.checklist.length > 0
  return [
    { label: 'Send to WhatsApp', icon: 'share', divider: true, testId: 'menu-whatsapp', onClick: async () => { await beforeShare(); openExternal(whatsAppSendUrl(noteToWhatsApp(store.noteById(note.id) ?? note))) } },
    ...(isList && !note.isTrashed ? [{ label: 'Tick off from a WhatsApp reply…', icon: 'check', testId: 'menu-tick-reply', onClick: async () => { await beforeShare(); open('reply') } }] : []),
    ...(!note.isTrashed ? [{ label: noteExpiry(note) != null ? `Expiry: ${formatDay(noteExpiry(note)!)}` : 'Set expiry date…', icon: 'event', testId: 'menu-expiry', onClick: async () => { await beforeShare(); open('expiry') } }] : []),
    { label: 'Show as QR code', icon: 'picture', testId: 'menu-qr', onClick: async () => { await beforeShare(); open('qr') } },
    { label: 'Shortcut on desktop…', icon: 'install', testId: 'menu-shortcut', onClick: () => open('shortcut') },
  ]
}

export function CaptureDialogs({ panel, note, onClose, onChanged }: { panel: CapturePanel; note: Note; onClose: () => void; onChanged: () => void }) {
  if (panel === 'reply') return <TickFromReplyDialog note={note} onClose={onClose} onDone={onChanged} />
  if (panel === 'expiry') return <ExpiryDialog note={note} onClose={onClose} onDone={onChanged} />
  if (panel === 'qr') return <QrDialog note={note} onClose={onClose} />
  if (panel === 'shortcut') return <ShortcutDialog note={note} onClose={onClose} />
  return null
}

// ---------------------------------------------------------------- 6. reminders reach the computer too

/** The first time a reminder is set, ask the browser to allow notifications so it can pop up on the PC. */
export function askForNotifications() {
  if (typeof Notification === 'undefined' || Notification.permission !== 'default') return
  void Notification.requestPermission().then((p) => {
    if (p === 'granted') store.toast('Reminders will pop up on this computer while MyKeep is open in a tab')
  }).catch(() => undefined)
}

// ---------------------------------------------------------------- 1. tick off from a WhatsApp reply

function TickFromReplyDialog({ note, onClose, onDone }: { note: Note; onClose: () => void; onDone: () => void }) {
  const [reply, setReply] = useState('')
  const live = store.noteById(note.id) ?? note
  const matches = useMemo(() => matchReply(reply, live.checklist), [reply, live.checklist])
  const [skip, setSkip] = useState<Set<string>>(new Set())
  useEffect(() => {
    // Fill in the reply from the clipboard when the browser allows it.
    navigator.clipboard?.readText?.().then((t) => { if (t && !reply) setReply(t) }).catch(() => undefined)
  }, []) // eslint-disable-line react-hooks/exhaustive-deps
  const chosen = matches.filter((m) => !skip.has(m.itemId))
  const apply = async () => {
    const ids = new Set(chosen.map((m) => m.itemId))
    const fresh = store.noteById(note.id) ?? note
    let list = fresh.checklist.map((c) => (ids.has(c.id) ? { ...c, isChecked: true } : c))
    if (store.getState().settings.moveCheckedToBottom) {
      const sorted = [...list].sort((a, b) => a.sortOrder - b.sortOrder)
      list = [...sorted.filter((c) => !c.isChecked), ...sorted.filter((c) => c.isChecked)].map((c, i) => ({ ...c, sortOrder: i }))
    }
    await store.saveNote({ ...fresh, checklist: list }, { recordVersion: true, label: 'Ticked from a WhatsApp reply' })
    store.toast(ids.size === 1 ? 'Ticked 1 item' : `Ticked ${ids.size} items`)
    onDone()
    onClose()
  }
  return (
    <Dialog title="Tick off from a reply" onClose={onClose} testId="tick-reply-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={!chosen.length} data-testid="tick-reply-apply" onClick={() => void apply()}>Tick {chosen.length || ''}</button>
    </>}>
      <p className="muted small">Paste the WhatsApp reply. Lines like “☑ Milk”, “got eggs and bread” or “rice ✅” tick those items.</p>
      <textarea className="input" rows={5} value={reply} onChange={(e) => setReply(e.target.value)} placeholder="Paste the reply here" aria-label="WhatsApp reply" data-testid="tick-reply-text" style={{ width: '100%' }} />
      {reply.trim() && (matches.length ? (
        <ul className="plain-list" data-testid="tick-reply-matches">
          {matches.map((m: ReplyMatch) => (
            <li key={m.itemId}><label><input type="checkbox" checked={!skip.has(m.itemId)} onChange={() => setSkip((s) => { const n = new Set(s); if (n.has(m.itemId)) n.delete(m.itemId); else n.add(m.itemId); return n })} /> {m.text}</label></li>
          ))}
        </ul>
      ) : <p className="muted small">No list items found in that reply.</p>)}
    </Dialog>
  )
}

// ---------------------------------------------------------------- 10. expiry date

function toInputDate(ms: number) { const d = new Date(ms); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}` }

function ExpiryDialog({ note, onClose, onDone }: { note: Note; onClose: () => void; onDone: () => void }) {
  const current = noteExpiry(note)
  const [value, setValue] = useState(current != null ? toInputDate(current) : '')
  const [remind, setRemind] = useState(true)
  const save = async (clear = false) => {
    const fresh = store.noteById(note.id) ?? note
    const expiry = clear || !value ? null : (() => { const [y, m, d] = value.split('-').map(Number); return new Date(y, m - 1, d, 9, 0).getTime() })()
    const patch: Partial<Note> = { body: withExpiryLine(fresh.body, expiry) }
    const at = expiry != null && remind ? expiryReminderTime(expiry, Date.now()) : null
    if (at != null) patch.reminderTimeMillis = at
    await store.saveNote({ ...fresh, ...patch }, { recordVersion: true, label: expiry ? 'Set expiry date' : 'Removed expiry date' })
    if (expiry != null) await markExpiryHandled(note.id, expiry)
    if (at != null) askForNotifications()
    store.toast(expiry == null ? 'Expiry date removed' : at != null ? `Expiry set. Reminder on ${formatDay(at)}` : 'Expiry date set')
    onDone()
    onClose()
  }
  return (
    <Dialog title="Expiry date" onClose={onClose} testId="expiry-dialog" footer={<>
      {current != null && <button type="button" className="btn text" onClick={() => void save(true)}>Remove</button>}
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={!value} data-testid="expiry-save" onClick={() => void save()}>Save</button>
    </>}>
      <p className="muted small">For passports, insurance, warranties and anything else that runs out. The date is written into the note as “Expires: …”, so it syncs and you can edit it as text.</p>
      <label className="field"><span>Expires on</span><input type="date" className="input" value={value} onChange={(e) => setValue(e.target.value)} data-testid="expiry-date" /></label>
      <label style={{ display: 'flex', gap: 8, alignItems: 'center', marginTop: 12 }}><input type="checkbox" checked={remind} onChange={(e) => setRemind(e.target.checked)} /> Remind me 30 days before</label>
    </Dialog>
  )
}

async function markExpiryHandled(id: string, expiry: number) {
  const handled = (await db.kvGet<string[]>('expiryReminded')) ?? []
  await db.kvSet('expiryReminded', [...handled.filter((k) => !k.startsWith(id + '@')), `${id}@${expiry}`].slice(-1000))
}

/** Gives every note with a future "Expires:" date a reminder 30 days before, once per date. */
export async function sweepExpiryReminders(now = Date.now()) {
  const s = store.getState()
  if (!s.ready) return
  const handled = new Set((await db.kvGet<string[]>('expiryReminded')) ?? [])
  const plan = expiryRemindersToSet(store.displayNotes(s), handled, now)
  for (const p of plan) {
    const n = store.noteById(p.id)
    if (n) await store.setReminders([p.id], p.at)
    handled.add(p.key)
  }
  if (plan.length) {
    await db.kvSet('expiryReminded', [...handled].slice(-1000))
    store.toast(plan.length === 1 ? 'Reminder set 30 days before an expiry date' : `Reminders set for ${plan.length} expiry dates`, { label: 'View', run: () => go('expiry') })
  }
}

export function startExpiryWatcher() {
  let last = ''
  const run = () => { const sig = store.getState().stored.map((n) => n.updatedAt).join(','); if (sig !== last) { last = sig; void sweepExpiryReminders() } }
  setTimeout(run, 2000)
  setInterval(run, 60_000)
}

export function ExpiryScreen() {
  const notes = store.useNotes()
  const now = Date.now()
  const list = expiringNotes(notes)
  const groups: { title: string; items: typeof list }[] = [
    { title: 'Expired', items: list.filter((x) => expiryState(x.expiry, now) === 'expired') },
    { title: 'Within 30 days', items: list.filter((x) => expiryState(x.expiry, now) === 'soon') },
    { title: 'Later', items: list.filter((x) => expiryState(x.expiry, now) === 'later') },
  ]
  return (
    <div data-testid="expiry-screen">
      <h1 className="page-title">Expiry tracker</h1>
      <p className="muted">Notes with an expiry date: add a line like <code>Expires: 12 Mar 2027</code>, type <code>/expiry</code>, or use ⋮ › Set expiry date. MyKeep reminds you 30 days before.</p>
      {list.length === 0 && <div className="empty"><h2>Nothing expiring</h2><p>Passport, insurance, warranty, licence: give them an expiry date and they show up here.</p></div>}
      {groups.filter((g) => g.items.length).map((g) => (
        <section key={g.title}>
          <div className="section-label">{g.title}</div>
          <ul className="plain-list">
            {g.items.map(({ note, expiry }) => (
              <li key={note.id}>
                <button type="button" className={`expiry-row ${expiryState(expiry, now)}`} onClick={() => openNote(note.id)} data-testid="expiry-row">
                  <Icon name="event" />
                  <span className="grow"><span className="title">{note.title.trim() || note.body.split('\n')[0].slice(0, 60) || 'Untitled'}</span>
                    <span className="small muted">{expiryLabel(expiry, now)}{note.reminderTimeMillis != null ? ` · reminder ${formatDay(note.reminderTimeMillis)}` : ''}</span></span>
                </button>
              </li>
            ))}
          </ul>
        </section>
      ))}
    </div>
  )
}

// ---------------------------------------------------------------- 13. share via QR

export function QrSvg({ text, size = 260 }: { text: string; size?: number }) {
  const svg = useMemo(() => {
    const q = qrcode(0, 'L')
    q.addData(text, 'Byte')
    q.make()
    const n = q.getModuleCount()
    let d = ''
    for (let r = 0; r < n; r++) for (let c = 0; c < n; c++) if (q.isDark(r, c)) d += `M${c + 4} ${r + 4}h1v1h-1z`
    return { d, box: n + 8 }
  }, [text])
  return (
    <svg width={size} height={size} viewBox={`0 0 ${svg.box} ${svg.box}`} role="img" aria-label="QR code" data-testid="qr-code" shapeRendering="crispEdges" style={{ background: '#fff', borderRadius: 8 }}>
      <path d={svg.d} fill="#000" />
    </svg>
  )
}

function QrDialog({ note, onClose }: { note: Note; onClose: () => void }) {
  const fresh = store.noteById(note.id) ?? note
  const { url, truncated } = useMemo(() => qrLink(fresh), [fresh])
  return (
    <Dialog title="Share with a QR code" onClose={onClose} testId="qr-dialog" footer={<>
      <button type="button" className="btn text" onClick={() => copyText(url, 'Link copied')}>Copy link</button>
      <button type="button" className="btn primary" onClick={onClose}>Done</button>
    </>}>
      <div style={{ display: 'grid', placeItems: 'center', gap: 10 }}>
        <QrSvg text={url} />
        <p className="muted small" style={{ textAlign: 'center' }}>Point another phone's camera at this code. It opens the note in MyKeep for the web, ready to save, no account needed. Images and voice notes aren't included.</p>
        {truncated && <p className="small" role="status">This note is long, so the code holds a shortened copy.</p>}
      </div>
    </Dialog>
  )
}

/** #/qr?d=…: a note received from a QR code. */
export function QrReceiveScreen() {
  const data = new URLSearchParams(location.hash.split('?')[1] ?? '').get('d') ?? ''
  const q = useMemo(() => decodeQrPayload(data), [data])
  if (!q) return <div className="empty"><h2>This QR code isn't a MyKeep note</h2><a href="#/notes">Back to notes</a></div>
  const save = async () => {
    const n = await store.createNote(q.c
      ? { title: q.t, body: q.b, noteType: 'CHECKLIST', checklist: q.c.map(([text, ticked], i) => newChecklistItem(text, { isChecked: ticked === 1, sortOrder: i })) }
      : { title: q.t, body: q.b }, 'Received by QR code')
    history.replaceState(null, '', location.pathname + '#/notes')
    openNote(n.id)
    store.toast('Saved to MyKeep')
  }
  return (
    <div data-testid="qr-receive">
      <h1 className="page-title">Note shared with you</h1>
      <div className="panel">
        {q.t && <h2 style={{ marginTop: 0 }}>{q.t}</h2>}
        {q.b && <p style={{ whiteSpace: 'pre-wrap' }}>{q.b}</p>}
        {q.c && <ul className="plain-list">{q.c.map(([t, k], i) => <li key={i}>{k ? '☑' : '☐'} {t}</li>)}</ul>}
      </div>
      <div style={{ display: 'flex', gap: 8, marginTop: 16 }}>
        <button type="button" className="btn primary" data-testid="qr-save" onClick={() => void save()}>Save to my notes</button>
        <a className="btn text" href="#/notes">Not now</a>
      </div>
    </div>
  )
}

// ---------------------------------------------------------------- 12. shortcut to one note

export const noteLink = (id: string) => `${location.origin}${location.pathname}#/notes?note=${encodeURIComponent(id)}`

function ShortcutDialog({ note, onClose }: { note: Note; onClose: () => void }) {
  const link = noteLink(note.id)
  const name = (note.title.trim() || 'MyKeep note').replace(/[\\/:*?"<>|]/g, '').slice(0, 60)
  const download = (kind: 'windows' | 'mac' | 'linux') => {
    const body = kind === 'windows' ? `[InternetShortcut]\r\nURL=${link}\r\n`
      : kind === 'mac' ? `<?xml version="1.0" encoding="UTF-8"?>\n<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">\n<plist version="1.0"><dict><key>URL</key><string>${link.replace(/&/g, '&amp;')}</string></dict></plist>\n`
      : `[Desktop Entry]\nType=Link\nName=${name}\nIcon=text-x-generic\nURL=${link}\n`
    const ext = kind === 'windows' ? 'url' : kind === 'mac' ? 'webloc' : 'desktop'
    const a = document.createElement('a')
    a.href = URL.createObjectURL(new Blob([body], { type: 'application/octet-stream' }))
    a.download = `${name}.${ext}`
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href), 5000)
  }
  const mac = /Mac/i.test(navigator.platform)
  const win = /Win/i.test(navigator.platform)
  return (
    <Dialog title="Shortcut to this note" onClose={onClose} testId="shortcut-dialog" footer={<button type="button" className="btn primary" onClick={onClose}>Done</button>}>
      <p className="muted small">Save a shortcut on your desktop that opens “{name}” directly. You can also drag the link below onto the desktop or the bookmarks bar.</p>
      <p><a href={link} className="note-link-drag" draggable data-testid="shortcut-link">{name}</a></p>
      <div className="chips">
        <button type="button" className="chip" onClick={() => download(win || (!mac && !/Linux/i.test(navigator.platform)) ? 'windows' : mac ? 'mac' : 'linux')} data-testid="shortcut-download">Download desktop shortcut</button>
        <button type="button" className="chip" onClick={() => copyText(link, 'Link copied')}>Copy link</button>
      </div>
      <p className="muted small" style={{ marginTop: 12 }}>On a phone, the MyKeep Android app pins a note to the home screen from the same menu.</p>
    </Dialog>
  )
}

// ---------------------------------------------------------------- 3. tap-to-act chips

/** Call, WhatsApp, Maps and Pay buttons for what's written in a note. Calls and UPI payments need a phone. */
export function TapToActRow({ note }: { note: Note }) {
  const text = `${note.title}\n${note.body}\n${note.checklist.map((c) => c.text).join('\n')}`
  const actions = useMemo(() => findActions(text), [text])
  const hasPlace = !!(note.locationLat != null || note.locationAddress?.trim() || note.locationName?.trim())
  if (!actions.length && !hasPlace) return null
  const phone = isPhone()
  const chip = (key: string, label: string, icon: string, onClick: () => void, title?: string) => (
    <button key={key} type="button" className="chip act-chip" title={title ?? label} onClick={onClick}><Icon name={icon} size={16} /><span>{label}</span></button>
  )
  const out: ReactNode[] = []
  if (hasPlace) out.push(chip('dir', 'Directions', 'place', () => openExternal(directionsUrl({ name: note.locationName, address: note.locationAddress, lat: note.locationLat, lng: note.locationLng }))))
  actions.forEach((a: TextAction, i) => {
    if (a.kind === 'phone') {
      if (phone) out.push(chip(`c${i}`, `Call ${a.value}`, 'phone', () => { location.href = telUrl(a.value) }))
      out.push(chip(`w${i}`, phone ? 'WhatsApp' : `WhatsApp ${a.value}`, 'share', () => openExternal(`https://wa.me/${whatsAppNumber(a.value)}`)))
      if (!phone) out.push(chip(`cc${i}`, 'Copy number', 'copy', () => copyText(a.value, 'Number copied'), 'Calls need a phone'))
    } else if (a.kind === 'address') {
      out.push(chip(`m${i}`, a.value.length > 28 ? a.value.slice(0, 26) + '…' : a.value, 'place', () => openExternal(mapsSearchUrl(a.value)), `Open ${a.value} in Google Maps`))
    } else if (a.kind === 'upi') {
      out.push(chip(`u${i}`, phone ? `Pay ${a.value}` : `Copy UPI ${a.value}`, 'key', () => {
        if (phone) location.href = upiPayUrl(a.value)
        else copyText(a.value, 'UPI ID copied. Payments open in a UPI app on your phone.')
      }))
    }
  })
  return <div className="chips act-row" role="group" aria-label="Quick actions" data-testid="tap-to-act">{out}</div>
}

// ---------------------------------------------------------------- 9. slash commands

/** "/" menu for a textarea: returns the popup and a keydown handler that must run first. */
export function useSlashCommands(opts: {
  value: string; cursor: number; enabled: boolean
  textarea: () => HTMLTextAreaElement | null
  onChange: (text: string, cursor: number) => void
}) {
  const [index, setIndex] = useState(0)
  const [dismissedAt, setDismissedAt] = useState(-1)
  const [templatesFor, setTemplatesFor] = useState<{ text: string; cursor: number } | null>(null)
  const [snippetsFor, setSnippetsFor] = useState<{ text: string; cursor: number } | null>(null)
  // Puts the caret after the inserted text as soon as React has rendered it, before the next key.
  const pendingCaret = useRef<number | null>(null)
  useLayoutEffect(() => {
    if (pendingCaret.current == null) return
    const el = opts.textarea()
    if (el && el.value === opts.value) { el.focus(); el.setSelectionRange(pendingCaret.current, pendingCaret.current); pendingCaret.current = null }
  }, [opts.value]) // eslint-disable-line react-hooks/exhaustive-deps
  const q = opts.enabled ? slashQuery(opts.value, opts.cursor) : null
  const list = q && q.start !== dismissedAt ? matchSlash(q.query).slice(0, 8) : []
  useEffect(() => { setIndex(0) }, [q?.query])
  const run = (cmd: SlashCommand) => {
    if (!q) return
    const r = applySlash(cmd.id, opts.value, q.start, opts.cursor)
    opts.onChange(r.text, r.cursor)
    if (r.needsTemplate) setTemplatesFor({ text: r.text, cursor: r.cursor })
    if (r.needsSnippet) setSnippetsFor({ text: r.text, cursor: r.cursor })
    pendingCaret.current = r.cursor
  }
  const onKeyDown = (e: ReactKeyboardEvent): boolean => {
    if (!list.length || !q) return false
    if (e.key === 'ArrowDown') { e.preventDefault(); setIndex((i) => (i + 1) % list.length); return true }
    if (e.key === 'ArrowUp') { e.preventDefault(); setIndex((i) => (i - 1 + list.length) % list.length); return true }
    if (e.key === 'Enter' || e.key === 'Tab') { e.preventDefault(); run(list[Math.min(index, list.length - 1)]); return true }
    if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); setDismissedAt(q.start); return true }
    return false
  }
  const templates = store.useStore((s) => s.templates)
  const node = (
    <>
      {list.length > 0 && (
        <div className="suggest slash-menu" role="listbox" aria-label="Insert" data-testid="slash-menu">
          {list.map((c, i) => (
            <button key={c.id} type="button" role="option" aria-selected={i === index} className={i === index ? 'on' : ''} onMouseDown={(e) => { e.preventDefault(); run(c) }}>
              <span>{c.label}</span><span className="muted small" style={{ marginLeft: 'auto', paddingLeft: 12 }}>{c.id === 'date' ? formatDay(Date.now()) : c.hint}</span>
            </button>
          ))}
        </div>
      )}
      {templatesFor && (
        <Dialog title="Insert a template" onClose={() => setTemplatesFor(null)} testId="slash-templates">
          <ul className="plain-list">
            {templates.map((t) => (
              <li key={t.id}><button type="button" className="btn text" style={{ width: '100%', justifyContent: 'flex-start' }} onClick={() => {
                const items = (() => { try { return (JSON.parse(t.defaultChecklistJson || '[]') as { text?: string }[]).map((x) => `- [ ] ${x.text ?? ''}`) } catch { return [] } })()
                const block = [t.defaultBody.trim(), ...items].filter(Boolean).join('\n')
                const { text, cursor } = templatesFor
                pendingCaret.current = cursor + block.length
                opts.onChange(text.slice(0, cursor) + block + text.slice(cursor), cursor + block.length)
                setTemplatesFor(null)
              }}>{t.name}</button></li>
            ))}
          </ul>
        </Dialog>
      )}
      {snippetsFor && (
        <SlashSnippetDialog
          onPick={(snippet) => {
            const { text, cursor } = snippetsFor
            const block = snippet.body
            pendingCaret.current = cursor + block.length
            opts.onChange(text.slice(0, cursor) + block + text.slice(cursor), cursor + block.length)
            setSnippetsFor(null)
          }}
          onClose={() => setSnippetsFor(null)}
        />
      )}
    </>
  )
  return { node, onKeyDown, open: list.length > 0 }
}

// ---------------------------------------------------------------- 11. On this day

export function OnThisDayCard() {
  const notes = store.useNotes()
  const today = dayKey(Date.now())
  const [dismissed, setDismissed] = useState<string | null>(null)
  useEffect(() => { void db.kvGet<string>('onThisDayDismissed').then((v) => setDismissed(v ?? '')) }, [])
  const list = useMemo(() => onThisDay(notes, Date.now(), 3), [notes])
  if (dismissed == null || dismissed === today || !list.length) return null
  return (
    <section className="on-this-day" aria-label="On this day" data-testid="on-this-day">
      <div className="otd-head"><Icon name="history" size={18} /><strong>On this day</strong>
        <button type="button" className="icon-btn sm" aria-label="Hide for today" title="Hide for today" style={{ marginLeft: 'auto' }} onClick={() => { setDismissed(today); void db.kvSet('onThisDayDismissed', today) }}><Icon name="close" size={18} /></button>
      </div>
      {list.map(({ note, yearsAgo }) => (
        <button key={note.id} type="button" className="otd-item" onClick={() => openNote(note.id)}>
          <span className="small muted">{yearsAgoLabel(yearsAgo)}</span>
          <span className="title">{note.title.trim() || noteAsPlainText(note).split('\n')[0].slice(0, 80) || 'Untitled'}</span>
        </button>
      ))}
    </section>
  )
}

// ---------------------------------------------------------------- 2. WhatsApp chat import

export async function readChatFile(file: File): Promise<string> {
  if (/\.zip$/i.test(file.name) || file.type.includes('zip')) {
    const files = unzipSync(new Uint8Array(await file.arrayBuffer()))
    const txt = Object.keys(files).find((k) => /\.txt$/i.test(k))
    if (!txt) throw new Error('That zip has no chat .txt file in it')
    return strFromU8(files[txt])
  }
  return file.text()
}

export function WhatsAppImportDialog({
  onClose,
  targetNoteId = null,
  onSaveToExisting,
}: {
  onClose: () => void
  targetNoteId?: string | null
  onSaveToExisting?: (payload: { checklistItems?: string[]; text?: string; label: string }) => Promise<void> | void
}) {
  const [file, setFile] = useState<{ name: string; messages: ChatMessage[] } | null>(null)
  const [error, setError] = useState('')
  const [as, setAs] = useState<'checklist' | 'note'>('checklist')
  const [sender, setSender] = useState('')
  const input = useRef<HTMLInputElement>(null)
  const senders = useMemo(() => [...new Set(file?.messages.map((m) => m.sender) ?? [])], [file])
  const chosen = (file?.messages ?? []).filter((m) => !sender || m.sender === sender)
  const preview = as === 'checklist' ? chatToChecklistItems(chosen) : []
  const load = async (f: File) => {
    setError('')
    try {
      const messages = parseWhatsAppChat(await readChatFile(f))
      if (!messages.length) { setError("That file doesn't look like a WhatsApp chat export."); return }
      setFile({ name: chatNameFromFile(f.name), messages })
    } catch (e) { setError(e instanceof Error ? e.message : "Couldn't read that file") }
  }
  const buildAppendPayload = () => (
    as === 'checklist'
      ? { checklistItems: preview.map((p) => p.text), label: 'Appended WhatsApp chat' }
      : { text: chatToNoteBody(chosen), label: 'Appended WhatsApp chat' }
  )
  const save = async () => {
    if (!file) return
    if (targetNoteId) {
      await store.appendToNote(targetNoteId, buildAppendPayload())
      store.toast('WhatsApp chat appended to note')
      onClose()
      openNote(targetNoteId, { scrollToBottom: true })
      return
    }
    const title = `${file.name} (WhatsApp)`
    const n = as === 'checklist'
      ? await store.createNote({ title, noteType: 'CHECKLIST', checklist: preview.map((p, i) => newChecklistItem(p.text, { isChecked: p.isChecked, sortOrder: i })), sourceLabel: 'WhatsApp chat' }, 'Imported WhatsApp chat')
      : await store.createNote({ title, body: chatToNoteBody(chosen), sourceLabel: 'WhatsApp chat' }, 'Imported WhatsApp chat')
    store.toast('WhatsApp chat imported')
    onClose()
    openNote(n.id)
  }
  return (
    <Dialog title="Import a WhatsApp chat" onClose={onClose} testId="whatsapp-import" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      {!targetNoteId && onSaveToExisting && (
        <button type="button" className="btn tonal" disabled={!file || !chosen.length} data-testid="whatsapp-import-existing" onClick={() => void onSaveToExisting(buildAppendPayload())}>Add to existing note…</button>
      )}
      <button type="button" className="btn primary" disabled={!file || !chosen.length} data-testid="whatsapp-import-save" onClick={() => void save()}>{targetNoteId ? 'Append to note' : 'Import'}</button>
    </>}>
      <p className="muted small">In WhatsApp, open the chat › ⋮ › More › Export chat › Without media, and save or send the file to this computer. Then choose it here (.txt or .zip).</p>
      <button type="button" className="btn" onClick={() => input.current?.click()}><Icon name="upload" size={18} /> Choose chat file</button>
      <input ref={input} type="file" accept=".txt,.zip,text/plain,application/zip" hidden data-testid="whatsapp-file" onChange={(e) => { const f = e.target.files?.[0]; e.target.value = ''; if (f) void load(f) }} />
      {error && <p className="small" role="alert" style={{ color: 'var(--error)' }}>{error}</p>}
      {file && (
        <div style={{ marginTop: 12 }}>
          <p><strong>{file.name}</strong> · {file.messages.length} messages</p>
          <div className="chips" role="radiogroup" aria-label="Import as">
            <button type="button" className={`chip${as === 'checklist' ? ' selected' : ''}`} aria-pressed={as === 'checklist'} onClick={() => setAs('checklist')}>Checklist (one item per line)</button>
            <button type="button" className={`chip${as === 'note' ? ' selected' : ''}`} aria-pressed={as === 'note'} onClick={() => setAs('note')}>Note (whole chat)</button>
          </div>
          {senders.length > 1 && (
            <label className="field"><span>From</span>
              <select className="input" value={sender} onChange={(e) => setSender(e.target.value)}>
                <option value="">Everyone</option>
                {senders.map((s) => <option key={s} value={s}>{s}</option>)}
              </select>
            </label>
          )}
          {as === 'checklist' && <p className="muted small" data-testid="whatsapp-preview">{preview.length} items: {preview.slice(0, 6).map((p) => p.text).join(', ')}{preview.length > 6 ? '…' : ''}</p>}
        </div>
      )}
    </Dialog>
  )
}

// ---------------------------------------------------------------- 5. Google Maps places

export async function createPlaceNote(place: MapsPlace): Promise<Note> {
  const body = [place.address, place.url].filter(Boolean).join('\n')
  return store.createNote({
    title: place.name, body, locationName: place.name, locationAddress: place.address || null,
    locationLat: place.lat, locationLng: place.lng, sourceUrl: place.url, sourceLabel: 'Google Maps',
  }, 'Saved a place from Google Maps')
}

export function PlaceDialog({
  onClose,
  targetNoteId = null,
  onSaveToExisting,
}: {
  onClose: () => void
  targetNoteId?: string | null
  onSaveToExisting?: (place: MapsPlace) => Promise<void> | void
}) {
  const [text, setText] = useState('')
  const place = parseMapsShare(text)
  return (
    <Dialog title="Save a place from Google Maps" onClose={onClose} testId="place-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      {!targetNoteId && onSaveToExisting && (
        <button type="button" className="btn tonal" disabled={!place} data-testid="place-save-existing" onClick={() => place && void onSaveToExisting(place)}>Add to existing note…</button>
      )}
      <button type="button" className="btn primary" disabled={!place} data-testid="place-save" onClick={async () => {
        if (!place) return
        if (targetNoteId) {
          await store.appendToNote(targetNoteId, {
            place: { name: place.name, address: [place.address, place.url].filter(Boolean).join('\n'), lat: place.lat, lng: place.lng },
            label: 'Added place from Google Maps',
          })
          onClose()
          openNote(targetNoteId, { scrollToBottom: true })
          return
        }
        const n = await createPlaceNote(place)
        onClose()
        openNote(n.id)
      }}>{targetNoteId ? 'Append place' : 'Save place'}</button>
    </>}>
      <p className="muted small">In Google Maps, open a place › Share › Copy link, then paste it here. The note gets the name, address and a Directions button.</p>
      <textarea className="input" rows={3} style={{ width: '100%' }} value={text} onChange={(e) => setText(e.target.value)} placeholder="https://maps.app.goo.gl/…" aria-label="Google Maps link" data-testid="place-text" />
      {place && <p className="small"><Icon name="place" size={16} /> <strong>{place.name}</strong>{place.address ? ` · ${place.address}` : ''}</p>}
      {text.trim() && !place && <p className="small muted">Paste a Google Maps link.</p>}
    </Dialog>
  )
}

// ---------------------------------------------------------------- 4. Google Photos

export function GooglePhotosDialog({ onClose, onFiles }: { onClose: () => void; onFiles: (files: File[]) => Promise<void> | void }) {
  const [status, setStatus] = useState('')
  const [busy, setBusy] = useState(false)
  const abort = useRef(new AbortController())
  useEffect(() => () => abort.current.abort(), [])
  const start = async () => {
    setBusy(true)
    try {
      const files = await pickFromGooglePhotos(setStatus, abort.current.signal)
      if (files.length) { await onFiles(files); onClose() } else setStatus('No photos were picked.')
    } catch (e) { setStatus(e instanceof Error ? e.message : "Couldn't open Google Photos") } finally { setBusy(false) }
  }
  return (
    <Dialog title="Add from Google Photos" onClose={onClose} testId="google-photos" footer={<>
      <button type="button" className="btn text" onClick={onClose}>{busy ? 'Stop' : 'Cancel'}</button>
      <button type="button" className="btn primary" disabled={busy} data-testid="google-photos-start" onClick={() => void start()}>Open Google Photos</button>
    </>}>
      <p className="muted small">Google Photos opens in a new tab. Pick photos there and press Done; they're added here. MyKeep only sees the photos you pick.</p>
      {status && <p className="small" role="status">{status}</p>}
    </Dialog>
  )
}

/** Images (from a drop, a paste, Google Photos or the extension) saved as a new note. */
export async function newNoteFromImages(files: File[], partial: Partial<Note> = {}): Promise<Note | null> {
  const atts: Attachment[] = []
  for (const f of files.filter((x) => x.type.startsWith('image/'))) {
    const b = await prepareImage(f)
    const a: Attachment = { id: uuid(), type: 'IMAGE', caption: f.name || 'Image', mimeType: b.type, durationMs: 0, createdAt: Date.now() + atts.length, transcript: '' }
    await db.putBlob(a.id, b)
    atts.push(a)
  }
  if (!atts.length) return null
  return store.createNote({ ...partial, attachments: atts })
}

/** Images prepared and appended neatly to an existing note with a Version History snapshot. */
export async function appendImagesToNote(noteId: string, files: File[], label = 'Added images'): Promise<Note | null> {
  const atts: Attachment[] = []
  for (const f of files.filter((x) => x.type.startsWith('image/'))) {
    const b = await prepareImage(f)
    const a: Attachment = { id: uuid(), type: 'IMAGE', caption: f.name || 'Image', mimeType: b.type, durationMs: 0, createdAt: Date.now() + atts.length, transcript: '' }
    await db.putBlob(a.id, b)
    atts.push(a)
  }
  if (!atts.length) return null
  return store.appendToNote(noteId, { attachments: atts, label })
}

// ---------------------------------------------------------------- 7. browser extension handoff

/**
 * The MyKeep Chrome extension opens this app with ?clip=1&image=pending and then posts the
 * screenshot (a data: URL) into the page. Only messages from this page's own origin count.
 */
export function listenForExtensionClips() {
  window.addEventListener('message', (e) => {
    const d = e.data as { type?: string; dataUrl?: string; title?: string; url?: string } | null
    if (e.origin !== location.origin || e.source !== window || d?.type !== 'mykeep-clip-image' || !d.dataUrl?.startsWith('data:image/')) return
    void (async () => {
      // The extension posts as soon as the tab has loaded, which can be before the notes are open.
      while (!store.getState().ready) await new Promise((r) => setTimeout(r, 100))
      const blob = await (await fetch(d.dataUrl!)).blob()
      let host = d.url ?? ''
      try { host = new URL(d.url ?? '').hostname.replace(/^www\./, '') } catch { /* keep */ }
      const n = await newNoteFromImages([new File([blob], `screenshot-${Date.now()}.png`, { type: blob.type || 'image/png' })], {
        title: d.title ?? 'Screenshot', body: d.url ?? '', sourceUrl: d.url ?? null, sourceLabel: host ? `Web: ${host}` : null,
      })
      if (n) { openNote(n.id); store.toast('Screenshot clipped to MyKeep') }
    })()
  })
}
