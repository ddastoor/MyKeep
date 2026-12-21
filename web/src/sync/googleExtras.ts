// Google Sheets export, today's Calendar events for the agenda note, and scheduled backups to a
// Drive folder. Sheets and backups need only the drive.file scope (files MyKeep makes): a CSV
// uploaded with the Sheets type is converted by Drive, so no Sheets API is needed. The agenda
// reads Google Calendar (calendar.readonly), like Android reads the phone's calendar.
import * as store from '../store'
import { authorize, googleApi, hasScopes, hasValidToken } from './drive'
import { DRIVE_FILE_SCOPE } from './googleDocs'
import { buildBundle, testRestore } from './bundle'
import { MEETING_LOOK_AHEAD_MS, MEETING_LOOK_BACK_MS, rankMeetingEvents, sheetTable, toCsv, type AgendaEvent, type MeetingEvent } from '../domain/integrations'
import { backupFileName, backupsToPrune, backupVerdict, isBackupDue, isVerifyDue, BACKUP_KEEP } from '../domain/reliability'
import type { Note } from '../model'

const UPLOAD = 'https://www.googleapis.com/upload/drive/v3/files'
const FILES = 'https://www.googleapis.com/drive/v3/files'
export const CALENDAR_SCOPE = 'https://www.googleapis.com/auth/calendar.readonly'
const SHEET_MIME = 'application/vnd.google-apps.spreadsheet'
const FOLDER_MIME = 'application/vnd.google-apps.folder'

function multipart(meta: object, content: string, type: string): { body: Blob; type: string } {
  const boundary = `mykeep${Math.random().toString(36).slice(2)}`
  const body = new Blob([
    `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(meta)}\r\n`,
    `--${boundary}\r\nContent-Type: ${type}; charset=UTF-8\r\n\r\n${content}\r\n--${boundary}--`,
  ])
  return { body, type: `multipart/related; boundary=${boundary}` }
}

// ---------------- Sheets ----------------
/** Makes a Google Sheet from a list: item, quantity, unit, price, line total and a total. Call from a click. */
export async function exportToSheets(n: Note): Promise<string> {
  await authorize([DRIVE_FILE_SCOPE])
  const csv = toCsv(sheetTable(n))
  const m = multipart({ name: n.title.trim() || 'MyKeep list', mimeType: SHEET_MIME }, csv, 'text/csv')
  const res = await googleApi<{ id: string }>(`${UPLOAD}?uploadType=multipart&fields=id`, { method: 'POST', body: m.body, headers: { 'Content-Type': m.type } }, 'Google Drive')
  return `https://docs.google.com/spreadsheets/d/${res.id}/edit`
}

export function downloadCsv(n: Note) {
  const url = URL.createObjectURL(new Blob([toCsv(sheetTable(n))], { type: 'text/csv' }))
  const a = document.createElement('a')
  a.href = url
  a.download = `${(n.title || 'list').replace(/[\\/:*?"<>|]+/g, ' ').trim().slice(0, 60) || 'list'}.csv`
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 5000)
}

// ---------------- Calendar ----------------
interface CalAttendee { displayName?: string; email?: string; self?: boolean }
interface CalEvent {
  id: string
  summary?: string
  location?: string
  description?: string
  status?: string
  start?: { date?: string; dateTime?: string }
  end?: { date?: string; dateTime?: string }
  attendees?: CalAttendee[]
}

/** True when Google Calendar read access has already been granted this session. */
export function hasCalendarAccess(): boolean {
  return hasValidToken() && hasScopes([CALENDAR_SCOPE])
}

