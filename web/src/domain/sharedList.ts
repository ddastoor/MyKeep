// Port of Android's SharedChecklistMerge: the Drive file format of a live shared checklist and its
// three-way merge. Both apps read and write the same file.

export interface SharedListItem { id: string; text: string; isChecked: boolean; indentLevel: number }
export interface SharedListDocument { format: string; version: number; title: string; updatedAt: number; items: SharedListItem[] }
export const FORMAT = 'mykeep-shared-list'

const same = (a: SharedListItem, b: SharedListItem) => a.id === b.id && a.text === b.text && a.isChecked === b.isChecked && a.indentLevel === b.indentLevel
export const sameItems = (a: SharedListItem[], b: SharedListItem[]) => a.length === b.length && a.every((x, i) => same(x, b[i]))

function mergeItem(base: SharedListItem | undefined, local: SharedListItem, remote: SharedListItem): SharedListItem {
  if (!base || same(local, remote)) return local
  if (same(local, base)) return remote
  if (same(remote, base)) return local
  return {
    id: local.id,
    text: local.text !== base.text ? local.text : remote.text,
    isChecked: local.isChecked !== base.isChecked ? local.isChecked : remote.isChecked,
    indentLevel: local.indentLevel !== base.indentLevel ? local.indentLevel : remote.indentLevel,
  }
}

/**
 * [base] is the list both sides agreed on at the last sync, [local] is this device's list now and
 * [remote] is what is in Drive now. Each side's changes since [base] are kept; this device wins
 * when both changed the same field; a deletion stands unless the other side edited the item.
 */
export function mergeItems(base: SharedListItem[], local: SharedListItem[], remote: SharedListItem[]): SharedListItem[] {
  const baseById = new Map(base.map((x) => [x.id, x]))
  const localById = new Map(local.map((x) => [x.id, x]))
  const remoteIds = new Set(remote.map((x) => x.id))
  const result: SharedListItem[] = []
  for (const r of remote) {
    const b = baseById.get(r.id)
    const l = localById.get(r.id)
    if (l) result.push(mergeItem(b, l, r))
    else if (b) { if (!same(r, b)) result.push(r) }
    else result.push(r)
  }
  const placed = new Set(result.map((x) => x.id))
  local.forEach((l, index) => {
    if (remoteIds.has(l.id)) return
    const b = baseById.get(l.id)
    if (b && same(l, b)) return
    let anchor: string | undefined
    for (let i = index - 1; i >= 0; i--) if (placed.has(local[i].id)) { anchor = local[i].id; break }
    const at = anchor === undefined ? 0 : result.findIndex((x) => x.id === anchor) + 1
    result.splice(at, 0, l)
    placed.add(l.id)
  })
  return result
}

export const mergeText = (base: string, local: string, remote: string) => (local === base ? remote : remote === base ? local : local)

/** Pulls a Drive file id out of a Drive link, or returns the input if it already is an id. */
export function parseDriveFileId(input: string): string | null {
  const t = input.trim()
  if (!t) return null
  for (const p of [/\/file\/d\/([A-Za-z0-9_-]{10,})/, /[?&]id=([A-Za-z0-9_-]{10,})/, /\/d\/([A-Za-z0-9_-]{10,})/]) {
    const m = p.exec(t)
    if (m) return m[1]
  }
  return /^[A-Za-z0-9_-]{10,}$/.test(t) ? t : null
}

export const driveLinkFor = (fileId: string) => `https://drive.google.com/file/d/${fileId}/view`
