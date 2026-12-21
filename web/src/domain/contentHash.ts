// Port of com.example.domain.NoteContentHash: a SHA-256 fingerprint of what a note *contains*
// (title, text or checklist, and attachments by file content). Colour, tags, pins and timestamps
// don't count, so two notes with the same hash are exact duplicates.
import { sortedChecklist, type Attachment, type Note } from '../model'

async function sha256Hex(data: BufferSource): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', data)
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, '0')).join('')
}

/** Same line endings and no trailing spaces, so invisible differences don't hide a duplicate. */
export function normalizeContent(text: string): string {
  return text.replace(/\r\n?/g, '\n').split('\n').map((l) => l.trimEnd()).join('\n').trim()
}

const blobHashes = new Map<string, string>()

/** Content-based key for an attachment (SHA-256 of its blob bytes, or reference key for links/missing blobs). */
export async function attachmentFingerprint(
  a: Attachment,
  blobFor: (attachmentId: string) => Promise<Blob | undefined>,
): Promise<string> {
  if (a.type === 'LINK_PREVIEW') return `${a.type}:ref:${a.url ?? ''}`
  let h = blobHashes.get(a.id)
  if (!h) {
    const blob = await blobFor(a.id)
    if (!blob) return `${a.type}:ref:${a.id}`
    h = await sha256Hex(await blob.arrayBuffer())
    blobHashes.set(a.id, h)
  }
  return `${a.type}:file:${h}`
}

/**
 * Returns only [candidates] whose content is not already present in [existing] or an earlier
 * candidate, preventing duplicate media files when notes are merged.
 */
export async function deduplicateAttachments(
  existing: Attachment[],
  candidates: Attachment[],
  blobFor: (attachmentId: string) => Promise<Blob | undefined>,
): Promise<Attachment[]> {
  const seen = new Set<string>()
  for (const a of existing) seen.add(await attachmentFingerprint(a, blobFor))
  const out: Attachment[] = []
  for (const a of candidates) {
    const key = await attachmentFingerprint(a, blobFor)
    if (seen.has(key)) continue
    seen.add(key)
    out.push(a)
  }
  return out
}

/** Null for an empty note (nothing to compare). [blobFor] returns an attachment's file. */
export async function noteContentHash(n: Note, blobFor: (attachmentId: string) => Promise<Blob | undefined>): Promise<string | null> {
  const title = normalizeContent(n.title)
  const body = normalizeContent(n.body)
  const items = sortedChecklist(n).map((c) => `${c.isChecked ? 'x' : ' '}|${c.indentLevel}|${c.text.trim()}`).filter((x) => x.slice(x.lastIndexOf('|') + 1))
  const atts: string[] = []
  for (const a of n.attachments) atts.push(await attachmentFingerprint(a, blobFor))
  atts.sort()
  if (!title && !body && !items.length && !atts.length) return null
  const canonical = ['mykeep-note-v1', `title:${title}`, `body:${body}`, ...items.map((i) => `item:${i}`), ...atts.map((a) => `att:${a}`)].join('\n') + '\n'
  return sha256Hex(new TextEncoder().encode(canonical))
}
