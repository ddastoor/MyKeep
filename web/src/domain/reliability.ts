// Sync conflicts, per-note sync state, the device name in the activity log and scheduled backups.
// Shared with Android (com.example.domain.SyncConflict, NoteSyncState, BackupSchedule): the
// conflict snapshot is JSON both apps read.
import { isPrivate, newChecklistItem, sortedChecklist, type Note } from '../model'

// ---------------- Device name ----------------
/** A short name for this browser, shown in the activity log: "Web (Chrome on Windows)". */
export function webDeviceName(ua: string = typeof navigator !== 'undefined' ? navigator.userAgent : ''): string {
  const browser = /Edg\//.test(ua) ? 'Edge' : /OPR\//.test(ua) ? 'Opera' : /Firefox\//.test(ua) ? 'Firefox'
    : /SamsungBrowser\//.test(ua) ? 'Samsung Internet' : /Chrome\//.test(ua) ? 'Chrome' : /Safari\//.test(ua) ? 'Safari' : 'Browser'
  const os = /CrOS/.test(ua) ? 'ChromeOS' : /Windows/.test(ua) ? 'Windows' : /Android/.test(ua) ? 'Android'
    : /iPhone|iPad|iPod/.test(ua) ? 'iOS' : /Mac OS X|Macintosh/.test(ua) ? 'macOS' : /Linux/.test(ua) ? 'Linux' : ''
  return os ? `Web (${browser} on ${os})` : `Web (${browser})`
}

// ---------------- Sync conflicts ----------------
export interface ConflictSnapshot {
  title: string
  body: string
  noteType: 'TEXT' | 'CHECKLIST'
  checklist: { text: string; isChecked: boolean; indentLevel: number }[]
  updatedAt: number
  device: string
}

export function snapshotOf(n: Note, device: string): ConflictSnapshot {
  return {
    title: n.title, body: n.body, noteType: n.noteType, updatedAt: n.updatedAt, device,
    checklist: sortedChecklist(n).map((c) => ({ text: c.text, isChecked: c.isChecked, indentLevel: c.indentLevel })),
  }
}

export function parseConflict(raw: string | null | undefined): ConflictSnapshot | null {
  if (!raw) return null
  try {
    const o = JSON.parse(raw)
    if (typeof o !== 'object' || o == null) return null
    return {
      title: String(o.title ?? ''), body: String(o.body ?? ''), noteType: o.noteType === 'CHECKLIST' ? 'CHECKLIST' : 'TEXT',
      checklist: Array.isArray(o.checklist) ? o.checklist.map((c: { text?: unknown; isChecked?: unknown; indentLevel?: unknown }) => ({
        text: String(c.text ?? ''), isChecked: !!c.isChecked, indentLevel: Number(c.indentLevel) || 0,
      })) : [],
      updatedAt: Number(o.updatedAt) || 0, device: String(o.device ?? 'another device'),
    }
  } catch { return null }
}

/** True when two copies of a note differ in what the user wrote (not just flags). */
export function contentDiffers(a: Pick<Note, 'title' | 'body' | 'checklist'>, b: Pick<Note, 'title' | 'body' | 'checklist'>): boolean {
  const cl = (n: Pick<Note, 'checklist'>) => JSON.stringify([...n.checklist].sort((x, y) => x.sortOrder - y.sortOrder).map((c) => [c.text.trim(), c.isChecked]))
  return a.title.trim() !== b.title.trim() || a.body.trim() !== b.body.trim() || cl(a) !== cl(b)
}

/**
 * Both copies changed since this device last synced (the local one is still unsynced, and the
 * remote one is newer than that sync), and their text differs: a conflict. Private notes are left
 * to last-write-wins (their text is sealed, so it can't be shown side by side).
 */
export function isConflict(local: Note, remote: Note, lastSyncedAt: number | null): boolean {
  if (lastSyncedAt == null || lastSyncedAt <= 0 || !local.dirty) return false
  if (isPrivate(local) || isPrivate(remote)) return false
  return remote.updatedAt > lastSyncedAt && contentDiffers(local, remote)
}

export type Resolution = 'mine' | 'theirs' | 'both' | 'merge'

/**
 * The note after resolving its conflict, plus an extra note when both are kept.
 * "mine" keeps the current text, "theirs" takes the other device's, "merge" combines them
 * (text one after the other, list items without duplicates), "both" keeps the other as a copy.
 */
