// "Share as image" and "Share as PDF": draws a note as a clean card on a canvas (same layout as
// Android's NoteImageExporter.kt), then shares or downloads it as a PNG, or as a PDF whose A4 pages
// are slices of that picture. The PDF is written by hand, so no library is needed.
import { noteColor, sortedChecklist, type Note } from './model'
import { speakableText } from './domain/timeSavers'
import * as store from './store'

const WIDTH = 1080
const PAD = 72
const MAX_HEIGHT = 16000

interface Line { text: string; font: string; color: string; height: number; indent: number; box?: 'open' | 'done'; strike?: boolean; gapBefore?: number; hang?: number }

function fontFamily() {
  return getComputedStyle(document.body).fontFamily || 'system-ui, sans-serif'
}

function wrap(ctx: CanvasRenderingContext2D, text: string, maxWidth: number): string[] {
  const out: string[] = []
  for (const para of text.split('\n')) {
    let cur = ''
    for (const word of para.split(/(\s+)/)) {
      const next = cur + word
      if (cur && ctx.measureText(next).width > maxWidth && word.trim()) { out.push(cur.trimEnd()); cur = word.trimStart() }
      else cur = next
      // A single word wider than the line: break it by characters.
      while (ctx.measureText(cur).width > maxWidth && cur.length > 1) {
        let i = cur.length - 1
        while (i > 1 && ctx.measureText(cur.slice(0, i)).width > maxWidth) i--
        out.push(cur.slice(0, i)); cur = cur.slice(i)
      }
    }
    out.push(cur.trimEnd())
  }
  return out
}

async function loadImage(id: string): Promise<HTMLImageElement | null> {
  const url = await store.attachmentUrl(id)
  if (!url) return null
  return new Promise((res) => { const img = new Image(); img.onload = () => res(img); img.onerror = () => res(null); img.src = url })
}

