// Pure 1:1 mirrored helpers for choosing an existing note to append to and building neat append
// patches across every capture bar entity (Text, Checklist, Sketch, Voice, Camera, Images, Web
// images, Document scan, OCR text, Place, WhatsApp import). Same logic on Android (CaptureAppend.kt).
import { isPrivate, newChecklistItem, sortedChecklist, type Attachment, type ChecklistItem, type Note, type Tag } from '../model'
import { noteTitle } from './insights'
import { carryOverItems, dailyTitle, findTodaysDaily, previousDaily } from './timeSavers'

/** Normalises a note query into lower-cased search tokens. */
function tokensOf(query: string): string[] {
  return query.toLowerCase().trim().split(/\s+/).filter(Boolean)
}

/**
 * Returns existing notes eligible for appending from the bottom capture bar:
 * - Always excludes trashed, locked (Vault), and sensitive (per-note password) notes.
 * - Excludes archived notes unless [includeArchived] is true.
 * - Matches every whitespace-separated token in [query] across title, body, checklist items, and tags.
 * - Ranks title matches first, then most recently edited (`updatedAt` descending).
 */
export function filterAppendableNotes(
  notes: Note[],
  tags: Tag[],
  query: string,
  includeArchived = false,
): Note[] {
  const tagNames = new Map(tags.map((t) => [t.id, t.name.toLowerCase()]))
  const tokens = tokensOf(query)
  const eligible = notes.filter((n) => (
    !n.isTrashed
    && !isPrivate(n)
    && (includeArchived || !n.isArchived)
  ))

  if (!tokens.length) {
    return [...eligible].sort((a, b) => b.updatedAt - a.updatedAt)
  }

  const matched: { note: Note; titleRank: number }[] = []
  for (const n of eligible) {
    const titleLower = n.title.toLowerCase()
    const bodyLower = n.body.toLowerCase()
    const listLower = n.checklist.map((c) => c.text.toLowerCase()).join(' ')
    const tagsLower = n.tagIds.map((id) => tagNames.get(id) ?? '').join(' ')
    const hay = `${titleLower} ${bodyLower} ${listLower} ${tagsLower}`
    if (!tokens.every((t) => hay.includes(t))) continue
    const titleRank = tokens.every((t) => titleLower.includes(t))
      ? (titleLower.startsWith(tokens[0]) ? 3 : 2)
      : tokens.some((t) => titleLower.includes(t)) ? 1 : 0
    matched.push({ note: n, titleRank })
  }

  return matched
    .sort((a, b) => b.titleRank - a.titleRank || b.note.updatedAt - a.note.updatedAt)
    .map((m) => m.note)
}

/** Neatly appends [addition] to [existingBody] separated by a blank line. */
export function buildAppendedText(existingBody: string, addition: string): string {
  const cleanAdd = addition.trim()
  if (!cleanAdd) return existingBody
  const cleanBase = existingBody.replace(/\s+$/, '')
  return cleanBase ? `${cleanBase}\n\n${cleanAdd}` : cleanAdd
}

/** Parses raw user lines into clean checklist item texts, stripping leading bullet/task markers. */
export function parseAppendLines(text: string): string[] {
  return text
    .split(/\r?\n/)
    .map((line) => line.trim().replace(/^(?:[-*•]\s*(?:\[[ xX]\]\s*)?|\d+[.)]\s*)/, '').trim())
    .filter(Boolean)
}

/**
 * Builds the patch to append freeform text neatly to [note].
 * - TEXT note: appends after `\n\n`.
 * - CHECKLIST note: appends each non-empty line as a visible unchecked checklist item at the end.
 */
export function appendTextToNotePatch(note: Note, text: string): Partial<Note> | null {
  const clean = text.trim()
  if (!clean) return null
  if (note.noteType === 'CHECKLIST') {
    const lines = parseAppendLines(clean)
    if (!lines.length) return null
    return appendChecklistItemsToNotePatch(note, lines)
  }
  return { body: buildAppendedText(note.body, clean) }
}

/**
 * Builds the patch to append checklist items neatly to [note].
 * - CHECKLIST note: appends unchecked ChecklistItems continuing sortOrder.
 * - TEXT note: appends `- [ ] item` Markdown task lines at the bottom (preserving rich text).
 */
export function appendChecklistItemsToNotePatch(note: Note, rawItems: string[]): Partial<Note> | null {
  const cleanItems = rawItems.map((s) => s.trim()).filter(Boolean)
  if (!cleanItems.length) return null
  if (note.noteType === 'CHECKLIST') {
    const existing = [...note.checklist].sort((a, b) => a.sortOrder - b.sortOrder)
    const nextOrder = existing.length ? Math.max(...existing.map((c) => c.sortOrder)) + 1 : 0
    const added: ChecklistItem[] = cleanItems.map((t, i) => newChecklistItem(t, { sortOrder: nextOrder + i }))
    return { checklist: [...existing, ...added] }
  }
  const mdTasks = cleanItems.map((t) => `- [ ] ${t}`).join('\n')
  return { body: buildAppendedText(note.body, mdTasks) }
}

/** Appends attachments (sketch, photo, video, images, scan pages, voice) plus optional text neatly at the end. */
export function appendAttachmentsToNotePatch(
  note: Note,
  attachments: Attachment[],
  extraText = '',
): Partial<Note> | null {
  if (!attachments.length && !extraText.trim()) return null
  const patch: Partial<Note> = {}
  if (attachments.length) {
    patch.attachments = [...note.attachments, ...attachments]
  }
  if (extraText.trim()) {
    Object.assign(patch, appendTextToNotePatch(note, extraText))
  }
  return patch
}