/** Today's events from the primary Google Calendar. Call from a click: it may ask for access. */
export async function todaysEvents(now = Date.now()): Promise<AgendaEvent[]> {
  await authorize([CALENDAR_SCOPE])
  const start = new Date(now); start.setHours(0, 0, 0, 0)
  const end = new Date(start.getTime() + 86_400_000)
  const p = new URLSearchParams({ timeMin: start.toISOString(), timeMax: end.toISOString(), singleEvents: 'true', orderBy: 'startTime', maxResults: '50' })
  const r = await googleApi<{ items?: CalEvent[] }>(`https://www.googleapis.com/calendar/v3/calendars/primary/events?${p}`, {}, 'Google Calendar')
  return (r.items ?? []).filter((e) => e.status !== 'cancelled').map((e) => {
    const allDay = !!e.start?.date
    const s = allDay ? new Date(`${e.start!.date}T00:00:00`).getTime() : Date.parse(e.start?.dateTime ?? '')
    const en = allDay ? new Date(`${e.end?.date ?? e.start!.date}T00:00:00`).getTime() : Date.parse(e.end?.dateTime ?? e.start?.dateTime ?? '')
    return { id: e.id, title: e.summary ?? '', start: s, end: en, allDay, location: e.location }
  })
}

/**
 * Timed meetings from the primary Google Calendar within [now - 2h, now + 12h], ranked ongoing,
 * upcoming, then just ended (1:1 with Android's MeetingNotesFromCalendar). Pass interactive=true
 * from a button click to request Google Calendar read access.
 */
export async function meetingEvents(now = Date.now(), interactive = false): Promise<MeetingEvent[]> {
  if (interactive) await authorize([CALENDAR_SCOPE])
  else if (!hasCalendarAccess()) throw new Error('Allow calendar access to load your meetings.')
  const p = new URLSearchParams({
    timeMin: new Date(now - MEETING_LOOK_BACK_MS).toISOString(),
    timeMax: new Date(now + MEETING_LOOK_AHEAD_MS).toISOString(),
    singleEvents: 'true',
    orderBy: 'startTime',
    maxResults: '50',
  })
  const r = await googleApi<{ items?: CalEvent[] }>(`https://www.googleapis.com/calendar/v3/calendars/primary/events?${p}`, {}, 'Google Calendar')
  const events: MeetingEvent[] = []
  for (const e of r.items ?? []) {
    if (e.status === 'cancelled' || !e.start?.dateTime) continue
    const startMillis = Date.parse(e.start.dateTime)
    if (Number.isNaN(startMillis)) continue
    const rawEnd = e.end?.dateTime ? Date.parse(e.end.dateTime) : startMillis + 30 * 60_000
    const endMillis = Number.isNaN(rawEnd) || rawEnd <= startMillis ? startMillis + 30 * 60_000 : rawEnd
    const attendees = [...new Set((e.attendees ?? []).map((a) => a.displayName?.trim() || a.email?.trim() || '').filter(Boolean))]
    events.push({
      eventId: e.id || `${startMillis}`,
      title: (e.summary ?? '').trim(),
      startMillis,
      endMillis,
      location: (e.location ?? '').trim(),
      description: e.description ?? '',
      attendees,
    })
  }
  return rankMeetingEvents(events, now)
}

// ---------------- Scheduled backups ----------------
interface DriveItem { id: string; name: string; createdTime?: string }

async function findOrCreateFolder(name: string): Promise<string> {
  const q = `mimeType = '${FOLDER_MIME}' and name = '${name.replace(/'/g, "\\'")}' and trashed = false`
  const found = await googleApi<{ files: DriveItem[] }>(`${FILES}?${new URLSearchParams({ q, fields: 'files(id,name)', spaces: 'drive' })}`, {}, 'Google Drive')
  if (found.files[0]) return found.files[0].id
  const made = await googleApi<{ id: string }>(`${FILES}?fields=id`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ name, mimeType: FOLDER_MIME }),
  }, 'Google Drive')
  return made.id
}

/**
 * Saves a JSON backup (the same file as Download backup) into the chosen Drive folder and keeps
 * the newest 8. [interactive] may ask for Drive file access, so only pass it from a click.
 */
