// Organising and list power features (like Android's com.example.power): per-device settings for
// smart folders, color rules, nag mode, trash auto-empty, live read-only links and the Gmail label
// import, plus the work they do while the tab is open.
import { useSyncExternalStore } from 'react'
import * as store from './store'
import * as db from './db'
import { isPrivate, sortedChecklist, type Note } from './model'
import { authorize, googleApi, hasScopes } from './sync/drive'
import { DRIVE_FILE_SCOPE, sendToGoogleDocs } from './sync/googleDocs'
import {
  COMPRESS_OVER, GMAIL_DEFAULT_LABEL, MAX_SIDE, gmailDraft, gmailFingerprint, htmlToText, trashPlan,
  type ColorRule, type SmartFolder,
} from './domain/powerLists'

export interface PowerSettings {
  smartFolders: SmartFolder[]
  colorRules: ColorRule[]
  /** Notes whose reminder repeats every 10 minutes until marked done. */
  nagNotes: string[]
  /** Days before trashed notes are deleted for good; 0 = never. */
  trashDays: number
  /** Note id to when the "deleted tomorrow" heads-up was shown. */
  trashWarned: Record<string, number>
  /** Note id to Google Doc id for live read-only links. */
  liveLinks: Record<string, string>
  /** Note id to the note's updatedAt when its link was last refreshed. */
  linkPushed: Record<string, number>
  gmailLabel: string
  gmailLastImport: number
}

const DEFAULTS: PowerSettings = {
  smartFolders: [], colorRules: [], nagNotes: [], trashDays: 30, trashWarned: {}, liveLinks: {}, linkPushed: {}, gmailLabel: GMAIL_DEFAULT_LABEL, gmailLastImport: 0,
}

let settings: PowerSettings = DEFAULTS
const listeners = new Set<() => void>()

export function getPower(): PowerSettings { return settings }
export function usePower<T>(sel: (s: PowerSettings) => T): T {
  return useSyncExternalStore((l) => { listeners.add(l); return () => listeners.delete(l) }, () => sel(settings))
}
export async function updatePower(patch: Partial<PowerSettings>) {
  settings = { ...settings, ...patch }
  listeners.forEach((l) => l())
  await db.kvSet('power', settings)
}

// ---------------- Nag mode ----------------
const NAG_MS = 10 * 60_000
const lastNag = new Map<string, number>()

export function isNagging(id: string) { return settings.nagNotes.includes(id) }
export async function setNag(id: string, on: boolean) {
  await updatePower({ nagNotes: on ? [...new Set([...settings.nagNotes, id])] : settings.nagNotes.filter((x) => x !== id) })
  if (!on) lastNag.delete(id)
}

function finished(n: Note) {
  return n.isTrashed || n.doneAt != null || (n.checklist.length > 0 && n.checklist.every((c) => c.isChecked))
}

function nagTick(now = Date.now()) {
  for (const id of settings.nagNotes) {
    const stored = store.getState().stored.find((n) => n.id === id)
    if (!stored || finished(store.display(stored))) { void setNag(id, false); continue }
    if (stored.reminderTimeMillis == null || stored.reminderTimeMillis > now) continue
    const last = lastNag.get(id) ?? stored.reminderTimeMillis
    if (now - last < NAG_MS) continue
    lastNag.set(id, now)
    const n = store.display(stored)
    const title = isPrivate(n) ? 'MyKeep reminder' : n.title || 'MyKeep reminder'
    store.toast(`Still to do: ${title}`, { label: 'Done', run: () => void setNag(id, false) })
    if (typeof Notification !== 'undefined' && Notification.permission === 'granted') {
      try {
        const notif = new Notification(title, { body: 'Repeats every 10 minutes until you mark it done.', tag: `nag-${id}`, icon: `${import.meta.env.BASE_URL}icon-192.png` })
        notif.onclick = () => { window.focus(); location.hash = `#/notes?note=${id}`; notif.close() }
      } catch { /* notifications need a service worker in some browsers */ }
    }
  }
}

// ---------------- Trash auto-empty ----------------
export async function runTrashAutoEmpty(now = Date.now()): Promise<{ warned: number; deleted: number }> {
  const trashed = new Map(store.getState().stored.filter((n) => n.isTrashed).map((n) => [n.id, n.trashedAt ?? n.updatedAt] as [string, number]))
  const warned = Object.fromEntries(Object.entries(settings.trashWarned).filter(([id]) => trashed.has(id)))
  const plan = trashPlan(trashed, settings.trashDays, warned, now)
  if (plan.toDelete.length) await store.deleteForever(plan.toDelete)
  for (const id of plan.toDelete) delete warned[id]
  for (const id of plan.toWarn) warned[id] = now
  await updatePower({ trashWarned: warned })
  if (plan.toDelete.length) store.toast(`Emptied ${plan.toDelete.length} old note${plan.toDelete.length === 1 ? '' : 's'} from Trash`)
  else if (plan.toWarn.length) store.toast(`${plan.toWarn.length} note${plan.toWarn.length === 1 ? '' : 's'} in Trash will be deleted tomorrow`, { label: 'Open Trash', run: () => { location.hash = '#/trash' } })
  return { warned: plan.toWarn.length, deleted: plan.toDelete.length }
}