export function resolveConflict(current: Note, other: ConflictSnapshot, how: Resolution): { note: Note; copy: Partial<Note> | null } {
  const base = { ...current, conflict: null }
  if (how === 'mine') return { note: base, copy: null }
  const otherItems = other.checklist.map((c, i) => newChecklistItem(c.text, { isChecked: c.isChecked, indentLevel: c.indentLevel, sortOrder: i }))
  if (how === 'theirs') return { note: { ...base, title: other.title, body: other.body, noteType: other.noteType, checklist: otherItems }, copy: null }
  if (how === 'both') {
    return {
      note: base,
      copy: { title: `${other.title || current.title || 'Note'} (${other.device})`.trim(), body: other.body, noteType: other.noteType, checklist: otherItems, colorKey: current.colorKey, tagIds: current.tagIds },
    }
  }
  const mine = sortedChecklist(current)
  const seen = new Set(mine.map((c) => c.text.trim().toLowerCase()))
  const extra = otherItems.filter((c) => c.text.trim() && !seen.has(c.text.trim().toLowerCase()))
  const body = mergeText(current.body, other.body)
  const title = current.title.trim() || other.title
  const checklist = [...mine, ...extra].map((c, i) => ({ ...c, sortOrder: i }))
  return { note: { ...base, title, body, checklist, noteType: current.noteType === 'CHECKLIST' || other.noteType === 'CHECKLIST' ? 'CHECKLIST' : 'TEXT' }, copy: null }
}

/** Both texts, without repeating the paragraphs they share. */
export function mergeText(a: string, b: string): string {
  if (!a.trim()) return b
  if (!b.trim() || a.includes(b.trim())) return a
  if (b.includes(a.trim())) return b
  const have = new Set(a.split(/\n\s*\n/).map((p) => p.trim()))
  const add = b.split(/\n\s*\n/).map((p) => p.trim()).filter((p) => p && !have.has(p))
  return add.length ? `${a.trimEnd()}\n\n${add.join('\n\n')}` : a
}

/** A line-by-line comparison for the side-by-side view: each row has the left and right line. */
export interface DiffRow { left: string | null; right: string | null; same: boolean }
export function sideBySide(left: string, right: string): DiffRow[] {
  const a = left.split('\n')
  const b = right.split('\n')
  // Longest common subsequence on lines (notes are short, so O(n·m) is fine).
  const n = a.length
  const m = b.length
  if (n * m > 250_000) {
    const rows: DiffRow[] = a.map((l, i) => ({ left: l, right: b[i] ?? null, same: l === b[i] }))
    return rows.concat(b.slice(n).map((r) => ({ left: null, right: r, same: false })))
  }
  const dp = Array.from({ length: n + 1 }, () => new Array<number>(m + 1).fill(0))
  for (let i = n - 1; i >= 0; i--) for (let j = m - 1; j >= 0; j--) dp[i][j] = a[i] === b[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1])
  const rows: DiffRow[] = []
  let i = 0
  let j = 0
  while (i < n || j < m) {
    if (i < n && j < m && a[i] === b[j]) { rows.push({ left: a[i], right: b[j], same: true }); i++; j++ }
    else if (j < m && (i >= n || dp[i][j + 1] >= dp[i + 1][j])) rows.push({ left: null, right: b[j++], same: false })
    else rows.push({ left: a[i++], right: null, same: false })
  }
  return rows
}

/** A note's text as lines, for comparing: title, text and list items. */
export function comparableText(n: { title: string; body: string; checklist: { text: string; isChecked: boolean; indentLevel: number }[] }): string {
  return [n.title && `# ${n.title}`, n.body, ...n.checklist.map((c) => `${'  '.repeat(c.indentLevel)}${c.isChecked ? '[x]' : '[ ]'} ${c.text}`)].filter(Boolean).join('\n')
}

// ---------------- Sync status per note ----------------
export type NoteSyncState = 'off' | 'synced' | 'pending' | 'failed'

export function noteSyncState(n: Note, opts: { connected: boolean; failed: boolean }): NoteSyncState {
  if (!opts.connected) return 'off'
  if (!n.dirty) return 'synced'
  return opts.failed ? 'failed' : 'pending'
}

export const SYNC_STATE_LABEL: Record<NoteSyncState, string> = {
  off: 'Not synced (sync is off)', synced: 'Synced with Google Drive', pending: 'Waiting to sync', failed: 'Sync failed; will retry',
}

// ---------------- Automatic sync ----------------
/** Same timings as Android (com.example.domain.AutoSync). */
export const AUTO_SYNC = {
  /** Quiet time after the last edit before the change goes to Drive. */
  editDelayMs: 3_000,
  /** How often other devices' changes are pulled while the app is open. */
  foregroundPullMs: 120_000,
}

