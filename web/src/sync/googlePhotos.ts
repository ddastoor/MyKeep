// Add photos straight from Google Photos with the Google Photos Picker API: MyKeep opens Google
// Photos in a new tab, the user picks, and MyKeep downloads the picked images. Needs the
// "Google Photos Picker API" turned on in MyKeep's Google Cloud project; MyKeep never sees the
// rest of the library (scope photospicker.mediaitems.readonly).
import { authorize } from './drive'

export const PHOTOS_SCOPE = 'https://www.googleapis.com/auth/photospicker.mediaitems.readonly'
const API = 'https://photospicker.googleapis.com/v1'

interface Session { id: string; pickerUri: string; mediaItemsSet?: boolean; pollingConfig?: { pollInterval?: string; timeoutIn?: string } }
interface PickedItem { id: string; type?: string; mediaFile?: { baseUrl: string; mimeType: string; filename?: string } }

const seconds = (d: string | undefined, fallback: number) => {
  const n = parseFloat((d ?? '').replace('s', ''))
  return Number.isFinite(n) && n > 0 ? n * 1000 : fallback
}

async function call<T>(token: string, path: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(API + path, { ...init, headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json', ...(init.headers ?? {}) } })
  if (!res.ok) {
    const body = await res.text().catch(() => '')
    if (res.status === 403 && /SERVICE_DISABLED|has not been used/i.test(body)) throw new Error("The Google Photos Picker API isn't turned on for MyKeep's Google Cloud project yet.")
    throw new Error(`Google Photos error ${res.status}`)
  }
  return (res.status === 204 ? undefined : await res.json()) as T
}

/**
 * Opens Google Photos for picking and resolves with the picked images as files. Must be started
 * from a click (it opens a tab and may ask for permission). [onStatus] reports progress.
 */
export async function pickFromGooglePhotos(onStatus: (s: string) => void, signal?: AbortSignal): Promise<File[]> {
  const tab = window.open('about:blank', '_blank')
  try {
    const token = await authorize([PHOTOS_SCOPE])
    const session = await call<Session>(token, '/sessions', { method: 'POST', body: '{}' })
    const url = session.pickerUri.replace(/\/$/, '') + '/autoclose'
    if (tab && !tab.closed) tab.location.href = url
    else window.open(url, '_blank')
    onStatus('Pick photos in the Google Photos tab, then press Done there.')
    const interval = seconds(session.pollingConfig?.pollInterval, 3000)
    const deadline = Date.now() + seconds(session.pollingConfig?.timeoutIn, 15 * 60_000)
    let s = session
    while (!s.mediaItemsSet) {
      if (signal?.aborted || Date.now() > deadline) { void call(token, `/sessions/${session.id}`, { method: 'DELETE' }).catch(() => undefined); return [] }
      await new Promise((r) => setTimeout(r, Math.max(1000, interval)))
      s = await call<Session>(token, `/sessions/${session.id}`)
    }
    const items: PickedItem[] = []
    let pageToken = ''
    do {
      const page = await call<{ mediaItems?: PickedItem[]; nextPageToken?: string }>(token, `/mediaItems?sessionId=${encodeURIComponent(session.id)}&pageSize=100${pageToken ? `&pageToken=${encodeURIComponent(pageToken)}` : ''}`)
      items.push(...(page.mediaItems ?? []))
      pageToken = page.nextPageToken ?? ''
    } while (pageToken)
    const files: File[] = []
    const photos = items.filter((i) => i.mediaFile && (i.type === 'PHOTO' || i.mediaFile.mimeType.startsWith('image/')))
    for (const [i, it] of photos.entries()) {
      onStatus(`Downloading ${i + 1} of ${photos.length}…`)
      const res = await fetch(`${it.mediaFile!.baseUrl}=w2048-h2048`, { headers: { Authorization: `Bearer ${token}` } })
      if (!res.ok) continue
      const blob = await res.blob()
      files.push(new File([blob], it.mediaFile!.filename || `google-photo-${i + 1}.jpg`, { type: blob.type || it.mediaFile!.mimeType || 'image/jpeg' }))
    }
    void call(token, `/sessions/${session.id}`, { method: 'DELETE' }).catch(() => undefined)
    if (photos.length < items.length) onStatus('Videos were skipped. Only photos can be added to a note.')
    return files
  } catch (e) {
    try { if (tab && !tab.closed && tab.location.href === 'about:blank') tab.close() } catch { /* already on Google Photos */ }
    throw e
  }
}