// ---------------- Read-only links ----------------
export const viewUrl = (docId: string) => `https://docs.google.com/document/d/${docId}/view`
const docIdFromUrl = (url: string) => /\/document\/d\/([^/]+)/.exec(url)?.[1] ?? ''

/** Makes (or refreshes) the note's Google Doc and lets anyone with the link read it. Call from a click. */
export async function publishLink(n: Note): Promise<string> {
  const r = await sendToGoogleDocs(n)
  const docId = docIdFromUrl(r.url)
  await googleApi(`https://www.googleapis.com/drive/v3/files/${docId}/permissions?supportsAllDrives=true`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ role: 'reader', type: 'anyone', allowFileDiscovery: false }),
  }, 'Google Drive')
  await updatePower({ liveLinks: { ...settings.liveLinks, [n.id]: docId }, linkPushed: { ...settings.linkPushed, [n.id]: n.updatedAt } })
  return viewUrl(docId)
}

export async function unpublishLink(noteId: string) {
  const docId = settings.liveLinks[noteId]
  if (!docId) return
  await authorize([DRIVE_FILE_SCOPE])
  try {
    await googleApi(`https://www.googleapis.com/drive/v3/files/${docId}/permissions/anyoneWithLink?supportsAllDrives=true`, { method: 'DELETE' }, 'Google Drive')
  } catch (e) { if (!(e instanceof Error) || !/ 404$|404/.test(e.message)) throw e }
  const links = { ...settings.liveLinks }
  delete links[noteId]
  await updatePower({ liveLinks: links })
}

let refreshing = false
async function refreshLinks() {
  if (refreshing || !Object.keys(settings.liveLinks).length || !hasScopes([DRIVE_FILE_SCOPE])) return
  refreshing = true
  try {
    for (const [id] of Object.entries(settings.liveLinks)) {
      const stored = store.getState().stored.find((n) => n.id === id)
      if (!stored || stored.isTrashed || isPrivate(stored) || stored.updatedAt <= (settings.linkPushed[id] ?? 0)) continue
      try {
        await sendToGoogleDocs(store.display(stored))
        await updatePower({ linkPushed: { ...settings.linkPushed, [id]: stored.updatedAt } })
      } catch { /* try again after the next edit */ }
    }
  } finally { refreshing = false }
}

// ---------------- Gmail label import ----------------
export const GMAIL_SCOPE = 'https://www.googleapis.com/auth/gmail.readonly'
const GMAIL = 'https://gmail.googleapis.com/gmail/v1/users/me'

interface GmailPart { mimeType?: string; body?: { data?: string }; parts?: GmailPart[]; headers?: { name: string; value: string }[] }

function b64url(data: string): string {
  try {
    const bin = atob(data.replace(/-/g, '+').replace(/_/g, '/'))
    return new TextDecoder().decode(Uint8Array.from(bin, (c) => c.charCodeAt(0)))
  } catch { return '' }
}
export function gmailBodyText(payload: GmailPart): string {
  let plain: string | null = null, html: string | null = null
  const walk = (p: GmailPart) => {
    const data = p.body?.data
    if (data) {
      if (p.mimeType === 'text/plain' && plain == null) plain = b64url(data)
      if (p.mimeType === 'text/html' && html == null) html = b64url(data)
    }
    p.parts?.forEach(walk)
  }
  walk(payload)
  return plain ?? (html ? htmlToText(html) : '')
}

