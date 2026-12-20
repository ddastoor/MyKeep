// The Google Drive sync bundle (`mykeep_vault.json` in the Drive appDataFolder), shared with the
// Android app. See DriveSyncBundle in GoogleDriveSyncManager.kt. Fields marked "v2" were added for
// the web version (attachments, deletions, recurrence); older Android builds ignore them, and an
// absent field means "unknown, keep what you have", never "empty".
import { DEFAULT_TAG_COLOR, newNote, type Attachment, type AttachmentType, type Note, type Tag, type Tombstone } from '../model'
import type { VaultKeyMaterial } from '../vault'
import type { PromptLibraryData } from '../ai/promptLibrary'
import { isConflict, snapshotOf } from '../domain/reliability'

export const BUNDLE_FILE = 'mykeep_vault.json'
export const MEDIA_PREFIX = 'mykeep_media_'
/** 2 adds attachments, deletions and the recurrence, source and when-done fields. */
export const SCHEMA_VERSION = 2
export const TOMBSTONE_TTL_MS = 180 * 86_400_000

export interface DriveTagDto { id: string; name: string; parentId?: string | null; colorHex?: number; createdAt?: number }
export interface DriveChecklistDto { id: string; text: string; isChecked: boolean; sortOrder: number; indentLevel?: number }
export interface DriveAttachmentDto {
  id: string
  type: string
  caption?: string
  mimeType?: string
  durationMs?: number
  createdAt?: number
  transcript?: string
  url?: string | null
}
export interface DriveNoteDto {
  id: string
  title: string
  body: string
  noteType: string
  colorKey: string
  isPinned: boolean
  isArchived: boolean
  isTrashed: boolean
  isLocked: boolean
  reminderTimeMillis?: number | null
  locationName?: string | null
  locationAddress?: string | null
  locationLat?: number | null
  locationLng?: number | null
  locationRadiusMeters?: number
  sourceFingerprint?: string | null
  createdAt: number
  updatedAt: number
  tagIds?: string[]
  checklist?: DriveChecklistDto[]
  sensitiveKey?: string | null
  // v2
  attachments?: DriveAttachmentDto[] | null
  recurrenceRule?: string | null
  nextResetAt?: number | null
  lastResetAt?: number | null
  sourceUrl?: string | null
  sourceLabel?: string | null
  whenDone?: string | null
  expiresAt?: number | null
  doneAt?: number | null
  destructAt?: number | null
  /** Card cover: `img:<attachment id>` or `grad:<name>` (Android database v9). Absent = unknown, keep local. */
  coverKey?: string | null
  /** Position in the custom order (Sort: Custom). Absent = unknown, keep local. */
  manualOrder?: number | null
  /** Tags the note is pinned in (absent in older apps: keep the local value). */
  pinnedInTags?: string[] | null
  /** Device that last changed the note. */
  lastEditedBy?: string | null
  /** The other side of a sync conflict (JSON); absent or null when there is none. */
  conflict?: string | null
}
export interface DriveSyncBundle {
  schemaVersion?: number
  exportedAt?: number
  tags?: DriveTagDto[]
  notes?: DriveNoteDto[]
  vault?: VaultKeyMaterial | null
  // v2
  deletedNotes?: Tombstone[] | null
  /** Which notes are live shared lists (missing in older apps: keep local links). */
  sharedLists?: DriveSharedListDto[] | null
  /** Shared-list files a device stopped syncing (id = Drive file id). */
  stoppedSharedLists?: Tombstone[] | null
  /** The editable AI prompt library (see ai/promptLibrary.ts); absent means "unknown, keep yours". */
  promptLibrary?: PromptLibraryData | null
}
export interface DriveSharedListDto { noteId: string; fileId: string; isOwner: boolean; sharedWith?: string }

const ATTACHMENT_TYPES: AttachmentType[] = ['IMAGE', 'DRAWING', 'VOICE', 'LINK_PREVIEW', 'DOCUMENT', 'VIDEO']