export async function backupNow(interactive: boolean): Promise<{ name: string; pruned: number; folderUrl: string }> {
  if (interactive) await authorize([DRIVE_FILE_SCOPE])
  else if (!hasScopes([DRIVE_FILE_SCOPE])) throw new Error('Press Back up now once to allow Drive access.')
  const s = store.getState()
  const folderName = s.settings.backupFolder.trim() || 'MyKeep Backups'
  const folderId = await findOrCreateFolder(folderName)
  const name = backupFileName()
  const bundle = buildBundle(s.stored, s.tags, s.vaultMaterial, s.tombstones)
  const m = multipart({ name, parents: [folderId], mimeType: 'application/json' }, JSON.stringify(bundle), 'application/json')
  await googleApi(`${UPLOAD}?uploadType=multipart&fields=id`, { method: 'POST', body: m.body, headers: { 'Content-Type': m.type } }, 'Google Drive')
  const list = await googleApi<{ files: DriveItem[] }>(`${FILES}?${new URLSearchParams({
    q: `'${folderId}' in parents and trashed = false`, fields: 'files(id,name,createdTime)', orderBy: 'createdTime desc', pageSize: '100',
  })}`, {}, 'Google Drive')
  const old = backupsToPrune(list.files, BACKUP_KEEP)
  for (const f of old) await googleApi(`${FILES}/${f.id}`, { method: 'DELETE' }, 'Google Drive').catch(() => undefined)
  await store.updateSettings({ lastBackupAt: Date.now(), lastBackupError: '' })
  return { name, pruned: old.length, folderUrl: `https://drive.google.com/drive/folders/${folderId}` }
}

/** Runs the weekly backup when it's due and Drive access was given before. Browsers can't run it in the background. */
export async function backupIfDue() {
  const s = store.getState().settings
  if (!s.backupWeekly || !hasValidToken() || !hasScopes([DRIVE_FILE_SCOPE]) || !isBackupDue(s.lastBackupAt)) return
  try { await backupNow(false) } catch (e) { await store.updateSettings({ lastBackupError: e instanceof Error ? e.message : String(e) }) }
}

/**
 * The backup health check: downloads the newest backup from the Drive folder, test-restores it
 * without saving anything, and records the outcome with today's date.
 */
export async function verifyBackupNow(interactive: boolean): Promise<{ ok: boolean; message: string }> {
  if (interactive) await authorize([DRIVE_FILE_SCOPE])
  else if (!hasScopes([DRIVE_FILE_SCOPE])) throw new Error('Press Check backup once to allow Drive access.')
  const s = store.getState()
  const record = async (ok: boolean, message: string) => {
    await store.updateSettings({ lastBackupVerifiedAt: Date.now(), lastBackupVerifyOk: ok, lastBackupVerifyMessage: message })
    return { ok, message }
  }
  const folderName = s.settings.backupFolder.trim() || 'MyKeep Backups'
  const folderId = await findOrCreateFolder(folderName)
  const list = await googleApi<{ files: DriveItem[] }>(`${FILES}?${new URLSearchParams({
    q: `'${folderId}' in parents and trashed = false and name contains 'MyKeep backup'`, fields: 'files(id,name,createdTime)', orderBy: 'createdTime desc', pageSize: '20',
  })}`, {}, 'Google Drive')
  const newest = list.files.find((f) => /^MyKeep backup .*\.json$/.test(f.name))
  if (!newest) return record(false, `No backup found in “${folderName}”. Press Back up now first.`)
  let text: string
  try {
    text = await googleApi<string>(`${FILES}/${newest.id}?alt=media`, {}, 'Google Drive', 'text')
  } catch (e) {
    return record(false, `Couldn't download ${newest.name}: ${e instanceof Error ? e.message : String(e)}`)
  }
  let stats
  try { stats = testRestore(text) } catch { return record(false, `${newest.name} is damaged and couldn't be restored. Back up now and check again.`) }
  const live = s.stored.filter((n) => !n.isTrashed).length
  const v = backupVerdict(stats, live)
  return record(v.ok, v.message)
}

/** Runs the monthly backup health check when it's due. */
export async function verifyBackupIfDue() {
  const s = store.getState().settings
  if (!s.backupWeekly || !hasValidToken() || !hasScopes([DRIVE_FILE_SCOPE]) || !isVerifyDue(s.lastBackupVerifiedAt, s.lastBackupAt)) return
  try { await verifyBackupNow(false) } catch { /* tried again next time */ }
}
