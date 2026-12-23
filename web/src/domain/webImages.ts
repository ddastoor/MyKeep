// Web Image Search (1:1 parity with Android WebImageSearch.kt):
// - Zero-setup free built-in search using Openverse + Wikimedia Commons / Wikipedia (CORS-clean
//   JSON and image downloads directly from GitHub Pages with zero backend).
// - Optional Google Images via Serper.dev (BYOK free 2,500 searches, stored locally on this device
//   only, never synced to Drive).
// - Clean per-image download helper with graceful CORS reporting on Web (no third-party proxy).
import { isAllowedImageUrl, sanitizeImageCaption } from './captureAppend'

export type ImageSearchEngine = 'free' | 'google'

export interface WebImageResult {
  id: string
  title: string
  imageUrl: string
  thumbnailUrl: string
  pageUrl: string
  source: string
  attribution: string
  width: number
  height: number
  provider: 'google' | 'openverse' | 'wikimedia'
}

export interface WebImageSearchResponse {
  results: WebImageResult[]
  hasMore: boolean
  notice: string | null
}

export interface DownloadedWebImage {
  result: WebImageResult
  blob: Blob
  mimeType: string
  caption: string
}

export interface WebImageDownloadReport {
  downloaded: DownloadedWebImage[]
  corsBlocked: WebImageResult[]
  failed: { result: WebImageResult; reason: string }[]
}

const SERPER_KEY_STORAGE = 'mykeep_serper_image_key_v1'
const MAX_DOWNLOAD_BYTES = 12 * 1024 * 1024

type FetchLike = typeof fetch
let customFetch: FetchLike | null = null

/** Replaces fetch() during unit tests. */
export function setWebImageFetchForTests(fn: FetchLike | null) {
  customFetch = fn
}

function getFetch(): FetchLike {
  return customFetch ?? fetch
}

export function getGoogleImagesKey(): string {
  try {
    return (typeof localStorage !== 'undefined' ? localStorage.getItem(SERPER_KEY_STORAGE) : null)?.trim() ?? ''
  } catch {
    return ''
  }
}

export function setGoogleImagesKey(key: string) {
  const clean = key.trim()
  try {
    if (typeof localStorage === 'undefined') return
    if (!clean) localStorage.removeItem(SERPER_KEY_STORAGE)
    else localStorage.setItem(SERPER_KEY_STORAGE, clean)
  } catch { /* ignore */ }
}

export function clearGoogleImagesKey() {
  setGoogleImagesKey('')
}

/** Direct browser URL for Google Images, used by the quick-launch helper button. */
export function googleImagesBrowserUrl(query: string): string {
  const q = query.trim()
  return q
    ? `https://www.google.com/search?tbm=isch&q=${encodeURIComponent(q)}`
    : 'https://images.google.com/'
}

function hostOfUrl(url: string): string {
  try {
    return new URL(url).hostname.replace(/^www\./i, '')
  } catch {
    return ''
  }
}

/** Searches Google Images via Serper.dev (requires user's own free Serper API key). */
export async function searchSerperGoogleImages(
  query: string,
  apiKey: string,
  page = 1,
  signal?: AbortSignal,
): Promise<WebImageSearchResponse> {
  const q = query.trim()
  if (!q) return { results: [], hasMore: false, notice: null }
  const key = apiKey.trim()
  if (!key) throw new Error('Add a free Serper.dev API key to search Google Images directly.')
  const res = await getFetch()('https://google.serper.dev/images', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-API-KEY': key },
    body: JSON.stringify({ q, num: 20, page: Math.max(1, page) }),
    signal,
  })
  if (res.status === 401 || res.status === 403) {
    throw new Error('Your Google Images (Serper) key was rejected. Check the key and try again.')
  }
  if (res.status === 429) {
    throw new Error('Your Google Images (Serper) key reached its limit. Try Free web search or check your quota.')
  }
  if (!res.ok) throw new Error(`Google Images search failed (HTTP ${res.status}).`)
  const data = await res.json() as {
    images?: Array<{
      title?: string
      imageUrl?: string
      thumbnailUrl?: string
      source?: string
      link?: string
      imageWidth?: number
      imageHeight?: number
    }>
  }
  const seen = new Set<string>()
  const results: WebImageResult[] = []
  for (const [idx, item] of (data.images ?? []).entries()) {
    const imageUrl = (item.imageUrl ?? '').trim()
    const thumbnailUrl = (item.thumbnailUrl ?? '').trim() || imageUrl
    if (!isAllowedImageUrl(imageUrl) || seen.has(imageUrl)) continue
    seen.add(imageUrl)
    const source = (item.source ?? '').trim() || hostOfUrl(item.link ?? imageUrl) || 'Google Images'
    results.push({
      id: `g-${page}-${idx}-${imageUrl.slice(-24)}`,
      title: (item.title ?? '').trim() || source,
      imageUrl,
      thumbnailUrl: isAllowedImageUrl(thumbnailUrl) ? thumbnailUrl : imageUrl,
      pageUrl: isAllowedImageUrl(item.link ?? '') ? (item.link ?? '').trim() : imageUrl,
      source,
      attribution: source,
      width: Number(item.imageWidth) || 0,
      height: Number(item.imageHeight) || 0,
      provider: 'google',
    })
  }
  return { results, hasMore: results.length >= 12 && page < 5, notice: null }
}