export function attachmentFromDto(d: DriveAttachmentDto): Attachment {
  return {
    id: d.id,
    type: (ATTACHMENT_TYPES as string[]).includes(d.type) ? (d.type as AttachmentType) : 'IMAGE',
    caption: d.caption ?? '',
    mimeType: d.mimeType ?? '',
    durationMs: d.durationMs ?? 0,
    createdAt: d.createdAt ?? 0,
    transcript: d.transcript ?? '',
    ...(d.url ? { url: d.url } : {}),
  }
}

export function attachmentToDto(a: Attachment): DriveAttachmentDto {
  return {
    id: a.id, type: a.type, caption: a.caption, mimeType: a.mimeType, durationMs: a.durationMs,
    createdAt: a.createdAt, transcript: a.transcript, ...(a.url ? { url: a.url } : {}),
  }
}

export function noteToDto(n: Note): DriveNoteDto {
  return {
    id: n.id, title: n.title, body: n.body, noteType: n.noteType, colorKey: n.colorKey,
    isPinned: n.isPinned, isArchived: n.isArchived, isTrashed: n.isTrashed, isLocked: n.isLocked,
    reminderTimeMillis: n.reminderTimeMillis, locationName: n.locationName, locationAddress: n.locationAddress,
    locationLat: n.locationLat, locationLng: n.locationLng, locationRadiusMeters: n.locationRadiusMeters,
    sourceFingerprint: n.sourceFingerprint, createdAt: n.createdAt, updatedAt: n.updatedAt,
    tagIds: n.tagIds,
    checklist: [...n.checklist].sort((a, b) => a.sortOrder - b.sortOrder).map((c) => ({ id: c.id, text: c.text, isChecked: c.isChecked, sortOrder: c.sortOrder, indentLevel: c.indentLevel })),
    sensitiveKey: n.sensitiveKey,
    attachments: n.attachments.map(attachmentToDto),
    recurrenceRule: n.recurrenceRule, nextResetAt: n.nextResetAt, lastResetAt: n.lastResetAt,
    sourceUrl: n.sourceUrl, sourceLabel: n.sourceLabel,
    whenDone: n.whenDone, expiresAt: n.expiresAt, doneAt: n.doneAt, destructAt: n.destructAt,
    coverKey: n.coverKey ?? null,
    manualOrder: n.manualOrder ?? 0,
    pinnedInTags: n.pinnedInTags ?? [],
    lastEditedBy: n.lastEditedBy ?? null,
    conflict: n.conflict ?? null,
  }
}

/**
 * A note from a remote DTO. In a schema 2 bundle a missing field means empty (Android leaves out
 * nulls); in an older one it means "unknown", so it is taken from [base] (the local copy).
 */
export function noteFromDto(d: DriveNoteDto, tagMap: Map<string, string>, base?: Note, schemaVersion = SCHEMA_VERSION): Note {
  const b = base ?? newNote({ id: d.id })
  const v2 = schemaVersion >= 2
  const pick = <T,>(remote: T | null | undefined, local: T | null): T | null =>
    remote !== undefined ? remote ?? null : v2 ? null : local
  return {
    ...b,
    id: d.id,
    title: d.title ?? '',
    body: d.body ?? '',
    noteType: d.noteType === 'CHECKLIST' ? 'CHECKLIST' : 'TEXT',
    colorKey: d.colorKey ?? 'DEFAULT',
    isPinned: !!d.isPinned,
    isArchived: !!d.isArchived,
    isTrashed: !!d.isTrashed,
    trashedAt: d.isTrashed ? (b.isTrashed ? b.trashedAt ?? d.updatedAt : d.updatedAt) : null,
    isLocked: !!d.isLocked,
    reminderTimeMillis: d.reminderTimeMillis ?? null,
    locationName: d.locationName ?? null,
    locationAddress: d.locationAddress ?? null,
    locationLat: d.locationLat ?? null,
    locationLng: d.locationLng ?? null,
    locationRadiusMeters: d.locationRadiusMeters ?? 150,
    sourceFingerprint: d.sourceFingerprint ?? null,
    createdAt: d.createdAt,
    updatedAt: d.updatedAt,
    sensitiveKey: d.sensitiveKey ?? null,
    tagIds: [...new Set((d.tagIds ?? []).map((t) => tagMap.get(t) ?? t))],
    checklist: (d.checklist ?? []).map((c) => ({ id: c.id, text: c.text ?? '', isChecked: !!c.isChecked, sortOrder: c.sortOrder ?? 0, indentLevel: c.indentLevel ?? 0 })),
    attachments: d.attachments != null ? d.attachments.map(attachmentFromDto) : v2 ? [] : b.attachments,
    recurrenceRule: pick(d.recurrenceRule, b.recurrenceRule),
    nextResetAt: pick(d.nextResetAt, b.nextResetAt),
    lastResetAt: pick(d.lastResetAt, b.lastResetAt),
    sourceUrl: pick(d.sourceUrl, b.sourceUrl),
    sourceLabel: pick(d.sourceLabel, b.sourceLabel),
    whenDone: pick(d.whenDone, b.whenDone),
    expiresAt: pick(d.expiresAt, b.expiresAt),
    doneAt: pick(d.doneAt, b.doneAt),
    destructAt: pick(d.destructAt, b.destructAt),
    coverKey: d.coverKey !== undefined ? d.coverKey ?? null : b.coverKey ?? null,
    manualOrder: d.manualOrder != null ? d.manualOrder : b.manualOrder ?? 0,
    pinnedInTags: d.pinnedInTags != null ? d.pinnedInTags.map((t) => tagMap.get(t) ?? t) : b.pinnedInTags ?? [],
    lastEditedBy: d.lastEditedBy ?? b.lastEditedBy ?? null,
    conflict: d.conflict ?? null,
    dirty: false,
  }
}