/** The note drawn as a card, 1080 px wide. */
export async function renderNoteCanvas(n: Note): Promise<HTMLCanvasElement> {
  const family = fontFamily()
  const c = noteColor(n.colorKey)
  const ink = '#1F1B16'
  const muted = '#6B645A'
  const measure = document.createElement('canvas').getContext('2d')!
  const inner = WIDTH - PAD * 2
  const lines: Line[] = []
  const add = (text: string, size: number, weight: number, color: string, indent = 0, extra: Partial<Line> = {}) => {
    const font = `${weight} ${size}px ${family}`
    measure.font = font
    const avail = inner - indent - (extra.box ? 56 : 0)
    wrap(measure, text, avail).forEach((t, i) => lines.push({ text: t, font, color, height: Math.round(size * 1.4), indent, ...extra, ...(i > 0 ? { box: undefined, gapBefore: 0, hang: extra.box ? 56 : 0 } : {}) }))
  }
  if (n.title.trim()) add(n.title.trim(), 56, 700, ink, 0)
  if (n.body.trim()) {
    for (const raw of n.body.split('\n')) {
      const heading = /^\s{0,3}(#{1,6})\s+(.*)$/.exec(raw)
      const task = /^(\s*)[-*+]\s+\[([ xX])]\s+(.*)$/.exec(raw)
      const bullet = /^(\s*)[-*+•]\s+(.*)$/.exec(raw)
      if (heading) add(speakableText(heading[2]), heading[1].length <= 2 ? 46 : 42, 700, ink, 0, { gapBefore: 12 })
      else if (task) add(speakableText(task[3]), 40, 400, task[2] === ' ' ? ink : muted, Math.min(2, Math.floor(task[1].length / 2)) * 40, { box: task[2] === ' ' ? 'open' : 'done', strike: task[2] !== ' ' })
      else if (bullet) add('• ' + speakableText(bullet[2]), 40, 400, ink, Math.min(2, Math.floor(bullet[1].length / 2)) * 40 + 8)
      else if (!raw.trim()) lines.push({ text: '', font: `400 40px ${family}`, color: ink, height: 24, indent: 0 })
      else add(speakableText(raw) || raw, 40, 400, ink)
    }
  }
  const items = sortedChecklist(n).filter((i) => i.text.trim())
  const open = items.filter((i) => !i.isChecked)
  const done = items.filter((i) => i.isChecked)
  for (const it of open) add(it.text, 40, 400, ink, it.indentLevel * 48, { box: 'open', gapBefore: 6 })
  if (done.length) {
    lines.push({ text: `${done.length} ticked item${done.length === 1 ? '' : 's'}`, font: `600 30px ${family}`, color: muted, height: 56, indent: 0, gapBefore: 16 })
    for (const it of done) add(it.text, 40, 400, muted, it.indentLevel * 48, { box: 'done', strike: true, gapBefore: 6 })
  }

  const images = (await Promise.all(n.attachments.filter((a) => a.type === 'IMAGE' || a.type === 'DRAWING').slice(0, 4).map((a) => loadImage(a.id)))).filter(Boolean) as HTMLImageElement[]
  const imgHeights = images.map((img) => Math.min(Math.round(inner * img.naturalHeight / Math.max(1, img.naturalWidth)), 1400))
  const tagNames = n.tagIds.map((id) => store.tagPath(id)).filter(Boolean)
  const footer = [tagNames.map((t) => `#${t}`).join('  '), `MyKeep · ${new Date(n.updatedAt).toLocaleDateString([], { day: 'numeric', month: 'short', year: 'numeric' })}`].filter(Boolean)

  let h = PAD
  for (const ih of imgHeights) h += ih + 24
  for (const l of lines) h += (l.gapBefore ?? 0) + l.height
  h += 40 + footer.length * 44 + PAD
  const height = Math.min(MAX_HEIGHT, Math.max(h, 360))

  const canvas = document.createElement('canvas')
  canvas.width = WIDTH
  canvas.height = height
  const ctx = canvas.getContext('2d')!
  ctx.fillStyle = c.lightBg
  ctx.fillRect(0, 0, WIDTH, height)
  ctx.strokeStyle = c.lightBorder
  ctx.lineWidth = 6
  ctx.strokeRect(3, 3, WIDTH - 6, height - 6)
  let y = PAD
  images.forEach((img, i) => {
    ctx.drawImage(img, PAD, y, inner, imgHeights[i])
    y += imgHeights[i] + 24
  })
  ctx.textBaseline = 'top'
  for (const l of lines) {
    y += l.gapBefore ?? 0
    if (y + l.height > height - PAD - footer.length * 44) {
      ctx.font = `400 40px ${family}`; ctx.fillStyle = muted; ctx.fillText('…', PAD, y); y += l.height; break
    }
    let x = PAD + l.indent
    if (l.box) {
      const s = 34
      const by = y + (l.height - s) / 2
      ctx.lineWidth = 3
      ctx.strokeStyle = l.box === 'done' ? muted : ink
      ctx.strokeRect(x + 2, by, s, s)
      if (l.box === 'done') {
        ctx.beginPath(); ctx.moveTo(x + 9, by + s / 2); ctx.lineTo(x + 16, by + s - 9); ctx.lineTo(x + s - 4, by + 8); ctx.stroke()
      }
      x += 56
    } else x += l.hang ?? 0
    ctx.font = l.font
    ctx.fillStyle = l.color
    ctx.fillText(l.text, x, y + (l.height - parseInt(l.font.split(' ')[1])) / 2)
    if (l.strike && l.text) {
      const w = ctx.measureText(l.text).width
      ctx.fillRect(x, y + l.height / 2, w, 3)
    }
    y += l.height
  }
  ctx.font = `400 30px ${family}`
  ctx.fillStyle = muted
  let fy = height - PAD - footer.length * 44 + 20
  for (const f of footer) { ctx.fillText(f, PAD, fy); fy += 44 }
  return canvas
}

function toBlob(canvas: HTMLCanvasElement, type: string, quality?: number): Promise<Blob> {
  return new Promise((res, rej) => canvas.toBlob((b) => (b ? res(b) : rej(new Error('Could not draw the note'))), type, quality))
}

/** A PDF of A4 pages, each a slice of the picture. */
export async function canvasToPdf(canvas: HTMLCanvasElement): Promise<Blob> {
  const pageH = Math.round(WIDTH * 297 / 210)
  const pages: { jpeg: Uint8Array; h: number }[] = []
  for (let top = 0; top < canvas.height; top += pageH) {
    const h = Math.min(pageH, canvas.height - top)
    const slice = document.createElement('canvas')
    slice.width = WIDTH
    slice.height = h
    slice.getContext('2d')!.drawImage(canvas, 0, top, WIDTH, h, 0, 0, WIDTH, h)
    pages.push({ jpeg: new Uint8Array(await (await toBlob(slice, 'image/jpeg', 0.92)).arrayBuffer()), h })
  }
  return buildPdf(pages, WIDTH, pageH)
}

/** Minimal PDF 1.4: one full-width JPEG per page, placed at the top of an A4 page. */
export function buildPdf(pages: { jpeg: Uint8Array; h: number }[], pxWidth: number, pxPageHeight: number): Blob {
  const enc = new TextEncoder()
  const chunks: Uint8Array[] = []
  const offsets: number[] = []
  let size = 0
  const push = (b: Uint8Array | string) => { const u = typeof b === 'string' ? enc.encode(b) : b; chunks.push(u); size += u.length }
  const W = 595.28, H = 841.89
  const n = pages.length
  // Objects: 1 catalog, 2 pages, then per page: page, content, image.
  const pageObj = (i: number) => 3 + i * 3
  push('%PDF-1.4\n%\xE2\xE3\xCF\xD3\n')
  const obj = (num: number, body: () => void) => { offsets[num] = size; push(`${num} 0 obj\n`); body(); push('\nendobj\n') }
  obj(1, () => push('<< /Type /Catalog /Pages 2 0 R >>'))
  obj(2, () => push(`<< /Type /Pages /Count ${n} /Kids [${pages.map((_, i) => `${pageObj(i)} 0 R`).join(' ')}] >>`))
  pages.forEach((p, i) => {
    const hPt = (p.h / pxPageHeight) * H
    const content = `q ${W.toFixed(2)} 0 0 ${hPt.toFixed(2)} 0 ${(H - hPt).toFixed(2)} cm /Im0 Do Q`
    obj(pageObj(i), () => push(`<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${W} ${H}] /Resources << /XObject << /Im0 ${pageObj(i) + 2} 0 R >> >> /Contents ${pageObj(i) + 1} 0 R >>`))
    obj(pageObj(i) + 1, () => push(`<< /Length ${content.length} >>\nstream\n${content}\nendstream`))
    obj(pageObj(i) + 2, () => {
      push(`<< /Type /XObject /Subtype /Image /Width ${pxWidth} /Height ${p.h} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${p.jpeg.length} >>\nstream\n`)
      push(p.jpeg)
      push('\nendstream')
    })
  })
  const xref = size
  const count = 3 + n * 3
  push(`xref\n0 ${count}\n0000000000 65535 f \n`)
  for (let i = 1; i < count; i++) push(`${String(offsets[i]).padStart(10, '0')} 00000 n \n`)
  push(`trailer\n<< /Size ${count} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`)
  return new Blob(chunks as BlobPart[], { type: 'application/pdf' })
}

function fileName(n: Note, ext: string) {
  return `${(n.title || 'note').replace(/[\\/:*?"<>|]+/g, ' ').trim().slice(0, 60) || 'note'}.${ext}`
}

/** Shares the note as a picture or PDF through the system share sheet, or downloads it. */
export async function shareNoteAs(n: Note, kind: 'image' | 'pdf') {
  try {
    const canvas = await renderNoteCanvas(n)
    const blob = kind === 'image' ? await toBlob(canvas, 'image/png') : await canvasToPdf(canvas)
    const file = new File([blob], fileName(n, kind === 'image' ? 'png' : 'pdf'), { type: blob.type })
    if (typeof navigator.canShare === 'function' && navigator.canShare({ files: [file] })) {
      try { await navigator.share({ files: [file], title: n.title || 'Note' }); return } catch (e) { if ((e as Error).name === 'AbortError') return }
    }
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = file.name
    a.click()
    setTimeout(() => URL.revokeObjectURL(url), 10_000)
    store.toast(kind === 'image' ? 'Picture of the note downloaded' : 'PDF of the note downloaded')
  } catch {
    store.toast(kind === 'image' ? "Couldn't make a picture of this note" : "Couldn't make a PDF of this note")
  }
}