/** Appends a place/location cleanly at the end of [note], also populating note location if unset. */
export function appendPlaceToNotePatch(
  note: Note,
  name: string,
  address: string,
  lat: number | null = null,
  lng: number | null = null,
): Partial<Note> | null {
  const cleanName = name.trim()
  const cleanAddr = address.trim()
  if (!cleanName && !cleanAddr) return null
  const summary = cleanName && cleanAddr && cleanAddr.toLowerCase() !== cleanName.toLowerCase()
    ? `**${cleanName}**\n${cleanAddr}`
    : (cleanName || cleanAddr)
  const patch: Partial<Note> = appendTextToNotePatch(note, summary) ?? {}
  if (!note.locationName && !note.locationAddress) {
    if (cleanName) patch.locationName = cleanName
    if (cleanAddr) patch.locationAddress = cleanAddr
    if (lat != null && lng != null) {
      patch.locationLat = lat
      patch.locationLng = lng
    }
  }
  return Object.keys(patch).length ? patch : null
}

/**
 * Builds the patch to append today's daily note heading + items neatly onto [target] without
 * modifying or deleting any standalone daily note (1:1 mirror of Android CaptureAppend.appendDailyToNote).
 */
export function appendDailyToNotePatch(
  target: Note,
  allNotes: Note[],
  now = Date.now(),
): Partial<Note> {
  const heading = dailyTitle(now)
  const others = allNotes.filter((n) => n.id !== target.id)
  const today = findTodaysDaily(others, now)
  const dailyBody = today?.body.trim() ?? ''
  const dailyItems: ChecklistItem[] = today
    ? sortedChecklist(today).filter((c) => c.text.trim().length > 0)
    : carryOverItems(previousDaily(others, now))

  if (target.noteType === 'CHECKLIST') {
    const existing = sortedChecklist(target)
    const nextOrder = existing.length ? Math.max(...existing.map((c) => c.sortOrder)) + 1 : 0
    const added: ChecklistItem[] = [newChecklistItem(heading, { sortOrder: nextOrder })]
    if (dailyBody) {
      for (const line of parseAppendLines(dailyBody)) {
        added.push(newChecklistItem(line, { sortOrder: nextOrder + added.length }))
      }
    }
    for (const item of dailyItems) {
      added.push(newChecklistItem(item.text.trim(), {
        isChecked: item.isChecked,
        sortOrder: nextOrder + added.length,
        indentLevel: item.indentLevel,
      }))
    }
    return { checklist: [...existing, ...added] }
  }

  const lines: string[] = [`## ${heading}`]
  if (dailyBody) lines.push(dailyBody)
  if (dailyItems.length) {
    for (const item of dailyItems) {
      const indent = '  '.repeat(Math.max(0, Math.min(3, item.indentLevel || 0)))
      const mark = item.isChecked ? 'x' : ' '
      lines.push(`${indent}- [${mark}] ${item.text.trim()}`)
    }
  } else if (!dailyBody) {
    lines.push('- [ ]')
  }
  return { body: buildAppendedText(target.body, lines.join('\n')) }
}

/** Appends a headed section (e.g. Today's agenda or Today's journal) neatly onto [target]. */
export function appendSectionToNotePatch(
  target: Note,
  heading: string,
  bodyText = '',
): Partial<Note> | null {
  const cleanHeading = heading.trim()
  const cleanBody = bodyText.trim()
  if (!cleanHeading && !cleanBody) return null
  if (target.noteType === 'CHECKLIST') {
    const items = [
      ...(cleanHeading ? [cleanHeading] : []),
      ...(cleanBody ? parseAppendLines(cleanBody) : []),
    ]
    return appendChecklistItemsToNotePatch(target, items)
  }
  const section = cleanHeading && cleanBody
    ? `## ${cleanHeading}\n\n${cleanBody}`
    : cleanHeading
      ? `## ${cleanHeading}`
      : cleanBody
  return { body: buildAppendedText(target.body, section) }
}

/** Formats a concise, readable target label for the bottom capture bar's pinned pill. */
export function appendTargetLabel(note: Note): string {
  const t = noteTitle(note).trim()
  return t.length > 36 ? `${t.slice(0, 35)}…` : t
}

/** Validates that a pasted or fetched remote image URL uses http(s). */
export function isAllowedImageUrl(url: string): boolean {
  const s = url.trim()
  if (!/^https?:\/\//i.test(s)) return false
  try {
    const u = new URL(s)
    return (u.protocol === 'https:' || u.protocol === 'http:') && !!u.hostname
  } catch {
    return false
  }
}

/** Produces a concise searchable attachment caption for a downloaded web image. */
export function sanitizeImageCaption(title: string, source = ''): string {
  const cleanTitle = title.replace(/\s+/g, ' ').trim().slice(0, 90)
  const cleanSource = source.replace(/\s+/g, ' ').trim().slice(0, 36)
  if (cleanTitle && cleanSource && !cleanTitle.toLowerCase().includes(cleanSource.toLowerCase())) {
    return `${cleanTitle} · ${cleanSource}`
  }
  return cleanTitle || cleanSource || 'Web image'
}
