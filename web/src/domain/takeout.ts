// Google Keep Takeout import (port of TakeoutImportEngine.kt) and exports.
import { unzipSync, zipSync, strToU8 } from 'fflate'
import { newChecklistItem, newNote, noteColor, sortedChecklist, uuid, type Attachment, type Note, type Tag } from '../model'
import { sha256Hex } from '../vault'
import * as store from '../store'
import * as db from '../db'
import { buildBundle, mergeBundle, type DriveSyncBundle } from '../sync/bundle'
import { videoExtension } from './video'

interface KeepNoteJson {
  title?: string
  textContent?: string
  listContent?: { text?: string; isChecked?: boolean }[]
  labels?: { name?: string }[]
  annotations?: { description?: string; source?: string; title?: string; url?: string }[]
  attachments?: { filePath?: string; mimetype?: string }[]
  color?: string
  isPinned?: boolean
  isArchived?: boolean
  isTrashed?: boolean
  createdTimestampUsec?: number
  userEditedTimestampUsec?: number
}

export interface ImportSummary { importedNotes: number; skippedDuplicates: number; tagsCreated: number; attachmentsExtracted: number; errors: string[] }

async function fingerprint(p: KeepNoteJson): Promise<string> {
  const list = (p.listContent ?? []).map((i) => `${i.text ?? ''}:${!!i.isChecked};`).join('')
  return sha256Hex(`${p.title ?? ''}|${p.textContent ?? ''}|${list}|${p.createdTimestampUsec ?? 0}`)
}

