// "Send to Google Docs", like Android's GoogleDocsExport: the note becomes a formatted Google Doc
// (Drive converts the HTML), with a link back to the note. Sending again updates the same Doc.
// Needs only the drive.file scope: access to files MyKeep made.
import { googleApi, authorize } from './drive'
import { noteToHtml } from '../domain/noteHtml'
import type { Note } from '../model'

export const DRIVE_FILE_SCOPE = 'https://www.googleapis.com/auth/drive.file'
const DOC_MIME = 'application/vnd.google-apps.document'
const KEY = 'mykeep.googleDocs'

export const docUrl = (id: string) => `https://docs.google.com/document/d/${id}/edit`
export const noteLink = (noteId: string) => `${location.origin}${location.pathname}#/notes?note=${encodeURIComponent(noteId)}`

function docIds(): Record<string, string> {
  try { return JSON.parse(localStorage.getItem(KEY) ?? '{}') } catch { return {} }
}
function rememberDoc(noteId: string, docId: string) {
  localStorage.setItem(KEY, JSON.stringify({ ...docIds(), [noteId]: docId }))
}

function multipart(meta: object, html: string): { body: Blob; type: string } {
  const boundary = `mykeep${Math.random().toString(36).slice(2)}`
  const body = new Blob([
    `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(meta)}\r\n`,
    `--${boundary}\r\nContent-Type: text/html; charset=UTF-8\r\n\r\n${html}\r\n--${boundary}--`,
  ])
  return { body, type: `multipart/related; boundary=${boundary}` }
}

/** Makes or updates the note's Google Doc. Call from a click: it may ask for Drive file access. */
export async function sendToGoogleDocs(n: Note): Promise<{ url: string; updated: boolean }> {
  await authorize([DRIVE_FILE_SCOPE])
  const html = noteToHtml(n, noteLink(n.id))
  const name = n.title.trim() || 'MyKeep note'
  const existing = docIds()[n.id]
  const base = 'https://www.googleapis.com/upload/drive/v3/files'
  if (existing) {
    const m = multipart({ name }, html)
    try {
      await googleApi(`${base}/${existing}?uploadType=multipart&fields=id`, { method: 'PATCH', body: m.body, headers: { 'Content-Type': m.type } }, 'Google Drive')
      return { url: docUrl(existing), updated: true }
    } catch (e) {
      // A Doc that was deleted, or that this browser can't reach, is replaced by a new one.
      if (!(e instanceof Error) || !/ 40[34]$/.test(e.message)) throw e
    }
  }
  const m = multipart({ name, mimeType: DOC_MIME }, html)
  const res = await googleApi<{ id: string }>(`${base}?uploadType=multipart&fields=id`, { method: 'POST', body: m.body, headers: { 'Content-Type': m.type } }, 'Google Drive')
  rememberDoc(n.id, res.id)
  return { url: docUrl(res.id), updated: false }
}

export function downloadHtml(n: Note) {
  const url = URL.createObjectURL(new Blob([noteToHtml(n, noteLink(n.id))], { type: 'text/html' }))
  const a = document.createElement('a')
  a.href = url
  a.download = `${(n.title || 'note').replace(/[\\/:*?"<>|]+/g, ' ').trim().slice(0, 60) || 'note'}.html`
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 5000)
}