/** Searches Openverse (free CC-licensed photography & media with CORS-clean thumbnails). */
export async function searchOpenverse(
  query: string,
  page = 1,
  signal?: AbortSignal,
): Promise<{ results: WebImageResult[]; hasMore: boolean; rateLimited: boolean }> {
  const q = query.trim()
  if (!q) return { results: [], hasMore: false, rateLimited: false }
  const url = `https://api.openverse.org/v1/images/?q=${encodeURIComponent(q)}&page=${Math.max(1, page)}&page_size=16&mature=false`
  const res = await getFetch()(url, { signal })
  if (res.status === 429) return { results: [], hasMore: false, rateLimited: true }
  if (!res.ok) return { results: [], hasMore: false, rateLimited: false }
  const data = await res.json() as {
    page_count?: number
    results?: Array<{
      id?: string
      title?: string
      url?: string
      thumbnail?: string
      foreign_landing_url?: string
      creator?: string
      provider?: string
      source?: string
      attribution?: string
      width?: number
      height?: number
    }>
  }
  const results: WebImageResult[] = []
  for (const item of data.results ?? []) {
    const imageUrl = (item.url ?? '').trim()
    const thumb = (item.thumbnail ?? '').trim() || imageUrl
    if (!isAllowedImageUrl(imageUrl) && !isAllowedImageUrl(thumb)) continue
    const cleanUrl = isAllowedImageUrl(imageUrl) ? imageUrl : thumb
    const cleanThumb = isAllowedImageUrl(thumb) ? thumb : cleanUrl
    const source = (item.source ?? item.provider ?? 'Openverse').trim()
    results.push({
      id: `ov-${item.id ?? cleanUrl}`,
      title: (item.title ?? '').trim() || q,
      imageUrl: cleanUrl,
      thumbnailUrl: cleanThumb,
      pageUrl: isAllowedImageUrl(item.foreign_landing_url ?? '') ? item.foreign_landing_url!.trim() : cleanUrl,
      source,
      attribution: (item.attribution ?? item.creator ?? source).trim(),
      width: Number(item.width) || 0,
      height: Number(item.height) || 0,
      provider: 'openverse',
    })
  }
  const pageCount = Number(data.page_count) || 1
  return { results, hasMore: page < pageCount && results.length > 0, rateLimited: false }
}