/** Wait before retry number [failures] (1 = first retry): 5s, 10s, 20s… up to 5 minutes. */
export function retryDelayMs(failures: number): number {
  if (failures <= 0) return 0
  return Math.min(5_000 * 2 ** Math.min(failures - 1, 16), 300_000)
}

export type SyncOverviewState = 'off' | 'synced' | 'syncing' | 'pending' | 'offline' | 'failed' | 'signin'

/** One line for the sync button and the sync screen; same wording as Android's AutoSync.overview. */
export function syncOverview(o: { connected: boolean; syncing: boolean; online: boolean; pending: number; failed: boolean; needsSignIn?: boolean }): { state: SyncOverviewState; label: string } {
  const waiting = o.pending === 1 ? '1 change waiting' : `${o.pending} changes waiting`
  if (!o.connected) return { state: 'off', label: 'Sync is off' }
  if (o.needsSignIn) return { state: 'signin', label: 'Sign in again to sync' + (o.pending > 0 ? ` (${waiting})` : '') }
  if (!o.online) return { state: 'offline', label: o.pending > 0 ? `Offline: ${waiting}, syncs when you're back online` : 'Offline' }
  if (o.syncing) return { state: 'syncing', label: 'Syncing…' }
  if (o.failed) return { state: 'failed', label: 'Sync failed, retrying' + (o.pending > 0 ? ` (${waiting})` : '') }
  if (o.pending > 0) return { state: 'pending', label: `${waiting} to sync` }
  return { state: 'synced', label: 'Synced' }
}

// ---------------- Scheduled backups ----------------
export const BACKUP_KEEP = 8
export const WEEK_MS = 7 * 86_400_000

export function isBackupDue(lastBackupAt: number | null, now = Date.now(), everyMs = WEEK_MS): boolean {
  return lastBackupAt == null || now - lastBackupAt >= everyMs
}

/** The backup file name for a date: "MyKeep backup 2026-12-19.json". */
export function backupFileName(now = Date.now()): string {
  const d = new Date(now)
  const p = (x: number) => String(x).padStart(2, '0')
  return `MyKeep backup ${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}${p(d.getMinutes())}.json`
}

/** Which backup files to delete so only the newest [keep] stay. */
export function backupsToPrune<T extends { name: string; createdTime?: string }>(files: T[], keep = BACKUP_KEEP): T[] {
  const sorted = [...files].filter((f) => /^MyKeep backup .*\.json$/.test(f.name))
    .sort((a, b) => (b.createdTime ?? b.name).localeCompare(a.createdTime ?? a.name))
  return sorted.slice(keep)
}

// ---------------- Backup health check ----------------
/** How often the newest Drive backup is downloaded and test-restored (same as Android). */
export const VERIFY_EVERY_MS = 30 * 86_400_000

export function isVerifyDue(lastVerifiedAt: number | null, lastBackupAt: number | null, now = Date.now()): boolean {
  if (!lastBackupAt) return false
  return !lastVerifiedAt || now - lastVerifiedAt >= VERIFY_EVERY_MS
}

/** What a test restore of a backup found. */
export interface BackupStats { notes: number; tags: number; lockedNotes: number; hasVault: boolean; exportedAt: number }

/**
 * The verdict on a backup that parsed and restored in a dry run: fine, or the reason it isn't.
 * Shared wording with Android's BackupSchedule.verdict.
 */
export function backupVerdict(s: BackupStats, liveNotesNow: number): { ok: boolean; message: string } {
  const notes = `${s.notes} note${s.notes === 1 ? '' : 's'}`
  if (s.notes === 0 && liveNotesNow > 0) return { ok: false, message: 'The newest backup has no notes in it. Back up now and check again.' }
  if (s.lockedNotes > 0 && !s.hasVault) return { ok: false, message: `The newest backup has ${s.lockedNotes} locked note${s.lockedNotes === 1 ? '' : 's'} but no vault key, so they couldn't be opened after a restore. Back up now and check again.` }
  if (liveNotesNow >= 10 && s.notes < liveNotesNow / 2) return { ok: false, message: `The newest backup has only ${notes}, but you have ${liveNotesNow} now. Back up now and check again.` }
  return { ok: true, message: `Restore test passed: ${notes} and ${s.tags} tag${s.tags === 1 ? '' : 's'} can be brought back.` }
}