export function buildBundle(notes: Note[], tags: Tag[], vault: VaultKeyMaterial | null, tombstones: Tombstone[], extra: Pick<DriveSyncBundle, 'sharedLists' | 'stoppedSharedLists' | 'promptLibrary'> = {}): DriveSyncBundle {
  return {
    ...extra,
    schemaVersion: SCHEMA_VERSION,
    exportedAt: Date.now(),
    tags: tags.map((t) => ({ id: t.id, name: t.name, ...(t.parentId ? { parentId: t.parentId } : {}), colorHex: t.colorHex, createdAt: t.createdAt })),
    notes: notes.map(noteToDto),
    ...(vault ? { vault } : {}),
    deletedNotes: tombstones,
  }
}

export interface MergeInput {
  notes: Note[]
  tags: Tag[]
  tombstones: Tombstone[]
  /** When this device last synced; notes both sides changed after it are conflicts. */
  lastSyncedAt?: number | null
  /** This device's name, recorded in a conflict snapshot of a local copy. */
  device?: string
}

export interface MergeResult {
  /** Notes created or replaced by the remote copy. */
  upserted: Note[]
  /** Local notes deleted because the remote side deleted them. */
  deleted: string[]
  /** Tags new to this device. */
  newTags: Tag[]
  tombstones: Tombstone[]
  vault: VaultKeyMaterial | null
  /** Remote note ids mapped to local tag ids (for tests and debugging). */
  tagMap: Map<string, string>
  /** Notes found edited on both sides since the last sync (the losing copy is kept in `conflict`). */
  conflicts: string[]
}

/**
 * Last-write-wins merge on `updatedAt`, like GoogleDriveSyncManager.mergeRemoteBundleJson.
 * Tags are matched by id, then by name under the same parent (Android used to give synced tags
 * new ids), so the same tag never appears twice.
 */