/** Searches Wikimedia Commons (with automatic fallback to Wikipedia pageimages if Commons CirrusSearch is busy). */
export async function searchWikimedia(
  query: string,
  page = 1,
  signal?: AbortSignal,
): Promise<{ results: WebImageResult[]; hasMore: boolean }> {
  const q = query.trim()
  if (!q) return { results: [], hasMore: false }
  const offset = (Math.max(1, page) - 1) * 16
  const commonsUrl = `https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrnamespace=6&gsrsearch=${encodeURIComponent(`filetype:bitmap ${q}`)}&gsrlimit=16&gsroffset=${offset}&prop=imageinfo&iiprop=url|mime|size&iiurlwidth=640&format=json&origin=*`
  try {
    const res = await getFetch()(commonsUrl, { signal })
    if (res.ok) {
      const data = await res.json() as {
        error?: { code?: string }
        continue?: { gsroffset?: number }
        query?: {
          pages?: Record<string, {
            pageid?: number
            title?: string
            index?: number
            imageinfo?: Array<{
              url?: string
              thumburl?: string
              descriptionurl?: string
              mime?: string
              width?: number
              height?: number
            }>
          }>
        }
      }
      if (!data.error && data.query?.pages) {
        const pages = Object.values(data.query.pages).sort((a, b) => (a.index ?? 0) - (b.index ?? 0))
        const results: WebImageResult[] = []
        for (const p of pages) {
          const info = p.imageinfo?.[0]
          if (!info) continue
          const mime = (info.mime ?? '').toLowerCase()
          if (mime && !mime.startsWith('image/')) continue
          const full = (info.url ?? '').trim()
          const thumb = (info.thumburl ?? '').trim() || full
          if (!isAllowedImageUrl(thumb)) continue
          const title = (p.title ?? '').replace(/^File:/i, '').replace(/\.[^.]+$/, '').replace(/_/g, ' ').trim()
          results.push({
            id: `wm-${p.pageid ?? thumb}`,
            title: title || q,
            imageUrl: isAllowedImageUrl(full) && (info.width ?? 0) <= 2200 ? full : thumb,
            thumbnailUrl: thumb,
            pageUrl: isAllowedImageUrl(info.descriptionurl ?? '') ? info.descriptionurl!.trim() : full,
            source: 'Wikimedia Commons',
            attribution: 'Wikimedia Commons',
            width: Number(info.width) || 0,
            height: Number(info.height) || 0,
            provider: 'wikimedia',
          })
        }
        if (results.length > 0) return { results, hasMore: !!data.continue?.gsroffset }
      }
    }
  } catch (e) {
    if ((e as Error).name === 'AbortError') throw e
  }

  // Fallback: English Wikipedia pageimages (works even when Commons CirrusSearch is temporarily busy).
  const wikiUrl = `https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=${encodeURIComponent(q)}&gsrlimit=16&gsroffset=${offset}&prop=pageimages&piprop=thumbnail|original&pithumbsize=640&format=json&origin=*`
  const wRes = await getFetch()(wikiUrl, { signal })
  if (!wRes.ok) return { results: [], hasMore: false }
  const wData = await wRes.json() as {
    continue?: { gsroffset?: number }
    query?: {
      pages?: Record<string, {
        pageid?: number
        title?: string
        index?: number
        thumbnail?: { source?: string; width?: number; height?: number }
        original?: { source?: string; width?: number; height?: number }
      }>
    }
  }
  const pages = Object.values(wData.query?.pages ?? {}).sort((a, b) => (a.index ?? 0) - (b.index ?? 0))
  const results: WebImageResult[] = []
  for (const p of pages) {
    const thumb = (p.thumbnail?.source ?? '').trim()
    const orig = (p.original?.source ?? '').trim() || thumb
    if (!isAllowedImageUrl(thumb)) continue
    results.push({
      id: `wp-${p.pageid ?? thumb}`,
      title: (p.title ?? '').trim() || q,
      imageUrl: isAllowedImageUrl(orig) && (p.original?.width ?? 0) <= 2200 ? orig : thumb,
      thumbnailUrl: thumb,
      pageUrl: `https://en.wikipedia.org/?curid=${p.pageid ?? ''}`,
      source: 'Wikipedia',
      attribution: 'Wikipedia / Wikimedia',
      width: Number(p.original?.width ?? p.thumbnail?.width) || 0,
      height: Number(p.original?.height ?? p.thumbnail?.height) || 0,
      provider: 'wikimedia',
    })
  }
  return { results, hasMore: !!wData.continue?.gsroffset && results.length > 0 }
}

/**
 * Runs web image search for [engine]:
 * - `'google'`: queries Google Images via Serper.dev using [googleApiKey].
 * - `'free'`: queries Openverse and Wikimedia/Wikipedia in parallel, deduplicating and interleaving results.
 */
export async function searchWebImages(
  query: string,
  opts: { engine?: ImageSearchEngine; page?: number; googleApiKey?: string; signal?: AbortSignal } = {},
): Promise<WebImageSearchResponse> {
  const q = query.trim()
  if (!q) return { results: [], hasMore: false, notice: null }
  const page = Math.max(1, opts.page ?? 1)
  const engine: ImageSearchEngine = opts.engine ?? (opts.googleApiKey?.trim() ? 'google' : 'free')

  if (engine === 'google') {
    return searchSerperGoogleImages(q, opts.googleApiKey ?? getGoogleImagesKey(), page, opts.signal)
  }

  const [ovSettled, wmSettled] = await Promise.allSettled([
    searchOpenverse(q, page, opts.signal),
    searchWikimedia(q, page, opts.signal),
  ])
  if (opts.signal?.aborted) throw new DOMException('Aborted', 'AbortError')

  const ov = ovSettled.status === 'fulfilled' ? ovSettled.value : { results: [], hasMore: false, rateLimited: false }
  const wm = wmSettled.status === 'fulfilled' ? wmSettled.value : { results: [], hasMore: false }

  // Interleave Openverse + Wikimedia so users see both photographic and encyclopedic matches up front.
  const merged: WebImageResult[] = []
  const seen = new Set<string>()
  const maxLen = Math.max(ov.results.length, wm.results.length)
  for (let i = 0; i < maxLen; i++) {
    for (const item of [ov.results[i], wm.results[i]]) {
      if (!item || seen.has(item.imageUrl) || seen.has(item.thumbnailUrl)) continue
      seen.add(item.imageUrl)
      seen.add(item.thumbnailUrl)
      merged.push(item)
    }
  }
  const notice = ov.rateLimited && merged.length > 0
    ? 'Openverse daily free limit reached — showing Wikimedia/Wikipedia results. Add a free Google Images key for broader search.'
    : ov.rateLimited && merged.length === 0
      ? 'Free image search hit a temporary rate limit. Try again shortly or add a free Google Images key.'
      : null
  return { results: merged, hasMore: ov.hasMore || wm.hasMore, notice }
}

