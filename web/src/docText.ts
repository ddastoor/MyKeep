// Text from attached files, for search and Ask MyKeep: PDFs (pdf.js), Word .docx (its XML),
// and plain text, Markdown, CSV, JSON and HTML. Recognising text in images and handwriting uses
// Tesseract.js, which downloads its English model the first time (then the browser caches it).
import { unzipSync, strFromU8 } from 'fflate'

export const MAX_TEXT = 100_000
export const DOCUMENT_ACCEPT = '.pdf,.txt,.md,.markdown,.csv,.tsv,.json,.html,.htm,.docx,.rtf,.log,.xml,application/pdf,text/*'

const TEXT_TYPES = /^(text\/|application\/(json|xml|csv))/
const TEXT_EXT = /\.(txt|md|markdown|csv|tsv|json|log|xml|html?|rtf)$/i

/** Plain text of [file], cut at MAX_TEXT characters; '' when the type has no readable text. */
export async function extractText(file: Blob, name: string): Promise<string> {
  const type = file.type || ''
  let text = ''
  if (type === 'application/pdf' || /\.pdf$/i.test(name)) text = await pdfText(file)
  else if (/\.docx$/i.test(name) || type.includes('officedocument.wordprocessingml')) text = docxText(new Uint8Array(await file.arrayBuffer()))
  else if (TEXT_TYPES.test(type) || TEXT_EXT.test(name)) {
    text = await file.text()
    if (/\.html?$/i.test(name) || type === 'text/html') text = new DOMParser().parseFromString(text, 'text/html').body.textContent ?? ''
    if (/\.rtf$/i.test(name)) text = text.replace(/\\[a-z]+-?\d* ?|[{}]/g, '')
  }
  return text.replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim().slice(0, MAX_TEXT)
}

export function docxText(bytes: Uint8Array): string {
  const files = unzipSync(bytes, { filter: (f) => f.name === 'word/document.xml' })
  const xml = files['word/document.xml']
  if (!xml) return ''
  return strFromU8(xml)
    .replace(/<w:tab\/>/g, '\t')
    .replace(/<\/w:p>/g, '\n')
    .replace(/<w:br\/>/g, '\n')
    .replace(/<[^>]+>/g, '')
    .replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&amp;/g, '&')
}

async function pdfText(file: Blob): Promise<string> {
  const pdfjs = await import('pdfjs-dist')
  const worker = await import('pdfjs-dist/build/pdf.worker.min.mjs?url')
  pdfjs.GlobalWorkerOptions.workerSrc = worker.default
  const doc = await pdfjs.getDocument({ data: new Uint8Array(await file.arrayBuffer()) }).promise
  const pages: string[] = []
  let total = 0
  for (let i = 1; i <= doc.numPages && total < MAX_TEXT; i++) {
    const page = await doc.getPage(i)
    const content = await page.getTextContent()
    let line = ''
    const lines: string[] = []
    for (const item of content.items as { str?: string; hasEOL?: boolean }[]) {
      line += item.str ?? ''
      if (item.hasEOL) { lines.push(line); line = '' }
    }
    if (line) lines.push(line)
    const t = lines.join('\n')
    pages.push(t)
    total += t.length
  }
  await doc.cleanup?.()
  return pages.join('\n\n')
}

/** Recognised text in an image, a scan or handwriting. */
export async function recognizeText(image: Blob, onProgress?: (p: number) => void): Promise<string> {
  const { createWorker } = await import('tesseract.js')
  const worker = await createWorker('eng', 1, { logger: (m: { status: string; progress: number }) => { if (m.status === 'recognizing text') onProgress?.(m.progress) } })
  try {
    const { data } = await worker.recognize(image)
    return (data.text ?? '').replace(/\n{3,}/g, '\n\n').trim().slice(0, MAX_TEXT)
  } finally {
    await worker.terminate()
  }
}

export function formatBytes(n: number): string {
  return n < 1024 ? `${n} B` : n < 1024 * 1024 ? `${(n / 1024).toFixed(0)} KB` : `${(n / 1024 / 1024).toFixed(1)} MB`
}
