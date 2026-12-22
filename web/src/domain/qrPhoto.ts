// On-device QR code detection from note photos and crisp square PNG reconstruction.
// Mirrors Android's `capture/QrPhotoTools.kt` 1:1.
import jsQR from 'jsqr'
import qrcode from 'qrcode-generator'
import type { Attachment } from '../model'

export const CLEAN_QR_CAPTION_PREFIX = 'Clean QR'

export type QrPayloadKind = 'UPI' | 'URL' | 'WIFI' | 'CONTACT' | 'PHONE' | 'EMAIL' | 'TEXT'

export interface QrSummary {
  kind: QrPayloadKind
  title: string
  subtitle: string
  caption: string
}

export function isCleanQrCaption(caption: string): boolean {
  return caption.trim().toLowerCase().startsWith(CLEAN_QR_CAPTION_PREFIX.toLowerCase())
}

export function hasMatchingCleanQr(attachments: Attachment[], payload: string): boolean {
  const needle = payload.trim()
  if (!needle) return false
  return attachments.some((a) => isCleanQrCaption(a.caption) && a.transcript.trim() === needle)
}

/** Produces a plain-language label and attachment caption for any decoded QR payload. */
export function describeQrPayload(raw: string): QrSummary {
  const trimmed = raw.trim()
  const lower = trimmed.toLowerCase()
  if (lower.startsWith('upi://')) {
    const q = trimmed.includes('?') ? trimmed.slice(trimmed.indexOf('?') + 1) : ''
    const params = new URLSearchParams(q)
    const payee = (params.get('pn') ?? '').trim()
    const vpa = (params.get('pa') ?? '').trim()
    const amount = (params.get('am') ?? '').trim()
    const label = payee || vpa || 'UPI Payment'
    const subParts: string[] = []
    if (vpa) subParts.push(vpa)
    if (amount) subParts.push(`₹${amount}`)
    return {
      kind: 'UPI',
      title: `UPI · ${label}`,
      subtitle: subParts.join(' · ') || trimmed.slice(0, 80),
      caption: `${CLEAN_QR_CAPTION_PREFIX} · ${label}`.slice(0, 80),
    }
  }
  if (lower.startsWith('wifi:')) {
    const m = /(?:^|;)S:([^;]+)/.exec(trimmed.slice(5))
    const label = m?.[1]?.trim() || 'Wi-Fi network'
    return {
      kind: 'WIFI',
      title: `Wi-Fi · ${label}`,
      subtitle: `Scan to join ${label}`,
      caption: `${CLEAN_QR_CAPTION_PREFIX} · Wi-Fi ${label}`.slice(0, 80),
    }
  }
  if (lower.startsWith('https://') || lower.startsWith('http://')) {
    let host = ''
    try { host = new URL(trimmed).hostname.replace(/^www\./, '') } catch { /* ignore */ }
    const label = host || 'Link'
    return {
      kind: 'URL',
      title: `Link · ${label}`,
      subtitle: trimmed.slice(0, 100),
      caption: `${CLEAN_QR_CAPTION_PREFIX} · ${label}`.slice(0, 80),
    }
  }
  if (lower.startsWith('begin:vcard')) {
    const m = /^FN(?:;[^:]*)?:(.+)$/im.exec(trimmed)
    const label = m?.[1]?.trim() || 'Contact'
    return {
      kind: 'CONTACT',
      title: `Contact · ${label}`,
      subtitle: 'vCard contact',
      caption: `${CLEAN_QR_CAPTION_PREFIX} · ${label}`.slice(0, 80),
    }
  }
  if (lower.startsWith('tel:')) {
    const phone = trimmed.slice(4).trim()
    return {
      kind: 'PHONE',
      title: `Phone · ${phone}`,
      subtitle: phone,
      caption: `${CLEAN_QR_CAPTION_PREFIX} · ${phone}`.slice(0, 80),
    }
  }
  if (lower.startsWith('mailto:')) {
    const email = trimmed.slice(7).split('?')[0].trim()
    return {
      kind: 'EMAIL',
      title: `Email · ${email}`,
      subtitle: email,
      caption: `${CLEAN_QR_CAPTION_PREFIX} · ${email}`.slice(0, 80),
    }
  }
  const short = (trimmed.split(/\r?\n/)[0] ?? '').trim().slice(0, 48)
  return {
    kind: 'TEXT',
    title: short ? `QR · ${short}` : 'QR code',
    subtitle: trimmed.slice(0, 100),
    caption: (short ? `${CLEAN_QR_CAPTION_PREFIX} · ${short}` : CLEAN_QR_CAPTION_PREFIX).slice(0, 80),
  }
}

/** Builds a clean SVG path for instant preview of a reconstructed QR code (with 4-module quiet zone). */
export function buildCleanQrSvg(payload: string): { box: number; d: string } {
  const q = qrcode(0, 'M')
  q.addData(payload)
  q.make()
  const n = q.getModuleCount()
  const pad = 4
  const parts: string[] = []
  for (let r = 0; r < n; r++) {
    for (let c = 0; c < n; c++) {
      if (q.isDark(r, c)) parts.push(`M${c + pad},${r + pad}h1v1h-1z`)
    }
  }
  return { box: n + pad * 2, d: parts.join('') }
}

/**
 * Re-encodes `payload` into a razor-sharp, perfectly square `sizePx × sizePx` PNG Blob
 * with pure black modules on pure white and a generous 4-module quiet zone.
 */