function mimeFor(name: string, given?: string): string {
  if (given) return given
  const ext = name.split('.').pop()?.toLowerCase()
  return ({ jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', gif: 'image/gif', webp: 'image/webp', m4a: 'audio/mp4', '3gp': 'audio/3gpp', mp3: 'audio/mpeg', ogg: 'audio/ogg', webm: 'audio/webm', mp4: 'video/mp4', mov: 'video/quicktime' } as Record<string, string>)[ext ?? ''] ?? 'application/octet-stream'
}

export async function importTakeoutFile(file: File, onProgress?: (msg: string, done?: number, total?: number) => void): Promise<ImportSummary> {
  const json = new Map<string, string>()
  const binary = new Map<string, Uint8Array>()
  const errors: string[] = []
  const bytes = new Uint8Array(await file.arrayBuffer())
  if (file.name.toLowerCase().endsWith('.json') || file.type.includes('json')) {
    json.set(file.name, new TextDecoder().decode(bytes))
  } else {
    try {
      onProgress?.('Reading archive…')
      const entries = unzipSync(bytes)
      for (const [name, data] of Object.entries(entries)) {
        if (name.endsWith('/') || name.includes('__MACOSX')) continue
        if (name.toLowerCase().endsWith('.json')) json.set(name, new TextDecoder().decode(data))
        else if (!name.toLowerCase().endsWith('.html')) {
          const base = name.split('/').pop() ?? ''
          if (base) binary.set(base, data)
        }
      }
    } catch (e) {
      errors.push(`Could not read ZIP archive: ${e instanceof Error ? e.message : e}`)
    }
    if (json.size === 0 && errors.length === 0) errors.push('No Google Keep .json notes were found inside this archive.')
  }

  let imported = 0, skipped = 0, attachments = 0
  const tagsBefore = store.getState().tags.length
  const known = new Set(store.getState().stored.map((n) => n.sourceFingerprint).filter(Boolean))
  let i = 0
  for (const [name, text] of json) {
    i++
    if (i % 5 === 0) onProgress?.(`Importing note ${i} of ${json.size}…`, i, json.size)
    let p: KeepNoteJson
    try { p = JSON.parse(text) } catch (e) { errors.push(`Skipped ${name}: ${e instanceof Error ? e.message : e}`); continue }
    if (typeof p !== 'object' || p == null) continue
    const looksLikeKeep = p.title != null || p.textContent != null || (p.listContent?.length ?? 0) > 0 || p.createdTimestampUsec != null || p.userEditedTimestampUsec != null
    if (!looksLikeKeep) continue
    const fp = await fingerprint(p)
    if (known.has(fp)) { skipped++; continue }
    known.add(fp)
    const createdMs = Math.floor((p.createdTimestampUsec ?? p.userEditedTimestampUsec ?? Date.now() * 1000) / 1000)
    const updatedMs = Math.floor((p.userEditedTimestampUsec ?? p.createdTimestampUsec ?? createdMs * 1000) / 1000)
    const isList = (p.listContent?.length ?? 0) > 0
    const tagIds: string[] = []
    for (const l of p.labels ?? []) {
      const raw = l.name?.trim()
      if (raw) { const t = await store.ensureTagPath(raw); if (t) tagIds.push(t.id) }
    }
    const atts: Attachment[] = []
    for (const a of p.annotations ?? []) {
      const url = a.url?.trim()
      if (url) atts.push({ id: uuid(), type: 'LINK_PREVIEW', url, caption: a.title?.trim() || a.description || url, mimeType: 'text/uri-list', durationMs: 0, createdAt: updatedMs, transcript: '' })
    }
    for (const a of p.attachments ?? []) {
      const fname = a.filePath?.split('/').pop()?.trim() ?? ''
      const data = fname ? binary.get(fname) : undefined
      if (!data) continue
      const mime = mimeFor(fname, a.mimetype)
      const id = uuid()
      await db.putBlob(id, new Blob([data as BlobPart], { type: mime }))
      const isAudio = mime.startsWith('audio/') || fname.endsWith('.3gp') || fname.endsWith('.m4a')
      atts.push({ id, type: isAudio ? 'VOICE' : mime.startsWith('video/') ? 'VIDEO' : 'IMAGE', caption: fname, mimeType: mime, durationMs: 0, createdAt: updatedMs, transcript: '' })
      attachments++
    }
    const saved = await store.saveNote({
      ...newNote({
        title: (p.title ?? '').trim(), body: p.textContent ?? '', noteType: isList ? 'CHECKLIST' : 'TEXT',
        colorKey: noteColor(p.color).key, isPinned: !!p.isPinned, isArchived: !!p.isArchived, isTrashed: !!p.isTrashed,
        trashedAt: p.isTrashed ? Date.now() : null,
        sourceFingerprint: fp, createdAt: createdMs, updatedAt: updatedMs,
        checklist: (p.listContent ?? []).map((it, idx) => newChecklistItem(it.text ?? '', { isChecked: !!it.isChecked, sortOrder: idx })),
        tagIds: [...new Set(tagIds)], attachments: atts,
      }),
    }, { recordVersion: true, label: 'Imported from Google Takeout', touch: false })
    // Identical content to a note you already have (SHA-256 match): drop the copy, like Android.
    if (!saved.isTrashed && await store.rejectIfExactDuplicate(saved.id)) { skipped++; continue }
    imported++
  }
  return { importedNotes: imported, skippedDuplicates: skipped, tagsCreated: store.getState().tags.length - tagsBefore, attachmentsExtracted: attachments, errors }
}

function download(name: string, data: BlobPart, type: string) {
  const url = URL.createObjectURL(new Blob([data], { type }))
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 10_000)
}

/** The same JSON the Drive sync uses; locked notes stay encrypted. */
export function exportJsonBundle() {
  const s = store.getState()
  const bundle = buildBundle(s.stored, s.tags, s.vaultMaterial, s.tombstones)
  download(`mykeep-backup-${new Date().toISOString().slice(0, 10)}.json`, JSON.stringify(bundle, null, 2), 'application/json')
}

export async function importJsonBundle(file: File): Promise<number> {
  const remote = JSON.parse(await file.text()) as DriveSyncBundle
  const s = store.getState()
  const m = mergeBundle({ notes: s.stored, tags: s.tags, tombstones: s.tombstones }, remote)
  await store.applyRemote(m.upserted, m.deleted, m.newTags, m.tombstones)
  if (m.vault && !s.vaultMaterial) await store.setVaultMaterial(m.vault)
  return m.upserted.length
}

function safeName(s: string) {
  return s.replace(/[\\/:*?"<>|#\n\r\t]+/g, ' ').trim().slice(0, 80) || 'Untitled'
}

export function noteToMarkdown(n: Note, tags: Tag[], attachmentNames: Map<string, string>): string {
  const lines: string[] = ['---', `id: ${n.id}`, `created: ${new Date(n.createdAt).toISOString()}`, `updated: ${new Date(n.updatedAt).toISOString()}`]
  if (n.tagIds.length) lines.push(`tags: [${n.tagIds.map((t) => JSON.stringify(store.tagPath(t, tags))).join(', ')}]`)
  if (n.colorKey !== 'DEFAULT') lines.push(`color: ${n.colorKey}`)
  if (n.isPinned) lines.push('pinned: true')
  if (n.isArchived) lines.push('archived: true')
  lines.push('---', '')
  if (n.title.trim()) lines.push(`# ${n.title.trim()}`, '')
  if (n.body.trim()) lines.push(n.body.trim(), '')
  for (const c of sortedChecklist(n)) lines.push(`${'  '.repeat(c.indentLevel)}- [${c.isChecked ? 'x' : ' '}] ${c.text}`)
  if (n.attachments.length) {
    lines.push('', '## Attachments')
    for (const a of n.attachments) {
      if (a.type === 'LINK_PREVIEW') lines.push(`- [${a.caption || a.url}](${a.url})`)
      else {
        const f = attachmentNames.get(a.id)
        if (!f) continue
        lines.push(a.type === 'VOICE' || a.type === 'VIDEO' ? `- [${a.caption || (a.type === 'VIDEO' ? 'Video' : 'Voice note')}](attachments/${f})` : `![${a.caption}](attachments/${f})`)
        if (a.transcript) lines.push(`  > ${a.transcript}`)
      }
    }
  }
  return lines.join('\n') + '\n'
}

/** Every note that can be read right now as Markdown files in a ZIP, with attachments. */
export async function exportMarkdownZip() {
  const s = store.getState()
  const files: Record<string, Uint8Array> = {}
  const used = new Set<string>()
  let skipped = 0
  for (const stored of s.stored) {
    if (!store.isOpen(stored)) { skipped++; continue }
    const n = store.display(stored)
    const names = new Map<string, string>()
    for (const a of n.attachments) {
      if (a.type === 'LINK_PREVIEW') continue
      const b = await db.getBlob(a.id)
      if (!b) continue
      const ext = b.type.startsWith('video/') ? videoExtension(b.type) : (b.type.split('/')[1] ?? 'bin').replace('jpeg', 'jpg').replace('mp4', 'm4a').split(';')[0]
      const f = `${a.id.slice(0, 8)}.${ext}`
      names.set(a.id, f)
      files[`attachments/${f}`] = new Uint8Array(await b.arrayBuffer())
    }
    const folder = n.isTrashed ? 'Trash/' : n.isArchived ? 'Archive/' : ''
    let base = safeName(n.title || n.body.split('\n')[0] || 'Untitled')
    let k = 2
    while (used.has(folder + base)) base = `${safeName(n.title || 'Untitled')} (${k++})`
    used.add(folder + base)
    files[`${folder}${base}.md`] = strToU8(noteToMarkdown(n, s.tags, names))
  }
  download(`mykeep-markdown-${new Date().toISOString().slice(0, 10)}.zip`, zipSync(files) as BlobPart, 'application/zip')
  return skipped
}