/**
 * Detects a decodable raster image format from magic bytes (PNG, JPEG, GIF, WebP, BMP).
 * Mirrors Android WebImageSearch.detectRasterMime so HTML hotlink-block pages or SVG/AVIF
 * responses with spoofed headers are rejected and fall back cleanly to `thumbnailUrl`.
 */
export function detectRasterMime(bytes: Uint8Array): string | null {
  if (bytes.length >= 8 && bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47 && bytes[4] === 0x0d && bytes[5] === 0x0a && bytes[6] === 0x1a && bytes[7] === 0x0a) return 'image/png'
  if (bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) return 'image/jpeg'
  if (bytes.length >= 4 && bytes[0] === 0x47 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x38) return 'image/gif'
  if (bytes.length >= 12 && bytes[0] === 0x52 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x46 && bytes[8] === 0x57 && bytes[9] === 0x45 && bytes[10] === 0x42 && bytes[11] === 0x50) return 'image/webp'
  if (bytes.length >= 2 && bytes[0] === 0x42 && bytes[1] === 0x4d) return 'image/bmp'
  return null
}

/** Fetches a single remote image URL into a local Blob (rejecting non-image responses or huge files). */
export async function fetchImageBlob(url: string, signal?: AbortSignal): Promise<{ blob: Blob; mimeType: string }> {
  if (!isAllowedImageUrl(url)) throw new Error('Only http(s) image URLs are supported.')
  const res = await getFetch()(url, { mode: 'cors', signal })
  if (!res.ok) throw new Error(`HTTP ${res.status}`)
  const blob = await res.blob()
  if (blob.size === 0) throw new Error('Empty image')
  if (blob.size > MAX_DOWNLOAD_BYTES) throw new Error('Image is larger than 12 MB')
  const head = new Uint8Array(await blob.slice(0, 16).arrayBuffer())
  const detected = detectRasterMime(head)
  if (!detected) throw new Error('URL did not return a supported image')
  const typedBlob = blob.type === detected ? blob : new Blob([blob], { type: detected })
  return { blob: typedBlob, mimeType: detected }
}

/**
 * Downloads all selected [items] into local Blobs for offline attachment storage.
 * Tries `imageUrl` first, then `thumbnailUrl` (which is always CORS-clean for Openverse/Wikimedia).
 * Any item blocked by browser CORS on a third-party Google Images host is reported cleanly in `corsBlocked`.
 */
export async function downloadSelectedWebImages(
  items: WebImageResult[],
  signal?: AbortSignal,
): Promise<WebImageDownloadReport> {
  const downloaded: DownloadedWebImage[] = []
  const corsBlocked: WebImageResult[] = []
  const failed: { result: WebImageResult; reason: string }[] = []

  for (const item of items) {
    const caption = sanitizeImageCaption(item.title, item.source)
    const urls = [...new Set([item.imageUrl, item.thumbnailUrl].filter(isAllowedImageUrl))]
    let ok = false
    let sawNetworkOrCors = false
    let lastReason = 'Download failed'
    for (const u of urls) {
      try {
        const { blob, mimeType } = await fetchImageBlob(u, signal)
        downloaded.push({ result: item, blob, mimeType, caption })
        ok = true
        break
      } catch (e) {
        const err = e as Error
        if (err.name === 'AbortError') throw e
        lastReason = err.message || 'Download failed'
        if (err instanceof TypeError || /failed to fetch|cors|network/i.test(lastReason)) {
          sawNetworkOrCors = true
        }
      }
    }
    if (!ok) {
      if (sawNetworkOrCors) corsBlocked.push(item)
      else failed.push({ result: item, reason: lastReason })
    }
  }
  return { downloaded, corsBlocked, failed }
}