export async function renderCleanSquareQrPng(payload: string, sizePx = 1024): Promise<{ blob: Blob; dataUrl: string }> {
  const q = qrcode(0, 'M')
  q.addData(payload)
  q.make()
  const n = q.getModuleCount()
  const pad = 4
  const totalModules = n + pad * 2
  const cell = Math.max(1, Math.floor(sizePx / totalModules))
  const qrSize = totalModules * cell
  const offset = Math.floor((sizePx - qrSize) / 2)

  const canvas = document.createElement('canvas')
  canvas.width = sizePx
  canvas.height = sizePx
  const ctx = canvas.getContext('2d')!
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, sizePx, sizePx)
  ctx.fillStyle = '#000000'
  for (let r = 0; r < n; r++) {
    for (let c = 0; c < n; c++) {
      if (q.isDark(r, c)) {
        ctx.fillRect(offset + (c + pad) * cell, offset + (r + pad) * cell, cell, cell)
      }
    }
  }
  const blob = await new Promise<Blob>((resolve, reject) => {
    canvas.toBlob((b) => (b ? resolve(b) : reject(new Error('Could not render QR PNG'))), 'image/png')
  })
  return { blob, dataUrl: canvas.toDataURL('image/png') }
}

type BarcodeDetectorLike = {
  detect: (source: ImageBitmap | HTMLImageElement | HTMLCanvasElement) => Promise<{ rawValue?: string }[]>
}

function tryCreateNativeDetector(): BarcodeDetectorLike | null {
  const Ctor = (globalThis as unknown as { BarcodeDetector?: new (opts?: { formats?: string[] }) => BarcodeDetectorLike }).BarcodeDetector
  if (!Ctor) return null
  try { return new Ctor({ formats: ['qr_code'] }) } catch { return null }
}

async function loadBlobToCanvas(blob: Blob, maxDim = 1400): Promise<HTMLCanvasElement | null> {
  const url = URL.createObjectURL(blob)
  try {
    const img = await new Promise<HTMLImageElement>((resolve, reject) => {
      const i = new Image()
      i.onload = () => resolve(i)
      i.onerror = reject
      i.src = url
    })
    const sw = img.naturalWidth || img.width
    const sh = img.naturalHeight || img.height
    if (sw < 16 || sh < 16) return null
    const scale = Math.min(1, maxDim / Math.max(sw, sh))
    const w = Math.max(16, Math.round(sw * scale))
    const h = Math.max(16, Math.round(sh * scale))
    const canvas = document.createElement('canvas')
    canvas.width = w
    canvas.height = h
    const ctx = canvas.getContext('2d', { willReadFrequently: true })
    if (!ctx) return null
    ctx.drawImage(img, 0, 0, w, h)
    return canvas
  } catch {
    return null
  } finally {
    URL.revokeObjectURL(url)
  }
}

function stretchImageData(src: ImageData): Uint8ClampedArray {
  const d = src.data
  let minL = 255
  let maxL = 0
  for (let i = 0; i < d.length; i += 4) {
    const l = (d[i] * 30 + d[i + 1] * 59 + d[i + 2] * 11) / 100
    if (l < minL) minL = l
    if (l > maxL) maxL = l
  }
  const span = Math.max(1, maxL - minL)
  const out = new Uint8ClampedArray(d.length)
  for (let i = 0; i < d.length; i += 4) {
    const l = (d[i] * 30 + d[i + 1] * 59 + d[i + 2] * 11) / 100
    const v = Math.max(0, Math.min(255, Math.round(((l - minL) * 255) / span)))
    out[i] = v
    out[i + 1] = v
    out[i + 2] = v
    out[i + 3] = 255
  }
  return out
}

function tryJsQr(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, stretch = false): string | null {
  if (w < 24 || h < 24) return null
  const img = ctx.getImageData(x, y, w, h)
  const data = stretch ? stretchImageData(img) : img.data
  const hit = jsQR(data, w, h, { inversionAttempts: 'attemptBoth' })
  return hit?.data?.trim() || null
}

/**
 * Decodes a QR code from an image Blob on-device.
 * Uses browser native `BarcodeDetector` first when available (great on tilted/real-world stickers),
 * then falls back to multi-pass `jsQR` (full, contrast-stretched, center & quadrant crops).
 */
export async function decodeQrFromBlob(blob: Blob): Promise<string | null> {
  const canvas = await loadBlobToCanvas(blob, 1400)
  if (!canvas) return null

  // 1. Native hardware-accelerated BarcodeDetector (Chrome/Edge/Android WebView).
  const detector = tryCreateNativeDetector()
  if (detector) {
    try {
      const hits = await detector.detect(canvas)
      const val = hits.map((h) => h.rawValue?.trim()).find(Boolean)
      if (val) return val
    } catch { /* fall through to jsQR */ }
  }

  // 2. Multi-pass jsQR fallback (Firefox, Safari, headless Chromium).
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  if (!ctx) return null
  const { width: w, height: h } = canvas

  const full = tryJsQr(ctx, 0, 0, w, h, false)
  if (full) return full

  const stretched = tryJsQr(ctx, 0, 0, w, h, true)
  if (stretched) return stretched

  // Overlapping center + quadrant crops for photos with noisy backgrounds or multiple stickers.
  const crops: [number, number, number, number][] = [
    [0.15, 0.15, 0.70, 0.70],
    [0.0, 0.0, 0.62, 0.62],
    [0.38, 0.0, 0.62, 0.62],
    [0.0, 0.38, 0.62, 0.62],
    [0.38, 0.38, 0.62, 0.62],
  ]
  for (const [rx, ry, rw, rh] of crops) {
    const cx = Math.floor(w * rx)
    const cy = Math.floor(h * ry)
    const cw = Math.min(w - cx, Math.floor(w * rw))
    const ch = Math.min(h - cy, Math.floor(h * rh))
    const hit = tryJsQr(ctx, cx, cy, cw, ch, false) ?? tryJsQr(ctx, cx, cy, cw, ch, true)
    if (hit) return hit
  }
  return null
}