/** Turns emails with the label into notes. [interactive] may show Google's consent screen. */
export async function importGmailLabel(interactive: boolean): Promise<{ imported: number; labelFound: boolean }> {
  if (interactive) await authorize([GMAIL_SCOPE])
  else if (!hasScopes([GMAIL_SCOPE])) return { imported: 0, labelFound: true }
  const label = settings.gmailLabel || GMAIL_DEFAULT_LABEL
  const labels = await googleApi<{ labels?: { id: string; name: string }[] }>(`${GMAIL}/labels`, {}, 'Gmail')
  const found = labels.labels?.find((l) => l.name.toLowerCase() === label.toLowerCase())
  if (!found) return { imported: 0, labelFound: false }
  const list = await googleApi<{ messages?: { id: string; threadId: string }[] }>(`${GMAIL}/messages?labelIds=${encodeURIComponent(found.id)}&maxResults=50`, {}, 'Gmail')
  let imported = 0
  for (const m of list.messages ?? []) {
    if (store.getState().stored.some((n) => n.sourceFingerprint === gmailFingerprint(m.id))) continue
    const msg = await googleApi<{ id: string; threadId: string; snippet?: string; payload?: GmailPart }>(`${GMAIL}/messages/${m.id}?format=full`, {}, 'Gmail')
    const h = (name: string) => msg.payload?.headers?.find((x) => x.name.toLowerCase() === name.toLowerCase())?.value ?? ''
    const d = gmailDraft(msg.id, msg.threadId, h('Subject'), h('From'), h('Date'), (msg.payload && gmailBodyText(msg.payload)) || msg.snippet || '')
    await store.createNote({ title: d.title, body: d.body, sourceFingerprint: d.fingerprint, sourceUrl: d.sourceUrl, sourceLabel: d.sourceLabel }, 'Imported from Gmail')
    imported++
  }
  await updatePower({ gmailLastImport: Date.now() })
  return { imported, labelFound: true }
}

// ---------------- Storage cleanup ----------------
export interface StorageItem { noteId: string; noteTitle: string; attId: string; type: string; bytes: number; mimeType: string }

export async function scanStorage(): Promise<StorageItem[]> {
  const out: StorageItem[] = []
  for (const n of store.getState().stored) {
    if (isPrivate(n)) continue
    for (const a of n.attachments) {
      if (a.type === 'LINK_PREVIEW') continue
      const b = await db.getBlob(a.id)
      if (b) out.push({ noteId: n.id, noteTitle: n.title || 'Untitled', attId: a.id, type: a.type, bytes: b.size, mimeType: b.type })
    }
  }
  return out.sort((a, b) => b.bytes - a.bytes)
}

/** Re-encodes an image at most 1600 pixels on its longest side. Returns the bytes saved. */
export async function compressImage(item: StorageItem): Promise<number> {
  const blob = await db.getBlob(item.attId)
  if (!blob) return 0
  const bmp = await createImageBitmap(blob)
  const scale = Math.min(1, MAX_SIDE / Math.max(bmp.width, bmp.height))
  const canvas = document.createElement('canvas')
  canvas.width = Math.round(bmp.width * scale)
  canvas.height = Math.round(bmp.height * scale)
  canvas.getContext('2d')!.drawImage(bmp, 0, 0, canvas.width, canvas.height)
  const out = await new Promise<Blob | null>((res) => canvas.toBlob(res, 'image/jpeg', 0.8))
  if (!out || out.size >= blob.size) return 0
  await db.putBlob(item.attId, out)
  await store.updateAttachment(item.noteId, item.attId, { mimeType: 'image/jpeg' })
  store.forgetAttachmentUrl(item.attId)
  store.blobsArrived()
  return blob.size - out.size
}
export const shouldOfferCompress = (i: StorageItem) => i.type === 'IMAGE' && i.bytes > COMPRESS_OVER

// ---------------- Time-blocking ----------------
/** Google Calendar's "new event" page with the slot filled in; no API access needed. */
export function calendarTemplateUrl(n: Note, start: number, minutes: number): string {
  const fmt = (ms: number) => new Date(ms).toISOString().replace(/[-:]/g, '').replace(/\.\d{3}/, '')
  const title = n.title || sortedChecklist(n)[0]?.text || 'MyKeep note'
  const details = [n.body.trim(), ...sortedChecklist(n).map((c) => `${c.isChecked ? '☑' : '☐'} ${c.text}`)].filter(Boolean).join('\n').slice(0, 1500)
  const p = new URLSearchParams({ action: 'TEMPLATE', text: title, dates: `${fmt(start)}/${fmt(start + minutes * 60_000)}`, details })
  return `https://calendar.google.com/calendar/render?${p.toString()}`
}

// ---------------- Start ----------------
export async function startPower() {
  settings = { ...DEFAULTS, ...((await db.kvGet<PowerSettings>('power')) ?? {}) }
  listeners.forEach((l) => l())
  await runTrashAutoEmpty().catch(() => undefined)
  setInterval(() => nagTick(), 30_000)
  let lastRevision = -1
  setInterval(() => {
    const rev = store.getState().revision
    if (rev !== lastRevision) { lastRevision = rev; void refreshLinks() }
  }, 8_000)
  if (settings.gmailLastImport > 0) {
    void importGmailLabel(false).then((r) => { if (r.imported) store.toast(`Imported ${r.imported} email${r.imported === 1 ? '' : 's'} labelled “${settings.gmailLabel}”`) }).catch(() => undefined)
  }
}