export function mergeBundle(local: MergeInput, remote: DriveSyncBundle, now = Date.now()): MergeResult {
  const tagMap = new Map<string, string>()
  const byId = new Map(local.tags.map((t) => [t.id, t]))
  const allTags = [...local.tags]
  const newTags: Tag[] = []
  let pending = [...(remote.tags ?? [])]
  for (let pass = 0; pass <= (remote.tags?.length ?? 0) && pending.length; pass++) {
    const next: DriveTagDto[] = []
    for (const dto of pending) {
      const parentRemote = dto.parentId ?? null
      if (parentRemote && !tagMap.has(parentRemote) && !byId.has(parentRemote)) { next.push(dto); continue }
      const parent = parentRemote ? tagMap.get(parentRemote) ?? parentRemote : null
      if (byId.has(dto.id)) { tagMap.set(dto.id, dto.id); continue }
      const same = allTags.find((t) => t.name.trim().toLowerCase() === dto.name.trim().toLowerCase() && (t.parentId ?? null) === parent)
      if (same) { tagMap.set(dto.id, same.id); continue }
      const tag: Tag = { id: dto.id, name: dto.name.trim(), parentId: parent, colorHex: dto.colorHex ?? DEFAULT_TAG_COLOR, createdAt: dto.createdAt ?? now }
      allTags.push(tag)
      byId.set(tag.id, tag)
      newTags.push(tag)
      tagMap.set(dto.id, tag.id)
    }
    // Parents that never arrive: keep those tags at the top level.
    pending = next.length === pending.length ? next.map((d) => ({ ...d, parentId: null })) : next
  }

  const tombs = new Map<string, number>()
  for (const t of [...local.tombstones, ...(remote.deletedNotes ?? [])]) {
    if (now - t.deletedAt > TOMBSTONE_TTL_MS) continue
    tombs.set(t.id, Math.max(tombs.get(t.id) ?? 0, t.deletedAt))
  }

  const localById = new Map(local.notes.map((n) => [n.id, n]))
  const deleted: string[] = []
  for (const n of local.notes) {
    const t = tombs.get(n.id)
    if (t != null && t >= n.updatedAt) deleted.push(n.id)
  }
  const upserted: Note[] = []
  const conflicts: string[] = []
  for (const dto of remote.notes ?? []) {
    const t = tombs.get(dto.id)
    if (t != null && t >= dto.updatedAt) continue
    const mine = localById.get(dto.id)
    const theirs = noteFromDto(dto, tagMap, mine, remote.schemaVersion ?? 1)
    if (mine && !mine.conflict && !theirs.conflict && isConflict(mine, theirs, local.lastSyncedAt ?? null)) {
      // Last write still wins, but the other copy is kept so the user can compare and choose.
      // The note's time moves on by 1 ms so the other device picks up the conflict too.
      conflicts.push(dto.id)
      if (dto.updatedAt > mine.updatedAt) {
        upserted.push({ ...theirs, conflict: JSON.stringify(snapshotOf(mine, local.device ?? 'this device')), updatedAt: theirs.updatedAt + 1, dirty: true })
      } else {
        upserted.push({ ...mine, conflict: JSON.stringify(snapshotOf(theirs, theirs.lastEditedBy ?? 'another device')), updatedAt: mine.updatedAt + 1, dirty: true })
      }
      continue
    }
    if (!mine || dto.updatedAt > mine.updatedAt) upserted.push(theirs)
  }
  // A note edited after it was deleted elsewhere comes back: drop its tombstone.
  for (const n of [...local.notes, ...upserted]) {
    const t = tombs.get(n.id)
    if (t != null && t < n.updatedAt) tombs.delete(n.id)
  }
  return {
    upserted,
    deleted,
    newTags,
    tombstones: [...tombs.entries()].map(([id, deletedAt]) => ({ id, deletedAt })),
    vault: remote.vault ?? null,
    tagMap,
    conflicts,
  }
}

/**
 * A dry-run restore of a backup into an empty device: parses it and runs the same merge a restore
 * uses, without saving anything. Throws when the file isn't a MyKeep backup.
 */
export function testRestore(json: string): { notes: number; tags: number; lockedNotes: number; hasVault: boolean; exportedAt: number } {
  const remote = JSON.parse(json) as DriveSyncBundle
  if (typeof remote !== 'object' || remote == null || !Array.isArray(remote.notes)) throw new Error("This file isn't a MyKeep backup")
  const m = mergeBundle({ notes: [], tags: [], tombstones: [] }, remote)
  const live = m.upserted.filter((n) => !n.isTrashed)
  return {
    notes: live.length,
    tags: m.newTags.length,
    lockedNotes: live.filter((n) => n.isLocked).length,
    hasVault: !!(remote.vault?.keySalt && remote.vault?.wrappedKey),
    exportedAt: Number(remote.exportedAt) || 0,
  }
}
