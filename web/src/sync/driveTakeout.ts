// Import a Google Takeout export straight from Google Drive (Takeout's "Add to Drive" delivery),
// so it never has to be downloaded and picked by hand. Same as the Android app's Drive import.
import { authorize, googleApi } from './drive'

export const DRIVE_READONLY_SCOPE = 'https://www.googleapis.com/auth/drive.readonly'
const API = 'https://www.googleapis.com/drive/v3/files'

export interface DriveZip { id: string; name: string; size: number; modifiedTime: string }

const ZIP_MIMES = ['application/zip', 'application/x-zip-compressed', 'application/x-zip']

/**
 * Takeout archives (and other .zip or Keep .json files) in the person's Drive, newest first.
 * [search] narrows by name. Call from a click the first time: it asks for read access to Drive.
 */
export async function findTakeoutFiles(search = ''): Promise<DriveZip[]> {
  await authorize([DRIVE_READONLY_SCOPE])
  const types = [...ZIP_MIMES, 'application/json'].map((m) => `mimeType = '${m}'`).join(' or ')
  const words = search.trim().replace(/['\\]/g, '')
  const q = `trashed = false and (${types})${words ? ` and name contains '${words}'` : ''}`
  const out: DriveZip[] = []
  let pageToken = ''
  do {
    const params = new URLSearchParams({ q, orderBy: 'modifiedTime desc', pageSize: '100', fields: 'nextPageToken,files(id,name,size,modifiedTime)', spaces: 'drive' })
    if (pageToken) params.set('pageToken', pageToken)
    const r = await googleApi<{ files?: (Omit<DriveZip, 'size'> & { size?: string })[]; nextPageToken?: string }>(`${API}?${params}`, {}, 'Google Drive')
    for (const f of r.files ?? []) out.push({ ...f, size: Number(f.size ?? 0) })
    pageToken = r.nextPageToken ?? ''
  } while (pageToken && out.length < 300)
  // Takeout's own archives first.
  return out.sort((a, b) => Number(/takeout/i.test(b.name)) - Number(/takeout/i.test(a.name)))
}

/** Downloads a Drive file into memory, reporting bytes as they arrive. */
export async function downloadDriveFile(f: DriveZip, onProgress: (done: number, total: number) => void): Promise<File> {
  const token = await authorize([DRIVE_READONLY_SCOPE])
  const res = await fetch(`${API}/${encodeURIComponent(f.id)}?alt=media`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new Error(res.status === 404 ? 'That file is gone from Google Drive.' : `Google Drive error ${res.status}`)
  const total = f.size || Number(res.headers.get('content-length') ?? 0)
  const chunks: Uint8Array[] = []
  let done = 0
  const reader = res.body?.getReader()
  if (!reader) return new File([await res.blob()], f.name)
  for (;;) {
    const { done: end, value } = await reader.read()
    if (end) break
    chunks.push(value)
    done += value.length
    onProgress(done, total)
  }
  return new File(chunks as BlobPart[], f.name, { type: f.name.toLowerCase().endsWith('.json') ? 'application/json' : 'application/zip' })
}

export function formatSize(bytes: number): string {
  if (bytes >= 1e9) return `${(bytes / 1e9).toFixed(1)} GB`
  if (bytes >= 1e6) return `${(bytes / 1e6).toFixed(1)} MB`
  return `${Math.max(1, Math.round(bytes / 1e3))} KB`
}
